package com.cysarnujon.chatcode.core

import org.json.JSONArray
import org.json.JSONObject

/** Um arquivo dentro das pastas escolhidas. O caminho começa pelo nome da pasta. */
data class NoteFile(val path: String, val size: Long, val modified: Long)

/** As pastas do celular que a pessoa escolheu (por exemplo o cofre do Obsidian). */
interface NoteStore {
    fun roots(): List<String>
    fun list(): List<NoteFile>
    fun read(path: String): String?
    /** Cria as pastas que faltarem e grava o arquivo inteiro. */
    fun write(path: String, content: String)
    fun delete(path: String)
    /** Lê vários arquivos de uma vez (o celular lê em paralelo e guarda em cache). */
    fun readMany(paths: List<String>): Map<String, String> = paths.mapNotNull { p -> read(p)?.let { p to it } }.toMap()
}

/** Pastas guardadas na memória (para testes). */
class MemoryNoteStore(private val rootNames: List<String>, val files: MutableMap<String, String> = linkedMapOf()) : NoteStore {
    override fun roots() = rootNames
    override fun list() = files.map { (k, v) -> NoteFile(k, v.length.toLong(), 0) }
    override fun read(path: String) = files[path]
    override fun write(path: String, content: String) { files[path] = content }
    override fun delete(path: String) { files.remove(path) }
}

