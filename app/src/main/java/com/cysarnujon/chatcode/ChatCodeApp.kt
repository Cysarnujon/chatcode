package com.cysarnujon.chatcode

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * A conversa fica guardada no app, e não na tela: se você sai do app ou fecha pelos recentes no meio de uma resposta,
 * o agente continua trabalhando (com o serviço em segundo plano) e a resposta aparece quando você volta.
 */
class ChatCodeApp : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    /**
     * Guardar a conversa aberta para a próxima tela: enquanto o agente trabalha, ou quando ele terminou com o app fora da tela
     * e você ainda não viu. Fora isso, abrir o app começa do jeito de sempre.
     */
    @Volatile var keepConversation = false

    /** Quantas telas do app estão à vista agora. */
    @Volatile var visibleScreens = 0
    val isVisible get() = visibleScreens > 0
}
