package app.veil.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import app.veil.AppState
import app.veil.R
import app.veil.core.tr
import app.veil.update.*
import app.veil.ui.theme.*

internal fun mirrorLabel(mirror: UpdateMirror): String = if (mirror.id == UpdateMirror.DIRECT.id) tr(R.string.update_mirror_direct) else mirror.host

@Composable internal fun UpdateMirrorSettings(app: AppState) {
    UpdateMirrorSettings(app.updater) { app.browser.host?.toast(tr(R.string.ui_invalid_address)) }
}

@Composable internal fun UpdateMirrorSettings(updater: AppUpdater,onInvalid: () -> Unit = {}) {
    val model = updater.mirrors ?: return
    val keyboard = LocalSoftwareKeyboardController.current
    val busy = updater.testingMirrors || model.testing
    var editing by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(model.customPrefix) }
    fun save() {
        runCatching { model.setCustom(custom) }.onSuccess { keyboard?.hide(); editing = false }.onFailure { onInvalid() }
    }
    @Composable fun row(mirror: UpdateMirror) {
        val checked = model.selectedId == mirror.id
        val result = model.measurements[mirror.id]
        ListRow(mirrorLabel(mirror),modifier = Modifier.semantics { selected = checked },
            caption = if (busy) tr(R.string.update_mirror_testing) else if (result != null)
                tr(R.string.update_mirror_measurement,result.delayMillis,fileSize(result.bytesPerSecond))
                else if (model.measurements.containsKey(mirror.id)) tr(R.string.update_mirror_unavailable) else null,
            trailing = { VeilRadioButton(checked,null) },onClick = { model.select(mirror.id) })
    }
    Group {
        val automatic = model.selectedId == UpdateMirror.AUTO
        ListRow(tr(R.string.update_mirror_auto),caption = if (busy) tr(R.string.update_mirror_testing) else null,
            modifier = Modifier.semantics { selected = automatic },trailing = { VeilRadioButton(automatic,null) },
            onClick = { model.select(UpdateMirror.AUTO); updater.testMirrors() })
        row(UpdateMirror.DIRECT)
    }
    Group(tr(R.string.update_mirror_community)) { model.entries.filter { it.id !in listOf("direct","custom") }.forEach { row(it) } }
    Group {
        model.entries.firstOrNull { it.id == "custom" }?.let { row(it) }
        ListRow(tr(R.string.update_mirror_custom),onClick = { editing = !editing })
        if (editing) {
            FieldBox(Modifier.padding(horizontal = D.s4)) {
                PrivateField(custom,{ custom = it.take(2048) },hint = tr(R.string.ui_address),kind = FieldKind.Url,onAction = ::save)
            }
            VeilTextButton(onClick = ::save,modifier = Modifier.padding(horizontal = D.s4).heightIn(min = D.touch)) { Text(tr(R.string.ui_done)) }
        }
    }
    updater.mirrorError?.let { ListRow(tr(it),titleColor = C.c.danger) }
    VeilButton(enabled = updater.stage != UpdateStage.DOWNLOADING,onClick = { if (busy) updater.cancelMirrorTest() else updater.testMirrors() },
        modifier = Modifier.fillMaxWidth().padding(D.s4).heightIn(min = D.touch)) {
        Text(tr(if (busy) R.string.ui_cancel else R.string.update_mirror_test),style = T.bodyStrong)
    }
}
