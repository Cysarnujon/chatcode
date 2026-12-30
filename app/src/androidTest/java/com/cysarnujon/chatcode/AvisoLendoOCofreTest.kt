package com.cysarnujon.chatcode

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cysarnujon.chatcode.core.ToolRecord
import com.cysarnujon.chatcode.ui.ToolRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A linha da ferramenta de notas mostra quanto do cofre já foi lido enquanto trabalha. */
@RunWith(AndroidJUnit4::class)
class AvisoLendoOCofreTest {
    @get:Rule val rule = createComposeRule()

    @Test fun mostraQuantasNotasJaForamLidas() {
        rule.setContent { ToolRow(ToolRecord("notas_buscar", "{\"busca\":\"juros\"}", "", "rodando"), "Lendo o cofre: 120 de 600 notas") }
        rule.onNodeWithTag("lendo_cofre", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Lendo o cofre: 120 de 600 notas", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun somePorqueATerminou() {
        rule.setContent { ToolRow(ToolRecord("notas_buscar", "{}", "{\"encontrados\":3}", "ok"), "Lendo o cofre: 600 de 600 notas") }
        rule.onNodeWithTag("lendo_cofre", useUnmergedTree = true).assertDoesNotExist()
    }
}
