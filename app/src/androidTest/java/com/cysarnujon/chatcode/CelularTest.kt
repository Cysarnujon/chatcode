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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.PhoneTools
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.AndroidPhone
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.time.LocalDateTime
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

/** Lembretes com notificação de verdade, agenda do Android e o pedido de permissão na conversa. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CelularTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    @Before fun setUp() {
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        for (p in listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            inst.uiAutomation.grantRuntimePermission(ctx.packageName, p)
        shell("appops set ${ctx.packageName} SCHEDULE_EXACT_ALARM allow")
    }

    @After fun tearDown() { scenario?.close(); server?.shutdown() }

    @Test fun lembreteTocaComNotificacao() {
        val phone = AndroidPhone(ctx)
        val at = LocalDateTime.now().plusSeconds(70).withNano(0)
        val o = JSONObject(PhoneTools({ phone }).createReminder(JSONObject().put("texto", "Beber água agora").put("quando", at.withSecond(0).plusMinutes(0).toString())))
        // O minuto pode já ter começado; marca para o próximo minuto cheio se precisar.
        assertTrue(o.toString(), o.optBoolean("ok"))
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val until = System.currentTimeMillis() + 150_000
        var found = false
        while (System.currentTimeMillis() < until && !found) {
            found = nm.activeNotifications.any { it.notification.extras.getCharSequence("android.text")?.toString() == "Beber água agora" }
            if (!found) Thread.sleep(2000)
        }
        assertTrue("a notificação do lembrete não apareceu", found)
        assertTrue("lembrete de uma vez sai da lista depois de tocar", phone.reminders().none { it.text == "Beber água agora" })
    }

    @Test fun agendaDoAndroidCriaLeEApaga() {
        val tools = PhoneTools({ AndroidPhone(ctx) })
        val day = java.time.LocalDate.now().plusDays(2)
        val c = JSONObject(tools.addEvent(JSONObject().put("titulo", "Reunião ChatCode teste").put("inicio", "${day}T15:00").put("lembrar_minutos_antes", 30)))
        assertTrue(c.toString(), c.optBoolean("ok"))
        val v = JSONObject(tools.listEvents(JSONObject().put("dias", 5)))
        val list = v.getJSONArray("compromissos")
        val mine = (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.getString("titulo") == "Reunião ChatCode teste" }
        assertTrue(v.toString(), mine != null)
        assertTrue(mine!!.getString("inicio").contains("15:00"))
        assertEquals("Reunião ChatCode teste", JSONObject(tools.deleteEvent(JSONObject().put("id", c.getLong("id")))).getString("apagado"))
    }

    @Test fun agenteCriaLembreteSoDepoisDoSimEAbaCelularMostra() {
        val srv = MockWebServer().also { server = it; it.start() }
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"; store.activeAgentId = "principal"
        val tomorrow = java.time.LocalDate.now().plusDays(1)
        fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
        srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
            JSONObject().put("index", 0).put("id", "c1").put("function", JSONObject().put("name", "lembrete_criar")
                .put("arguments", JSONObject().put("texto", "Ligar para o banco").put("quando", "${tomorrow}T09:00").toString()))
        )))))))
        srv.enqueue(sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Lembrete marcado."))))))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Me lembre amanhã às 9 de ligar para o banco")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 60_000)
        assertTrue(rule.onAllNodes(hasText("Lembrete: Ligar para o banco", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("ainda não podia criar", AndroidPhone(ctx).reminders().isEmpty())
        rule.onNode(hasText("Permitir")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 60_000)
        rule.onNodeWithTag("ferramenta:lembrete_criar:ok", useUnmergedTree = true).assertExists()
        assertEquals("Ligar para o banco", AndroidPhone(ctx).reminders().single().text)

        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_celular").performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("lembrete:Ligar para o banco"), 10_000)
        rule.onNodeWithTag("estado_agenda").assertExists()
        // A aba tem mais seções agora (Contatos): rola até o lembrete antes de tocar em apagar.
        rule.onNodeWithTag("lembrete:Ligar para o banco").performScrollTo()
        rule.onNode(hasContentDescription("Apagar o lembrete Ligar para o banco")).performScrollTo().performClick()
        rule.waitUntil(10_000) { AndroidPhone(ctx).reminders().isEmpty() }
    }
}
