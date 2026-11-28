package app.veil.download

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Immutable encrypted extents. A new extent is used on every resume, so a nonce is never reused. */
object CryptoFile {
    const val BLOCK = 64 * 1024
    const val EXTENT = 4 * 1024 * 1024
    private const val HEADER = 16
    private const val SLOT = BLOCK + 21
    private val random = SecureRandom()

    fun key() = ByteArray(32).also(random::nextBytes)

    fun extentKey(fileKey: ByteArray, id: String): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(fileKey, "HmacSHA256")); doFinal(("veil/extent/v1/$id").toByteArray())
    }

    class Writer(file: File, key: ByteArray) : Closeable {
        private val out = RandomAccessFile(file, "rw")
        private val secret = key.copyOf()
        private val header = ByteBuffer.allocate(HEADER).putInt(0x56444631).putInt(BLOCK)
            .put(ByteArray(8).also(random::nextBytes)).array()
        private val buffer = ByteArray(BLOCK)
        private var used = 0
        private var index = 0
        private var ended = false
        var length = 0L
            private set
        init { require(out.length() == 0L); out.write(header) }

        fun write(data: ByteArray, offset: Int = 0, count: Int = data.size) {
            check(!ended)
            require(offset >= 0 && count >= 0 && offset <= data.size - count)
            var at = offset
            var left = count
            while (left > 0) {
                val n = minOf(left, BLOCK - used)
                data.copyInto(buffer, used, at, at + n)
                used += n; at += n; left -= n; length += n
                if (used == BLOCK) block(last = false)
            }
        }

        private fun block(last: Boolean) {
            val c = cipher(Cipher.ENCRYPT_MODE, secret, header, index, used, last)
            out.writeInt(used); out.writeBoolean(last); out.write(c.doFinal(buffer, 0, used))
            buffer.fill(0); used = 0; index++
        }

        fun finish(): Long {
            if (!ended) {
                block(last = true)
                out.fd.sync()
                ended = true
            }
            return length
        }

        override fun close() {
            try { finish() } finally { secret.fill(0); buffer.fill(0); out.close() }
        }
    }

    class Reader(file: File, key: ByteArray, val length: Long) : Closeable {
        private val input = RandomAccessFile(file, "r")
        private val secret = key.copyOf()
        private val header = ByteArray(HEADER)
        private var cachedIndex = -1
        private var cache = ByteArray(0)
        private var closed = false
        init {
            try {
                require(length >= 0 && length / BLOCK < Int.MAX_VALUE)
                input.readFully(header)
                val h = ByteBuffer.wrap(header)
                require(h.int == 0x56444631 && h.int == BLOCK)
                require(input.length() == HEADER + (length / BLOCK) * SLOT + length % BLOCK + 21)
                // Authenticate the terminal record before allowing even an early random read.
                readBlock((length / BLOCK).toInt())
            } catch (e: Throwable) { input.close(); secret.fill(0); throw e }
        }

        @Synchronized
        fun read(position: Long, target: ByteArray, offset: Int, count: Int): Int {
            check(!closed)
            require(position >= 0 && offset >= 0 && count >= 0 && offset <= target.size - count)
            if (count == 0) return 0
            if (position >= length) return -1
            var pos = position
            var written = 0
            val wanted = minOf(count.toLong(), length - position).toInt()
            while (written < wanted) {
                val i = (pos / BLOCK).toInt()
                if (cachedIndex != i) { cache.fill(0); cache = readBlock(i); cachedIndex = i }
                val within = (pos % BLOCK).toInt()
                val n = minOf(wanted - written, cache.size - within)
                check(n > 0)
                cache.copyInto(target, offset + written, within, within + n)
                written += n; pos += n
            }
            return written
        }

        private fun readBlock(index: Int): ByteArray {
            input.seek(HEADER + index.toLong() * SLOT)
            val n = input.readInt()
            val last = input.readBoolean()
            val terminal = index.toLong() == length / BLOCK
            require(last == terminal && n == if (terminal) (length % BLOCK).toInt() else BLOCK)
            val encrypted = ByteArray(n + 16).also(input::readFully)
            return cipher(Cipher.DECRYPT_MODE, secret, header, index, n, last).doFinal(encrypted)
        }

        @Synchronized
        override fun close() {
            if (closed) return
            closed = true; secret.fill(0); cache.fill(0); input.close()
        }
    }

    private fun cipher(mode: Int, key: ByteArray, header: ByteArray, index: Int, length: Int, last: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(12).put(header, 8, 8).putInt(index).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(ByteBuffer.allocate(25).put(header).putInt(index).putInt(length).put(if (last) 1.toByte() else 0.toByte()).array())
        }
    }
}
