package ai.grokbuild.phone.net

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

fun phoneDocumentName(resolver: ContentResolver, uri: Uri): String? {
    var raw = ""
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) raw = cursor.getString(idx) ?: ""
            }
        }
    }
    if (raw.isBlank()) raw = Uri.decode(uri.lastPathSegment ?: "")
    return uploadBaseName(raw)
}

fun writeDownloadedFile(
    app: Application,
    bridge: BridgeClient,
    treeUri: Uri,
    remotePath: String,
): Boolean {
    val name = copyFileName(remotePath) ?: return false
    val resolver = app.contentResolver
    val parent = treeParent(treeUri)
    val existing = findTreeChild(resolver, treeUri, name)
    if (existing != null) {
        runCatching { DocumentsContract.deleteDocument(resolver, existing) }
    }
    val dest = DocumentsContract.createDocument(resolver, parent, copyMime(name), name) ?: return false
    resolver.openOutputStream(dest)?.use { out ->
        bridge.writeRawFile(remotePath, out)
    } ?: return false
    return true
}

private fun treeParent(treeUri: Uri): Uri {
    val id = DocumentsContract.getTreeDocumentId(treeUri)
    return DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
}

private fun findTreeChild(resolver: ContentResolver, treeUri: Uri, name: String): Uri? {
    val treeId = DocumentsContract.getTreeDocumentId(treeUri)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
    resolver.query(
        children,
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        ),
        null,
        null,
        null,
    )?.use { cursor ->
        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        if (idIdx < 0 || nameIdx < 0) return null
        while (cursor.moveToNext()) {
            if (cursor.getString(nameIdx) == name) {
                return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idIdx))
            }
        }
    }
    return null
}
