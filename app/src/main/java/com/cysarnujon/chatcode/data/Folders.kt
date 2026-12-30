package com.cysarnujon.chatcode.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import com.cysarnujon.chatcode.core.NoteFile
import com.cysarnujon.chatcode.core.NoteStore
import java.io.File

/** Uma pasta escolhida pela pessoa: o nome que aparece no caminho e o endereço dela no Android. */
data class Folder(val name: String, val uri: String)

/**
 * As pastas do celular. Pastas escolhidas pelo seletor do Android (content://) usam o acesso que a pessoa deu;
 * pastas file:// (usadas nos testes) usam o sistema de arquivos direto.
 */
class DeviceNoteStore(private val context: Context, private val folders: List<Folder>) : NoteStore {
    private val resolver get() = context.contentResolver

    private class Entry(val path: String, val docUri: Uri?, val file: File?, val size: Long, val modified: Long)

    override fun roots(): List<String> = folders.map { it.name }

    private var cache: Map<String, Entry>? = null

    private fun index(): Map<String, Entry> = cache ?: buildIndex().also { cache = it }

    private fun buildIndex(): Map<String, Entry> {
        val out = linkedMapOf<String, Entry>()
        for (f in folders) {
            val uri = Uri.parse(f.uri)
            if (uri.scheme == "file") {
                val root = File(uri.path!!)
                root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile }.take(MAX).forEach { file ->
                    val rel = file.relativeTo(root).invariantSeparatorsPath
                    out["${f.name}/$rel"] = Entry("${f.name}/$rel", null, file, file.length(), file.lastModified())
                }
            } else {
                val rootId = DocumentsContract.getTreeDocumentId(uri)
                walk(uri, rootId, f.name, out)
            }
        }
        return out
    }

    private fun walk(tree: Uri, parentId: String, prefix: String, out: MutableMap<String, Entry>) {
        if (out.size >= MAX) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val dirs = mutableListOf<Pair<String, String>>()
        resolver.query(children, cols, null, null, null)?.use { c: Cursor ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = c.getString(1) ?: continue; val mime = c.getString(2)
                if (name.startsWith(".")) continue
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) dirs += id to name
                else {
                    val path = "$prefix/$name"
                    out[path] = Entry(path, DocumentsContract.buildDocumentUriUsingTree(tree, id), null,
                        if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4))
                }
            }
        }
        for ((id, name) in dirs) walk(tree, id, "$prefix/$name", out)
    }

    override fun list(): List<NoteFile> = index().values.map { NoteFile(it.path, it.size, it.modified) }

    override fun read(path: String): String? {
        val e = index()[path] ?: return null
        return runCatching {
            if (e.file != null) e.file.readText() else resolver.openInputStream(e.docUri!!)?.use { String(it.readBytes(), Charsets.UTF_8) }
        }.getOrNull()
    }

    override fun write(path: String, content: String) {
        val folder = folderOf(path)
        val rel = path.removePrefix(folder.name + "/")
        val uri = Uri.parse(folder.uri)
        val existing = index()[path]
        if (uri.scheme == "file") {
            val file = File(uri.path!!, rel)
            file.parentFile?.mkdirs()
            file.writeText(content)
        } else if (existing?.docUri != null) {
            resolver.openOutputStream(existing.docUri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("O Android não deixou gravar em $path.")
        } else {
            var parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            val parts = rel.split('/')
            for (dir in parts.dropLast(1)) parent = childDir(uri, parent, dir)
            // "application/octet-stream" faz o Android manter o nome exato (sem trocar a extensão .md).
            val created = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", parts.last())
                ?: throw IllegalStateException("O Android não deixou criar $path.")
            resolver.openOutputStream(created, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
        cache = null
    }

    private fun childDir(tree: Uri, parent: Uri, name: String): Uri {
        val parentId = DocumentsContract.getDocumentId(parent)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IllegalStateException("O Android não deixou criar a pasta $name.")
    }

    override fun delete(path: String) {
        val e = index()[path] ?: return
        if (e.file != null) e.file.delete() else DocumentsContract.deleteDocument(resolver, e.docUri!!)
        cache = null
    }

    private fun folderOf(path: String): Folder =
        folders.firstOrNull { path.startsWith(it.name + "/") } ?: throw IllegalArgumentException("O caminho $path não está em nenhuma pasta escolhida.")

    companion object { const val MAX = 5000 }
}
