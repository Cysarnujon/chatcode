package com.cysarnujon.chatcode.core

import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Acesso ao GitHub com o token da pessoa (guardado só no celular). */
class GithubClient(
    private val token: () -> String?,
    private val defaultRepo: () -> String = { "" },
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val api: String = "https://api.github.com"
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun err(msg: String) = JSONObject().put("erro", msg).toString()

    private fun request(path: String, method: String = "GET", body: JSONObject? = null): Pair<Int, String> {
        val t = token()?.trim()
        if (t.isNullOrEmpty()) return 0 to ""
        val b = Request.Builder().url(api + path)
            .header("Authorization", "Bearer $t")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "ChatCode-Android")
        when (method) {
            "GET" -> b.get()
            else -> b.method(method, (body ?: JSONObject()).toString().toRequestBody(jsonType))
        }
        http.newCall(b.build()).execute().use { r -> return r.code to (r.body?.string().orEmpty()) }
    }

    private fun failure(code: Int, body: String): String = when (code) {
        0 -> err("Sem token do GitHub. Cole o token no menu lateral, aba GitHub.")
        401 -> err("O GitHub recusou o token (401). Confira o token na aba GitHub.")
        403 -> err("O token não tem permissão para isso (403). ${LlmClient.shortDetail(body)}")
        404 -> err("Não achei (404). Confira o nome do repositório, do caminho e se o token enxerga esse repositório.")
        409, 422 -> err("O GitHub recusou a mudança ($code). ${LlmClient.shortDetail(body)}")
        else -> err("Erro $code do GitHub. ${LlmClient.shortDetail(body)}")
    }

    companion object {
        private val ownerName = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val fromUrl = Regex("github\\.com[/:]([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)", RegexOption.IGNORE_CASE)

        /** Aceita "dono/nome" ou a URL inteira do repositório e devolve "dono/nome" (ou null). */
        fun normalizeRepo(raw: String): String? {
            val t = raw.trim().trim('/')
            if (t.isEmpty()) return null
            fromUrl.find(t)?.let { m -> return m.groupValues[1] + "/" + m.groupValues[2].removeSuffix(".git") }
            val clean = t.removeSuffix(".git")
            return clean.takeIf { ownerName.matches(it) }
        }
    }

    fun resolveRepo(args: JSONObject): String? {
        val raw = args.optString("repositorio").ifBlank { args.optString("repo") }
        return normalizeRepo(raw) ?: normalizeRepo(defaultRepo())
    }

    private fun encPath(path: String) = path.trim().trim('/').split('/').joinToString("/") {
        java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }

    /** Quem é a pessoa dona do token (para testar o token). */
    fun whoAmI(): Result<String> = runCatching {
        val (code, body) = request("/user")
        if (code != 200) throw IllegalStateException(JSONObject(failure(code, body)).getString("erro"))
        JSONObject(body).optString("login")
    }

    fun listRepos(): String {
        var (code, body) = request("/user/repos?per_page=100&sort=updated")
        var arr: JSONArray? = if (code == 200) JSONArray(body) else null
        if (code == 403) {
            // Tokens de aplicativo (como o do GitHub Actions) só veem os repositórios da instalação.
            val (c2, b2) = request("/installation/repositories?per_page=100")
            if (c2 == 200) { code = 200; arr = JSONObject(b2).optJSONArray("repositories") }
        }
        val list = arr
        if (code != 200 || list == null) return failure(code, body)
        return JSONObject().put("total", list.length()).put("repositorios", JSONArray().apply {
            for (i in 0 until list.length()) {
                val r = list.getJSONObject(i)
                put(
                    JSONObject().put("nome", r.optString("full_name")).put("privado", r.optBoolean("private"))
                        .put("ramo_padrao", r.optString("default_branch")).put("descricao", r.optString("description"))
                )
            }
        }).toString()
    }

    fun readFile(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val path = args.optString("caminho").ifBlank { args.optString("path") }
        val ref = args.optString("ramo").ifBlank { args.optString("branch") }
        val url = "/repos/$repo/contents/${encPath(path)}" + if (ref.isNotBlank()) "?ref=" + java.net.URLEncoder.encode(ref, "UTF-8") else ""
        val (code, body) = request(url)
        if (code != 200) return failure(code, body)
        val trimmed = body.trimStart()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(body)
            return JSONObject().put("repositorio", repo).put("pasta", path.ifBlank { "/" }).put("itens", JSONArray().apply {
                for (i in 0 until arr.length()) {
                    val it = arr.getJSONObject(i)
                    put(JSONObject().put("nome", it.optString("name")).put("tipo", if (it.optString("type") == "dir") "pasta" else "arquivo")
                        .put("caminho", it.optString("path")).put("tamanho", it.optLong("size")))
                }
            }).toString()
        }
        val o = JSONObject(body)
        val content = runCatching { String(Base64.getMimeDecoder().decode(o.optString("content")), Charsets.UTF_8) }.getOrDefault("")
        val cut = content.length > 20000
        return JSONObject().put("repositorio", repo).put("caminho", o.optString("path"))
            .put("conteudo", if (cut) content.take(20000) + "\n[…arquivo cortado…]" else content)
            .toString()
    }

    fun listIssues(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val (code, body) = request("/repos/$repo/issues?state=open&per_page=30")
        if (code != 200) return failure(code, body)
        val arr = JSONArray(body)
        return JSONObject().put("repositorio", repo).put("issues", JSONArray().apply {
            for (i in 0 until arr.length()) {
                val it = arr.getJSONObject(i)
                if (it.has("pull_request")) continue
                put(JSONObject().put("numero", it.optInt("number")).put("titulo", it.optString("title"))
                    .put("texto", it.optString("body").take(500)))
            }
        }).toString()
    }

    fun saveFile(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val path = args.optString("caminho").ifBlank { args.optString("path") }
        if (path.isBlank()) return err("Diga o caminho do arquivo.")
        val content = args.optString("conteudo")
        val message = args.optString("mensagem").ifBlank { "Atualiza $path pelo ChatCode" }
        val branch = args.optString("ramo").ifBlank { args.optString("branch") }
        // Pega o sha atual, se o arquivo já existir.
        val ref = if (branch.isNotBlank()) "?ref=" + java.net.URLEncoder.encode(branch, "UTF-8") else ""
        val (c0, b0) = request("/repos/$repo/contents/${encPath(path)}$ref")
        val sha = if (c0 == 200 && b0.trimStart().startsWith("{")) JSONObject(b0).optString("sha") else ""
        if (c0 != 200 && c0 != 404) return failure(c0, b0)
        val body = JSONObject().put("message", message)
            .put("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
        if (sha.isNotBlank()) body.put("sha", sha)
        if (branch.isNotBlank()) body.put("branch", branch)
        val (code, resp) = request("/repos/$repo/contents/${encPath(path)}", "PUT", body)
        if (code != 200 && code != 201) return failure(code, resp)
        val commit = JSONObject(resp).optJSONObject("commit")
        return JSONObject().put("ok", true).put("acao", if (sha.isBlank()) "criado" else "atualizado")
            .put("repositorio", repo).put("caminho", path)
            .put("commit", commit?.optString("html_url").orEmpty()).toString()
    }

    fun openIssue(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val title = args.optString("titulo")
        if (title.isBlank()) return err("Diga o título da issue.")
        val (code, resp) = request("/repos/$repo/issues", "POST", JSONObject().put("title", title).put("body", args.optString("texto")))
        if (code != 201) return failure(code, resp)
        val o = JSONObject(resp)
        return JSONObject().put("ok", true).put("numero", o.optInt("number")).put("link", o.optString("html_url")).toString()
    }

    // ---------- Trabalho em projeto inteiro ----------

    private fun q(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** O ramo pedido ou, se vazio, o ramo padrão do repositório. */
    private fun branchOrDefault(repo: String, branch: String): Pair<String?, String?> {
        if (branch.isNotBlank()) return branch to null
        val (c, b) = request("/repos/$repo")
        if (c != 200) return null to failure(c, b)
        return JSONObject(b).optString("default_branch").ifBlank { "main" } to null
    }

    private class TreeItem(val path: String, val sha: String, val size: Long, val mode: String)

    private class Tree(val items: List<TreeItem>, val truncated: Boolean)

    private fun tree(repo: String, branch: String): Pair<Tree?, String?> {
        val (c, b) = request("/repos/$repo/git/trees/${q(branch)}?recursive=1")
        if (c == 404 || c == 409) return null to err("Não achei o ramo \"$branch\" em $repo (ou o repositório está vazio).")
        if (c != 200) return null to failure(c, b)
        val o = JSONObject(b)
        val arr = o.optJSONArray("tree") ?: JSONArray()
        val items = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("type") == "blob" }
            .map { TreeItem(it.optString("path"), it.optString("sha"), it.optLong("size"), it.optString("mode", "100644")) }
        return Tree(items, o.optBoolean("truncated")) to null
    }

    private fun blobText(repo: String, sha: String): String? {
        val (c, b) = request("/repos/$repo/git/blobs/$sha")
        if (c != 200) return null
        val bytes = runCatching { Base64.getMimeDecoder().decode(JSONObject(b).optString("content")) }.getOrNull() ?: return null
        if (bytes.take(8000).any { it == 0.toByte() }) return null // binário
        return String(bytes, Charsets.UTF_8)
    }

    private fun underFolder(path: String, folder: String): Boolean {
        val f = folder.trim().trim('/')
        return f.isEmpty() || path == f || path.startsWith("$f/")
    }

    /** Lista todos os arquivos do repositório (a árvore de pastas). */
    fun listTree(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val (branch, e1) = branchOrDefault(repo, args.optString("ramo").ifBlank { args.optString("branch") })
        if (branch == null) return e1!!
        val (t, e2) = tree(repo, branch)
        if (t == null) return e2!!
        val folder = args.optString("pasta")
        val filter = args.optString("filtro").trim()
        val found = t.items.filter { underFolder(it.path, folder) && (filter.isEmpty() || it.path.contains(filter, ignoreCase = true)) }
        val limit = 800
        return JSONObject().put("repositorio", repo).put("ramo", branch).put("total", found.size)
            .put("arquivos", JSONArray(found.take(limit).map { it.path }))
            .put("cortado", found.size > limit || t.truncated)
            .apply { if (found.size > limit) put("dica", "Lista grande: use 'pasta' ou 'filtro' para ver só uma parte.") }
            .toString()
    }

    /** Procura um texto dentro dos arquivos do repositório (em qualquer ramo). */
    fun searchCode(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val needle = args.optString("busca").ifBlank { args.optString("texto") }.ifBlank { args.optString("query") }
        if (needle.isBlank()) return err("Diga o texto a procurar em 'busca'.")
        val (branch, e1) = branchOrDefault(repo, args.optString("ramo").ifBlank { args.optString("branch") })
        if (branch == null) return e1!!
        val (t, e2) = tree(repo, branch)
        if (t == null) return e2!!
        val folder = args.optString("pasta")
        val ext = args.optString("extensao").trim().trimStart('.').lowercase()
        val candidates = t.items.filter {
            underFolder(it.path, folder) && it.size in 0..MAX_SEARCH_FILE &&
                it.path.substringAfterLast('.', "").lowercase().let { e -> e !in BINARY_EXT && (ext.isEmpty() || e == ext) }
        }
        val toRead = candidates.take(MAX_SEARCH_FILES)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        val texts = try {
            toRead.map { item -> pool.submit<Pair<TreeItem, String?>> { item to blobText(repo, item.sha) } }.map { it.get() }
        } finally { pool.shutdown() }
        val results = JSONArray()
        var total = 0
        val byName = t.items.filter { underFolder(it.path, folder) && it.path.substringAfterLast('/').contains(needle, ignoreCase = true) }
        for ((item, text) in texts) {
            if (text == null) continue
            text.lineSequence().forEachIndexed { i, line ->
                if (line.contains(needle, ignoreCase = true)) {
                    total++
                    if (results.length() < MAX_SEARCH_RESULTS) {
                        results.put(JSONObject().put("caminho", item.path).put("linha", i + 1).put("texto", line.trim().take(200)))
                    }
                }
            }
        }
        return JSONObject().put("repositorio", repo).put("ramo", branch).put("procurado", needle)
            .put("arquivos_lidos", texts.count { it.second != null }).put("encontrados", total)
            .put("resultados", results)
            .put("arquivos_com_esse_nome", JSONArray(byName.take(30).map { it.path }))
            .put("cortado", total > MAX_SEARCH_RESULTS || candidates.size > MAX_SEARCH_FILES || t.truncated)
            .apply {
                if (candidates.size > MAX_SEARCH_FILES) put("dica", "Li só os primeiros $MAX_SEARCH_FILES arquivos. Use 'pasta' ou 'extensao' para procurar no resto.")
                else if (total == 0) put("dica", "Nada encontrado. Tente uma palavra mais curta ou outra grafia.")
            }
            .toString()
    }

    /**
     * Muda vários arquivos num commit só. Cada item de "arquivos" tem "caminho" e um destes:
     * "conteudo" (arquivo inteiro), "trocas" (lista de {de, para} com trechos exatos) ou "apagar": true.
     * Confere tudo antes de gravar: se um item falhar, nada é mudado.
     */
    fun editMany(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val files = parseFiles(args) ?: return err("Mande 'arquivos' como uma lista, cada item com 'caminho' e 'conteudo', 'trocas' ou 'apagar'.")
        if (files.length() == 0) return err("A lista 'arquivos' está vazia.")
        val message = args.optString("mensagem").ifBlank { "Atualiza ${files.length()} arquivo(s) pelo ChatCode" }
        val (branch, e1) = branchOrDefault(repo, args.optString("ramo").ifBlank { args.optString("branch") })
        if (branch == null) return e1!!

        val (cr, br) = request("/repos/$repo/git/ref/heads/${encPath(branch)}")
        if (cr == 404) return err("O ramo \"$branch\" não existe em $repo.")
        if (cr != 200) return failure(cr, br)
        val headSha = JSONObject(br).optJSONObject("object")?.optString("sha").orEmpty()
        val (t, e2) = tree(repo, branch)
        if (t == null) return e2!!
        val byPath = t.items.associateBy { it.path }

        val entries = JSONArray()
        val summary = JSONArray()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: return err("O item ${i + 1} de 'arquivos' não é um objeto.")
            val path = f.optString("caminho").ifBlank { f.optString("path") }.trim().trim('/')
            if (path.isBlank()) return err("O item ${i + 1} de 'arquivos' está sem 'caminho'. Nada foi mudado.")
            val existing = byPath[path]
            val mode = existing?.mode?.takeIf { it == "100644" || it == "100755" } ?: "100644"
            when {
                f.optBoolean("apagar") -> {
                    if (existing == null) return err("Não dá para apagar $path: ele não existe no ramo $branch. Nada foi mudado.")
                    entries.put(JSONObject().put("path", path).put("mode", mode).put("type", "blob").put("sha", JSONObject.NULL))
                    summary.put(JSONObject().put("caminho", path).put("acao", "apagado"))
                }
                f.has("trocas") -> {
                    if (existing == null) return err("$path não existe no ramo $branch. Para criar um arquivo novo mande 'conteudo'. Nada foi mudado.")
                    var text = blobText(repo, existing.sha) ?: return err("Não consegui ler $path (é binário ou o GitHub falhou). Nada foi mudado.")
                    val swaps = f.optJSONArray("trocas") ?: runCatching { JSONArray(f.optString("trocas")) }.getOrNull()
                        ?: return err("Em $path, 'trocas' tem que ser uma lista de {de, para}. Nada foi mudado.")
                    for (k in 0 until swaps.length()) {
                        val sw = swaps.optJSONObject(k) ?: return err("Em $path, a troca ${k + 1} não é um objeto {de, para}. Nada foi mudado.")
                        val from = sw.optString("de")
                        val to = sw.optString("para")
                        if (from.isEmpty()) return err("Em $path, a troca ${k + 1} está sem 'de'. Nada foi mudado.")
                        val count = countOf(text, from)
                        if (count == 0) return err("Em $path não achei o trecho da troca ${k + 1}: \"${from.take(80)}\". Leia o arquivo de novo e copie o trecho exato. Nada foi mudado.")
                        if (count > 1) return err("Em $path o trecho da troca ${k + 1} aparece $count vezes. Mande um trecho maior, que apareça uma vez só. Nada foi mudado.")
                        text = text.replaceFirst(from, to)
                    }
                    entries.put(JSONObject().put("path", path).put("mode", mode).put("type", "blob").put("content", text))
                    summary.put(JSONObject().put("caminho", path).put("acao", "editado").put("trocas", swaps.length()))
                }
                f.has("conteudo") -> {
                    entries.put(JSONObject().put("path", path).put("mode", mode).put("type", "blob").put("content", f.optString("conteudo")))
                    summary.put(JSONObject().put("caminho", path).put("acao", if (existing == null) "criado" else "substituido"))
                }
                else -> return err("O item $path precisa de 'conteudo', 'trocas' ou 'apagar'. Nada foi mudado.")
            }
        }

        val (ct, bt) = request("/repos/$repo/git/trees", "POST", JSONObject().put("base_tree", headSha.let { sha ->
            val (cc, bc) = request("/repos/$repo/git/commits/$sha")
            if (cc != 200) return failure(cc, bc)
            JSONObject(bc).optJSONObject("tree")?.optString("sha").orEmpty()
        }).put("tree", entries))
        if (ct != 201) return failure(ct, bt)
        val newTree = JSONObject(bt).optString("sha")
        val (cm, bm) = request("/repos/$repo/git/commits", "POST",
            JSONObject().put("message", message).put("tree", newTree).put("parents", JSONArray().put(headSha)))
        if (cm != 201) return failure(cm, bm)
        val commit = JSONObject(bm)
        val (cu, bu) = request("/repos/$repo/git/refs/heads/${encPath(branch)}", "PATCH", JSONObject().put("sha", commit.optString("sha")))
        if (cu == 422) return err("O ramo $branch mudou enquanto eu editava. Leia os arquivos de novo e tente outra vez. Nada foi mudado.")
        if (cu != 200) return failure(cu, bu)
        return JSONObject().put("ok", true).put("repositorio", repo).put("ramo", branch)
            .put("commit", commit.optString("html_url")).put("arquivos", summary).toString()
    }

    private fun parseFiles(args: JSONObject): JSONArray? =
        args.optJSONArray("arquivos") ?: args.optString("arquivos").takeIf { it.isNotBlank() }?.let { runCatching { JSONArray(it) }.getOrNull() }

    private fun countOf(text: String, part: String): Int {
        var n = 0; var i = text.indexOf(part)
        while (i >= 0) { n++; i = text.indexOf(part, i + part.length) }
        return n
    }
}

private const val MAX_SEARCH_FILE = 300_000L
private const val MAX_SEARCH_FILES = 300
private const val MAX_SEARCH_RESULTS = 80
private val BINARY_EXT = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "svgz", "jar", "keystore", "jks", "apk", "aab", "aar", "so", "dex",
    "zip", "gz", "tgz", "7z", "rar", "pdf", "ttf", "otf", "woff", "woff2", "mp3", "mp4", "wav", "ogg", "m4a", "class", "bin"
)

