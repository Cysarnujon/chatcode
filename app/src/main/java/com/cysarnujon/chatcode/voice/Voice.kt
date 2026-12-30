package com.cysarnujon.chatcode.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Reconhecimento de fala (ditado) em português. Use na thread principal. */
class SpeechInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onReady: () -> Unit = {}
    ) {
        stop()
        if (!available) { onError("Este aparelho não tem reconhecimento de voz."); return }
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = onReady()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.let { if (it.isNotBlank()) onPartial(it) }
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                onResult(text)
            }
            override fun onError(error: Int) {
                onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Não ouvi nada."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta permissão do microfone."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Sem internet para reconhecer a voz."
                        SpeechRecognizer.ERROR_AUDIO -> "Problema no microfone."
                        else -> "Não consegui ouvir (erro $error)."
                    }
                )
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        r.startListening(intent)
    }

    fun stop() {
        recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }
        recognizer = null
    }
}

/** Leitura em voz alta das respostas. */
class Speaker(context: Context) {
    private var ready = false
    private var queued: Pair<String, () -> Unit>? = null
    private var onDone: (() -> Unit)? = null
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                runCatching { tts.language = Locale("pt", "BR") }
                queued?.let { (t, d) -> queued = null; speak(t, d) }
            }
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == "fim") onDone?.invoke() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { if (utteranceId == "fim") onDone?.invoke() }
        })
    }

    /** Fala o texto (sem marcações) e chama [done] ao terminar. */
    fun speak(text: String, done: () -> Unit = {}) {
        if (!ready) { queued = text to done; return }
        onDone = done
        val clean = cleanForSpeech(text)
        val chunks = clean.chunked(3500)
        chunks.forEachIndexed { i, c ->
            val id = if (i == chunks.lastIndex) "fim" else "parte$i"
            tts.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
        if (chunks.isEmpty()) done()
    }

    /** Escolhe a voz pelo nome (vazio = padrão em português) e a velocidade. */
    fun configure(voiceName: String, rate: Float) {
        if (!ready) return
        runCatching {
            val v = if (voiceName.isBlank()) null else tts.voices?.firstOrNull { it.name == voiceName }
            if (v != null) tts.voice = v else tts.language = Locale("pt", "BR")
        }
        runCatching { tts.setSpeechRate(rate) }
    }

    /** Vozes em português instaladas no aparelho: nome técnico e descrição. */
    fun portugueseVoices(): List<Pair<String, String>> = runCatching {
        tts.voices.orEmpty()
            .filter { it.locale.language == "pt" && !it.features.contains("notInstalled") }
            .sortedWith(compareBy({ it.locale.country != "BR" }, { it.isNetworkConnectionRequired }, { it.name }))
            .mapIndexed { i, v ->
                val country = if (v.locale.country == "BR") "Brasil" else if (v.locale.country == "PT") "Portugal" else v.locale.country
                val kind = if (v.isNetworkConnectionRequired) "precisa de internet" else "funciona sem internet"
                v.name to "Voz ${i + 1} · $country · $kind"
            }
    }.getOrDefault(emptyList())

    val isReady: Boolean get() = ready

    fun stop() { onDone = null; runCatching { tts.stop() } }
    fun shutdown() { runCatching { tts.stop(); tts.shutdown() } }

    companion object {
        fun cleanForSpeech(text: String): String = text
            .replace(Regex("```[\\s\\S]*?```"), " (trecho de código) ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
            .replace(Regex("[*_#>|]+"), " ")
            .replace(Regex("https?://\\S+"), " link ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
