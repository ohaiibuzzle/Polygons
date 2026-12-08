package dev.ohaiibuzzle.polygons

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/**
 * Shows each agent's sandbox workspace in the system Files app and file pickers, one folder per agent.
 * Document ids are paths under sandbox/workspace prefixed with "ws", e.g. "ws/default/notes.txt".
 */
class WorkspaceProvider : DocumentsProvider() {
    private val base by lazy { File(context!!.filesDir, "sandbox/workspace").apply { mkdirs() }.canonicalFile }

    override fun onCreate() = true

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(projection ?: ROOT_COLS).apply {
        newRow().add(Root.COLUMN_ROOT_ID, "ws").add(Root.COLUMN_DOCUMENT_ID, ROOT)
            .add(Root.COLUMN_TITLE, "Polygons").add(Root.COLUMN_SUMMARY, "Agent workspaces")
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
    }

    override fun queryDocument(id: String, projection: Array<String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).apply { row(this, id) }

    override fun queryChildDocuments(parentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        if (parentId == ROOT) agentNames().keys.forEach { File(base, it).mkdirs(); row(c, "$ROOT/$it") }
        else file(parentId).listFiles().orEmpty().forEach { f -> idOf(f)?.let { row(c, it) } }
        c.setNotificationUri(context!!.contentResolver, DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId))
        return c
    }

    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = file(id)
        if (f.isDirectory) throw FileNotFoundException("$id is a folder")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentId: String, mimeType: String, displayName: String): String {
        if (parentId == ROOT) throw UnsupportedOperationException("Pick an agent's folder")
        val dir = file(parentId)
        val name = displayName.replace('/', '_')
        val stem = name.substringBeforeLast('.')
        val ext = name.removePrefix(stem)
        var f = File(dir, name)
        var n = 1
        while (f.exists()) f = File(dir, "$stem (${n++})$ext")
        if (mimeType == Document.MIME_TYPE_DIR) f.mkdir() else f.createNewFile()
        changed(parentId)
        return idOf(f) ?: throw FileNotFoundException(displayName)
    }

    override fun deleteDocument(id: String) {
        requireUserFile(id)
        file(id).deleteRecursively()
        changed(id.substringBeforeLast('/'))
    }

    override fun renameDocument(id: String, displayName: String): String {
        requireUserFile(id)
        val f = file(id)
        val to = File(f.parentFile, displayName.replace('/', '_'))
        if (to.exists() || !f.renameTo(to)) throw FileNotFoundException("Can't rename to $displayName")
        changed(id.substringBeforeLast('/'))
        return idOf(to)!!
    }

    override fun isChildDocument(parentId: String, id: String) = id.startsWith("$parentId/")

    override fun getDocumentType(id: String) = mime(file(id))

    private fun row(c: MatrixCursor, id: String) {
        val f = file(id)
        val depth = id.count { it == '/' }
        val flags = when {
            depth == 0 -> 0
            f.isDirectory -> Document.FLAG_DIR_SUPPORTS_CREATE or (if (depth > 1) Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME else 0)
            else -> Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
        val name = when (depth) { 0 -> "Polygons"; 1 -> agentNames()[f.name] ?: f.name; else -> f.name }
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, mime(f)).add(Document.COLUMN_SIZE, if (f.isFile) f.length() else null)
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified()).add(Document.COLUMN_FLAGS, flags)
    }

    /** Agent folders and the root stay put; only what's inside a workspace can be renamed or deleted. */
    private fun requireUserFile(id: String) {
        if (id.count { it == '/' } < 2) throw UnsupportedOperationException("Agent folders can't be changed here")
    }

    // Ids are checked against the canonical workspace path, so ".." and symlinks out of the workspace (proot's link2symlink makes some) are refused.
    private fun file(id: String): File {
        if (id == ROOT) return base
        if (!id.startsWith("$ROOT/")) throw FileNotFoundException(id)
        val f = File(base, id.removePrefix("$ROOT/")).canonicalFile
        if (!f.path.startsWith(base.path + "/") || !f.exists()) throw FileNotFoundException(id)
        return f
    }

    private fun idOf(f: File): String? {
        val c = f.canonicalFile
        return if (c.path.startsWith(base.path + "/")) "$ROOT/" + c.path.removePrefix(base.path + "/") else null
    }

    private fun agentNames(): Map<String, String> = File(context!!.filesDir, "agents").listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { agentFromJson(JSONObject(it.readText())) }.getOrNull() }
        .associate { it.id to it.label }

    private fun changed(parentId: String) =
        context!!.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId), null)

    private fun mime(f: File) = if (f.isDirectory) Document.MIME_TYPE_DIR
        else MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    companion object {
        const val AUTHORITY = "dev.ohaiibuzzle.polygons.workspace"
        private const val ROOT = "ws"
        private val ROOT_COLS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS, Root.COLUMN_ICON)
        private val DOC_COLS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        /** Opens the system file browser at the Polygons root, with [agent]'s folder in it; false if no app on this device can. */
        fun browse(ctx: Context, agent: String): Boolean {
            File(ctx.filesDir, "sandbox/workspace/$agent").mkdirs()
            // DocumentsUI ignores VIEW on a folder (it opened Downloads on the Honor) but honours a root.
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildRootUri(AUTHORITY, "ws"), Root.MIME_TYPE_ITEM)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { ctx.startActivity(intent) }.isSuccess
        }
    }
}
