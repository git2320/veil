package app.veil.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

internal class UpdateHttpFailure(val status: Int) : Exception()
internal class UpdateIntegrityFailure : Exception()

/** Cookie-free HTTPS requests, used only after an explicit update action. */
internal class UpdateHttp {
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private suspend fun <T> request(url: String, block: suspend (HttpURLConnection) -> T): T = withContext(Dispatchers.IO) {
        var next = url
        repeat(6) {
            val uri = URI(next)
            require(uri.scheme == "https" && uri.port == -1 && uri.userInfo == null &&
                (uri.host in setOf("api.github.com","github.com") || uri.host.endsWith(".githubusercontent.com")))
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000; connection.readTimeout = 20000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent","Veil-Updater")
            connection.setRequestProperty("Accept",if (uri.host == "api.github.com") "application/vnd.github+json" else "application/octet-stream")
            connection.setRequestProperty("Accept-Encoding","identity")
            // No WebView cookie jar or stored GitHub credentials are involved.
            connection.setRequestProperty("Cookie","")
            val close = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true,invokeImmediately = true) { cause ->
                if (cause is CancellationException) connection.disconnect()
            }
            try {
                currentCoroutineContext().ensureActive()
                val status = connection.responseCode
                if (status in listOf(301,302,303,307,308)) {
                    next = uri.resolve(connection.getHeaderField("Location") ?: throw UpdateHttpFailure(status)).toString()
                } else {
                    if (status != 200) throw UpdateHttpFailure(status)
                    return@withContext block(connection)
                }
            } finally { close?.dispose(); connection.disconnect() }
        }
        throw UpdateHttpFailure(310)
    }

    suspend fun text(url: String): String = request(url) { connection ->
        connection.inputStream.use { input ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer); if (count < 0) break
                if (out.size()+count > 1024*1024) throw UpdateIntegrityFailure()
                out.write(buffer,0,count)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    suspend fun download(release: UpdateRelease, target: File, progress: suspend (Long) -> Unit) = request(release.url) { connection ->
        if (connection.contentLengthLong >= 0 && connection.contentLengthLong != release.size) throw UpdateIntegrityFailure()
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
