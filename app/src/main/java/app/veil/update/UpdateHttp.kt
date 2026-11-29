package app.veil.update

import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

internal class UpdateHttpFailure(val status: Int) : Exception()
internal class UpdateIntegrityFailure : Exception()

/** Cookie-free HTTPS transport with bounded samples and validated redirects. */
internal class UpdateHttp(private val open: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection }) : UpdateTransport {
    @OptIn(InternalCoroutinesApi::class)
    private suspend fun <T> request(original: String,mirror: UpdateMirror,range: Long? = null,
        connectTimeout: Int = 8000,readTimeout: Int = 20000,block: suspend (HttpURLConnection) -> T): T = withContext(Dispatchers.IO) {
        var next = mirror.url(original)
        repeat(6) {
            currentCoroutineContext().ensureActive()
            val uri = URI(next); require(mirror.allows(uri))
            val connection = open(uri)
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeout; connection.readTimeout = readTimeout
            connection.useCaches = false
            connection.setRequestProperty("User-Agent","Veil-Updater")
            connection.setRequestProperty("Accept",if (uri.host == "api.github.com") "application/vnd.github+json" else "application/octet-stream")
            connection.setRequestProperty("Accept-Encoding","identity")
            connection.setRequestProperty("Cache-Control","no-cache")
            connection.setRequestProperty("Cookie","")
            if (range != null) connection.setRequestProperty("Range","bytes=0-${range-1}")
            val close = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true,invokeImmediately = true) { cause ->
                if (cause is CancellationException) connection.disconnect()
            }
            try {
                val status = connection.responseCode
                currentCoroutineContext().ensureActive()
                if (status in listOf(301,302,303,307,308)) {
                    next = mirror.redirect(uri.resolve(connection.getHeaderField("Location") ?: throw UpdateHttpFailure(status)))
                } else {
                    if (status != 200 && status != 206) throw UpdateHttpFailure(status)
                    return@withContext block(connection)
                }
            } catch (e: Exception) { currentCoroutineContext().ensureActive(); throw e }
            finally { close?.dispose(); connection.disconnect() }
        }
        throw UpdateHttpFailure(310)
    }

    private fun fullLength(connection: HttpURLConnection): Long? {
        if (connection.responseCode != 206) return connection.contentLengthLong.takeIf { it >= 0 }
        val match = Regex("bytes 0-([0-9]+)/([0-9]+)").matchEntire(connection.getHeaderField("Content-Range").orEmpty())
            ?: throw UpdateIntegrityFailure()
        val total = match.groupValues[2].toLong()
        if (match.groupValues[1].toLong() != total-1) throw UpdateIntegrityFailure()
        return total
    }
    override suspend fun text(url: String,mirror: UpdateMirror): String = request(url,mirror,connectTimeout = 3500,readTimeout = 8000) { connection ->
        val expected = fullLength(connection)
        if (expected != null && expected > 1024*1024) throw UpdateIntegrityFailure()
        connection.inputStream.use { input ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer); if (count < 0) break
                if (out.size()+count > 1024*1024) throw UpdateIntegrityFailure()
                out.write(buffer,0,count)
            }
            if (expected != null && expected != out.size().toLong()) throw UpdateIntegrityFailure()
            out.toString(Charsets.UTF_8.name())
        }
    }
    override suspend fun probe(release: UpdateRelease,mirror: UpdateMirror): MirrorMeasurement {
        val size = minOf(64L*1024,release.size); val started = System.nanoTime()
        return request(release.url,mirror,size,2500,2500) { connection ->
            val delay = (System.nanoTime()-started)/1_000_000
            if (connection.responseCode == 206 && connection.getHeaderField("Content-Range") != "bytes 0-${size-1}/${release.size}")
                throw UpdateIntegrityFailure()
            if (connection.responseCode == 200 && connection.contentLengthLong >= 0 && connection.contentLengthLong != release.size)
                throw UpdateIntegrityFailure()
            val bytes = ByteArray(size.toInt()); var read = 0
            connection.inputStream.use { input -> while (read < bytes.size) {
                currentCoroutineContext().ensureActive()
                val count = input.read(bytes,read,bytes.size-read); if (count < 0) break; read += count
            } }
            if (read != bytes.size || bytes.size < 4 || !bytes.copyOf(4).contentEquals(byteArrayOf(0x50,0x4b,3,4))) throw UpdateIntegrityFailure()
            MirrorMeasurement(delay,size*1_000_000_000L/(System.nanoTime()-started).coerceAtLeast(1))
        }
    }
    override suspend fun download(release: UpdateRelease,target: File,mirror: UpdateMirror,progress: suspend (Long) -> Unit) =
        request(release.url,mirror) { connection ->
            if (fullLength(connection)?.let { it != release.size } == true) throw UpdateIntegrityFailure()
            val hash = MessageDigest.getInstance("SHA-256"); var received = 0L; var lastProgress = 0L
            connection.inputStream.use { input -> target.outputStream().use { output ->
                val buffer = ByteArray(64*1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    received += count
                    if (received > release.size) throw UpdateIntegrityFailure()
                    output.write(buffer,0,count); hash.update(buffer,0,count)
                    val now = System.nanoTime()
                    if (now-lastProgress > 100_000_000) { progress(received); lastProgress = now }
                }
            } }
            if (received != release.size || hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) throw UpdateIntegrityFailure()
            progress(received)
        }
}
