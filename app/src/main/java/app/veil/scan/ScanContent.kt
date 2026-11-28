package app.veil.scan

import java.net.IDN
import java.net.URI
import java.util.Locale

/** Only validated HTTP(S) links can ever become navigation actions. Keep the original for copying. */
data class ScanContent(
    val text: String,
    val url: String? = null,
    val domain: String? = null,
    val suspiciousDomain: Boolean = false,
    val searchable: Boolean = true,
) {
    companion object {
        private val copyOnly = setOf("intent", "javascript", "data", "file")

        fun parse(text: String): ScanContent {
            val value = text.trim()
            val scheme = value.substringBefore(':', "").lowercase(Locale.ROOT)
            val plain = ScanContent(text, searchable = scheme !in copyOnly)
            if (scheme != "http" && scheme != "https") return plain
            // Backslashes and control characters have inconsistent browser/URI interpretations.
            if (value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return plain
            return runCatching {
                val uri = URI(value)
                val authority = uri.rawAuthority ?: return plain
                val hostPort = authority.substringAfterLast('@')
                val host: String
                val port: String
                if (hostPort.startsWith('[')) {
                    val end = hostPort.indexOf(']')
                    if (end < 0 || uri.host == null) return plain
                    host = hostPort.substring(0, end + 1)
                    port = hostPort.substring(end + 1)
                } else {
                    host = hostPort.substringBefore(':')
                    port = hostPort.removePrefix(host)
                }
                if (host.isEmpty() || '%' in host) return plain
                if (port.isNotEmpty() && (!port.startsWith(':') ||
                        port.drop(1).toIntOrNull()?.let { it in 1..65535 } != true)) return plain
                val ascii = if (host.startsWith('[')) host else IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
                    .lowercase(Locale.ROOT)
                if (ascii.isEmpty()) return plain
                val userInfo = authority.substringBeforeLast('@', "").let { if ('@' in authority) "$it@" else "" }
                val safeAuthority = "$userInfo$ascii$port"
                val url = "$scheme://$safeAuthority${uri.rawPath.orEmpty()}" +
                    (uri.rawQuery?.let { "?$it" } ?: "") + (uri.rawFragment?.let { "#$it" } ?: "")
                ScanContent(
                    text = text, url = url, domain = ascii,
                    suspiciousDomain = host.any { it.code > 127 } || ascii.split('.').any { it.startsWith("xn--") },
                    searchable = false,
                )
            }.getOrDefault(plain)
        }
    }
}
