package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.githubWorkflow
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** GitHub falso com ramos e pull requests. */
class FakePulls : Dispatcher() {
    val branches = mutableMapOf("main" to "c1")
    val created = mutableListOf<JSONObject>()
    var mergeStatus = 200
    private fun json(code: Int, o: Any) = MockResponse().setResponseCode(code).setBody(o.toString())

    override fun dispatch(request: RecordedRequest): MockResponse {
        val p = request.path.orEmpty().substringBefore('?')
        val m = request.method
        return when {
            m == "GET" && p == "/repos/o/r" -> json(200, JSONObject().put("default_branch", "main"))
            m == "GET" && p == "/repos/o/r/branches" -> json(200, JSONArray(branches.keys.map { JSONObject().put("name", it) }))
            m == "GET" && p.startsWith("/repos/o/r/git/ref/heads/") -> branches[p.removePrefix("/repos/o/r/git/ref/heads/")]
                ?.let { json(200, JSONObject().put("object", JSONObject().put("sha", it))) } ?: json(404, JSONObject().put("message", "Not Found"))
            m == "POST" && p == "/repos/o/r/git/refs" -> {
                val b = JSONObject(request.body.readUtf8())
                val name = b.getString("ref").removePrefix("refs/heads/")
                if (name in branches) json(422, JSONObject().put("message", "Reference already exists"))
                else { branches[name] = b.getString("sha"); json(201, JSONObject().put("ref", b.getString("ref"))) }
            }
            m == "POST" && p == "/repos/o/r/pulls" -> {
                val b = JSONObject(request.body.readUtf8())
                created += b
                if (branches[b.getString("head")] == branches[b.getString("base")])
                    json(422, JSONObject().put("message", "Validation Failed").put("errors", JSONArray().put(JSONObject().put("message", "No commits between main and ${b.getString("head")}"))))
                else json(201, JSONObject().put("number", 7).put("html_url", "https://github.com/o/r/pull/7"))
            }
            m == "GET" && p == "/repos/o/r/pulls" -> json(200, JSONArray().put(JSONObject().put("number", 7).put("title", "Melhora").put("html_url", "https://github.com/o/r/pull/7")
                .put("head", JSONObject().put("ref", "melhora")).put("base", JSONObject().put("ref", "main"))))
            m == "GET" && p == "/repos/o/r/pulls/7" -> json(200, JSONObject().put("number", 7).put("title", "Melhora").put("body", "Texto").put("state", "open")
                .put("mergeable", true).put("head", JSONObject().put("ref", "melhora")).put("base", JSONObject().put("ref", "main")).put("html_url", "https://github.com/o/r/pull/7"))
            m == "GET" && p == "/repos/o/r/pulls/7/files" -> json(200, JSONArray().put(JSONObject().put("filename", "a.kt").put("status", "modified")
                .put("additions", 1).put("deletions", 1).put("patch", "@@ -1 +1 @@\n-velho\n+novo")))
            m == "PUT" && p == "/repos/o/r/pulls/7/merge" -> if (mergeStatus == 200) json(200, JSONObject().put("merged", true).put("sha", "c9"))
                else json(mergeStatus, JSONObject().put("message", "Pull Request is not mergeable"))
            else -> json(404, JSONObject().put("message", "rota não simulada: $m $p"))
        }
    }
}

class RamosEPullRequestsTest {
    private lateinit var server: MockWebServer
    private lateinit var fake: FakePulls

    @Before fun setUp() { fake = FakePulls(); server = MockWebServer(); server.dispatcher = fake; server.start() }
    @After fun tearDown() { server.shutdown() }
    private fun gh() = GithubClient({ "tok" }, { "o/r" }, api = server.url("").toString().trimEnd('/'))

