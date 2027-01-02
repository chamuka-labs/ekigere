package io.github.chamukalabs.ekigere.restore

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.InputStream

/** An export folder the owner picked. Only that folder and its media folder are read. */
class TreeExportSource(private val resolver: ContentResolver, private val tree: Uri) : ExportSource {
    private val files: Map<String, Uri> by lazy {
        val top = children(DocumentsContract.getTreeDocumentId(tree))
        val media = top.firstOrNull { it.name == "media" && it.isDirectory }?.let { children(it.id) }.orEmpty()
        (top.filterNot { it.isDirectory }.map { it.name to it } + media.filterNot { it.isDirectory }.map { "media/${it.name}" to it })
            .associate { (path, child) -> path to DocumentsContract.buildDocumentUriUsingTree(tree, child.id) }
    }

    override fun open(path: String): InputStream? = files[path]?.let(resolver::openInputStream)

    private class Child(val id: String, val name: String, val isDirectory: Boolean)

    private fun children(id: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        return resolver.query(uri, columns, null, null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(Child(c.getString(0), c.getString(1), c.getString(2) == Document.MIME_TYPE_DIR)) }
        }.orEmpty()
    }
}
