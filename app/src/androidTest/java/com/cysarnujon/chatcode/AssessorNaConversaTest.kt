package com.cysarnujon.chatcode

import android.Manifest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cysarnujon.chatcode.core.AdvisorTools
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.PhoneTools
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.AndroidPhone
import com.cysarnujon.chatcode.data.FileAdvisorStore
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.time.LocalDate
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * O Assessor como o Fernando vai usar: 500 tarefas guardadas no celular, uma semana com 15 compromissos na agenda do Android,
 * escolhido no seletor de agentes, planejando o dia e criando e concluindo tarefas só depois do Permitir.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AssessorNaConversaTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null
    private val eventIds = mutableListOf<Long>()
    private val file get() = File(ctx.filesDir, "assessor.json")

    private fun log(msg: String) = android.util.Log.i("ChatCodeTeste", msg).also { println(msg) }
    private fun time(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }

    @Before fun setUp() {
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        for (p in listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            inst.uiAutomation.grantRuntimePermission(ctx.packageName, p)
        // 500 tarefas, como depois de meses de uso: prioridades, prazos passados e futuros, projetos e 150 já feitas.
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val arr = JSONArray()
        for (i in 1..500) {
            val due = if (i % 4 == 0) "" else today.plusDays((i % 60 - 20).toLong()).toString()
            arr.put(JSONObject().put("id", "t$i").put("titulo", "Tarefa $i").put("prioridade", listOf("alta", "media", "baixa")[i % 3]).put("prazo", due)
                .put("projeto", "Projeto ${i % 8}").put("notas", "").put("feita", i % 10 < 3).put("criada", now - i * 3_600_000L).put("feita_em", if (i % 10 < 3) now - i * 600_000L else 0))
        }
        FileAdvisorStore(file).save(JSONObject().put("tarefas", arr))
        val phone = PhoneTools({ AndroidPhone(ctx) })
        for (d in 0..4) for (h in listOf(9, 14, 17)) {
            val r = JSONObject(phone.addEvent(JSONObject().put("titulo", "Teste Assessor dia $d às $h").put("inicio", "${today.plusDays(d.toLong())}T${"%02d".format(h)}:00").put("duracao_minutos", 60)))
            assertTrue(r.toString(), r.optBoolean("ok")); eventIds += r.getLong("id")
        }
    }

    @After fun tearDown() {
        scenario?.close(); server?.shutdown()
        val phone = AndroidPhone(ctx)
        eventIds.forEach { phone.deleteEvent(it) }
        file.delete()
    }

    @Test fun ferramentasRapidasCom500TarefasEAgendaDeVerdade() {
        val tools = AdvisorTools(FileAdvisorStore(file), { AndroidPhone(ctx) })
        lateinit var day: JSONObject; lateinit var week: JSONObject; lateinit var review: JSONObject; lateinit var list: JSONObject
        val listMs = time { list = JSONObject(tools.list(JSONObject())) }
        val dayMs = time { day = JSONObject(tools.plan(JSONObject())) }
        val weekMs = time { week = JSONObject(tools.plan(JSONObject().put("periodo", "semana"))) }
        val reviewMs = time { review = JSONObject(tools.review(JSONObject())) }
        var created = ""
        val createMs = time { created = tools.create(JSONObject().put("titulo", "Nova tarefa").put("prioridade", "alta").put("prazo", "amanhã")) }
        log("Assessor com 500 tarefas no celular: listar $listMs ms, plano do dia $dayMs ms, plano da semana $weekMs ms, revisão $reviewMs ms, criar uma tarefa $createMs ms")
        assertEquals(350, list.getInt("total"))
        assertTrue(list.getJSONArray("tarefas").getJSONObject(0).getString("situacao").startsWith("atrasada"))
        val todays = (0 until day.getJSONArray("compromissos").length()).map { day.getJSONArray("compromissos").getJSONObject(it).getString("titulo") }
        assertTrue("compromissos de hoje: $todays", todays.containsAll(listOf("Teste Assessor dia 0 às 9", "Teste Assessor dia 0 às 14", "Teste Assessor dia 0 às 17")))
        assertTrue(day.toString().take(400), day.has("horarios_livres") && !day.has("aviso"))
        val weekTitles = week.getJSONArray("compromissos").toString()
        assertTrue(weekTitles.contains("Teste Assessor dia 0 às 9"))
        assertEquals(150, review.getJSONArray("feitas").length())
        assertTrue(JSONObject(created).optBoolean("ok"))
        for ((n, ms) in listOf("listar" to listMs, "dia" to dayMs, "semana" to weekMs, "revisão" to reviewMs, "criar" to createMs))
            assertTrue("$n demorou $ms ms", ms < 2000)
    }

    @Test fun conversaPlanejaCriaEConcluiSoDepoisDoPermitir() {
        val srv = MockWebServer().also { server = it; it.start() }
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"
        fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
        fun call(id: String, name: String, args: JSONObject) = sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", 0).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))))))))
        srv.enqueue(call("c1", "planejar", JSONObject()))
        srv.enqueue(call("c2", "tarefa_criar", JSONObject().put("titulo", "Revisar contrato do curso").put("prioridade", "alta").put("prazo", "amanhã")))
        srv.enqueue(call("c3", "tarefa_atualizar", JSONObject().put("id", "t7").put("situacao", "feita")))
        srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Seu dia está organizado."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("seletor_agente").performClick()
        rule.onNodeWithTag("agente:Assessor").performClick()
        rule.onNodeWithTag("campo_mensagem").performTextInput("Organize meu dia, crie a tarefa de revisar o contrato do curso e marque a tarefa 7 como feita")
        val t0 = System.currentTimeMillis()
        rule.onNode(hasContentDescription("Enviar")).performClick()

        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
        assertTrue(rule.onAllNodes(hasText("Tarefa: Revisar contrato do curso", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("ainda não podia criar", !file.readText().contains("Revisar contrato do curso"))
        rule.onNode(hasText("Permitir")).performClick()

        rule.waitUntil(60_000) { rule.onAllNodes(hasText("Tarefa: Tarefa 7", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodes(hasText("Situação: feita", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        val before = JSONObject(file.readText()).getJSONArray("tarefas")
        assertTrue("ainda não podia concluir", (0 until before.length()).map { before.getJSONObject(it) }.first { it.getString("id") == "t7" }.optBoolean("feita").not())
        rule.onNode(hasText("Permitir")).performClick()

        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        log("Conversa do Assessor (plano, criar e concluir com dois Permitir): ${System.currentTimeMillis() - t0} ms")
        for (t in listOf("planejar", "tarefa_criar", "tarefa_atualizar")) rule.onNodeWithTag("ferramenta:$t:ok", useUnmergedTree = true).assertExists()

        val tasks = JSONObject(file.readText()).getJSONArray("tarefas").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val novo = tasks.single { it.getString("titulo") == "Revisar contrato do curso" }
        assertEquals("alta", novo.getString("prioridade")); assertEquals(LocalDate.now().plusDays(1).toString(), novo.getString("prazo"))
        assertTrue(tasks.first { it.getString("id") == "t7" }.getBoolean("feita"))

        val first = JSONObject(srv.takeRequest().body.readUtf8()).getJSONArray("messages")
        val system = first.getJSONObject(0).getString("content")
        assertTrue(system.contains("Você é o assessor pessoal e conselheiro estratégico de Fernando."))
        assertTrue(system.contains("Tarefas do Assessor"))
        val second = srv.takeRequest().body.readUtf8()
        assertTrue("o plano devia levar a agenda de hoje: ${second.takeLast(1500)}", second.contains("Teste Assessor dia 0 às 14"))
        assertTrue(second.contains("tarefas_na_ordem"))
    }
}
