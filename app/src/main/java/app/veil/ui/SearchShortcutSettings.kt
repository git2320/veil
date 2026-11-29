package app.veil.ui

import app.veil.R
import app.veil.core.tr
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import app.veil.ui.theme.VeilTextButton as TextButton
import app.veil.ui.theme.VeilButton as Button
import app.veil.ui.theme.VeilProgress as CircularProgressIndicator
import app.veil.ui.theme.VeilLinearProgress as LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.veil.AppState
import app.veil.core.Search
import app.veil.core.SearchEngine
import app.veil.ui.theme.*
import app.veil.ui.theme.VeilAlertDialog as AlertDialog

@Composable
fun SearchShortcutSettings(app: AppState) {
    var editing by remember { mutableStateOf<SearchEngine?>(null) }
    val aliases = Search.shortcuts(app.prefs)
    Group {
        Search.all(app.prefs).forEach { engine -> ValueRow(engine.name,aliases[engine.id].orEmpty()) { editing = engine } }
    }
    Group { ListRow(tr(R.string.ui_restore_defaults),onClick = { app.prefs.searchShortcuts = "{}" }) }
    editing?.let { engine ->
        var value by remember(engine) { mutableStateOf(aliases[engine.id].orEmpty()) }
        var error by remember(engine) { mutableStateOf<String?>(null) }
        fun save() { error = Search.setShortcut(app.prefs,engine,value); if (error == null) editing = null }
        AlertDialog(onDismissRequest = { editing = null },containerColor = C.c.surface,
            title = { Text(engine.name,style = T.title) },
            text = { StyleDialogWindow(); Column {
                FieldBox { PrivateField(value,{ value = it; error = null },hint = tr(R.string.ui_shortcut),autoFocus = true,onAction = { save() }) }
                error?.let { Text(it,style = T.caption,color = C.c.danger,modifier = Modifier.padding(top = D.s2)) }
            } },confirmButton = { Button(onClick = { save() }) { Text(tr(R.string.ui_save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(tr(R.string.ui_cancel)) } })
    }
}
