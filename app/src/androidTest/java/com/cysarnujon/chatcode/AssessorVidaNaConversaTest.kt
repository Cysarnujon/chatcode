package com.cysarnujon.chatcode

import android.Manifest
import android.app.NotificationManager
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
import com.cysarnujon.chatcode.core.AdvisorLife
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.AndroidPhone
import com.cysarnujon.chatcode.data.FileAdvisorStore
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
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
 * Metas, hábitos, contas e gastos como o Fernando vai usar: dois anos de gastos guardados no celular,
 * lembrete de conta que toca de verdade antes do vencimento, e a conversa com o Assessor pedindo o Permitir.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AssessorVidaNaConversaTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null
    private val file get() = File(ctx.filesDir, "assessor.json")

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }
    private fun log(msg: String) = android.util.Log.i("ChatCodeTeste", msg).also { println(msg) }
    private fun time(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }
    private fun o(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }

    @Before fun setUp() {
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        ctx.getSharedPreferences("lembretes", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        shell("appops set ${ctx.packageName} SCHEDULE_EXACT_ALARM allow")
        // Dois anos de gastos (5 por dia), 8 hábitos com um ano de marcações.
        val gastos = JSONArray()
        val cats = listOf("Mercado", "Transporte", "Lazer", "Saúde", "Casa", "Educação")
        val today = LocalDate.now()
        var d = today.minusYears(2)
        var n = 0
        while (d <= today) {
            repeat(5) { k ->
                n++
                gastos.put(o("id" to "g$n", "descricao" to "Gasto $n", "valor_centavos" to (1000L + (n * 37) % 20000), "categoria" to cats[(n + k) % cats.size], "data" to d.toString()))
            }
            d = d.plusDays(1)
        }
        val habitos = JSONArray((1..8).map { i ->
            o("id" to "h$i", "nome" to "Hábito $i", "frequencia" to "diario", "criado" to today.minusYears(1).toString(),
                "feitos" to JSONArray((0 until 365).filter { (it + i) % 4 != 0 }.map { today.minusDays(it.toLong()).toString() }))
        })
        FileAdvisorStore(file).save(o("gastos" to gastos, "habitos" to habitos))
    }

    @After fun tearDown() {
        scenario?.close(); server?.shutdown()
        val phone = AndroidPhone(ctx)
        phone.reminders().forEach { phone.deleteReminder(it.id) }
        file.delete()
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
    }

    @Test fun lembreteDaContaTocaDeVerdadeERapidoComDoisAnosDeDados() {
        val phone = AndroidPhone(ctx)
        val life = AdvisorLife(FileAdvisorStore(file), { phone })
        lateinit var sum: JSONObject; lateinit var habits: JSONObject
        val sumMs = time { sum = JSONObject(life.expenseSummary(JSONObject())) }
        val habitsMs = time { habits = JSONObject(life.listHabits(JSONObject())) }
        val expenseMs = time { life.addExpense(o("descricao" to "Padaria", "valor" to "12,50", "categoria" to "Mercado")) }

        // Conta que vence daqui a 2 dias, com aviso 2 dias antes, daqui a 2 minutos: o lembrete toca hoje.
        val ring = LocalTime.now().plusMinutes(2).withSecond(0).withNano(0)
        val due = LocalDate.now().plusDays(2)
        lateinit var created: JSONObject
        val billMs = time { created = JSONObject(life.saveBill(o("nome" to "Cartão de crédito", "valor" to "1.250,40", "vencimento" to due.toString(), "lembrar_dias_antes" to 2, "hora_do_lembrete" to ring.toString()))) }
        log("Assessor com dois anos de gastos no celular: resumo do mês $sumMs ms, hábitos $habitsMs ms, registrar gasto $expenseMs ms, conta com lembrete $billMs ms")
        assertTrue(created.toString(), created.getBoolean("ok"))
        assertTrue(sum.getInt("lancamentos") > 0)
        assertEquals(8, habits.getInt("total"))
        for ((name, ms) in listOf("resumo" to sumMs, "hábitos" to habitsMs, "gasto" to expenseMs, "conta" to billMs)) assertTrue("$name demorou $ms ms", ms < 2000)

        val text = "Conta: Cartão de crédito de R$ 1.250,40 vence em %02d/%02d/%d".format(due.dayOfMonth, due.monthValue, due.year)
        assertEquals(text, phone.reminders().single().text)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val until = System.currentTimeMillis() + 200_000
        var found = false
        while (System.currentTimeMillis() < until && !found) {
            found = nm.activeNotifications.any { it.notification.extras.getCharSequence("android.text")?.toString() == text }
            if (!found) Thread.sleep(2000)
        }
        assertTrue("o lembrete da conta não tocou", found)

        val paid = JSONObject(life.payBill(o("id" to created.getJSONObject("conta").getString("id"))))
        assertTrue(paid.toString(), paid.getBoolean("ok"))
        val next = phone.reminders().single()
        val nextDue = due.plusMonths(1)
        assertTrue("depois de pagar, o lembrete vai para o próximo mês: ${next.text}", next.text.contains("%02d/%02d".format(nextDue.dayOfMonth, nextDue.monthValue)))
    }

    @Test fun conversaCriaContaRegistraGastoEResumeSoDepoisDoPermitir() {
        val srv = MockWebServer().also { server = it; it.start() }
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"
        fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
        fun call(id: String, name: String, args: JSONObject) = sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", 0).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))))))))
        val due = LocalDate.now().plusDays(12)
        srv.enqueue(call("c1", "conta_salvar", o("nome" to "Internet", "valor" to "119,90", "vencimento" to due.toString(), "lembrar_dias_antes" to 3)))
        srv.enqueue(call("c2", "gasto_registrar", o("descricao" to "Almoço", "valor" to "42,00", "categoria" to "Alimentação")))
        srv.enqueue(call("c3", "gastos_resumo", JSONObject()))
        srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Conta e gasto anotados."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("seletor_agente").performClick()
        rule.onNodeWithTag("agente:Assessor").performClick()
        rule.onNodeWithTag("campo_mensagem").performTextInput("Anote a conta da internet de 119,90 e o almoço de 42 reais, e me mostre como estão os gastos")
        val t0 = System.currentTimeMillis()
        rule.onNode(hasContentDescription("Enviar")).performClick()

        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
        assertTrue(rule.onAllNodes(hasText("Conta: Internet", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodes(hasText("Lembrete no celular 3 dia(s) antes", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("ainda não podia criar", AndroidPhone(ctx).reminders().isEmpty() && !file.readText().contains("\"Internet\""))
        rule.onNode(hasText("Permitir")).performClick()

        rule.waitUntil(60_000) { rule.onAllNodes(hasText("Gasto: Almoço", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("ainda não podia registrar", !file.readText().contains("Almoço"))
        rule.onNode(hasText("Permitir")).performClick()

        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        log("Conversa do Assessor com conta, gasto e resumo (dois Permitir): ${System.currentTimeMillis() - t0} ms")
        for (t in listOf("conta_salvar", "gasto_registrar", "gastos_resumo")) rule.onNodeWithTag("ferramenta:$t:ok", useUnmergedTree = true).assertExists()

        val rem = AndroidPhone(ctx).reminders().single()
        val expected = due.minusDays(3).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("lembrete 3 dias antes, às 9h", expected, rem.at)
        assertTrue(file.readText().contains("Almoço"))
        repeat(3) { srv.takeRequest() }
        val fourth = srv.takeRequest().body.readUtf8()
        assertTrue("o resumo devia ir para o modelo: ${fourth.takeLast(800)}", fourth.contains("por_categoria") && fourth.contains("Alimenta"))
    }
}
