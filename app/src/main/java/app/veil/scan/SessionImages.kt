package app.veil.scan

import app.veil.R
import app.veil.core.tr
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.io.ByteArrayOutputStream

/** Content-script requests inherit the exact document's private mode and cookie container. */
class SessionImages {
    private val ports = mutableSetOf<WebExtension.Port>()
    private var nextId = 0
    private val pending = mutableMapOf<Int, Pending>()
    private class Pending(val result: CompletableDeferred<ByteArray>, val bytes: ByteArrayOutputStream = ByteArrayOutputStream()) {
        var owner: WebExtension.Port? = null
    }

    fun attach(session: GeckoSession, extension: WebExtension) {
        session.webExtensionController.setMessageDelegate(extension, object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                ports += port
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val msg = message as? JSONObject ?: return
                        val request = pending[msg.optInt("id")] ?: return
                        if (request.owner != null && request.owner !== port) return
                        request.owner = port
                        try {
                            when (msg.optString("type")) {
                                "chunk" -> {
                                    val chunk = Base64.decode(msg.getString("data"), Base64.NO_WRAP)
                                    check(request.bytes.size() + chunk.size <= MAX_BYTES) { tr(R.string.ui_image_file_is_too_large) }
                                    request.bytes.write(chunk)
                                }
                                "done" -> request.result.complete(request.bytes.toByteArray())
                                "error" -> request.result.completeExceptionally(IllegalStateException(tr(R.string.ui_could_not_read_image_from_this_tab)))
                            }
                        } catch (e: Exception) { request.result.completeExceptionally(e) }
                    }

                    override fun onDisconnect(port: WebExtension.Port) {
                        ports -= port
                        pending.values.filter { it.owner === port }.forEach {
                            it.result.completeExceptionally(IllegalStateException(tr(R.string.ui_the_image_s_page_has_been_closed)))
                        }
                    }
                })
            }
        }, "veilScan")
    }

    suspend fun read(url: String): ByteArray = withTimeout(20_000) {
        check(ports.isNotEmpty()) { tr(R.string.ui_the_image_s_page_is_not_ready_reload_and_try_again) }
        val id = ++nextId
        val request = Pending(CompletableDeferred())
        pending[id] = request
        try {
            val message = JSONObject().put("type", "read").put("id", id).put("url", url)
            ports.toList().forEach { it.postMessage(message) }
            request.result.await()
        } finally {
            pending.remove(id)
            ports.toList().forEach { runCatching { it.postMessage(JSONObject().put("type", "cancel").put("id", id)) } }
            request.bytes.reset()
        }
    }

    fun close() {
        pending.values.forEach { it.result.cancel() }
        ports.toList().forEach { runCatching { it.disconnect() } }
        ports.clear()
    }

    companion object { const val MAX_BYTES = 24 * 1024 * 1024 }
}
