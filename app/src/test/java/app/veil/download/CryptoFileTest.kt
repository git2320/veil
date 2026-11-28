package app.veil.download

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile

class CryptoFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = ByteArray(32) { (it * 7 + 3).toByte() }
    private fun input(size: Int) = ByteArray(size) { (it * 13 % 251).toByte() }

    @Test fun roundTripsEmptyPartialAndExactBlockFiles() {
        for (size in listOf(0, 1, 65535, 65536, 65537, 3 * 65536)) {
            val file = folder.newFile()
            val expected = input(size)
            CryptoFile.Writer(file, key).use { writer ->
                var at = 0
                while (at < size) { val n = minOf(937, size - at); writer.write(expected, at, n); at += n }
            }
            CryptoFile.Reader(file, key, size.toLong()).use { reader ->
                val actual = ByteArray(size)
                if (size > 0) assertEquals(size, reader.read(0, actual, 0, size))
                assertArrayEquals(expected, actual)
                assertEquals(-1, reader.read(size.toLong(), ByteArray(1), 0, 1))
            }
        }
    }

    @Test fun randomReadsCrossAuthenticatedBlockBoundaries() {
        val file = folder.newFile()
        val data = input(4 * 65536 + 19)
        CryptoFile.Writer(file, key).use { it.write(data) }
        CryptoFile.Reader(file, key, data.size.toLong()).use { reader ->
            for (position in listOf(65530L, 3L, 131000L, 65536L, data.size - 20L)) {
                val count = minOf(200, data.size - position.toInt())
                val result = ByteArray(count + 6)
                assertEquals(count, reader.read(position, result, 3, count))
                assertArrayEquals(data.copyOfRange(position.toInt(), position.toInt() + count), result.copyOfRange(3, 3 + count))
            }
        }
    }

    @Test fun truncatingOrChangingTheTerminalRecordFailsBeforeReading() {
        val original = folder.newFile()
        val data = input(70000)
        CryptoFile.Writer(original, key).use { it.write(data) }
        val truncated = folder.newFile().apply { writeBytes(original.readBytes().dropLast(1).toByteArray()) }
        assertThrows(Exception::class.java) { CryptoFile.Reader(truncated, key, data.size.toLong()) }
        RandomAccessFile(original, "rw").use { f -> f.seek(f.length() - 1); val last = f.read(); f.seek(f.length() - 1); f.write(last xor 1) }
        assertThrows(Exception::class.java) { CryptoFile.Reader(original, key, data.size.toLong()) }
    }

    @Test fun reorderingFullBlocksIsDetected() {
        val file = folder.newFile()
        val data = input(3 * 65536)
        CryptoFile.Writer(file, key).use { it.write(data) }
        RandomAccessFile(file, "rw").use { f ->
            val a = ByteArray(65536 + 21); val b = ByteArray(a.size)
            f.seek(16); f.readFully(a); f.readFully(b)
            f.seek(16); f.write(b); f.write(a)
        }
        CryptoFile.Reader(file, key, data.size.toLong()).use { reader ->
            assertThrows(Exception::class.java) { reader.read(0, ByteArray(1), 0, 1) }
        }
    }

    @Test fun differentExtentsDoNotReuseKeysOrNonces() {
        assertFalse(CryptoFile.extentKey(key, "a").contentEquals(CryptoFile.extentKey(key, "b")))
        val a = folder.newFile(); val b = folder.newFile()
        CryptoFile.Writer(a, key).use { it.write(input(1000)) }
        CryptoFile.Writer(b, key).use { it.write(input(1000)) }
        assertFalse(a.readBytes().contentEquals(b.readBytes()))
    }

    @Test fun rangePlanningPreservesHolesAfterAnInterruptedParallelDownload() {
        val parts = listOf(Extent("a", 0, 100), Extent("b", 300, 50), Extent("c", 450, 50))
        assertEquals(listOf(100L..299L, 350L..449L), DownloadManager.missingRanges(parts, 500))
        assertThrows(IllegalArgumentException::class.java) { DownloadManager.missingRanges(listOf(Extent("a", 0, 10), Extent("b", 9, 10)), 20) }
    }
}
