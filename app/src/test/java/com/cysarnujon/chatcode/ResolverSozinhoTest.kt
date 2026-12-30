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

    @Test fun aoTrocarDeModeloContinuaSemRepetirMudanca() = runBlocking {
        var saves = 0
        val spec = ToolSpec("github_salvar_arquivo", "salva", schema()) { saves++; JSONObject().put("ok", true).toString() }
        server.enqueue(sse(call("1", "github_salvar_arquivo", JSONObject())))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        server.enqueue(sse(text("Salvei o arquivo.")))
        val switches = mutableListOf<String>()
        val (used, r) = runner.runWithFallback(
            listOf(AgentRunner.Candidate(endpoint(), "m1", "P"), AgentRunner.Candidate(endpoint(), "m2", "P")),
            "", listOf(HistoryItem("user", "salva")), listOf(spec), null,
            needsPermission = { false }, askPermission = { true }, onUpdate = {},
            onSwitch = { from, to, _ -> switches += "${from.model}->${to.model}" },
            isChange = { it == "github_salvar_arquivo" }
        )
        assertEquals(1, saves)
        assertEquals("m2", used.model)
        assertEquals(listOf("m1->m2"), switches)
        assertEquals("Salvei o arquivo.", r.text)
        assertEquals(listOf("ok"), r.tools.map { it.status })
        server.takeRequest(); server.takeRequest()
        val third = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("m2", third.getString("model"))
        val msgs = third.getJSONArray("messages")
        assertEquals("o segundo modelo recebe o resultado da mudança já feita", "tool", msgs.getJSONObject(msgs.length() - 1).getString("role"))
    }

    @Test fun conexaoCaiNoMeioERetomaDeOndeParou() = runBlocking {
        var saves = 0
        val spec = ToolSpec("salvar", "salva", schema()) { saves++; JSONObject().put("ok", true).toString() }
        val attempts = mutableListOf<Int>()
        val statuses = mutableListOf<String>()
        val r2 = AgentRunner(LlmClient()) { attempt, _, setStatus -> attempts += attempt; setStatus("Sem internet. Esperando a conexão voltar…"); true }
        server.enqueue(sse(call("1", "salvar", JSONObject())))
        // A resposta começa a chegar e a conexão cai no meio.
        server.enqueue(sse(text("Parte que "), text("vai sumir "), text("e não pode aparecer duas vezes. ".repeat(200)))
            .setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
        server.enqueue(sse(text("Pronto, salvei.")))
        val r = r2.run(endpoint(), "m", "", listOf(HistoryItem("user", "salva")), listOf(spec), null,
            needsPermission = { false }, askPermission = { true }, onUpdate = { if (it.status.isNotEmpty()) statuses += it.status })
        assertEquals(1, saves)
        assertEquals("Pronto, salvei.", r.text)
        assertEquals(listOf(1, 2), attempts)
        assertTrue(statuses.toString(), statuses.contains("Sem internet. Esperando a conexão voltar…"))
        assertEquals(4, server.requestCount)
        server.takeRequest(); server.takeRequest(); server.takeRequest()
        val last = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertEquals("tool", last.getJSONObject(last.length() - 1).getString("role"))
    }

    @Test fun desisteQuandoNaoDaParaReconectar() = runBlocking {
        val r2 = AgentRunner(LlmClient()) { attempt, _, _ -> attempt < 3 }
        repeat(3) { server.enqueue(MockResponse().setResponseCode(502).setBody("{}")) }
        try {
            r2.run(endpoint(), "m", "", listOf(HistoryItem("user", "oi")), emptyList(), null,
                needsPermission = { false }, askPermission = { true }, onUpdate = {})
            fail("devia desistir")
        } catch (e: ApiException) { assertEquals(502, e.code) }
        assertEquals(3, server.requestCount)
    }

    @Test fun instrucaoDeResolverEstaNoSistema() {
        val p = com.cysarnujon.chatcode.core.Toolkit.buildSystemPrompt(
            com.cysarnujon.chatcode.core.DEFAULT_AGENTS.first(), "", emptyList(), "agora", setOf("calculadora"), emptyList()
        )
        assertTrue(p.contains("Nunca repita a mesma chamada igual"))
    }
}
