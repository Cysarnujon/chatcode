package com.cysarnujon.chatcode

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.data.AgentService
import com.cysarnujon.chatcode.data.NetworkWaiter
import com.cysarnujon.chatcode.data.Store
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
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
 * O agente continua trabalhando com o app fora da tela: depois de apertar Início, com a tela desligada,
 * com o app fechado pelos recentes e com a internet cortada no meio (modo avião), sem repetir o que já fez.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SegundoPlanoTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private val device get() = UiDevice.getInstance(inst)
    private var scenario: ActivityScenario<MainActivity>? = null
    private var server: MockWebServer? = null

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }
    private fun log(msg: String) = android.util.Log.i("ChatCodeTeste", msg).also { println(msg) }
    private fun sse(o: JSONObject) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $o\n\ndata: [DONE]\n\n")
    private fun call(id: String, name: String, args: JSONObject) = sse(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("tool_calls", JSONArray().put(
        JSONObject().put("index", 0).put("id", id).put("function", JSONObject().put("name", name).put("arguments", args.toString()))))))))
    private fun text(t: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", t))))
    private fun notifications() = ctx.getSystemService(NotificationManager::class.java).activeNotifications.toList()
    private fun savedText() = runCatching { File(ctx.filesDir, "conversas.json").readText() }.getOrDefault("")

    /** Corta a internet de verdade: modo avião e também Wi-Fi e dados (o Wi-Fi pode voltar sozinho no modo avião). */
    private fun networkOff() { shell("cmd connectivity airplane-mode enable"); shell("svc wifi disable"); shell("svc data disable") }
    private fun networkOn() { shell("svc wifi enable"); shell("svc data enable"); shell("cmd connectivity airplane-mode disable") }

    @Before fun setUp() {
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        File(ctx.filesDir, "conversas.json").delete()
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val srv = MockWebServer().also { server = it; it.start() }
        val store = Store(ctx)
        val fake = Provider("teste_local", "Modelo de teste", srv.url("/v1").toString().trimEnd('/'), listOf("falso"))
        store.saveProviders(DEFAULT_PROVIDERS + fake)
        store.activeProviderId = fake.id; store.activeModel = "falso"; store.activeAgentId = "principal"
    }

    @After fun tearDown() {
        networkOn()
        shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard")
        scenario?.close(); server?.shutdown()
        runBlocking { NetworkWaiter(ctx).awaitOnline(60_000) }
        (ctx.applicationContext as ChatCodeApp).viewModelStore.clear()
    }

    @Test fun continuaComTelaDesligadaEFechadoPelosRecentes() {
        val srv = server!!
        srv.enqueue(call("c1", "calculadora", JSONObject().put("expressao", "1500*1.12")))
        // O provedor demora 25 s para responder: dá tempo de sair do app, desligar a tela e fechar pelos recentes.
        srv.enqueue(sse(text("Terminei em segundo plano: 1680.")).setHeadersDelay(25, TimeUnit.SECONDS))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Quanto é 1500 vezes 1,12?")
        val t0 = System.currentTimeMillis()
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntil(30_000) { rule.onAllNodesWithTag("ferramenta:calculadora:ok", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        device.pressHome()
        shell("input keyevent KEYCODE_SLEEP")
        Thread.sleep(2000)
        val work = notifications().firstOrNull { it.id == AgentService.WORK_ID }
        assertTrue("devia mostrar a notificação ChatCode trabalhando: ${notifications().map { it.id }}", work != null)
        log("Notificação enquanto trabalha: " + work!!.notification.extras.getCharSequence("android.title") + " / " + work.notification.extras.getCharSequence("android.text"))
        val services = shell("dumpsys activity services ${ctx.packageName}")
        assertTrue("o serviço devia estar em primeiro plano: ${services.take(1500)}", services.contains("isForeground=true"))

        // Fecha pelos recentes (o mesmo que arrastar o app para fora).
        ctx.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        scenario = null
        val until = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < until && !savedText().contains("Terminei em segundo plano")) Thread.sleep(1000)
        log("Resposta com tela desligada e app fechado pelos recentes: ${System.currentTimeMillis() - t0} ms")
        assertTrue("a resposta devia terminar e ser guardada com o app fechado", savedText().contains("Terminei em segundo plano: 1680."))
        Thread.sleep(1500)
        assertTrue("a notificação de trabalho devia sumir", notifications().none { it.id == AgentService.WORK_ID })
        val done = notifications().firstOrNull { it.id == AgentService.DONE_ID }
        assertTrue("devia avisar que respondeu: ${notifications().map { it.id }}", done != null)
        assertTrue(done!!.notification.extras.getCharSequence("android.text").toString().contains("Terminei em segundo plano"))

        shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(15_000) { rule.onAllNodes(hasText("Terminei em segundo plano: 1680.", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("abrir o app limpa o aviso", notifications().none { it.id == AgentService.DONE_ID })
    }

    @Test fun internetCaiNoMeioERetomaSemRepetir() {
        val srv = server!!
        srv.enqueue(call("c1", "salvar_memoria", JSONObject().put("fato", "Prefere respostas curtas")))
        // A resposta começa e a conexão cai no meio.
        srv.enqueue(sse(text("Esta parte some quando a conexão cai. ".repeat(300))).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        srv.enqueue(sse(text("Guardei: você prefere respostas curtas.")))

        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onNodeWithTag("campo_mensagem").performTextInput("Lembre que prefiro respostas curtas")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("pedido_permissao"), 30_000)
        // Corta a internet de verdade (modo avião) antes de continuar.
        networkOff()
        rule.waitUntil(20_000) { !NetworkWaiter(ctx).isOnline() }
        Thread.sleep(3000)
        assertTrue("a internet devia continuar cortada", !NetworkWaiter(ctx).isOnline())
        rule.onNode(hasText("Permitir")).performClick()

        rule.waitUntil(30_000) { rule.onAllNodes(hasText("Sem internet", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val requestsWhileOffline = srv.requestCount
        Thread.sleep(8000)
        assertEquals("sem internet não devia ficar tentando", requestsWhileOffline, srv.requestCount)
        val note = notifications().firstOrNull { it.id == AgentService.WORK_ID }?.notification?.extras?.getCharSequence("android.text")?.toString()
        log("Notificação sem internet: $note")
        if (note?.contains("Sem internet") != true) {
            log("Serviço: " + shell("dumpsys activity services ${ctx.packageName}").take(2500))
            log("Notificações do app: " + notifications().map { it.id.toString() + "=" + it.notification.extras.getCharSequence("android.text") })
        }
        assertTrue("a notificação devia dizer que espera a internet: $note (serviço rodando: ${AgentService.running})", note?.contains("Sem internet") == true)

        val back = System.currentTimeMillis()
        networkOn()
        rule.waitUntilAtLeastOneExists(hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), 120_000)
        log("Retomou ${System.currentTimeMillis() - back} ms depois de a internet voltar")
        rule.onNode(hasText("Guardei: você prefere respostas curtas.", substring = true), useUnmergedTree = true).assertExists()
        assertTrue("o pedaço que caiu não pode aparecer", rule.onAllNodes(hasText("Esta parte some", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertEquals("a memória devia ser salva uma vez só", 1, Store(ctx).loadMemory().count { it.text == "Prefere respostas curtas" })
        assertEquals(3, srv.requestCount)
        srv.takeRequest(); srv.takeRequest()
        val last = JSONObject(srv.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertEquals("a nova tentativa leva o resultado da ferramenta, sem pedir de novo", "tool", last.getJSONObject(last.length() - 1).getString("role"))
    }
}
