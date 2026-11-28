package app.veil.browser

import app.veil.R
import app.veil.core.tr
import app.veil.core.AppLanguage
import android.content.Context
import android.util.Base64
import org.mozilla.geckoview.WebRequestError

/** Builds Veil's error page from assets/error/index.html as a data: URI. */
internal object ErrorPage {
    private var template: String? = null

    private fun template(context: Context): String =
        template ?: context.assets.open("error/index.html").bufferedReader().use { it.readText() }.also { template = it }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun uri(context: Context, error: WebRequestError, url: String?, httpsStrict: Boolean): String {
        val (title, desc) = when (error.code) {
            WebRequestError.ERROR_UNKNOWN_HOST -> tr(R.string.ui_site_not_found) to tr(R.string.ui_check_the_address_or_try_again_later)
            WebRequestError.ERROR_CONNECTION_REFUSED -> tr(R.string.ui_connection_refused) to tr(R.string.ui_this_site_may_be_temporarily_unavailable)
            WebRequestError.ERROR_NET_TIMEOUT -> tr(R.string.ui_connection_timed_out) to tr(R.string.ui_the_site_is_taking_too_long_to_respond_try_again_later)
            WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT -> tr(R.string.ui_connection_interrupted) to tr(R.string.ui_the_connection_to_this_site_was_interrupted)
            WebRequestError.ERROR_OFFLINE -> tr(R.string.ui_no_internet_connection) to tr(R.string.ui_check_your_internet_connection)
            WebRequestError.ERROR_REDIRECT_LOOP -> tr(R.string.ui_too_many_redirects) to tr(R.string.ui_this_site_has_a_redirect_configuration_problem)
            WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_SECURITY_SSL,
            WebRequestError.ERROR_BAD_HSTS_CERT,
            -> tr(R.string.ui_connection_is_not_secure) to tr(R.string.ui_this_site_s_certificate_is_invalid_someone_may_be_impersonating_it_v)
            WebRequestError.ERROR_HTTPS_ONLY -> tr(R.string.ui_this_site_does_not_support_https) to tr(R.string.ui_https_only_is_enabled_but_this_site_only_supports_unencrypted_connec)
            WebRequestError.ERROR_MALFORMED_URI, WebRequestError.ERROR_UNKNOWN_PROTOCOL -> tr(R.string.ui_invalid_address) to tr(R.string.ui_this_address_could_not_be_recognized)
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI, WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI,
            WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI,
            -> tr(R.string.ui_dangerous_site) to tr(R.string.ui_this_site_has_been_flagged_for_malware)
            WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI -> tr(R.string.ui_suspected_phishing_site) to tr(R.string.ui_this_site_has_been_flagged_for_stealing_accounts_or_money)
            WebRequestError.ERROR_CONTENT_CRASHED -> tr(R.string.ui_the_page_crashed) to tr(R.string.ui_reload_the_page)
            WebRequestError.ERROR_PORT_BLOCKED -> tr(R.string.ui_port_blocked) to tr(R.string.ui_access_to_this_port_is_blocked_for_security_reasons)
            else -> tr(R.string.ui_could_not_open_page) to tr(R.string.ui_loading_failed_code ,(error.code).toString())
        }
        val html = template(context)
            .replace("{{LANG}}",AppLanguage.locale.toLanguageTag())
            .replace("{{RETRY}}",esc(tr(R.string.ui_retry)))
            .replace("{{CONTINUE}}",esc(tr(R.string.ui_continue_anyway)))
            .replace("{{TITLE}}", esc(title))
            .replace("{{DESC}}", esc(desc))
            .replace("{{URL}}", esc(url.orEmpty()))
            .replace("{{HTTPS_EXCEPTION}}", (error.code == WebRequestError.ERROR_HTTPS_ONLY && httpsStrict).toString())
        return "data:text/html;charset=utf-8;base64," + Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP)
    }
}
