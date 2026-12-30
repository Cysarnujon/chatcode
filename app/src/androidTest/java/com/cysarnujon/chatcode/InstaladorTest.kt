package com.cysarnujon.chatcode

import android.content.pm.PackageInstaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cysarnujon.chatcode.update.InstallStatus
import com.cysarnujon.chatcode.update.SystemInstaller
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * O botão de atualizar instala pelo instalador do sistema, sem escolha de app:
 * a sessão de instalação abre a confirmação do Android (e não um gerenciador de arquivos).
 */
@RunWith(AndroidJUnit4::class)
class InstaladorTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun shell(cmd: String) {
        inst.uiAutomation.executeShellCommand(cmd).close()
    }

    @After fun fecharConfirmacao() {
        shell("input keyevent KEYCODE_BACK")
    }

    @Test fun instalaPeloInstaladorDoSistema() {
        val ctx = inst.targetContext
        // Como no celular depois de permitir "instalar apps desconhecidos" para o ChatCode.
        shell("appops set ${ctx.packageName} REQUEST_INSTALL_PACKAGES allow")
        Thread.sleep(500)
        assertTrue("sem permissão de instalar", ctx.packageManager.canRequestPackageInstalls())

        val apk = File(ctx.cacheDir, "atualizacoes").apply { mkdirs() }.let { File(it, "teste.apk") }
        File(ctx.applicationInfo.sourceDir).copyTo(apk, overwrite = true)

        inst.runOnMainSync { InstallStatus.reset() }
        SystemInstaller.install(ctx, apk)

        var code: Int? = null
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            inst.runOnMainSync { code = InstallStatus.code }
            if (code != null) break
            Thread.sleep(250)
        }
        val msg = InstallStatus.message
        assertTrue("o instalador não respondeu", code != null)
        assertTrue(
            "esperava a confirmação do Android ou sucesso, veio $code: $msg",
            code == PackageInstaller.STATUS_PENDING_USER_ACTION || code == PackageInstaller.STATUS_SUCCESS
        )
    }
}
