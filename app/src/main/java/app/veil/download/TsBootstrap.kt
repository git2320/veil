package app.veil.download

import java.io.ByteArrayOutputStream

/** Small, memory-only transport-stream headers for streams that send codec setup only once. */
class TsBootstrap private constructor(private val pid: Int, private val codec: Int,
    private val tables: ByteArray, private val parameters: ByteArray) {
    fun prefix(target: ByteArray): ByteArray {
        val stream = stream(target) ?: return byteArrayOf()
        if (stream.pid != pid || stream.codec != codec || configuration(elementary(target, pid), codec) != null) return byteArrayOf()
        val first = packets(target).firstOrNull { packetPid(it) == pid } ?: return byteArrayOf()
        val pes = byteArrayOf(0, 0, 1, 0xe0.toByte(), ((parameters.size + 3) ushr 8).toByte(), (parameters.size + 3).toByte(), 0x80.toByte(), 0, 0) + parameters
        val count = (pes.size + 181) / 182
        var counter = ((first[3].toInt() and 15) - count) and 15
        val result = ByteArrayOutputStream().apply { write(tables) }
        var at = 0
        while (at < pes.size) {
            val n = minOf(182, pes.size - at)
            val packet = ByteArray(188) { 0xff.toByte() }
            packet[0] = 0x47; packet[1] = ((pid ushr 8) or if (at == 0) 0x40 else 0).toByte(); packet[2] = pid.toByte()
            packet[3] = (0x30 or counter).toByte(); counter = (counter + 1) and 15
            val adaptation = 183 - n
            packet[4] = adaptation.toByte(); packet[5] = if (at == 0) 0x80.toByte() else 0
            pes.copyInto(packet, 5 + adaptation, at, at + n)
            result.write(packet); at += n
        }
        return result.toByteArray()
    }

    companion object {
        const val PROBE = 64 * 1024
        fun parse(bytes: ByteArray): TsBootstrap? {
            val stream = stream(bytes) ?: return null
            val params = configuration(elementary(bytes, stream.pid), stream.codec) ?: return null
            return TsBootstrap(stream.pid, stream.codec, stream.tables, params)
        }
        private data class Stream(val pid: Int, val codec: Int, val tables: ByteArray)
        private fun packets(data: ByteArray): List<ByteArray> {
            if (data.size < 188 || data[0] != 0x47.toByte()) return emptyList()
            return (0 until data.size / 188).map { data.copyOfRange(it * 188, it * 188 + 188) }
        }
        private fun packetPid(p: ByteArray) = ((p[1].toInt() and 31) shl 8) or (p[2].toInt() and 255)
        private fun payload(p: ByteArray): Int {
            val mode = (p[3].toInt() ushr 4) and 3
            if (mode == 0 || mode == 2) return 188
            return if (mode == 3) (5 + (p[4].toInt() and 255)).coerceAtMost(188) else 4
        }
        private fun section(packets: List<ByteArray>, pid: Int): Pair<ByteArray, ByteArray>? {
            val data = ByteArrayOutputStream(); val originals = ByteArrayOutputStream()
            var started = false
            for (p in packets.filter { packetPid(it) == pid }) {
                var at = payload(p)
                if (at >= 188) continue
                if (p[1].toInt() and 0x40 != 0) {
                    data.reset(); originals.reset(); at += 1 + (p[at].toInt() and 255); started = true
                }
                if (!started || at >= 188) continue
                data.write(p, at, 188 - at); originals.write(p)
                val bytes = data.toByteArray()
                if (bytes.size >= 3) {
                    val length = 3 + (((bytes[1].toInt() and 15) shl 8) or (bytes[2].toInt() and 255))
                    if (length > 4096) return null
                    if (bytes.size >= length) return bytes.copyOf(length) to originals.toByteArray()
                }
            }
            return null
        }
        private fun stream(data: ByteArray): Stream? {
            val packets = packets(data)
            val (pat, patPackets) = section(packets, 0) ?: return null
            if (pat.size < 12 || pat[0] != 0.toByte()) return null
            var pmt = -1
            for (at in 8 until pat.size - 4 step 4) {
                if (at + 3 >= pat.size) break
                if (pat[at] != 0.toByte() || pat[at + 1] != 0.toByte()) {
                    pmt = ((pat[at + 2].toInt() and 31) shl 8) or (pat[at + 3].toInt() and 255); break
                }
            }
            if (pmt < 0) return null
            val (map, mapPackets) = section(packets, pmt) ?: return null
            if (map.size < 16 || map[0] != 2.toByte()) return null
            var at = 12 + (((map[10].toInt() and 15) shl 8) or (map[11].toInt() and 255))
            while (at + 5 <= map.size - 4) {
                val codec = map[at].toInt() and 255
                val pid = ((map[at + 1].toInt() and 31) shl 8) or (map[at + 2].toInt() and 255)
                if (codec == 0x1b || codec == 0x24) return Stream(pid, codec, patPackets + mapPackets)
                at += 5 + (((map[at + 3].toInt() and 15) shl 8) or (map[at + 4].toInt() and 255))
            }
            return null
        }
        private fun elementary(data: ByteArray, pid: Int): ByteArray {
            val out = ByteArrayOutputStream()
            for (packet in packets(data).filter { packetPid(it) == pid }) {
                var at = payload(packet)
                if (packet[1].toInt() and 0x40 != 0 && at + 9 <= 188 && packet[at] == 0.toByte() && packet[at + 1] == 0.toByte() && packet[at + 2] == 1.toByte()) {
                    at += 9 + (packet[at + 8].toInt() and 255)
                }
                if (at < 188) out.write(packet, at, 188 - at)
            }
            return out.toByteArray()
        }
        private fun configuration(data: ByteArray, codec: Int): ByteArray? {
            val wanted = if (codec == 0x1b) setOf(7, 8) else setOf(32, 33, 34)
            val starts = (0 until (data.size - 3).coerceAtLeast(0)).filter { data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 1.toByte() }
            val found = mutableMapOf<Int, ByteArray>()
            starts.forEachIndexed { index, at ->
                val type = if (codec == 0x1b) data[at + 3].toInt() and 31 else (data[at + 3].toInt() ushr 1) and 63
                if (type in wanted) found[type] = data.copyOfRange(at, starts.getOrNull(index + 1) ?: data.size)
            }
            return if (found.keys.containsAll(wanted)) wanted.sorted().fold(byteArrayOf()) { a, type -> a + found.getValue(type) } else null
        }
    }
}

internal class SavedTsHeaders(private val store: DownloadStore, private val task: DownloadTask) {
    private val cached = mutableMapOf<String, TsBootstrap?>()
    fun prefix(track: SavedTrack, segment: SavedSegment): ByteArray {
        if (track.mime != "video/mp2t") return byteArrayOf()
        val media = track.segments.filterNot { it.id.startsWith("init:") }
        val index = media.indexOfFirst { it.id == segment.id }
        if (index < 0) return byteArrayOf()
        val source = (0..index).lastOrNull { it == 0 || media[it].discontinuity } ?: 0
        val first = media[source]
        val key = "${track.id}:${first.id}"
        if (key !in cached) cached[key] = TsBootstrap.parse(head(first))
        return cached[key]?.prefix(head(segment)) ?: byteArrayOf()
    }
    private fun head(segment: SavedSegment): ByteArray = store.reader(task, segment.parts).use { reader ->
        val data = ByteArray(minOf(reader.length, TsBootstrap.PROBE.toLong()).toInt())
        var at = 0
        while (at < data.size) { val n = reader.read(at.toLong(), data, at, data.size - at); if (n <= 0) break; at += n }
        data
    }
}
