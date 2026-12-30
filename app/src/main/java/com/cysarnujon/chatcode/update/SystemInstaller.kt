package com.cysarnujon.chatcode.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Situação da última instalação, para a tela de Atualização mostrar. */
object InstallStatus {
    var code by mutableStateOf<Int?>(null)
    var message by mutableStateOf("")

    fun reset() { code = null; message = "" }
}

/**
 * Instala o APK direto pelo instalador do sistema (PackageInstaller), sem abrir
 * a escolha de app. Assim um gerenciador de arquivos marcado como "sempre" não atrapalha.
 */
object SystemInstaller {
    const val ACTION = "com.cysarnujon.chatcode.RESULTADO_INSTALACAO"

    fun install(context: Context, apk: File) {
        InstallStatus.reset()
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("chatcode.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallResultReceiver::class.java).setAction(ACTION)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    fun describe(status: Int, systemMessage: String?): String = when (status) {
        PackageInstaller.STATUS_SUCCESS -> "Atualização instalada."
        PackageInstaller.STATUS_PENDING_USER_ACTION -> "Confirme a instalação na janela do Android."
        PackageInstaller.STATUS_FAILURE_ABORTED -> "A instalação foi cancelada."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "O Android bloqueou a instalação. Permita instalar apps do ChatCode e tente de novo."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Conflito com o app instalado: a assinatura é diferente. Desinstale o ChatCode e instale esta versão pelo navegador uma vez."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Esta versão não é compatível com este aparelho."
        PackageInstaller.STATUS_FAILURE_INVALID -> "O arquivo baixado está com problema. Baixe de novo."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Falta espaço no aparelho para instalar."
        else -> "A instalação falhou."
    } + (systemMessage?.takeIf { it.isNotBlank() && status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_PENDING_USER_ACTION }
        ?.let { " (Android: $it)" } ?: "")
}

/** Recebe o resultado do instalador do sistema. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        InstallStatus.code = status
        InstallStatus.message = SystemInstaller.describe(status, msg)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_INTENT)
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
                    .onFailure { InstallStatus.message = "Não consegui abrir a confirmação do Android: ${it.message}" }
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(context, InstallStatus.message, Toast.LENGTH_LONG).show()
        }
    }
}
