package app.veil.ui

import app.veil.R
import app.veil.core.tr
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.veil.AppState
import app.veil.core.Engine
import app.veil.ui.theme.*

@Composable
fun PrivacySettings(app: AppState, chooseDns: () -> Unit) {
    val p = app.prefs; val c = C.c
    val keyboard = LocalSoftwareKeyboardController.current
    var expanded by remember { mutableStateOf(false) }
    var editingCustom by remember { mutableStateOf(false) }
    var customUrl by remember(p.dohCustomUrl) { mutableStateOf(p.dohCustomUrl) }
    fun saveCustomUrl() {
        val trimmed = customUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) || trimmed.length <= 8) {
            app.browser.host?.toast(tr(R.string.ui_invalid_address))
            return
        }
        p.dohCustomUrl = trimmed
        Engine.applyDoh(p)
        keyboard?.hide()
        editingCustom = false
    }
    Group {
        SwitchRow(tr(R.string.ui_https_only),p.httpsStrict) { p.httpsStrict = it; Engine.applyHttps(it) }
        SwitchRow(tr(R.string.ui_safe_browsing),p.safeBrowsing) { p.safeBrowsing = it; Engine.applySafeBrowsing(it) }
        val dnsName = if (p.doh == Engine.DOH_CUSTOM_INDEX && p.dohCustomUrl.isNotBlank()) p.dohCustomUrl
            else Engine.DOH_PROVIDERS[p.doh.coerceIn(0,Engine.DOH_PROVIDERS.lastIndex)].name
        ValueRow(tr(R.string.ui_encrypted_dns),dnsName,onClick = chooseDns)
        if (p.doh == Engine.DOH_CUSTOM_INDEX) {
            ValueRow(tr(R.string.ui_custom_dns_url),p.dohCustomUrl.ifBlank { tr(R.string.ui_not_set) }) { editingCustom = !editingCustom }
            if (editingCustom) {
                FieldBox(Modifier.padding(horizontal = D.s4)) {
                    PrivateField(customUrl,{ customUrl = it.take(2048) },hint = tr(R.string.ui_address),kind = FieldKind.Url,onAction = ::saveCustomUrl)
                }
                VeilTextButton(onClick = ::saveCustomUrl,modifier = Modifier.padding(horizontal = D.s4).heightIn(min = D.touch)) { Text(tr(R.string.ui_done)) }
            }
        }
        SwitchRow(tr(R.string.ui_block_screenshots),p.noScreenshots) { p.noScreenshots = it }
    }
    Group {
        ListRow(tr(R.string.ui_usage_guide),onClick = { expanded = !expanded },
            modifier = Modifier.semantics { stateDescription = if (expanded) tr(R.string.ui_expanded) else tr(R.string.ui_collapsed) },
            trailing = { Icon(if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                null,tint = c.textDim,modifier = Modifier.size(D.icon)) })
        if (expanded) {
            val notes = listOf(
                tr(R.string.ui_https_only) to tr(R.string.ui_when_enabled_only_encrypted_connections_are_allowed_and_sites_withou),
                tr(R.string.ui_safe_browsing) to tr(R.string.ui_checks_lists_of_malicious_and_fraudulent_sites_updates_require_inter),
                tr(R.string.ui_encrypted_dns) to tr(R.string.ui_encrypts_domain_lookups_through_your_chosen_provider_which_can_still),
                tr(R.string.ui_block_screenshots) to tr(R.string.ui_blocks_system_screenshots_and_screen_recording_including_in_the_scan),
            )
            notes.forEach { (title,body) ->
                Column(Modifier.fillMaxWidth().padding(horizontal = D.s4,vertical = D.s3)) {
                    Text(title,style = T.bodyStrong,color = c.text)
                    Text(body,style = T.caption,color = c.textDim,modifier = Modifier.padding(top = D.s2))
                }
            }
        }
    }
}
