package app.veil.download

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.*
import java.util.UUID

/** Progress belongs to the operation, so leaving a screen does not hide or restart it. */
class ExportOperations(private val context: Context, private val store: DownloadStore) {
    private val running = mutableStateMapOf<String, Float>()
    private val handler = Handler(Looper.getMainLooper())
    val progress: Float? get() = running.values.takeIf { it.isNotEmpty() }?.average()?.toFloat()
    var onChanged: (() -> Unit)? = null

    suspend fun export(task: DownloadTask, uri: Uri, original: Boolean = false) {
        val id = UUID.randomUUID().toString()
        withContext(Dispatchers.Main.immediate) { running[id] = 0f; onChanged?.invoke() }
        try {
            withContext(Dispatchers.IO) {
                Exporter(context, store).export(task, uri, original) { value ->
                    handler.post { if (id in running) running[id] = value }
                }
            }
        } finally { withContext(NonCancellable + Dispatchers.Main.immediate) { running.remove(id); onChanged?.invoke() } }
    }

    suspend fun toFolder(task: DownloadTask, tree: Uri): Uri = withContext(Dispatchers.IO) {
        val exporter = Exporter(context, store)
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var result: Uri? = null
        try {
            result = DocumentsContract.createDocument(resolver, parent, exporter.mime(task), exporter.filename(task)) ?: error("create")
            try { export(task, result) }
            catch (_: OriginalExportRequired) {
                DocumentsContract.deleteDocument(resolver, result); result = null
                check(exporter.canExportOriginal(task))
                result = DocumentsContract.createDocument(resolver, parent, exporter.mime(task, true), exporter.filename(task, true)) ?: error("create")
                export(task, result, true)
            }
            result
        } catch (e: Throwable) {
            withContext(NonCancellable) { result?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } } }
            throw e
        }
    }
}
