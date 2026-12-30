package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeIssues : Dispatcher() {
    val calls = mutableListOf<Pair<String, String>>()
    var openPrForBranch = false
    var ownPr = false
    private fun json(code: Int, o: Any) = MockResponse().setResponseCode(code).setBody(o.toString())

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val p = path.substringBefore('?')
        val m = request.method.orEmpty()
        val body = request.body.readUtf8()
        calls += "$m $path" to body
        return when {
            p == "/repos/o/r" -> json(200, JSONObject().put("default_branch", "main"))
            m == "GET" && p == "/repos/o/r/issues/3" -> json(200, JSONObject().put("title", "Bug no menu").put("state", "open").put("body", "Não abre")
                .put("user", JSONObject().put("login", "ana")).put("html_url", "https://github.com/o/r/issues/3"))
            m == "GET" && p == "/repos/o/r/issues/3/comments" -> json(200, JSONArray((1..25).map { JSONObject().put("body", "comentário $it").put("user", JSONObject().put("login", "bia")) }))
            m == "POST" && p == "/repos/o/r/issues/3/comments" -> json(201, JSONObject().put("html_url", "https://github.com/o/r/issues/3#c1"))
            m == "PATCH" && p == "/repos/o/r/issues/3" -> json(200, JSONObject().put("state", JSONObject(body).getString("state")).put("html_url", "https://github.com/o/r/issues/3"))
            m == "POST" && p == "/repos/o/r/pulls/7/reviews" -> if (ownPr) json(422, JSONObject().put("message", "Can not approve your own pull request"))
                else json(200, JSONObject().put("html_url", "https://github.com/o/r/pull/7#r1"))
            m == "GET" && p == "/repos/o/r/releases" -> json(200, JSONArray().put(JSONObject().put("tag_name", "v1.0.0").put("name", "ChatCode v1.0.0")
                .put("assets", JSONArray().put(JSONObject().put("name", "app.apk")))))
            m == "POST" && p == "/repos/o/r/releases" -> if (JSONObject(body).getString("tag_name") == "v1.0.0")
                json(422, JSONObject().put("message", "Validation Failed").put("errors", JSONArray().put(JSONObject().put("code", "already_exists"))))
                else json(201, JSONObject().put("html_url", "https://github.com/o/r/releases/tag/v2.0.0"))
            m == "GET" && p == "/repos/o/r/pulls" -> json(200, if (openPrForBranch) JSONArray().put(JSONObject().put("number", 9)) else JSONArray())
            m == "DELETE" && p == "/repos/o/r/git/refs/heads/velho" -> MockResponse().setResponseCode(204)
            m == "DELETE" && p.startsWith("/repos/o/r/git/refs/heads/") -> json(422, JSONObject().put("message", "Reference does not exist"))
            else -> json(404, JSONObject().put("message", "rota não simulada: $m $path"))
        }
    }
}

class IssuesReleasesTest {
    private lateinit var server: MockWebServer
    private lateinit var fake: FakeIssues
    @Before fun setUp() { fake = FakeIssues(); server = MockWebServer(); server.dispatcher = fake; server.start() }
    @After fun tearDown() { server.shutdown() }
    private fun gh() = GithubClient({ "tok" }, { "o/r" }, api = server.url("").toString().trimEnd('/'))

    @Test fun veIssueComOsUltimosComentarios() {
        val o = JSONObject(gh().viewIssue(JSONObject().put("numero", 3)))
        assertEquals("issue", o.getString("tipo")); assertEquals("aberta", o.getString("situacao"))
        assertEquals(25, o.getInt("total_comentarios"))
        assertEquals(20, o.getJSONArray("comentarios").length())
        assertEquals("comentário 25", o.getJSONArray("comentarios").getJSONObject(19).getString("texto"))
    }

    @Test fun comentaFechaEReabre() {
        assertTrue(JSONObject(gh().comment(JSONObject().put("numero", 3).put("texto", "Corrigido na 1.0.9"))).optBoolean("ok"))
        assertEquals("Corrigido na 1.0.9", JSONObject(fake.calls.last().second).getString("body"))
        assertTrue(JSONObject(gh().comment(JSONObject().put("numero", 3))).optString("erro").contains("texto"))
        assertEquals("fechada", JSONObject(gh().setState(JSONObject().put("numero", "#3").put("motivo", "nao_planejado"))).getString("situacao"))
        assertEquals("not_planned", JSONObject(fake.calls.last().second).getString("state_reason"))
        assertEquals("aberta", JSONObject(gh().setState(JSONObject().put("numero", 3).put("reabrir", true))).getString("situacao"))
    }

    @Test fun revisaPullRequest() {
        assertEquals("aprovado", JSONObject(gh().reviewPull(JSONObject().put("numero", 7).put("decisao", "aprovar"))).getString("decisao"))
        assertEquals("APPROVE", JSONObject(fake.calls.last().second).getString("event"))
        gh().reviewPull(JSONObject().put("numero", 7).put("decisao", "pedir_mudancas").put("texto", "Falta teste"))
        assertEquals("REQUEST_CHANGES", JSONObject(fake.calls.last().second).getString("event"))
        fake.ownPr = true
        assertTrue(JSONObject(gh().reviewPull(JSONObject().put("numero", 7).put("decisao", "aprovar"))).optString("erro").contains("seu próprio"))
    }

    @Test fun criaReleaseENaoRepeteTag() {
        val ok = JSONObject(gh().createRelease(JSONObject().put("tag", "v2.0.0").put("texto", "Novidades").put("ramo", "main")))
        assertTrue(ok.toString(), ok.optBoolean("ok"))
        val sent = JSONObject(fake.calls.last().second)
        assertEquals("v2.0.0", sent.getString("name")); assertEquals("main", sent.getString("target_commitish"))
        assertTrue(JSONObject(gh().createRelease(JSONObject().put("tag", "v1.0.0"))).optString("erro").contains("Já existe"))
        assertTrue(JSONObject(gh().createRelease(JSONObject().put("tag", "com espaco"))).optString("erro").contains("sem espaços"))
        assertEquals("app.apk", JSONObject(gh().listReleases(JSONObject())).getJSONArray("releases").getJSONObject(0).getJSONArray("arquivos").getString(0))
    }

    @Test fun apagaRamoMasNuncaOPrincipalNemComPrAberto() {
        assertEquals("velho", JSONObject(gh().deleteBranch(JSONObject().put("nome", "velho"))).getString("ramo_apagado"))
        assertTrue(JSONObject(gh().deleteBranch(JSONObject().put("nome", "main"))).optString("erro").contains("principal"))
        assertTrue(fake.calls.none { it.first == "DELETE /repos/o/r/git/refs/heads/main" })
        assertTrue(JSONObject(gh().deleteBranch(JSONObject().put("nome", "nao-tem"))).optString("erro").contains("não existe"))
        fake.openPrForBranch = true
        assertTrue(JSONObject(gh().deleteBranch(JSONObject().put("nome", "velho"))).optString("erro").contains("#9"))
    }

    @Test fun mudancasEsperamOSim() {
        for (f in listOf("github_comentar", "github_fechar", "github_revisar_pr", "github_criar_release", "github_apagar_ramo"))
            assertEquals(f, ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy(f, mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)))
        for (f in listOf("github_ver_issue", "github_listar_releases")) assertEquals(f, ToolNames.GITHUB_LER, ToolNames.groupOf(f))
    }
}
