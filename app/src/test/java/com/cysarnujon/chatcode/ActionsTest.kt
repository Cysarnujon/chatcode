package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.errorExcerpt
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

private val FAILED_LOG = buildString {
    for (i in 1..300) append("2026-12-30T04:0${i % 10}:00.0000000Z > Task :app:tarefa$i UP-TO-DATE\n")
    append("2026-12-30T04:10:00.0000000Z Tests 3/9 completed. (0 skipped) (0 failed)\n")
    append("2026-12-30T04:10:01.0000000Z e: file:///home/runner/work/app/src/main/Tela.kt:42:13 Unresolved reference 'weight'.\n")
    append("2026-12-30T04:10:02.0000000Z > Task :app:compileDebugKotlin FAILED\n")
    append("2026-12-30T04:10:03.0000000Z FAILURE: Build failed with an exception.\n")
    append("2026-12-30T04:10:04.0000000Z ##[error]Process completed with exit code 1.\n")
}

class FakeActions : Dispatcher() {
    var rerunPath: String? = null
    private fun json(code: Int, o: Any) = MockResponse().setResponseCode(code).setBody(o.toString())
    private fun run(id: Long, conclusion: String) = JSONObject().put("id", id).put("name", "Compilar").put("display_title", "Muda a tela")
        .put("head_branch", "main").put("head_sha", "abcdef123456").put("status", "completed").put("conclusion", conclusion)
        .put("created_at", "2026-12-30T04:00:00Z").put("html_url", "https://github.com/o/r/actions/runs/$id")

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val p = path.substringBefore('?')
        return when {
            p == "/repos/o/r/actions/runs" && path.contains("branch=vazio") -> json(200, JSONObject().put("workflow_runs", JSONArray()))
            p == "/repos/o/r/actions/runs" -> json(200, JSONObject().put("workflow_runs", JSONArray().put(run(11, "failure")).put(run(10, "success"))))
            p == "/repos/o/r/actions/runs/11" -> json(200, run(11, "failure"))
            p == "/repos/o/r/actions/runs/11/jobs" -> json(200, JSONObject().put("jobs", JSONArray()
                .put(JSONObject().put("id", 101).put("name", "Compilar o APK").put("status", "completed").put("conclusion", "failure")
                    .put("steps", JSONArray().put(JSONObject().put("name", "Baixar").put("conclusion", "success")).put(JSONObject().put("name", "Compilar").put("conclusion", "failure"))))
                .put(JSONObject().put("id", 102).put("name", "Publicar").put("status", "completed").put("conclusion", "skipped"))))
            p == "/repos/o/r/actions/jobs/101/logs" -> MockResponse().setBody(FAILED_LOG)
            request.method == "POST" && p.startsWith("/repos/o/r/actions/runs/11/rerun") -> { rerunPath = p; json(201, JSONObject()) }
            else -> json(404, JSONObject().put("message", "rota não simulada: ${request.method} $path"))
        }
    }
}

class ActionsTest {
    private lateinit var server: MockWebServer
    private lateinit var fake: FakeActions
    @Before fun setUp() { fake = FakeActions(); server = MockWebServer(); server.dispatcher = fake; server.start() }
    @After fun tearDown() { server.shutdown() }
    private fun gh() = GithubClient({ "tok" }, { "o/r" }, api = server.url("").toString().trimEnd('/'))

    @Test fun listaExecucoesComSituacaoEmPortugues() {
        val out = JSONObject(gh().listRuns(JSONObject()))
        val runs = out.getJSONArray("execucoes")
        assertEquals("falhou", runs.getJSONObject(0).getString("situacao"))
        assertEquals("passou", runs.getJSONObject(1).getString("situacao"))
        assertEquals("abcdef1", runs.getJSONObject(0).getString("commit"))
        assertTrue(JSONObject(gh().listRuns(JSONObject().put("ramo", "vazio"))).optString("dica").contains("Nenhuma execução"))
    }

    @Test fun mostraOErroDoLogDaEtapaQueFalhou() {
        val out = JSONObject(gh().viewRun(JSONObject()))  // sem número: a mais recente
        assertEquals(11L, out.getLong("execucao"))
        val job = out.getJSONArray("etapas").getJSONObject(0)
        assertEquals("falhou", job.getString("situacao"))
        assertEquals("Compilar", job.getJSONArray("passos_que_falharam").getString(0))
        val log = job.getString("erro_no_log")
        assertTrue(log, log.contains("Unresolved reference 'weight'"))
        assertTrue(log, log.contains("Tela.kt:42:13"))
        assertFalse("não devia trazer o log inteiro", log.contains("tarefa5 UP-TO-DATE"))
        assertFalse("tirou a data das linhas", log.contains("2026-12-30T04"))
        assertFalse("etapa pulada não lê log", out.getJSONArray("etapas").getJSONObject(1).has("erro_no_log"))
    }

    @Test fun trechoDoErroIgnoraZeroFalhasEUsaOFimQuandoNaoAchaErro() {
        val noisy = "Tests 1/9 completed. (0 skipped) (0 failed)\n" + (1..50).joinToString("\n") { "passo $it" } + "\nerror: deu ruim\n"
        val ex = errorExcerpt(noisy)
        assertFalse(ex, ex.contains("(0 failed)"))
        assertTrue(ex, ex.contains("error: deu ruim"))
        val clean = errorExcerpt((1..100).joinToString("\n") { "linha $it ok" })
        assertTrue(clean.contains("linha 100") && !clean.contains("linha 30\n"))
        assertTrue(errorExcerpt("x error ".repeat(5000), maxChars = 500).length <= 510)
    }

    @Test fun rodaDeNovoSoAsFalhasPorPadrao() {
        assertTrue(JSONObject(gh().rerun(JSONObject().put("execucao", 11))).optBoolean("ok"))
        assertEquals("/repos/o/r/actions/runs/11/rerun-failed-jobs", fake.rerunPath)
        gh().rerun(JSONObject().put("execucao", "11").put("so_falhas", false))
        assertEquals("/repos/o/r/actions/runs/11/rerun", fake.rerunPath)
        assertTrue(JSONObject(gh().rerun(JSONObject())).optString("erro").contains("execucao"))
    }

    @Test fun rodarDeNovoEsperaOSimEVerNaoPrecisa() {
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("github_rodar_de_novo", mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)))
        assertEquals(ToolNames.GITHUB_LER, ToolNames.groupOf("github_ver_actions"))
        assertEquals(ToolNames.GITHUB_LER, ToolNames.groupOf("github_ver_execucao"))
    }
}
