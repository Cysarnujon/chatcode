package com.cysarnujon.chatcode.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.cysarnujon.chatcode.MainActivity
import com.cysarnujon.chatcode.R

/**
 * Mantém o app vivo enquanto o agente trabalha, com a notificação "ChatCode trabalhando".
 * Assim o Android não corta a internet nem fecha o app quando você sai dele ou desliga a tela.
 */
class AgentService : Service() {
    companion object {
        const val CHANNEL_WORK = "trabalhando"
        const val CHANNEL_DONE = "avisos_do_agente"
        const val WORK_ID = 4101
        const val DONE_ID = 4102
        private const val EXTRA_TEXT = "texto"
        @Volatile var running = false; private set

        private fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WORK, "Agente trabalhando", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Aparece enquanto um agente está respondendo"; setShowBadge(false)
            })
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Respostas e permissões", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Avisa quando a resposta fica pronta ou o agente precisa do seu Permitir"
            })
        }

        private fun openApp(ctx: Context) = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun workNotification(ctx: Context, text: String): Notification =
            Notification.Builder(ctx, CHANNEL_WORK)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("ChatCode trabalhando")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(ctx))
                .build()

        /** Começa o serviço (chame com o app aberto, quando a pessoa manda a mensagem). */
        fun start(ctx: Context, text: String) {
            channels(ctx)
            runCatching { ctx.startForegroundService(Intent(ctx, AgentService::class.java).putExtra(EXTRA_TEXT, text)) }
        }

        /** Troca o texto da notificação enquanto trabalha. */
        fun update(ctx: Context, text: String) {
            // Se o serviço parou no meio (o Android pode parar), tenta ligar de novo para o trabalho seguir.
            if (!running) { start(ctx, text); return }
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(WORK_ID, workNotification(ctx, text)) }
        }

        /** Aviso que chama atenção: resposta pronta, erro ou pedido de permissão. */
        fun alert(ctx: Context, title: String, text: String) {
            channels(ctx)
            val n = Notification.Builder(ctx, CHANNEL_DONE)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(DONE_ID, n) }
        }

        fun clearAlert(ctx: Context) = runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(DONE_ID) }

        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, AgentService::class.java)) } }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        val n = workNotification(this, intent?.getStringExtra(EXTRA_TEXT) ?: "Pensando…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(WORK_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(WORK_ID, n)
        running = true
        if (wakeLock?.isHeld != true) {
            // Com a tela desligada, o processador continua acordado para terminar a resposta (no máximo 1 hora).
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChatCode:agente").apply {
                setReferenceCounted(false); acquire(60 * 60 * 1000L)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        running = false
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }
}
