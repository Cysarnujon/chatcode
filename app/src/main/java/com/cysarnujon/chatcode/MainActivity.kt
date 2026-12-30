package com.cysarnujon.chatcode

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.cysarnujon.chatcode.data.AgentService
import com.cysarnujon.chatcode.ui.ChatApp
import com.cysarnujon.chatcode.ui.ChatCodeTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as ChatCodeApp
    // A conversa vive no app, não na tela: continua mesmo se a tela fechar no meio de uma resposta.
    private val vm: ChatViewModel by lazy {
        ViewModelProvider(app, ViewModelProvider.AndroidViewModelFactory.getInstance(application))[ChatViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK)
        )
        super.onCreate(savedInstanceState)
        // Abrindo o app de novo sem nada rodando nem resposta nova: começa do zero, como antes.
        if (savedInstanceState == null && !app.keepConversation) app.viewModelStore.clear()
        val shared = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)
        setContent {
            ChatCodeTheme {
                ChatApp(vm, shared)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.visibleScreens++
        app.keepConversation = vm.sending
        AgentService.clearAlert(this)
    }

    override fun onStop() {
        app.visibleScreens = (app.visibleScreens - 1).coerceAtLeast(0)
        super.onStop()
    }

}
