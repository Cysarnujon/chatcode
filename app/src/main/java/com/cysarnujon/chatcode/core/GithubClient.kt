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

    // ---------- Ramos e pull requests ----------

    private fun ref(args: JSONObject, vararg keys: String) = keys.firstNotNullOfOrNull { k -> args.optString(k).takeIf { it.isNotBlank() } }.orEmpty().trim()

    fun listBranches(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val (cr, br) = request("/repos/$repo")
        if (cr != 200) return failure(cr, br)
        val default = JSONObject(br).optString("default_branch")
        val (c, b) = request("/repos/$repo/branches?per_page=100")
        if (c != 200) return failure(c, b)
        val arr = JSONArray(b)
        return JSONObject().put("repositorio", repo).put("ramo_padrao", default)
            .put("ramos", JSONArray((0 until arr.length()).map { arr.getJSONObject(it).optString("name") })).toString()
    }

    fun createBranch(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val name = ref(args, "nome", "ramo", "branch").removePrefix("refs/heads/")
        if (name.isBlank()) return err("Diga o nome do ramo novo em 'nome'.")
        if (name.contains(' ') || name.contains("..")) return err("Nome de ramo inválido: \"$name\". Use letras, números, - e /, sem espaços.")
        val (from, e1) = branchOrDefault(repo, ref(args, "a_partir_de", "base"))
        if (from == null) return e1!!
        val (c0, b0) = request("/repos/$repo/git/ref/heads/${encPath(from)}")
        if (c0 == 404) return err("O ramo de origem \"$from\" não existe em $repo.")
        if (c0 != 200) return failure(c0, b0)
        val sha = JSONObject(b0).optJSONObject("object")?.optString("sha").orEmpty()
        val (c, b) = request("/repos/$repo/git/refs", "POST", JSONObject().put("ref", "refs/heads/$name").put("sha", sha))
        if (c == 422 && b.contains("already exists", ignoreCase = true)) return err("O ramo \"$name\" já existe em $repo. Use esse ramo ou escolha outro nome.")
        if (c != 201) return failure(c, b)
        return JSONObject().put("ok", true).put("repositorio", repo).put("ramo", name).put("a_partir_de", from)
            .put("link", "https://github.com/$repo/tree/$name").toString()
    }

    fun listPulls(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val (c, b) = request("/repos/$repo/pulls?state=open&per_page=30")
        if (c != 200) return failure(c, b)
        val arr = JSONArray(b)
        return JSONObject().put("repositorio", repo).put("pull_requests", JSONArray().apply {
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                put(JSONObject().put("numero", p.optInt("number")).put("titulo", p.optString("title"))
                    .put("ramo", p.optJSONObject("head")?.optString("ref").orEmpty())
                    .put("base", p.optJSONObject("base")?.optString("ref").orEmpty())
                    .put("rascunho", p.optBoolean("draft")).put("link", p.optString("html_url")))
            }
        }).toString()
    }

    fun viewPull(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = args.optInt("numero", 0).takeIf { it > 0 } ?: args.optString("numero").filter { it.isDigit() }.toIntOrNull()
            ?: return err("Diga o número do pull request em 'numero'.")
        val (c, b) = request("/repos/$repo/pulls/$n")
        if (c != 200) return failure(c, b)
        val p = JSONObject(b)
        val (cf, bf) = request("/repos/$repo/pulls/$n/files?per_page=100")
        if (cf != 200) return failure(cf, bf)
        val files = JSONArray(bf)
        var budget = 15000
        val list = JSONArray()
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val patch = f.optString("patch")
            val piece = patch.take(minOf(budget, 2500)).also { budget -= it.length }
            list.put(JSONObject().put("caminho", f.optString("filename")).put("situacao", f.optString("status"))
                .put("linhas_novas", f.optInt("additions")).put("linhas_removidas", f.optInt("deletions"))
                .put("diferenca", if (piece.length < patch.length) "$piece\n[…cortado…]" else piece))
        }
        val state = when {
            p.optBoolean("merged") -> "juntado"
            p.optString("state") == "closed" -> "fechado"
            else -> "aberto"
        }
        return JSONObject().put("repositorio", repo).put("numero", n).put("titulo", p.optString("title"))
            .put("texto", p.optString("body").take(2000)).put("situacao", state).put("rascunho", p.optBoolean("draft"))
            .put("ramo", p.optJSONObject("head")?.optString("ref").orEmpty()).put("base", p.optJSONObject("base")?.optString("ref").orEmpty())
            .put("pode_juntar", if (p.isNull("mergeable")) "ainda calculando" else if (p.optBoolean("mergeable")) "sim" else "não (há conflitos)")
            .put("link", p.optString("html_url")).put("arquivos", list).toString()
    }

    fun openPull(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val title = args.optString("titulo")
        if (title.isBlank()) return err("Diga o título do pull request.")
        val head = ref(args, "ramo", "head", "branch")
        if (head.isBlank()) return err("Diga em 'ramo' o ramo com as mudanças.")
        val (base, e1) = branchOrDefault(repo, ref(args, "base"))
        if (base == null) return e1!!
        if (head == base) return err("O ramo das mudanças e a base são o mesmo (\"$head\"). Crie um ramo novo, faça as mudanças nele e abra o pull request dele.")
        val body = JSONObject().put("title", title).put("body", args.optString("texto")).put("head", head).put("base", base)
            .put("draft", args.optBoolean("rascunho"))
        val (c, b) = request("/repos/$repo/pulls", "POST", body)
        if (c == 422 && b.contains("No commits between", ignoreCase = true))
            return err("O ramo \"$head\" não tem nenhuma mudança em relação a \"$base\". Faça os commits no ramo antes de abrir o pull request.")
        if (c == 422 && b.contains("already exists", ignoreCase = true))
            return err("Já existe um pull request aberto do ramo \"$head\". Use github_listar_prs para ver o número.")
        if (c != 201) return failure(c, b)
        val o = JSONObject(b)
        return JSONObject().put("ok", true).put("numero", o.optInt("number")).put("link", o.optString("html_url"))
            .put("ramo", head).put("base", base).toString()
    }

    fun mergePull(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = args.optInt("numero", 0).takeIf { it > 0 } ?: args.optString("numero").filter { it.isDigit() }.toIntOrNull()
            ?: return err("Diga o número do pull request em 'numero'.")
        val method = args.optString("metodo").lowercase().takeIf { it in setOf("merge", "squash", "rebase") } ?: "squash"
        val body = JSONObject().put("merge_method", method)
        args.optString("mensagem").takeIf { it.isNotBlank() }?.let { body.put("commit_title", it) }
        val (c, b) = request("/repos/$repo/pulls/$n/merge", "PUT", body)
        if (c == 405) return err("O GitHub não deixou juntar o pull request #$n: ${LlmClient.shortDetail(b)}. Pode haver conflito, checagem pendente ou regra do ramo.")
        if (c == 409) return err("O ramo mudou enquanto eu juntava o pull request #$n. Veja o pull request de novo e tente outra vez.")
        if (c != 200) return failure(c, b)
        return JSONObject().put("ok", true).put("numero", n).put("juntado", JSONObject(b).optBoolean("merged"))
            .put("commit", JSONObject(b).optString("sha")).toString()
    }

    // ---------- GitHub Actions ----------

    private fun runState(status: String, conclusion: String): String = when {
        status == "queued" || status == "waiting" || status == "pending" || status == "requested" -> "na fila"
        status == "in_progress" -> "rodando"
        conclusion == "success" -> "passou"
        conclusion == "failure" -> "falhou"
        conclusion == "cancelled" -> "cancelado"
        conclusion == "skipped" -> "pulado"
        conclusion == "timed_out" -> "estourou o tempo"
        conclusion == "action_required" -> "esperando aprovação"
        conclusion.isNotBlank() -> conclusion
        else -> status
    }

    private fun runId(args: JSONObject): Long? =
        args.optLong("execucao", 0L).takeIf { it > 0 } ?: args.optString("execucao").filter { it.isDigit() }.toLongOrNull()

    /** Últimas execuções do GitHub Actions (builds e testes). */
    fun listRuns(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val branch = ref(args, "ramo", "branch")
        val (c, b) = request("/repos/$repo/actions/runs?per_page=10" + if (branch.isNotBlank()) "&branch=${q(branch)}" else "")
        if (c != 200) return failure(c, b)
        val arr = JSONObject(b).optJSONArray("workflow_runs") ?: JSONArray()
        if (arr.length() == 0) return JSONObject().put("repositorio", repo).put("execucoes", JSONArray())
            .put("dica", "Nenhuma execução do Actions" + (if (branch.isNotBlank()) " no ramo $branch" else "") + ". O repositório pode não ter workflow em .github/workflows.").toString()
        return JSONObject().put("repositorio", repo).put("execucoes", JSONArray().apply {
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                put(JSONObject().put("execucao", r.optLong("id")).put("workflow", r.optString("name"))
                    .put("titulo", r.optString("display_title")).put("ramo", r.optString("head_branch"))
                    .put("commit", r.optString("head_sha").take(7))
                    .put("situacao", runState(r.optString("status"), r.optString("conclusion", "")))
                    .put("quando", r.optString("created_at")).put("link", r.optString("html_url")))
            }
        }).toString()
    }

    /** Uma execução do Actions: cada etapa e, quando falhou, o trecho do log com o erro. */
    fun viewRun(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val id = runId(args) ?: run {
            val branch = ref(args, "ramo", "branch")
            val (c, b) = request("/repos/$repo/actions/runs?per_page=1" + if (branch.isNotBlank()) "&branch=${q(branch)}" else "")
            if (c != 200) return failure(c, b)
            JSONObject(b).optJSONArray("workflow_runs")?.optJSONObject(0)?.optLong("id")
                ?: return err("Nenhuma execução do Actions encontrada em $repo.")
        }
        val (cr, br) = request("/repos/$repo/actions/runs/$id")
        if (cr != 200) return failure(cr, br)
        val run = JSONObject(br)
        val (cj, bj) = request("/repos/$repo/actions/runs/$id/jobs?per_page=50")
        if (cj != 200) return failure(cj, bj)
        val jobs = JSONObject(bj).optJSONArray("jobs") ?: JSONArray()
        val out = JSONArray()
        var logsRead = 0
        for (i in 0 until jobs.length()) {
            val j = jobs.getJSONObject(i)
            val state = runState(j.optString("status"), j.optString("conclusion", ""))
            val steps = j.optJSONArray("steps") ?: JSONArray()
            val failedSteps = (0 until steps.length()).map { steps.getJSONObject(it) }
                .filter { it.optString("conclusion") == "failure" }.map { it.optString("name") }
            val item = JSONObject().put("etapa", j.optString("name")).put("situacao", state)
            if (failedSteps.isNotEmpty()) item.put("passos_que_falharam", JSONArray(failedSteps))
            if (state == "falhou" && logsRead < 2) {
                logsRead++
                val (cl, bl) = request("/repos/$repo/actions/jobs/${j.optLong("id")}/logs")
                if (cl == 200) item.put("erro_no_log", errorExcerpt(bl))
                else item.put("erro_no_log", "Não consegui ler o log (${cl}). " + LlmClient.shortDetail(bl))
            }
            out.put(item)
        }
        return JSONObject().put("repositorio", repo).put("execucao", id).put("workflow", run.optString("name"))
            .put("titulo", run.optString("display_title")).put("ramo", run.optString("head_branch"))
            .put("commit", run.optString("head_sha").take(7))
            .put("situacao", runState(run.optString("status"), run.optString("conclusion", "")))
            .put("link", run.optString("html_url")).put("etapas", out).toString()
    }

    /** Roda de novo uma execução do Actions (por padrão só as etapas que falharam). */
    fun rerun(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val id = runId(args) ?: return err("Diga o número da execução em 'execucao' (veja com github_ver_actions).")
        val onlyFailed = if (args.has("so_falhas")) args.optBoolean("so_falhas") else true
        val (c, b) = request("/repos/$repo/actions/runs/$id/" + if (onlyFailed) "rerun-failed-jobs" else "rerun", "POST", JSONObject())
        if (c == 403 && b.contains("already running", ignoreCase = true)) return err("Essa execução ainda está rodando. Espere terminar para rodar de novo.")
        if (c != 201) return failure(c, b)
        return JSONObject().put("ok", true).put("execucao", id).put("so_falhas", onlyFailed)
            .put("dica", "Veja o resultado depois com github_ver_execucao.").toString()
    }

    // ---------- Rodar código no Actions ----------

    /**
     * Roda um trecho de código no GitHub Actions do repositório e devolve a saída.
     * Se o repositório ainda não tiver o workflow do ChatCode, adiciona antes (a pessoa aprovou).
     */
    fun runCode(args: JSONObject, sleep: (Long) -> Unit = { Thread.sleep(it) }, maxWaitMs: Long = 300_000): String {
        val repo = resolveRepo(args) ?: return err("Diga em 'repositorio' onde rodar (dono/nome). O código roda no GitHub Actions desse repositório.")
        val lang = CodeRunner.normalizeLanguage(args.optString("linguagem").ifBlank { "python" })
            ?: return err("Linguagem não suportada: \"${args.optString("linguagem")}\". Use ${CodeRunner.LANGUAGES.joinToString(", ")}.")
        val code = args.optString("codigo")
        if (code.isBlank()) return err("Mande o código em 'codigo'.")
        if (code.length > CodeRunner.MAX_CODE) return err("O código tem ${code.length} caracteres; o limite para rodar é ${CodeRunner.MAX_CODE}. Rode um trecho menor.")
        val (branch, e1) = branchOrDefault(repo, "")
        if (branch == null) return e1!!

        // 1. Garante o workflow no repositório.
        var installed = false
        val (cw, bw) = request("/repos/$repo/contents/${CodeRunner.WORKFLOW_PATH}?ref=${q(branch)}")
        if (cw == 404) {
            val body = JSONObject().put("message", "Adiciona o executor de código do ChatCode")
                .put("content", Base64.getEncoder().encodeToString(CodeRunner.WORKFLOW_YAML.toByteArray(Charsets.UTF_8))).put("branch", branch)
            val (cp, bp) = request("/repos/$repo/contents/${CodeRunner.WORKFLOW_PATH}", "PUT", body)
            if (cp == 403 || cp == 404) return err("Não consegui adicionar o arquivo ${CodeRunner.WORKFLOW_PATH} ($cp). O token precisa da permissão Workflows com leitura e escrita. ${LlmClient.shortDetail(bp)}")
            if (cp != 201 && cp != 200) return failure(cp, bp)
            installed = true
        } else if (cw != 200) return failure(cw, bw)

        // 2. Dispara (logo depois de criar o arquivo, o GitHub pode demorar uns segundos para aceitar).
        val ticket = java.util.UUID.randomUUID().toString().take(8)
        val dispatch = JSONObject().put("ref", branch).put("inputs", JSONObject().put("linguagem", lang).put("codigo", code).put("pedido", ticket))
        var tries = 0
        while (true) {
            val (cd, bd) = request("/repos/$repo/actions/workflows/${CodeRunner.WORKFLOW_FILE}/dispatches", "POST", dispatch)
            if (cd == 204) break
            if ((cd == 404 || cd == 422) && tries < 5) { tries++; sleep(3000); continue }
            if (cd == 403) return err("O token não pode rodar o Actions (403). Ele precisa da permissão Actions com leitura e escrita. ${LlmClient.shortDetail(bd)}")
            return failure(cd, bd)
        }

        // 3. Acha a execução e espera terminar.
        val started = System.currentTimeMillis()
        var runId: Long? = null
        var link = ""
        var waited = 0L
        while (waited < maxWaitMs) {
            if (runId == null) {
                val (cl, bl) = request("/repos/$repo/actions/workflows/${CodeRunner.WORKFLOW_FILE}/runs?event=workflow_dispatch&per_page=10")
                if (cl == 200) {
                    val arr = JSONObject(bl).optJSONArray("workflow_runs") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val r = arr.getJSONObject(i)
                        if (r.optString("display_title").endsWith(ticket)) { runId = r.optLong("id"); link = r.optString("html_url"); break }
                    }
                }
            }
            val id = runId
            if (id != null) {
                val (cr, br) = request("/repos/$repo/actions/runs/$id")
                if (cr == 200 && JSONObject(br).optString("status") == "completed") {
                    return finishRun(repo, id, link, lang, installed, (System.currentTimeMillis() - started) / 1000)
                }
            }
            sleep(3000); waited += 3000
        }
        return JSONObject().put("situacao", "ainda rodando").put("repositorio", repo).put("execucao", runId ?: JSONObject.NULL).put("link", link)
            .put("dica", "Demorou mais que ${maxWaitMs / 60000} minutos. Veja o resultado depois com github_ver_execucao.").toString()
    }

    private fun finishRun(repo: String, id: Long, link: String, lang: String, installed: Boolean, seconds: Long): String {
        val (cj, bj) = request("/repos/$repo/actions/runs/$id/jobs")
        if (cj != 200) return failure(cj, bj)
        val job = JSONObject(bj).optJSONArray("jobs")?.optJSONObject(0) ?: return err("A execução $id não tem etapas.")
        val (cl, bl) = request("/repos/$repo/actions/jobs/${job.optLong("id")}/logs")
        if (cl != 200) return err("O código rodou, mas não consegui ler o log ($cl). Veja em $link")
        val out = JSONObject().put("repositorio", repo).put("linguagem", lang).put("execucao", id).put("link", link).put("segundos", seconds)
        if (installed) out.put("aviso", "Adicionei o arquivo ${CodeRunner.WORKFLOW_PATH} no repositório para poder rodar código.")
        val parsed = CodeRunner.parseLog(bl)
        if (parsed == null) {
            return out.put("situacao", "não rodou").put("erro_no_log", errorExcerpt(bl, 4000)).toString()
        }
        val exit = parsed.exitCode
        return out.put("situacao", when (exit) { 0 -> "terminou sem erro"; 124 -> "passou de 2 minutos e foi parado"; null -> "terminou"; else -> "terminou com erro" })
            .put("codigo_de_saida", exit ?: JSONObject.NULL).put("saida", parsed.text.ifBlank { "(sem saída)" }).toString()
    }

    // ---------- Issues, PRs, Releases e ramos (1.0.9) ----------

    private fun number(args: JSONObject): Int? =
        args.optInt("numero", 0).takeIf { it > 0 } ?: args.optString("numero").filter { it.isDigit() }.toIntOrNull()

    /** Uma issue ou pull request com os últimos comentários. */
    fun viewIssue(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = number(args) ?: return err("Diga o número da issue ou do pull request em 'numero'.")
        val (c, b) = request("/repos/$repo/issues/$n")
        if (c != 200) return failure(c, b)
        val o = JSONObject(b)
        val (cc, bc) = request("/repos/$repo/issues/$n/comments?per_page=100")
        val comments = if (cc == 200) JSONArray(bc) else JSONArray()
        val last = JSONArray()
        for (i in maxOf(0, comments.length() - 20) until comments.length()) {
            val k = comments.getJSONObject(i)
            last.put(JSONObject().put("autor", k.optJSONObject("user")?.optString("login").orEmpty())
                .put("quando", k.optString("created_at")).put("texto", k.optString("body").take(1500)))
        }
        return JSONObject().put("repositorio", repo).put("numero", n)
            .put("tipo", if (o.has("pull_request")) "pull request" else "issue")
            .put("titulo", o.optString("title")).put("situacao", if (o.optString("state") == "open") "aberta" else "fechada")
            .put("autor", o.optJSONObject("user")?.optString("login").orEmpty()).put("texto", o.optString("body").take(4000))
            .put("total_comentarios", comments.length()).put("comentarios", last).put("link", o.optString("html_url")).toString()
    }

    fun comment(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = number(args) ?: return err("Diga o número da issue ou do pull request em 'numero'.")
        val text = args.optString("texto")
        if (text.isBlank()) return err("Escreva o comentário em 'texto'.")
        val (c, b) = request("/repos/$repo/issues/$n/comments", "POST", JSONObject().put("body", text))
        if (c != 201) return failure(c, b)
        return JSONObject().put("ok", true).put("numero", n).put("link", JSONObject(b).optString("html_url")).toString()
    }

    fun setState(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = number(args) ?: return err("Diga o número da issue ou do pull request em 'numero'.")
        val reopen = args.optBoolean("reabrir")
        val body = JSONObject().put("state", if (reopen) "open" else "closed")
        if (!reopen && args.optString("motivo") == "nao_planejado") body.put("state_reason", "not_planned")
        val (c, b) = request("/repos/$repo/issues/$n", "PATCH", body)
        if (c == 422 && reopen) return err("O GitHub não deixou reabrir o #$n. Um pull request já juntado não pode ser reaberto.")
        if (c != 200) return failure(c, b)
        val o = JSONObject(b)
        return JSONObject().put("ok", true).put("numero", n).put("tipo", if (o.has("pull_request")) "pull request" else "issue")
            .put("situacao", if (o.optString("state") == "open") "aberta" else "fechada").put("link", o.optString("html_url")).toString()
    }

    fun reviewPull(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val n = number(args) ?: return err("Diga o número do pull request em 'numero'.")
        val event = when (args.optString("decisao").lowercase()) {
            "aprovar", "approve", "aprovado" -> "APPROVE"
            "pedir_mudancas", "pedir mudanças", "request_changes", "mudancas" -> "REQUEST_CHANGES"
            else -> "COMMENT"
        }
        val text = args.optString("texto")
        if (event != "APPROVE" && text.isBlank()) return err("Escreva a revisão em 'texto'.")
        val (c, b) = request("/repos/$repo/pulls/$n/reviews", "POST", JSONObject().put("event", event).put("body", text))
        if (c == 422 && b.contains("own pull request", ignoreCase = true))
            return err("O GitHub não deixa aprovar ou pedir mudanças no seu próprio pull request. Mande a revisão como comentário (decisao: comentar).")
        if (c != 200) return failure(c, b)
        return JSONObject().put("ok", true).put("numero", n)
            .put("decisao", when (event) { "APPROVE" -> "aprovado"; "REQUEST_CHANGES" -> "pediu mudanças"; else -> "comentou" })
            .put("link", JSONObject(b).optString("html_url")).toString()
    }

    fun listReleases(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val (c, b) = request("/repos/$repo/releases?per_page=10")
        if (c != 200) return failure(c, b)
        val arr = JSONArray(b)
        return JSONObject().put("repositorio", repo).put("releases", JSONArray().apply {
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val assets = r.optJSONArray("assets") ?: JSONArray()
                put(JSONObject().put("tag", r.optString("tag_name")).put("titulo", r.optString("name"))
                    .put("rascunho", r.optBoolean("draft")).put("quando", r.optString("published_at"))
                    .put("arquivos", JSONArray((0 until assets.length()).map { assets.getJSONObject(it).optString("name") }))
                    .put("link", r.optString("html_url")))
            }
        }).toString()
    }

    fun createRelease(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val tag = args.optString("tag").trim()
        if (tag.isBlank() || tag.contains(' ')) return err("Diga a tag da versão em 'tag', sem espaços, por exemplo v1.2.0.")
        val body = JSONObject().put("tag_name", tag).put("name", args.optString("titulo").ifBlank { tag })
            .put("body", args.optString("texto")).put("draft", args.optBoolean("rascunho")).put("prerelease", args.optBoolean("previa"))
        ref(args, "ramo", "branch").takeIf { it.isNotBlank() }?.let { body.put("target_commitish", it) }
        val (c, b) = request("/repos/$repo/releases", "POST", body)
        if (c == 422 && b.contains("already_exists", ignoreCase = true)) return err("Já existe uma Release com a tag $tag em $repo. Use outra tag.")
        if (c != 201) return failure(c, b)
        val o = JSONObject(b)
        return JSONObject().put("ok", true).put("tag", tag).put("link", o.optString("html_url"))
            .put("dica", "A Release foi criada sem arquivos. Se o repositório tem um workflow que publica o APK, ele anexa sozinho.").toString()
    }

    fun deleteBranch(args: JSONObject): String {
        val repo = resolveRepo(args) ?: return err("Diga o repositório no formato dono/nome.")
        val name = ref(args, "nome", "ramo", "branch").removePrefix("refs/heads/")
        if (name.isBlank()) return err("Diga o nome do ramo em 'nome'.")
        val (cr, br) = request("/repos/$repo")
        if (cr != 200) return failure(cr, br)
        if (JSONObject(br).optString("default_branch") == name) return err("\"$name\" é o ramo principal de $repo e não pode ser apagado.")
        val owner = repo.substringBefore('/')
        val (cp, bp) = request("/repos/$repo/pulls?state=open&head=${q("$owner:$name")}")
        if (cp == 200) JSONArray(bp).optJSONObject(0)?.let { pr ->
            return err("O ramo \"$name\" tem o pull request #${pr.optInt("number")} aberto. Junte ou feche o pull request antes de apagar o ramo.")
        }
        val (c, b) = request("/repos/$repo/git/refs/heads/${encPath(name)}", "DELETE")
        if (c == 422 || c == 404) return err("O ramo \"$name\" não existe em $repo.")
        if (c != 204) return failure(c, b)
        return JSONObject().put("ok", true).put("repositorio", repo).put("ramo_apagado", name).toString()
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

private val LOG_TIME = Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z ?")
private val LOG_ERROR = Regex(
    "##\\[error]|\\berror\\b|\\bFAILED\\b|Exception|AssertionError|What went wrong|Caused by|^e: |BUILD FAILED|Traceback|npm ERR!|\\bfailed\\b",
    RegexOption.IGNORE_CASE
)

private val LOG_NOISE = Regex("\\b0 (failed|failures|errors?)\\b|\\(0 failed\\)|continue-on-error|fail-fast", RegexOption.IGNORE_CASE)

/** Tira do log do Actions só as linhas em volta dos erros (ou o fim do log, se não achar nenhum). */
fun errorExcerpt(log: String, maxChars: Int = 8000): String {
    val lines = log.lines().map { it.replace(LOG_TIME, "").trimEnd() }.filter { it.isNotBlank() }
    val hits = lines.indices.filter {
        LOG_ERROR.containsMatchIn(lines[it]) && !lines[it].startsWith("##[group]") && !LOG_NOISE.containsMatchIn(lines[it])
    }
    val keep = sortedSetOf<Int>()
    for (i in hits) for (k in (i - 3).coerceAtLeast(0)..(i + 6).coerceAtMost(lines.lastIndex)) keep += k
    // Os erros que importam costumam estar no fim do log.
    val chosen = if (keep.isEmpty()) ((lines.size - 60).coerceAtLeast(0) until lines.size).toList() else keep.toList().takeLast(160)
    val sb = StringBuilder()
    var prev = -2
    for (i in chosen) {
        if (prev >= 0 && i != prev + 1) sb.append("[…]\n")
        sb.append(lines[i].take(400)).append('\n')
        prev = i
    }
    val text = sb.toString().trim()
    return if (text.length > maxChars) "[…]\n" + text.takeLast(maxChars) else text
}

