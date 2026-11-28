package app.veil.download

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.ensureActive

/** Seekable muxer output for stream-only destinations. Every rewrite gets a fresh nonce. */
class EncryptedScratch(context: Context, directory: File) : Closeable {
    private val file = File(directory, UUID.randomUUID().toString() + ".scratch")
    private val disk = RandomAccessFile(file, "rw")
    private val key = CryptoFile.key()
    private val prefix = ByteArray(8).also { SecureRandom().nextBytes(it) }
    private val offsets = mutableMapOf<Long, Long>()
    private val cache = ByteArray(CryptoFile.BLOCK)
    private var cached = -1L
    private var dirty = false
    private var serial = 0
    private var length = 0L
    private var closed = false
    private val thread = HandlerThread("VeilMux").apply { start() }
    val descriptor: ParcelFileDescriptor = (context.getSystemService(Context.STORAGE_SERVICE) as StorageManager)
        .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_WRITE, object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = synchronized(this@EncryptedScratch) { length }
            override fun onRead(offset: Long, size: Int, data: ByteArray): Int = read(offset, data, size)
            override fun onWrite(offset: Long, size: Int, data: ByteArray): Int = write(offset, data, size)
            override fun onFsync() = synchronized(this@EncryptedScratch) { flush(); disk.fd.sync() }
            override fun onRelease() { }
        }, Handler(thread.looper))

    private fun load(index: Long) {
        check(!closed)
        if (cached == index) return
        flush(); cache.fill(0); cached = index
        val at = offsets[index] ?: return
        disk.seek(at)
        val nonce = ByteArray(12).also(disk::readFully)
        val encrypted = ByteArray(CryptoFile.BLOCK + 16).also(disk::readFully)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(ByteBuffer.allocate(8).putLong(index).array())
        val plain = c.doFinal(encrypted)
        plain.copyInto(cache); plain.fill(0)
    }
    private fun flush() {
        if (!dirty) return
        check(serial < Int.MAX_VALUE)
        val nonce = ByteBuffer.allocate(12).put(prefix).putInt(serial++).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(ByteBuffer.allocate(8).putLong(cached).array())
        val at = disk.length(); disk.seek(at); disk.write(nonce); disk.write(c.doFinal(cache)); offsets[cached] = at; dirty = false
    }
    @Synchronized private fun write(offset: Long, data: ByteArray, size: Int): Int {
        var at = offset; var used = 0
        while (used < size) {
            load(at / CryptoFile.BLOCK)
            val inside = (at % CryptoFile.BLOCK).toInt()
            val n = minOf(size - used, CryptoFile.BLOCK - inside)
            data.copyInto(cache, inside, used, used + n)
            dirty = true; used += n; at += n
        }
        length = maxOf(length, at); return used
    }
    @Synchronized private fun read(offset: Long, data: ByteArray, size: Int): Int {
        if (offset >= length) return 0
        var at = offset; var used = 0
        val count = minOf(size.toLong(), length - offset).toInt()
        while (used < count) {
            load(at / CryptoFile.BLOCK)
            val inside = (at % CryptoFile.BLOCK).toInt()
            val n = minOf(count - used, CryptoFile.BLOCK - inside)
            cache.copyInto(data, used, inside, inside + n); used += n; at += n
        }
        return used
    }
    suspend fun copyTo(output: OutputStream, progress: (Float) -> Unit = {}) {
        val buffer = ByteArray(CryptoFile.BLOCK)
        var at = 0L
        try {
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val n = read(at, buffer, buffer.size)
                if (n <= 0) break
                output.write(buffer, 0, n); at += n; progress(at.toFloat() / length.coerceAtLeast(1))
            }
        } finally { buffer.fill(0) }
    }
    override fun close() {
        descriptor.close()
        synchronized(this) { if (!closed) { closed = true; cache.fill(0); key.fill(0); disk.close(); file.delete() } }
        thread.quitSafely()
    }
}
