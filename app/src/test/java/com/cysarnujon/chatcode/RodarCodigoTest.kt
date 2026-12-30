package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.CodeRunner
import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import java.io.File
import java.util.Base64
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class FakeRunner(var hasWorkflow: Boolean) : Dispatcher() {
    var installed: String? = null
    var dispatched: JSONObject? = null
    var dispatch404s = 0
    var output = "5"
    var exit = 0
    var neverEnds = false
    private var polls = 0
    private fun json(code: Int, o: Any) = MockResponse().setResponseCode(code).setBody(o.toString())
    private val ticket get() = dispatched?.getJSONObject("inputs")?.getString("pedido").orEmpty()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val p = path.substringBefore('?')
        return when {
            p == "/repos/o/r" -> json(200, JSONObject().put("default_branch", "main"))
            request.method == "GET" && p == "/repos/o/r/contents/.github/workflows/chatcode-rodar.yml" ->
                if (hasWorkflow) json(200, JSONObject().put("sha", "w1")) else json(404, JSONObject().put("message", "Not Found"))
            request.method == "PUT" && p == "/repos/o/r/contents/.github/workflows/chatcode-rodar.yml" -> {
                installed = String(Base64.getDecoder().decode(JSONObject(request.body.readUtf8()).getString("content")))
                hasWorkflow = true
                json(201, JSONObject().put("commit", JSONObject()))
            }
            p == "/repos/o/r/actions/workflows/chatcode-rodar.yml/dispatches" -> {
                if (dispatch404s > 0) { dispatch404s--; json(404, JSONObject().put("message", "Not Found")) }
                else { dispatched = JSONObject(request.body.readUtf8()); MockResponse().setResponseCode(204) }
            }
            p == "/repos/o/r/actions/workflows/chatcode-rodar.yml/runs" -> json(200, JSONObject().put("workflow_runs", JSONArray()
                .put(JSONObject().put("id", 1).put("display_title", "ChatCode outro123"))
                .apply { if (dispatched != null) put(JSONObject().put("id", 77).put("display_title", "ChatCode $ticket").put("html_url", "https://github.com/o/r/actions/runs/77")) }))
            p == "/repos/o/r/actions/runs/77" -> json(200, JSONObject().put("status", if (neverEnds || polls++ < 1) "in_progress" else "completed"))
            p == "/repos/o/r/actions/runs/77/jobs" -> json(200, JSONObject().put("jobs", JSONArray().put(JSONObject().put("id", 700))))
            p == "/repos/o/r/actions/jobs/700/logs" -> MockResponse().setBody(
                "2026-12-30T05:00:00.1Z ##[group]Run mkdir -p /tmp/rodar\n2026-12-30T05:00:00.2Z echo \"===INICIO===\"\n" +
                    "2026-12-30T05:00:01.0Z ===INICIO===\n2026-12-30T05:00:01.1Z $output\n2026-12-30T05:00:01.2Z ===FIM===\n2026-12-30T05:00:01.3Z ===CODIGO=$exit===\n"
            )
            else -> json(404, JSONObject().put("message", "rota não simulada: ${request.method} $path"))
        }
    }
}

class RodarCodigoTest {
    private lateinit var server: MockWebServer
    private lateinit var fake: FakeRunner
    @Before fun setUp() { fake = FakeRunner(hasWorkflow = true); server = MockWebServer(); server.dispatcher = fake; server.start() }
    @After fun tearDown() { server.shutdown() }
    private fun gh() = GithubClient({ "tok" }, { "o/r" }, api = server.url("").toString().trimEnd('/'))
    private fun run(args: JSONObject, maxWait: Long = 60_000) = JSONObject(gh().runCode(args, sleep = {}, maxWaitMs = maxWait))

    @Test fun rodaEDevolveASaida() {
        val out = run(JSONObject().put("linguagem", "py").put("codigo", "print(2+3)"))
        assertEquals(out.toString(), "terminou sem erro", out.getString("situacao"))
        assertEquals("5", out.getString("saida"))
        assertEquals(0, out.getInt("codigo_de_saida"))
        assertEquals("python", fake.dispatched!!.getJSONObject("inputs").getString("linguagem"))
        assertEquals("main", fake.dispatched!!.getString("ref"))
        assertEquals(null, fake.installed)
    }

    @Test fun instalaOWorkflowQuandoFaltaEEsperaOGitHubAceitar() {
        fake.hasWorkflow = false
        fake.dispatch404s = 2
        val out = run(JSONObject().put("linguagem", "node").put("codigo", "console.log(5)"))
        assertEquals(CodeRunner.WORKFLOW_YAML, fake.installed)
        assertTrue(out.optString("aviso").contains("chatcode-rodar.yml"))
        assertEquals("5", out.getString("saida"))
    }

    @Test fun erroDoProgramaEDemoraVoltamExplicados() {
        fake.output = "Traceback: ZeroDivisionError"; fake.exit = 1
        val bad = run(JSONObject().put("linguagem", "python").put("codigo", "1/0"))
        assertEquals("terminou com erro", bad.getString("situacao"))
        assertTrue(bad.getString("saida").contains("ZeroDivisionError"))
        setUp(); fake.neverEnds = true
        val slow = run(JSONObject().put("linguagem", "python").put("codigo", "x"), maxWait = 9000)
        assertEquals("ainda rodando", slow.getString("situacao"))
        assertEquals(77, slow.getInt("execucao"))
    }

    @Test fun pedidosInvalidosNaoRodam() {
        assertTrue(run(JSONObject().put("linguagem", "cobol").put("codigo", "x")).getString("erro").contains("não suportada"))
        assertTrue(run(JSONObject().put("linguagem", "python")).getString("erro").contains("codigo"))
        assertTrue(run(JSONObject().put("linguagem", "python").put("codigo", "x".repeat(CodeRunner.MAX_CODE + 1))).getString("erro").contains("limite"))
        assertEquals(null, fake.dispatched)
    }

    @Test fun leSoASaidaDoLog() {
        val log = "2026-01-01T00:00:00Z echo \"===INICIO===\"\n2026-01-01T00:00:00Z ===INICIO===\nlinha 1\nlinha 2\n===FIM===\n===CODIGO=3===\n"
        val o = CodeRunner.parseLog(log)!!
        assertEquals("linha 1\nlinha 2", o.text); assertEquals(3, o.exitCode)
        assertEquals(null, CodeRunner.parseLog("nada aqui"))
    }

    @Test fun codigoVaiPorVariavelENaoDentroDoScript() {
        assertTrue(CodeRunner.WORKFLOW_YAML.contains("CODIGO: \${{ inputs.codigo }}"))
        val script = CodeRunner.WORKFLOW_YAML.substringAfter("run: |")
        assertTrue("o código não pode entrar no script", !script.contains("inputs.codigo"))
    }

    @Test fun arquivoDoRepositorioIgualAoQueOAppInstala() {
        val f = listOf(File("../.github/workflows/chatcode-rodar.yml"), File(".github/workflows/chatcode-rodar.yml")).firstOrNull { it.exists() }
        assumeTrue(f != null)
        assertEquals(CodeRunner.WORKFLOW_YAML, f!!.readText())
    }

    @Test fun rodarCodigoEsperaOSimEMostraOCodigo() {
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("github_rodar_codigo", mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)))
        val p = permissionPreview("github_rodar_codigo", JSONObject().put("repositorio", "o/r").put("linguagem", "python").put("codigo", "print(1)").toString())
        assertTrue(p, p.contains("print(1)") && p.contains("Actions de o/r") && p.contains("chatcode-rodar.yml"))
    }
}
