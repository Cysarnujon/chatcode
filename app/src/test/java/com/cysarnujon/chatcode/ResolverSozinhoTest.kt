package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.AgentRunner
import com.cysarnujon.chatcode.core.ApiException
import com.cysarnujon.chatcode.core.Endpoint
import com.cysarnujon.chatcode.core.HistoryItem
import com.cysarnujon.chatcode.core.LlmClient
import com.cysarnujon.chatcode.core.ToolSpec
import com.cysarnujon.chatcode.core.schema
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Falhas simuladas: o agente deve ler o erro e tentar outro caminho, sem repetir igual. */
class ResolverSozinhoTest {
    private lateinit var server: MockWebServer
    private val runner = AgentRunner(LlmClient())

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun endpoint() = Endpoint(server.url("/v1").toString(), null)
    private fun sse(vararg e: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(e.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
    private fun call(id: String, name: String, args: JSONObject) = JSONObject().put("choices", JSONArray().put(
        JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", 0).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))
        )))
    )).toString()
    private fun text(t: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", t)))).toString()

    @Test fun naoRepeteAMesmaChamadaQueFalhou() = runBlocking {
        var runs = 0
        val spec = ToolSpec("ler", "lê", schema(Triple("caminho", "string", "c"))) { a ->
            runs++
            if (a.optString("caminho") == "errado.txt") JSONObject().put("erro", "Não achei (404)").toString()
            else JSONObject().put("conteudo", "achei").toString()
        }
        val args = JSONObject().put("caminho", "errado.txt")
        server.enqueue(sse(call("1", "ler", args)))
        server.enqueue(sse(call("2", "ler", args)))                                  // tenta igual de novo
        server.enqueue(sse(call("3", "ler", JSONObject().put("caminho", "certo.txt")))) // muda o caminho
        server.enqueue(sse(text("Resolvi: o arquivo certo é certo.txt.")))
        val r = runner.run(endpoint(), "m", "", listOf(HistoryItem("user", "leia")), listOf(spec), null,
            needsPermission = { false }, askPermission = { true }, onUpdate = {})
        assertEquals(2, runs) // a repetição igual não rodou de novo
        assertEquals(listOf("erro", "erro", "ok"), r.tools.map { it.status })
        assertTrue(r.tools[1].result.contains("já tentou exatamente"))
        assertEquals("Resolvi: o arquivo certo é certo.txt.", r.text)

        server.takeRequest()
        val second = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        val toolMsg = second.getJSONObject(second.length() - 1).getString("content")
        assertTrue("o erro volta ao modelo com orientação: $toolMsg", toolMsg.contains("dica") && toolMsg.contains("404"))
    }

    @Test fun trocaDeModeloQuandoOProvedorFalha() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limit"}}"""))
        server.enqueue(sse(text("Respondi com o segundo modelo.")))
        val switches = mutableListOf<String>()
        val (used, r) = runner.runWithFallback(
            listOf(AgentRunner.Candidate(endpoint(), "m1", "P"), AgentRunner.Candidate(endpoint(), "m2", "P")),
            "", listOf(HistoryItem("user", "oi")), emptyList(), null,
            needsPermission = { false }, askPermission = { true }, onUpdate = {},
            onSwitch = { from, to, _ -> switches += "${from.model}->${to.model}" }
        )
        assertEquals("m2", used.model)
        assertEquals(listOf("m1->m2"), switches)
        assertEquals("Respondi com o segundo modelo.", r.text)
        server.takeRequest()
        assertEquals("m2", JSONObject(server.takeRequest().body.readUtf8()).getString("model"))
    }

    @Test fun naoTrocaDeModeloComChaveRecusada() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        try {
            runner.runWithFallback(
                listOf(AgentRunner.Candidate(endpoint(), "m1", "P"), AgentRunner.Candidate(endpoint(), "m2", "P")),
                "", listOf(HistoryItem("user", "oi")), emptyList(), null,
                needsPermission = { false }, askPermission = { true }, onUpdate = {}, onSwitch = { _, _, _ -> fail("não devia trocar") }
            )
            fail("devia falhar")
        } catch (e: ApiException) { assertEquals(401, e.code) }
    }

    @Test fun naoRepeteMudancaAprovadaAoTrocarDeModelo() = runBlocking {
        var saves = 0
        val spec = ToolSpec("github_salvar_arquivo", "salva", schema()) { saves++; JSONObject().put("ok", true).toString() }
        server.enqueue(sse(call("1", "github_salvar_arquivo", JSONObject())))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        try {
            runner.runWithFallback(
                listOf(AgentRunner.Candidate(endpoint(), "m1", "P"), AgentRunner.Candidate(endpoint(), "m2", "P")),
                "", listOf(HistoryItem("user", "salva")), listOf(spec), null,
                needsPermission = { false }, askPermission = { true }, onUpdate = {},
                onSwitch = { _, _, _ -> fail("não devia trocar depois de uma mudança") },
                isChange = { it == "github_salvar_arquivo" }
            )
            fail("devia falhar")
        } catch (e: ApiException) { assertEquals(500, e.code) }
        assertEquals(1, saves)
    }

    @Test fun instrucaoDeResolverEstaNoSistema() {
        val p = com.cysarnujon.chatcode.core.Toolkit.buildSystemPrompt(
            com.cysarnujon.chatcode.core.DEFAULT_AGENTS.first(), "", emptyList(), "agora", setOf("calculadora"), emptyList()
        )
        assertTrue(p.contains("Nunca repita a mesma chamada igual"))
    }
}
