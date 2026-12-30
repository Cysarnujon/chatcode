package com.cysarnujon.chatcode

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Testes da interface num emulador de verdade: tela inicial, menu lateral,
 * aba Provedores, seletores de modelo e agente e uma conversa com o Kilo.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppUiTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun abrirLimpo() {
        // Cada teste começa como app recém-instalado.
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ctx.getSharedPreferences("chatcode", 0).edit().clear().commit()
        java.io.File(ctx.filesDir, "conversas.json").delete()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
    }

    @After
    fun fechar() = scenario.close()

    private fun voltar() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }


    /** Confere que o elemento aparece claro no fundo preto (não sumiu por estar preto). */
    private fun assertClaro(tag: String, minimo: Int = 20) {
        val img = rule.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().asAndroidBitmap()
        var claros = 0
        for (x in 0 until img.width) for (y in 0 until img.height) {
            val c = img.getPixel(x, y)
            val lum = (0.299 * android.graphics.Color.red(c) + 0.587 * android.graphics.Color.green(c) + 0.114 * android.graphics.Color.blue(c))
            if (lum > 170) claros++
        }
        org.junit.Assert.assertTrue("\"$tag\" está escuro demais ($claros pontos claros)", claros >= minimo)
    }

    @Test
    fun textosEIconesClarosNoFundoPreto() {
        assertClaro("titulo_provedor")
        assertClaro("abrir_menu")
        assertClaro("botao_anexar")
        assertClaro("botao_chamada")
        assertClaro("botao_microfone")
        assertClaro("boas_vindas")
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_provedores").performClick()
        assertClaro("titulo_pagina")
        assertClaro("nome_provedor:Kilo (sem chave)")
        assertClaro("nome_provedor:OVHcloud (sem chave)")
    }

    @Test
    fun telaInicialIgualAoPrint() {
        rule.onNodeWithTag("boas_vindas").assertIsDisplayed()
        rule.onNodeWithText("Olá! Vamos conversar?").assertIsDisplayed()
        rule.onNodeWithTag("titulo_provedor").assertTextEquals("Kilo (sem chave)")
        rule.onNodeWithTag("seletor_modelo").assertIsDisplayed()
        rule.onNodeWithTag("seletor_agente").assertIsDisplayed()
        rule.onNodeWithTag("cerebro").assertIsDisplayed()
        rule.onNodeWithText("Mensagem...").assertIsDisplayed()
    }

    @Test
    fun adicionarProvedorPelaAbaLateralEConversar() {
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_provedores").performClick()
        rule.onNodeWithTag("titulo_pagina").assertTextEquals("Provedores")
        rule.onNodeWithTag("adicionar_provedor").performClick()
        rule.onNodeWithTag("campo_nome").performTextInput("Provedor Teste")
        rule.onNodeWithTag("campo_url").performTextInput("https://ai-gateway.kilo.ai/api/v1")
        rule.onNodeWithTag("campo_modelos").performTextInput("kilo-auto/free")
        rule.onNodeWithTag("salvar_provedor").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("provedor:Provedor Teste").performScrollTo().assertIsDisplayed()

        // Volta para a tela inicial e escolhe o modelo do provedor novo no seletor.
        voltar()
        rule.onNodeWithTag("seletor_modelo").performClick()
        rule.onNodeWithTag("modelo:Provedor Teste:kilo-auto/free").performClick()
        rule.onNodeWithTag("titulo_provedor").assertTextEquals("Provedor Teste")

        // Conversa de verdade pela internet com o provedor novo.
        rule.onNodeWithTag("campo_mensagem").performTextInput("Responda só com a palavra: funcionando")
        rule.onNode(hasContentDescription("Enviar")).performClick()
        rule.waitUntilAtLeastOneExists(
            hasTestTag("resposta_assistente").or(hasTestTag("resposta_erro")), timeoutMillis = 150_000
        )
        rule.onNodeWithTag("resposta_assistente").assertExists()
        assertClaro("nome_agente")
    }

    @Test
    fun escolherVozDoGoogle() {
        rule.onNodeWithTag("abrir_menu").performClick()
        rule.onNodeWithTag("menu_voz").performClick()
        rule.onNodeWithTag("titulo_pagina").assertTextEquals("Voz")
        rule.onNodeWithTag("motor_google").performClick()
        rule.onNodeWithTag("voz:Kore").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("voz:Puck").performScrollTo().performClick()
        assertClaro("voz:Puck")
        rule.onNodeWithTag("motor_aparelho").performScrollTo().performClick()
        rule.onNodeWithTag("voz:padrao").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun trocarDeAgente() {
        rule.onNodeWithTag("seletor_agente").performClick()
        rule.onNodeWithTag("agente:Código").performClick()
        rule.onNodeWithText("Código").assertIsDisplayed()
    }

    @Test
    fun paginasDoMenuAbrem() {
        for ((tag, title) in listOf(
            "menu_agentes" to "Agentes", "menu_ferramentas" to "Ferramentas",
            "menu_cerebro" to "Cérebro", "menu_atualizacao" to "Atualização",
            "menu_voz" to "Voz", "menu_github" to "GitHub"
        )) {
            rule.onNodeWithTag("abrir_menu").performClick()
            rule.onNodeWithTag(tag).performClick()
            rule.onNodeWithTag("titulo_pagina").assertTextEquals(title)
            voltar()
        }
        rule.onNodeWithTag("boas_vindas").assertIsDisplayed()
    }
}
