package app.veil.download

import java.nio.ByteBuffer

/** Platform MediaMuxer expects four-byte delimiters, including between NAL units. */
internal class AnnexBAccessUnits {
    private var buffer = ByteArray(64 * 1024)

    fun normalize(data: ByteArray, offset: Int, length: Int): ByteBuffer {
        var start = -1
        var zeros = 0
        var used = 0
        fun append(end: Int) {
            if (start < 0 || end <= start) return
            val size = end - start
            val needed = used + 4 + size
            if (needed > 16 * 1024 * 1024) throw OriginalExportRequired()
            if (needed > buffer.size) {
                val previous = buffer
                buffer = previous.copyOf(maxOf(needed, previous.size * 2))
                previous.fill(0)
            }
            buffer[used++] = 0; buffer[used++] = 0; buffer[used++] = 0; buffer[used++] = 1
            data.copyInto(buffer, used, start, end); used += size
        }
        for (index in offset until offset + length) {
            val value = data[index].toInt() and 255
            if (value == 0) { zeros++; continue }
            if (value == 1 && zeros >= 2) {
                val end = index - zeros
                if (start < 0 && end != offset) throw OriginalExportRequired()
                append(end)
                start = index + 1
            }
            zeros = 0
        }
        if (start < 0) throw OriginalExportRequired()
        append(offset + length)
        if (used == 0) throw OriginalExportRequired()
        return ByteBuffer.wrap(buffer, 0, used)
    }

    fun clear() { buffer.fill(0) }
}
