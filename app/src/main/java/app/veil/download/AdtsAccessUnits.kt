package app.veil.download

import app.veil.R
import app.veil.core.tr
import java.nio.ByteBuffer

/** MPEG-TS extractors can return several ADTS frames in a single sample; MP4 needs raw AUs. */
internal object AdtsAccessUnits {
    data class Frame(val offset: Int, val length: Int, val rate: Int, val samples: Int)
    private val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    fun parse(data: ByteBuffer, size: Int): List<Frame>? {
        fun byte(i: Int) = data.get(i).toInt() and 255
        fun sync(i: Int) = i + 7 <= size && byte(i) == 255 && byte(i + 1) and 0xf6 == 0xf0
        if (!sync(0)) return null
        val frames = mutableListOf<Frame>()
        var at = 0
        while (at < size) {
            if (!sync(at)) throw DownloadFailure(tr(R.string.ui_could_not_split_audio_frames))
            val header = if (byte(at + 1) and 1 == 0) 9 else 7
            val length = ((byte(at + 3) and 3) shl 11) or (byte(at + 4) shl 3) or (byte(at + 5) ushr 5)
            val index = (byte(at + 2) ushr 2) and 15
            if (length <= header || at + length > size || index >= rates.size) throw DownloadFailure(tr(R.string.ui_could_not_split_audio_frames))
            frames += Frame(at + header, length - header, rates[index], 1024 * (1 + (byte(at + 6) and 3)))
            at += length
        }
        return frames
    }
}