/** As ferramentas das notas: listar, buscar, ler, editar e mover, com links do Obsidian. */
class NotesTools(private val store: () -> NoteStore?) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private val noFolder = "Nenhuma pasta escolhida. Adicione uma pasta no menu lateral, aba Pastas (por exemplo o cofre do Obsidian)."

    companion object {
        val TEXT_EXT = setOf("md", "markdown", "txt", "canvas", "csv", "json", "yaml", "yml", "html", "org")
        private val LINK = Regex("!?\\[\\[([^\\]|#^]+)(#[^\\]|]*)?(\\|[^\\]]*)?]]")
        private val TAG = Regex("(?<![\\w/&#])#([\\p{L}\\d_/-]*[\\p{L}_/-][\\p{L}\\d_/-]*)")

        fun isText(path: String) = path.substringAfterLast('.', "").lowercase() in TEXT_EXT
        fun noteName(path: String) = path.substringAfterLast('/').substringBeforeLast('.')

        /** Propriedades do topo da nota (bloco --- no começo). */
        fun frontmatter(text: String): Pair<String, String> {
            if (!text.startsWith("---")) return "" to text
            val end = text.indexOf("\n---", 3)
            if (end < 0) return "" to text
            val after = text.indexOf('\n', end + 4).let { if (it < 0) text.length else it + 1 }
            return text.substring(3, end).trim('\n', '\r') to text.substring(after)
        }

        fun links(text: String): List<String> = LINK.findAll(text).map { it.groupValues[1].trim() }.distinct().toList()

        fun tags(text: String): List<String> {
            val (props, body) = frontmatter(text)
            val fromProps = Regex("(?m)^tags:\\s*\\[(.*)]").find(props)?.groupValues?.get(1)?.split(',')?.map { it.trim().trim('"', '\'') }.orEmpty() +
                Regex("(?ms)^tags:\\s*\\n((?:\\s*-\\s*.+\\n?)+)").find(props)?.groupValues?.get(1)?.lines()
                    ?.map { it.trim().removePrefix("-").trim().trim('"', '\'') }.orEmpty()
            val noCode = body.replace(Regex("(?s)```.*?```"), "").replace(Regex("`[^`]*`"), "")
            return (fromProps.filter { it.isNotBlank() } + TAG.findAll(noCode).map { it.groupValues[1] }).map { it.removePrefix("#") }.distinct()
        }
    }

    private fun resolve(st: NoteStore, raw: String, files: List<NoteFile>): String? {
        val p = raw.trim().trim('/').replace('\\', '/')
        if (p.isEmpty()) return null
        files.firstOrNull { it.path == p }?.let { return it.path }
        files.firstOrNull { it.path == "$p.md" }?.let { return it.path }
        // Só o nome da nota, como num link [[nota]].
        val byName = files.filter { noteName(it.path).equals(noteName(p), ignoreCase = true) && it.path.endsWith(".md") }
        if (byName.size == 1) return byName[0].path
        val roots = st.roots()
        if (roots.size == 1 && !p.startsWith(roots[0] + "/")) {
            val inRoot = "${roots[0]}/$p"
            files.firstOrNull { it.path == inRoot || it.path == "$inRoot.md" }?.let { return it.path }
        }
        return null
    }

    /** Caminho para criar: põe a pasta e o .md quando faltam. */
    private fun newPath(st: NoteStore, raw: String): String? {
        var p = raw.trim().trim('/').replace('\\', '/')
        if (p.isEmpty() || p.contains("..")) return null
        val roots = st.roots()
        if (roots.none { p == it || p.startsWith("$it/") }) {
            if (roots.size != 1) return null
            p = "${roots[0]}/$p"
        }
        if (!p.substringAfterLast('/').contains('.')) p += ".md"
        return p
    }

    private fun under(path: String, folder: String): Boolean {
        val f = folder.trim().trim('/')
        return f.isEmpty() || path == f || path.startsWith("$f/") || path.substringAfter('/').startsWith("$f/")
    }

    fun list(args: JSONObject): String {
        val st = store() ?: return err(noFolder)
        val folder = args.optString("pasta")
        val filter = args.optString("filtro").trim()
        val files = st.list().filter { under(it.path, folder) && (filter.isEmpty() || it.path.contains(filter, ignoreCase = true)) }
            .sortedByDescending { it.modified }
        val limit = 400
        return JSONObject().put("pastas", JSONArray(st.roots())).put("total", files.size)
            .put("arquivos", JSONArray(files.take(limit).map { it.path }))
            .put("cortado", files.size > limit)
            .apply { if (files.size > limit) put("dica", "Use 'pasta' ou 'filtro' para ver só uma parte.") }.toString()
    }

    fun search(args: JSONObject): String {
        val st = store() ?: return err(noFolder)
        val needle = args.optString("busca").ifBlank { args.optString("texto") }.trim()
        if (needle.isEmpty()) return err("Diga o que procurar em 'busca'. Para uma tag, use #tag.")
        val folder = args.optString("pasta")
        val files = st.list().filter { under(it.path, folder) && isText(it.path) && it.size < 1_000_000 }
        val isTag = needle.startsWith("#")
        val results = JSONArray()
        var total = 0
        val byName = files.filter { noteName(it.path).contains(needle.removePrefix("#"), ignoreCase = true) }.map { it.path }
        val texts = st.readMany(files.take(3000).map { it.path })
        for (f in files.take(3000)) {
            val text = texts[f.path] ?: continue
            if (isTag) {
                if (tags(text).any { it.equals(needle.removePrefix("#"), true) || it.startsWith(needle.removePrefix("#") + "/", true) }) {
                    total++
                    if (results.length() < 80) results.put(JSONObject().put("caminho", f.path))
                }
                continue
            }
            text.lineSequence().forEachIndexed { i, line ->
                if (line.contains(needle, ignoreCase = true)) {
                    total++
                    if (results.length() < 80) results.put(JSONObject().put("caminho", f.path).put("linha", i + 1).put("texto", line.trim().take(200)))
                }
            }
        }
        return JSONObject().put("procurado", needle).put("encontrados", total).put("resultados", results)
            .put("notas_com_esse_nome", JSONArray(byName.take(30)))
            .apply { if (total == 0 && byName.isEmpty()) put("dica", "Nada encontrado. Tente uma palavra mais curta.") }.toString()
    }

    fun read(args: JSONObject): String {
        val st = store() ?: return err(noFolder)
        val files = st.list()
        val raw = args.optString("caminho").ifBlank { args.optString("nota") }
        val path = resolve(st, raw, files) ?: return err("Não achei a nota \"$raw\". Use notas_buscar ou notas_listar para ver o caminho certo.")
        val text = st.read(path) ?: return err("Não consegui ler $path.")
        val name = noteName(path)
        val others = st.readMany(files.filter { it.path != path && it.path.endsWith(".md") && it.size < 1_000_000 }.map { it.path })
        val backlinks = others.filter { (_, t) -> t.contains("[[") && links(t).any { l -> noteName(l).equals(name, true) } }.keys.take(50).toList()
        val cut = text.length > 30000
        return JSONObject().put("caminho", path)
            .put("propriedades", frontmatter(text).first)
            .put("conteudo", if (cut) text.take(30000) + "\n[…nota cortada…]" else text)
            .put("links", JSONArray(links(text))).put("tags", JSONArray(tags(text)))
            .put("notas_que_apontam_para_esta", JSONArray(backlinks)).toString()
    }

    /** Cria, edita (trocas ou acrescentar), substitui ou manda para a lixeira várias notas de uma vez. */
    fun edit(args: JSONObject): String {
        val st = store() ?: return err(noFolder)
        val items = args.optJSONArray("arquivos") ?: args.optString("arquivos").takeIf { it.isNotBlank() }?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return err("Mande 'arquivos' como uma lista, cada item com 'caminho' e 'conteudo', 'trocas', 'acrescentar' ou 'apagar'.")
        if (items.length() == 0) return err("A lista 'arquivos' está vazia.")
        val files = st.list()
        data class Op(val path: String, val content: String?, val delete: Boolean, val action: String)
        val ops = mutableListOf<Op>()
        for (i in 0 until items.length()) {
            val f = items.optJSONObject(i) ?: return err("O item ${i + 1} não é um objeto. Nada foi mudado.")
            val raw = f.optString("caminho").ifBlank { f.optString("nota") }
            if (raw.isBlank()) return err("O item ${i + 1} está sem 'caminho'. Nada foi mudado.")
            val existing = resolve(st, raw, files)
            when {
                f.optBoolean("apagar") -> {
                    existing ?: return err("Não achei \"$raw\" para apagar. Nada foi mudado.")
                    ops += Op(existing, null, true, "foi para a lixeira (.trash)")
                }
                f.has("trocas") -> {
                    existing ?: return err("Não achei \"$raw\". Para criar uma nota nova mande 'conteudo'. Nada foi mudado.")
                    var text = st.read(existing) ?: return err("Não consegui ler $existing. Nada foi mudado.")
                    val swaps = f.optJSONArray("trocas") ?: runCatching { JSONArray(f.optString("trocas")) }.getOrNull()
                        ?: return err("Em $existing, 'trocas' tem que ser uma lista de {de, para}. Nada foi mudado.")
                    for (k in 0 until swaps.length()) {
                        val sw = swaps.optJSONObject(k) ?: return err("Em $existing, a troca ${k + 1} não é {de, para}. Nada foi mudado.")
                        val from = sw.optString("de")
                        if (from.isEmpty()) return err("Em $existing, a troca ${k + 1} está sem 'de'. Nada foi mudado.")
                        var count = 0; var at = text.indexOf(from)
                        while (at >= 0) { count++; at = text.indexOf(from, at + from.length) }
                        if (count == 0) return err("Em $existing não achei o trecho da troca ${k + 1}: \"${from.take(80)}\". Leia a nota de novo e copie o trecho exato. Nada foi mudado.")
                        if (count > 1) return err("Em $existing o trecho da troca ${k + 1} aparece $count vezes. Mande um trecho maior. Nada foi mudado.")
                        text = text.replaceFirst(from, sw.optString("para"))
                    }
                    ops += Op(existing, text, false, "editada (${swaps.length()} troca${if (swaps.length() == 1) "" else "s"})")
                }
                f.has("acrescentar") -> {
                    val add = f.optString("acrescentar")
                    if (existing != null) {
                        val old = st.read(existing) ?: return err("Não consegui ler $existing. Nada foi mudado.")
                        ops += Op(existing, if (old.isEmpty() || old.endsWith("\n")) old + add else old + "\n" + add, false, "texto acrescentado no fim")
                    } else {
                        val p = newPath(st, raw) ?: return err("Caminho inválido: \"$raw\". Comece pelo nome da pasta (${st.roots().joinToString()}). Nada foi mudado.")
                        ops += Op(p, add, false, "criada")
                    }
                }
                f.has("conteudo") -> {
                    val p = existing ?: newPath(st, raw)
                        ?: return err("Caminho inválido: \"$raw\". Comece pelo nome da pasta (${st.roots().joinToString()}). Nada foi mudado.")
                    ops += Op(p, f.optString("conteudo"), false, if (existing == null) "criada" else "substituída")
                }
                else -> return err("O item \"$raw\" precisa de 'conteudo', 'trocas', 'acrescentar' ou 'apagar'. Nada foi mudado.")
            }
        }
        val done = JSONArray()
        for (op in ops) {
            try {
                if (op.delete) {
                    val text = st.read(op.path).orEmpty()
                    val root = op.path.substringBefore('/')
                    st.write("$root/.trash/${op.path.substringAfter('/')}", text)
                    st.delete(op.path)
                } else st.write(op.path, op.content.orEmpty())
                done.put(JSONObject().put("caminho", op.path).put("acao", op.action))
            } catch (e: Exception) {
                return JSONObject().put("erro", "Falhou ao gravar ${op.path}: ${e.message ?: e.javaClass.simpleName}")
                    .put("ja_feitos", done).toString()
            }
        }
        return JSONObject().put("ok", true).put("arquivos", done).toString()
    }

    /** Move ou renomeia uma nota e atualiza os links [[...]] que apontam para ela. */
    fun move(args: JSONObject): String {
        val st = store() ?: return err(noFolder)
        val files = st.list()
        val raw = args.optString("de")
        val from = resolve(st, raw, files) ?: return err("Não achei a nota \"$raw\".")
        val to = newPath(st, args.optString("para")) ?: return err("Diga o novo caminho em 'para', começando pela pasta.")
        if (files.any { it.path == to }) return err("Já existe $to. Escolha outro nome.")
        val text = st.read(from) ?: return err("Não consegui ler $from.")
        val oldName = noteName(from); val newName = noteName(to)
        val updated = JSONArray()
        if (oldName != newName && args.optBoolean("atualizar_links", true)) {
            val rx = Regex("(!?\\[\\[)([^\\]|#^]*/)?" + Regex.escape(oldName) + "(\\.md)?(?=[\\]|#^])", RegexOption.IGNORE_CASE)
            val texts = st.readMany(files.filter { it.path != from && it.path.endsWith(".md") }.map { it.path })
            for (f in files) {
                if (f.path == from || !f.path.endsWith(".md")) continue
                val t = texts[f.path] ?: continue
                val n = rx.replace(t) { m -> m.groupValues[1] + m.groupValues[2] + newName }
                if (n != t) { st.write(f.path, n); updated.put(f.path) }
            }
        }
        st.write(to, text)
        st.delete(from)
        return JSONObject().put("ok", true).put("de", from).put("para", to).put("links_atualizados_em", updated).toString()
    }
}
