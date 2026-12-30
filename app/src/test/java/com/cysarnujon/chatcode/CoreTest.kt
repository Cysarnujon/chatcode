package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.AgentRunner
import com.cysarnujon.chatcode.core.ApiException
import com.cysarnujon.chatcode.core.BuiltinTools
import com.cysarnujon.chatcode.core.Calculator
import com.cysarnujon.chatcode.core.ChatMessage
import com.cysarnujon.chatcode.core.Codec
import com.cysarnujon.chatcode.core.Conversation
import com.cysarnujon.chatcode.core.DEFAULT_AGENTS
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Endpoint
import com.cysarnujon.chatcode.core.HistoryItem
import com.cysarnujon.chatcode.core.LlmClient
import com.cysarnujon.chatcode.core.ThinkSplitter
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.ToolRecord
import com.cysarnujon.chatcode.core.Toolkit
import com.cysarnujon.chatcode.core.planSteps
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Testes do núcleo, sem aparelho e sem internet (servidor falso). */
class CoreTest {
    private lateinit var server: MockWebServer
    private val client = LlmClient()

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun endpoint() = Endpoint(server.url("/v1").toString(), null)

    private fun sse(vararg events: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")

    private fun delta(content: String) =
        JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", content)))).toString()

    @Test fun normalizaUrl() {
        assertEquals("https://api.x.com/v1", LlmClient.normalizeBaseUrl("https://api.x.com/v1/chat/completions"))
        assertEquals("https://api.x.com/v1", LlmClient.normalizeBaseUrl(" api.x.com/v1/ "))
        assertEquals("http://192.168.0.10:11434/v1", LlmClient.normalizeBaseUrl("http://192.168.0.10:11434/v1/models"))
    }

    @Test fun leRespostaEmTempoReal() {
        server.enqueue(sse(delta("Olá"), delta(", tudo"), delta(" bem?")))
        val pieces = mutableListOf<String>()
        val r = client.complete(endpoint(), "m", JSONArray(), null, null, { pieces += it }, {})
        assertEquals("Olá, tudo bem?", r.text)
        assertEquals(3, pieces.size)
        val sent = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(true, sent.getBoolean("stream"))
        assertEquals("m", sent.getString("model"))
    }

    @Test fun naoMandaAuthorizationSemChave() {
        server.enqueue(sse(delta("ok")))
        client.complete(endpoint(), "m", JSONArray(), null, null, {}, {})
        assertEquals(null, server.takeRequest().getHeader("Authorization"))
        server.enqueue(sse(delta("ok")))
        client.complete(Endpoint(endpoint().baseUrl, "abc"), "m", JSONArray(), null, null, {}, {})
        assertEquals("Bearer abc", server.takeRequest().getHeader("Authorization"))
    }

    @Test fun respostaSemStream() {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"Resposta inteira"}}]}""")
        )
        val r = client.complete(endpoint(), "m", JSONArray(), null, null, {}, {})
        assertEquals("Resposta inteira", r.text)
    }

    @Test fun erroViraMensagemEmPortugues() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        try {
            client.complete(endpoint(), "m", JSONArray(), null, null, {}, {})
            throw AssertionError("deveria falhar")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
            assertTrue(LlmClient.friendlyError(e).contains("chave"))
        }
    }

    @Test fun separaPensamento() {
        val text = StringBuilder(); val thought = StringBuilder()
        val s = ThinkSplitter({ text.append(it) }, { thought.append(it) })
        listOf("<thi", "nk>pensando", " muito</th", "ink>\nResposta", " final").forEach { s.feed(it) }
        s.finish()
        assertEquals("Resposta final", text.toString())
        assertEquals("pensando muito", thought.toString())
    }

    @Test fun listaModelos() {
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"b-model"},{"id":"models/a-model"}]}"""))
        assertEquals(listOf("a-model", "b-model"), client.listModels(endpoint()))
    }

    @Test fun agenteUsaFerramentaEResponde() = runBlocking {
        val toolCall = JSONObject().put(
            "choices", JSONArray().put(
                JSONObject().put(
                    "delta", JSONObject().put(
                        "tool_calls", JSONArray().put(
                            JSONObject().put("index", 0).put("id", "c1")
                                .put("function", JSONObject().put("name", "calculadora").put("arguments", "{\"expressao\":"))
                        )
                    )
                )
            )
        ).toString()
        val toolCall2 = JSONObject().put(
            "choices", JSONArray().put(
                JSONObject().put(
                    "delta", JSONObject().put(
                        "tool_calls", JSONArray().put(
                            JSONObject().put("index", 0).put("function", JSONObject().put("arguments", "\"2+2*10\"}"))
                        )
                    )
                ).put("finish_reason", "tool_calls")
            )
        ).toString()
        server.enqueue(sse(toolCall, toolCall2))
        server.enqueue(sse(delta("O resultado é 22.")))

        val toolkit = Toolkit(BuiltinTools()) { "ok" }
        val specs = toolkit.specs(setOf("calculadora"), mapOf("calculadora" to ToolPolicy.LIBERADA), emptyList(), null)
        val runner = AgentRunner(client)
        val result = runner.run(
            endpoint(), "m", "sistema", listOf(HistoryItem("user", "quanto é 2+2*10?")), specs, null,
            needsPermission = { false }, askPermission = { true }, onUpdate = {}
        )
        assertEquals("O resultado é 22.", result.text)
        assertEquals(1, result.tools.size)
        assertEquals("ok", result.tools[0].status)
        assertTrue(result.tools[0].result.contains("22"))
        server.takeRequest()
        val second = JSONObject(server.takeRequest().body.readUtf8())
        val msgs = second.getJSONArray("messages")
        assertEquals("tool", msgs.getJSONObject(msgs.length() - 1).getString("role"))
        assertEquals("c1", msgs.getJSONObject(msgs.length() - 1).getString("tool_call_id"))
    }

    @Test fun agentePedePermissaoERecusa() = runBlocking {
        val call = JSONObject().put(
            "choices", JSONArray().put(
                JSONObject().put(
                    "delta", JSONObject().put(
                        "tool_calls", JSONArray().put(
                            JSONObject().put("index", 0).put("id", "c9")
                                .put("function", JSONObject().put("name", "salvar_memoria").put("arguments", "{\"fato\":\"gosta de café\"}"))
                        )
                    )
                )
            )
        ).toString()
        server.enqueue(sse(call))
        server.enqueue(sse(delta("Tudo bem, não guardei.")))
        var saved = false
        val toolkit = Toolkit(BuiltinTools()) { saved = true; "ok" }
        val specs = toolkit.specs(setOf("salvar_memoria"), mapOf("salvar_memoria" to ToolPolicy.PERGUNTAR), emptyList(), null)
        var asked = 0
        val result = AgentRunner(client).run(
            endpoint(), "m", "", listOf(HistoryItem("user", "lembra que gosto de café")), specs, null,
            needsPermission = { it == "salvar_memoria" }, askPermission = { asked++; false }, onUpdate = {}
        )
        assertEquals(1, asked)
        assertFalse(saved)
        assertEquals("recusada", result.tools[0].status)
    }

    @Test fun semFerramentasQuandoProvedorRecusa() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools are not supported"}}"""))
        server.enqueue(sse(delta("Sem ferramentas, mas respondi.")))
        val toolkit = Toolkit(BuiltinTools()) { "ok" }
        val specs = toolkit.specs(setOf("calculadora"), emptyMap(), emptyList(), null)
        val r = AgentRunner(client).run(
            endpoint(), "m", "", listOf(HistoryItem("user", "oi")), specs, null,
            needsPermission = { false }, askPermission = { true }, onUpdate = {}
        )
        assertEquals("Sem ferramentas, mas respondi.", r.text)
        server.takeRequest()
        assertFalse(JSONObject(server.takeRequest().body.readUtf8()).has("tools"))
    }

    @Test fun calculadora() {
        assertEquals("22", Calculator.format(Calculator.evaluate("2+2*10")))
        assertEquals("1.5", Calculator.format(Calculator.evaluate("3/2")))
        assertEquals("1234.56", Calculator.format(Calculator.evaluate("1.234,56")))
        assertEquals("2.5", Calculator.format(Calculator.evaluate("2,5")))
        assertEquals("1024", Calculator.format(Calculator.evaluate("2^10")))
        assertEquals("15", Calculator.format(Calculator.evaluate("10% * 150")))
        assertEquals("3", Calculator.format(Calculator.evaluate("raiz(9)")))
        assertEquals("-8", Calculator.format(Calculator.evaluate("-(4+4)")))
    }

    @Test fun guardaELeDados() {
        val conv = Conversation(
            title = "Teste", messages = listOf(
                ChatMessage(role = "user", text = "oi", imageDataUrl = "data:image/jpeg;base64,AAA"),
                ChatMessage(role = "assistant", text = "olá", tools = listOf(ToolRecord("calculadora", "{}", "{}", "ok")))
            )
        )
        val back = Codec.decodeConversations(Codec.encodeConversations(listOf(conv)))
        assertEquals(conv, back.single())
        assertEquals(DEFAULT_PROVIDERS, Codec.decodeProviders(Codec.encodeProviders(DEFAULT_PROVIDERS)))
        assertEquals(DEFAULT_AGENTS, Codec.decodeAgents(Codec.encodeAgents(DEFAULT_AGENTS)))
    }

    @Test fun leOPlano() {
        val args = """{"passos":[{"texto":"Pesquisar","feito":true},{"texto":"Resumir","feito":false}]}"""
        val steps = Toolkit.planSteps(listOf(ToolRecord("plano", args, "{}", "ok")))
        assertEquals(listOf("Pesquisar" to true, "Resumir" to false), steps)
    }

    @Test fun leResultadosDaBusca() {
        val html = """
            <div class="result"><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexemplo.com%2Fa&amp;rut=x">Título <b>A</b></a>
            <a class="result__snippet" href="x">Resumo da página A</a></div>
            <div class="result"><a rel="nofollow" class="result__a" href="https://exemplo.com/b">Título B</a></div>
        """.trimIndent()
        val r = BuiltinTools.parseDuckHtml(html, 5)
        assertEquals(2, r.size)
        assertEquals("https://exemplo.com/a", r[0].url)
        assertEquals("Título A", r[0].title)
        assertEquals("Resumo da página A", r[0].snippet)
    }

    @Test fun textoDaPagina() {
        val t = BuiltinTools.htmlToText("<html><head><title>x</title><script>var a=1;</script></head><body><h1>Oi</h1><p>Tudo &amp; nada</p></body></html>")
        assertEquals("Oi\nTudo & nada", t)
    }
}