    @Test fun criaRamoAPartirDoPadraoENaoRepete() {
        val out = JSONObject(gh().createBranch(JSONObject().put("nome", "melhora")))
        assertTrue(out.toString(), out.optBoolean("ok"))
        assertEquals("main", out.getString("a_partir_de"))
        assertEquals("c1", fake.branches["melhora"])
        val again = JSONObject(gh().createBranch(JSONObject().put("nome", "melhora")))
        assertTrue(again.optString("erro").contains("já existe"))
        assertTrue(JSONObject(gh().createBranch(JSONObject().put("nome", "com espaco"))).optString("erro").contains("inválido"))
        assertTrue(JSONObject(gh().createBranch(JSONObject().put("nome", "x").put("a_partir_de", "nao-tem"))).optString("erro").contains("não existe"))
        val list = JSONObject(gh().listBranches(JSONObject()))
        assertEquals("main", list.getString("ramo_padrao"))
        assertTrue(list.getJSONArray("ramos").toString().contains("melhora"))
    }

    @Test fun abrePullRequestDoRamoParaABase() {
        fake.branches["melhora"] = "c2"
        val out = JSONObject(gh().openPull(JSONObject().put("titulo", "Melhora").put("texto", "Muda a busca").put("ramo", "melhora")))
        assertTrue(out.toString(), out.optBoolean("ok"))
        assertEquals(7, out.getInt("numero"))
        val sent = fake.created.single()
        assertEquals("melhora", sent.getString("head")); assertEquals("main", sent.getString("base"))
        assertFalse(sent.getBoolean("draft"))
    }

    @Test fun pullRequestSemMudancaOuDoMesmoRamoExplica() {
        fake.branches["vazio"] = "c1"
        assertTrue(JSONObject(gh().openPull(JSONObject().put("titulo", "x").put("ramo", "vazio"))).optString("erro").contains("não tem nenhuma mudança"))
        assertTrue(JSONObject(gh().openPull(JSONObject().put("titulo", "x").put("ramo", "main"))).optString("erro").contains("são o mesmo"))
        assertTrue(JSONObject(gh().openPull(JSONObject().put("titulo", "x"))).optString("erro").contains("ramo"))
    }

    @Test fun listaEVePullRequestComADiferenca() {
        assertTrue(JSONObject(gh().listPulls(JSONObject())).getJSONArray("pull_requests").getJSONObject(0).getString("ramo") == "melhora")
        val pr = JSONObject(gh().viewPull(JSONObject().put("numero", 7)))
        assertEquals("aberto", pr.getString("situacao")); assertEquals("sim", pr.getString("pode_juntar"))
        assertTrue(pr.getJSONArray("arquivos").getJSONObject(0).getString("diferenca").contains("+novo"))
        assertEquals(7, JSONObject(gh().viewPull(JSONObject().put("numero", "#7"))).getInt("numero"))
    }

    @Test fun juntaPullRequestOuDizPorQueNao() {
        assertTrue(JSONObject(gh().mergePull(JSONObject().put("numero", 7))).optBoolean("juntado"))
        fake.mergeStatus = 405
        val no = JSONObject(gh().mergePull(JSONObject().put("numero", 7)))
        assertTrue(no.toString(), no.optString("erro").contains("não deixou juntar"))
    }

    @Test fun ramoEPullRequestSempreEsperamOSim() {
        for (f in listOf("github_criar_ramo", "github_abrir_pr", "github_juntar_pr")) {
            assertEquals(f, ToolNames.GITHUB_MUDAR, ToolNames.groupOf(f))
            assertEquals(f, ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy(f, mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)))
        }
        for (f in listOf("github_listar_ramos", "github_listar_prs", "github_ver_pr")) assertEquals(f, ToolNames.GITHUB_LER, ToolNames.groupOf(f))
    }

    @Test fun instrucaoDeTrabalhoComRamoEPullRequest() {
        val w = githubWorkflow(setOf("github_arvore", "github_editar_varios", "github_criar_ramo"))
        assertTrue(w.contains("github_criar_ramo") && w.contains("github_abrir_pr") && w.contains("quando a pessoa pedir"))
        assertFalse(githubWorkflow(setOf("github_arvore")).contains("github_juntar_pr"))
        assertEquals("", githubWorkflow(setOf("calculadora")))
    }
}
