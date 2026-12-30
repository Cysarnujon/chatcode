package com.cysarnujon.chatcode.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.cysarnujon.chatcode.core.NoteFile
import com.cysarnujon.chatcode.core.NoteStore
import com.cysarnujon.chatcode.core.NotesTools
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONObject

/** Uma pasta escolhida pela pessoa: o nome que aparece no caminho e o endereço dela no Android. */
data class Folder(val name: String, val uri: String)

/**
 * As pastas do celular, com índice e conteúdo guardados para não reler o cofre a cada passo do agente.
 * - A lista de arquivos é refeita só quando passou [indexTtlMs] desde a última, ou quando o app grava algo
 *   (aí atualiza só aquele arquivo). Pastas são lidas em paralelo.
 * - O texto de cada nota fica guardado (na memória e num arquivo do app) e só é lido de novo quando a data
 *   de modificação ou o tamanho mudam, por exemplo quando você edita a nota no Obsidian.
 * Pastas content:// vêm do seletor do Android; file:// são usadas nos testes.
 */
class DeviceNoteStore(
    private val context: Context,
    private val folders: List<Folder>,
    private val indexTtlMs: Long = 20_000,
    private val cacheDir: File? = File(context.filesDir, "cache_notas")
) : NoteStore {
    private val resolver get() = context.contentResolver

    private class Entry(val path: String, val docUri: Uri?, val file: File?, val size: Long, val modified: Long)
    private class Cached(val modified: Long, val size: Long, val text: String)

    /** Avisos de progresso ("Lendo o cofre: 120 de 480 notas"). */
    @Volatile var onProgress: ((String) -> Unit)? = null

    private val lock = Any()
    @Volatile private var index: Map<String, Entry>? = null
    @Volatile private var indexedAt = 0L
    private val texts = ConcurrentHashMap<String, Cached>()
    @Volatile private var diskLoaded = false
    @Volatile private var dirty = false
    private val pool = Executors.newFixedThreadPool(6)

    override fun roots(): List<String> = folders.map { it.name }

    /** Esquece a lista de arquivos (o conteúdo guardado continua valendo enquanto a data não mudar). */
    fun invalidate() { indexedAt = 0 }

    private fun idx(): Map<String, Entry> {
        val now = System.currentTimeMillis()
        index?.let { if (now - indexedAt < indexTtlMs) return it }
        synchronized(lock) {
            index?.let { if (System.currentTimeMillis() - indexedAt < indexTtlMs) return it }
            onProgress?.invoke("Lendo a lista de notas do cofre…")
            val built = buildIndex()
            index = built; indexedAt = System.currentTimeMillis()
            return built
        }
    }

    private fun buildIndex(): Map<String, Entry> {
        val out = ConcurrentHashMap<String, Entry>()
        for (f in folders) {
            val uri = Uri.parse(f.uri)
            if (uri.scheme == "file") {
                val root = File(uri.path!!)
                root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile }.take(MAX).forEach { file ->
                    val rel = file.relativeTo(root).invariantSeparatorsPath
                    out["${f.name}/$rel"] = Entry("${f.name}/$rel", null, file, file.length(), file.lastModified())
                }
            } else {
                // Uma consulta por pasta, várias ao mesmo tempo.
                var level = listOf(DocumentsContract.getTreeDocumentId(uri) to f.name)
                while (level.isNotEmpty() && out.size < MAX) {
                    val next = pool.invokeAll(level.map { (id, prefix) -> Callable { listChildren(uri, id, prefix, out) } })
                    level = next.flatMap { it.get() }
                }
            }
        }
        return out
    }

    private fun listChildren(tree: Uri, parentId: String, prefix: String, out: MutableMap<String, Entry>): List<Pair<String, String>> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val dirs = mutableListOf<Pair<String, String>>()
        resolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = c.getString(1) ?: continue; val mime = c.getString(2)
                if (name.startsWith(".")) continue
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) dirs += id to "$prefix/$name"
                else {
                    val path = "$prefix/$name"
                    out[path] = Entry(path, DocumentsContract.buildDocumentUriUsingTree(tree, id), null,
                        if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4))
                }
            }
        }
        return dirs
    }

    override fun list(): List<NoteFile> = idx().values.map { NoteFile(it.path, it.size, it.modified) }

    private fun loadDisk() {
        if (diskLoaded) return
        diskLoaded = true
        val f = diskFile() ?: return
        runCatching {
            val o = JSONObject(f.readText())
            for (k in o.keys()) {
                val e = o.getJSONObject(k)
                texts.putIfAbsent(k, Cached(e.getLong("m"), e.getLong("s"), e.getString("t")))
            }
        }
    }

    private fun diskFile(): File? = cacheDir?.let { dir ->
        val key = folders.joinToString("|") { it.uri }.hashCode().toUInt().toString(16)
        File(dir, "$key.json")
    }

    /** Grava o cache no arquivo do app, para o cofre já abrir rápido da próxima vez. */
    fun flush() {
        if (!dirty) return
        val f = diskFile() ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val o = JSONObject()
            var total = 0L
            val known = index
            for ((k, v) in texts) {
                if (known != null && k !in known) continue
                total += v.text.length
                if (total > 40_000_000) break
                o.put(k, JSONObject().put("m", v.modified).put("s", v.size).put("t", v.text))
            }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(f)) { f.writeText(o.toString()); tmp.delete() }
            dirty = false
        }
    }

    private fun readFresh(e: Entry): String? = runCatching {
        if (e.file != null) e.file.readText() else resolver.openInputStream(e.docUri!!)?.use { String(it.readBytes(), Charsets.UTF_8) }
    }.getOrNull()

    private fun cachedOrRead(e: Entry): String? {
        texts[e.path]?.let { if (it.modified == e.modified && it.size == e.size && e.modified != 0L) return it.text }
        val t = readFresh(e) ?: return null
        if (e.size < 1_000_000 && NotesTools.isText(e.path)) { texts[e.path] = Cached(e.modified, e.size, t); dirty = true }
        return t
    }

    override fun read(path: String): String? {
        loadDisk()
        var e = idx()[path] ?: return null
        // Uma nota só: confere a data dela agora, para pegar edições feitas no Obsidian há pouco.
        val now = if (e.file != null) Entry(e.path, null, e.file, e.file.length(), e.file.lastModified()) else e.docUri?.let { entryFor(it, path) }
        if (now != null && (now.modified != e.modified || now.size != e.size)) { e = now; index = (index ?: emptyMap()) + (path to now) }
        return cachedOrRead(e).also { flush() }
    }

    override fun readMany(paths: List<String>): Map<String, String> {
        loadDisk()
        val ix = idx()
        val entries = paths.mapNotNull { ix[it] }
        val missing = entries.filter { e -> texts[e.path]?.let { it.modified != e.modified || it.size != e.size || e.modified == 0L } ?: true }
        if (missing.isNotEmpty()) {
            val done = java.util.concurrent.atomic.AtomicInteger()
            val total = missing.size
            onProgress?.invoke("Lendo o cofre: 0 de $total notas")
            pool.invokeAll(missing.map { e -> Callable {
                cachedOrRead(e)
                val n = done.incrementAndGet()
                if (n % 25 == 0 || n == total) onProgress?.invoke("Lendo o cofre: $n de $total notas")
            } })
        }
        val out = LinkedHashMap<String, String>()
        for (e in entries) texts[e.path]?.let { out[e.path] = it.text } ?: readFresh(e)?.let { out[e.path] = it }
        flush()
        return out
    }

    override fun write(path: String, content: String) {
        val folder = folderOf(path)
        val rel = path.removePrefix(folder.name + "/")
        val uri = Uri.parse(folder.uri)
        val existing = idx()[path]
        val bytes = content.toByteArray(Charsets.UTF_8)
        val newEntry: Entry
        if (uri.scheme == "file") {
            val file = File(uri.path!!, rel)
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            newEntry = Entry(path, null, file, file.length(), file.lastModified())
        } else if (existing?.docUri != null) {
            resolver.openOutputStream(existing.docUri, "wt")?.use { it.write(bytes) }
                ?: throw IllegalStateException("O Android não deixou gravar em $path.")
            newEntry = entryFor(existing.docUri, path) ?: Entry(path, existing.docUri, null, bytes.size.toLong(), System.currentTimeMillis())
        } else {
            var parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            val parts = rel.split('/')
            for (dir in parts.dropLast(1)) parent = childDir(uri, parent, dir)
            // "application/octet-stream" faz o Android manter o nome exato (sem trocar a extensão .md).
            val created = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", parts.last())
                ?: throw IllegalStateException("O Android não deixou criar $path.")
            resolver.openOutputStream(created, "wt")?.use { it.write(bytes) }
            newEntry = entryFor(created, path) ?: Entry(path, created, null, bytes.size.toLong(), System.currentTimeMillis())
        }
        // Atualiza só este arquivo no índice e no cache, sem reler o cofre (pastas com ponto, como .trash, ficam de fora).
        if (rel.split('/').none { it.startsWith(".") }) index = (index ?: emptyMap()) + (path to newEntry)
        if (NotesTools.isText(path)) { texts[path] = Cached(newEntry.modified, newEntry.size, content); dirty = true }
        flush()
    }

    private fun entryFor(doc: Uri, path: String): Entry? = runCatching {
        resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) Entry(path, doc, null, if (c.isNull(0)) 0 else c.getLong(0), if (c.isNull(1)) 0 else c.getLong(1)) else null
        }
    }.getOrNull()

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
        val e = idx()[path] ?: return
        if (e.file != null) e.file.delete() else DocumentsContract.deleteDocument(resolver, e.docUri!!)
        index = (index ?: emptyMap()) - path
        texts.remove(path); dirty = true
        flush()
    }

    private fun folderOf(path: String): Folder =
        folders.firstOrNull { path.startsWith(it.name + "/") } ?: throw IllegalArgumentException("O caminho $path não está em nenhuma pasta escolhida.")

    fun close() { pool.shutdown() }

    companion object { const val MAX = 20000 }
}
