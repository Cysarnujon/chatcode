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
}
