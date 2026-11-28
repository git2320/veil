package app.veil.download

import app.veil.R
import app.veil.core.tr
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.veil.browser.Resource
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import java.io.EOFException
import java.util.UUID

class ResourcePreview(val resource: Resource, val height: Int = 0) {
    val id: String = UUID.randomUUID().toString()
}

/** Preview requests use the same anonymous Gecko channels and captured headers as downloads. */
@OptIn(UnstableApi::class)
class ResourceSession(val fetcher: Fetcher, val resource: Resource, private val refresh: (() -> Resource?)? = null) : Closeable {
    val owner = "preview:${UUID.randomUUID()}"
    private val lifetime = SupervisorJob()
    @Volatile var rangeUnsupported = false
        private set
    private var latest = resource
    fun factory() = DataSource.Factory { Source() }
    suspend fun response(url: String = resource.url, start: Long? = null, end: Long? = null): Fetcher.Response {
        lifetime.ensureActive()
        var target = url
        val reply = try { fetcher.get(owner,target,MediaPlanner.scopedHeaders(latest,target),start,end) }
        catch (e: DownloadFailure) {
            if (e.status !in listOf(401,403,410)) throw e
            val updated = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { refresh?.invoke() } ?: latest
            if (url == latest.url && updated.url != latest.url) target = updated.url
            else if (updated.playlist) {
                val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MediaPlanner(fetcher).load(owner,updated,"") }
                val candidates = plan.variants.flatMap { variant -> variant.tracks.flatMap { track ->
                    listOfNotNull(track.playlist)+track.segments.flatMap { segment -> listOfNotNull(segment.url,segment.keyUrl,segment.init?.url) }
                } }
                target = candidates.firstOrNull { candidate -> runCatching {
                    java.net.URI(candidate).let { fresh -> java.net.URI(url).let { old -> fresh.scheme == old.scheme && fresh.authority == old.authority && fresh.path == old.path } }
                }.getOrDefault(false) }?.takeIf { it != url } ?: throw e
            } else throw e
            latest = updated
            fetcher.get(owner,target,MediaPlanner.scopedHeaders(latest,target),start,end)
        }
        return reply.also {
            if (!lifetime.isActive) { fetcher.release(owner, it); lifetime.ensureActive() }
        }
    }
    override fun close() { lifetime.cancel(); fetcher.cancel(owner) }

    private inner class Source : BaseDataSource(true) {
        private var reply: Fetcher.Response? = null
        private var uri: Uri? = null
        private var remaining = C.LENGTH_UNSET.toLong()
        private var opened = false
        private var memory: java.io.InputStream? = null
        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            if (dataSpec.uri.toString() == resource.url && resource.inlineManifest.isNotEmpty()) {
                val bytes = resource.inlineManifest.toByteArray()
                require(dataSpec.position <= bytes.size)
                remaining = if (dataSpec.length >= 0) minOf(dataSpec.length,bytes.size-dataSpec.position) else bytes.size-dataSpec.position
                memory = java.io.ByteArrayInputStream(bytes,dataSpec.position.toInt(),remaining.toInt())
                uri = dataSpec.uri; opened = true; transferStarted(dataSpec); return remaining
            }
            val ranged = dataSpec.position > 0 || dataSpec.length != C.LENGTH_UNSET.toLong()
            val response = runBlocking(lifetime) {
                response(dataSpec.uri.toString(), dataSpec.position.takeIf { ranged },
                    dataSpec.length.takeIf { it >= 0 }?.let { dataSpec.position + it - 1 })
            }
            reply = response; uri = Uri.parse(response.response.uri)
            try {
                var skipped = 0L
                if (response.status == 206) {
                    val start = response.header("Content-Range")?.let { Regex("bytes (\\d+)-.*").matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }
                    if (start != dataSpec.position) throw DownloadFailure(tr(R.string.ui_could_not_seek_to_this_position))
                } else if (dataSpec.position > 0) {
                    rangeUnsupported = true
                    if (dataSpec.position > 2L * 1024 * 1024) throw DownloadFailure(tr(R.string.ui_the_server_does_not_support_seeking_buffered_content_can_still_play))
                    val buffer = ByteArray(16 * 1024)
                    try {
                        while (skipped < dataSpec.position) {
                            lifetime.ensureActive()
                            val n = response.body.read(buffer, 0, minOf(buffer.size.toLong(), dataSpec.position - skipped).toInt())
                            if (n < 0) throw EOFException()
                            skipped += n
                        }
                    } finally { buffer.fill(0) }
                }
                val available = response.header("Content-Length")?.toLongOrNull()?.let { (it - skipped).coerceAtLeast(0) } ?: C.LENGTH_UNSET.toLong()
                remaining = if (dataSpec.length >= 0) if (available >= 0) minOf(dataSpec.length, available) else dataSpec.length else available
                opened = true; transferStarted(dataSpec)
                return remaining
            } catch (e: Throwable) { close(); throw e }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            lifetime.ensureActive()
            if (length == 0) return 0
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val n = (memory ?: reply!!.body).read(buffer, offset, if (remaining >= 0) minOf(length.toLong(), remaining).toInt() else length)
            if (n < 0) {
                if (remaining > 0) throw EOFException()
                return C.RESULT_END_OF_INPUT
            }
            if (remaining >= 0) remaining -= n
            bytesTransferred(n); return n
        }
        override fun getUri() = uri
        override fun getResponseHeaders(): Map<String, List<String>> = reply?.response?.headers?.mapValues { listOf(it.value) }.orEmpty()
        override fun close() {
            memory?.close(); memory = null
            reply?.let { fetcher.release(owner, it) }; reply = null; uri = null
            if (opened) { opened = false; transferEnded() }
        }
    }
}
