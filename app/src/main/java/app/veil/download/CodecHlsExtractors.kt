package app.veil.download

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.DataReader
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.datasource.DataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import java.util.concurrent.ConcurrentHashMap

/** Restores in-band AVC/HEVC setup after a seek, including AES-128 HLS after decryption. */
@OptIn(UnstableApi::class)
class CodecHlsExtractors : HlsExtractorFactory {
    private val delegate = DefaultHlsExtractorFactory()
    private val headers = ConcurrentHashMap<String, TsBootstrap>()
    override fun createExtractor(uri: Uri, format: Format, muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster, responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput, playerId: PlayerId): HlsMediaChunkExtractor {
        val extractor = delegate.createExtractor(uri, format, muxedCaptionFormats, timestampAdjuster, responseHeaders, sniffingExtractorInput, playerId)
        return Chunk(extractor, "${format.id}:${format.codecs}:${format.language}")
    }
    private inner class Chunk(private val delegate: HlsMediaChunkExtractor, private val key: String) : HlsMediaChunkExtractor {
        private var original: ExtractorInput? = null
        private var prepared: ExtractorInput? = null
        override fun init(extractorOutput: ExtractorOutput) = delegate.init(extractorOutput)
        override fun read(extractorInput: ExtractorInput): Boolean {
            if (original !== extractorInput) {
                original = extractorInput; prepared = extractorInput
                if (extractorInput.position == 0L) {
                    val probe = ByteArray(TsBootstrap.PROBE)
                    var used = 0
                    try {
                        while (used < probe.size) { val n = extractorInput.peek(probe, used, probe.size - used); if (n <= 0) break; used += n }
                    } finally { extractorInput.resetPeekPosition() }
                    val data = probe.copyOf(used)
                    TsBootstrap.parse(data)?.let { headers[key] = it }
                    val prefix = headers[key]?.prefix(data) ?: byteArrayOf()
                    if (prefix.isNotEmpty()) {
                        var at = 0
                        val reader = DataReader { target, offset, length ->
                            if (at < prefix.size) minOf(length, prefix.size - at).also { prefix.copyInto(target, offset, at, at + it); at += it }
                            else extractorInput.read(target, offset, length)
                        }
                        prepared = DefaultExtractorInput(reader, extractorInput.position, C.LENGTH_UNSET.toLong())
                    }
                }
            }
            return delegate.read(prepared!!)
        }
        override fun isPackedAudioExtractor() = delegate.isPackedAudioExtractor
        override fun isReusable() = delegate.isReusable
        override fun recreate(): HlsMediaChunkExtractor = Chunk(delegate.recreate(), key)
        override fun onTruncatedSegmentParsed() { prepared = null; original = null; delegate.onTruncatedSegmentParsed() }
    }
    companion object {
        fun sourceFactory(factory: DataSource.Factory) = HlsMediaSource.Factory(factory).setExtractorFactory(CodecHlsExtractors())
    }
}
