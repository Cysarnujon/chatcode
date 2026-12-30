package com.cysarnujon.chatcode.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import com.cysarnujon.chatcode.core.GeminiVoices
import com.cysarnujon.chatcode.core.LlmClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** O que a voz precisa saber na hora de falar. */
data class VoiceSettings(
    val engine: String,        // "google" ou "aparelho"
    val googleVoice: String,
    val googleKey: String?,
    val deviceVoice: String,
    val rate: Float
)

/**
 * Fala as respostas com a voz escolhida: vozes do Google (Gemini, camada grátis)
 * ou a voz do aparelho. Se o Google falhar, cai na voz do aparelho e avisa uma vez.
 */
class VoiceOut(context: Context, private val onNotice: (String) -> Unit = {}) {
    val device = Speaker(context)
    private val google = GeminiVoices()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private var job: Job? = null
    @Volatile private var track: AudioTrack? = null
    private var warned = false

    fun speak(text: String, settings: VoiceSettings, done: () -> Unit = {}) {
        stop()
        val clean = Speaker.cleanForSpeech(text)
        if (clean.isBlank()) { done(); return }
        if (settings.engine == "google" && !settings.googleKey.isNullOrBlank()) {
            job = scope.launch {
                try {
                    playGoogle(clean, settings)
                    done()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!warned) {
                        warned = true
                        onNotice("Voz do Google falhou (${LlmClient.friendlyError(e)}). Usei a voz do aparelho.")
                    }
                    speakDevice(clean, settings, done)
                }
            }
        } else {
            if (settings.engine == "google" && !warned) {
                warned = true
                onNotice("Para as vozes do Google, cole a chave grátis do Gemini em Voz. Usei a voz do aparelho.")
            }
            speakDevice(clean, settings, done)
        }
    }

    private fun speakDevice(text: String, s: VoiceSettings, done: () -> Unit) {
        device.configure(s.deviceVoice, s.rate)
        device.speak(text) { main.post(done) }
    }

    /** Toca um exemplo da voz (para escolher). */
    fun preview(settings: VoiceSettings, done: () -> Unit = {}) =
        speak("Olá! Eu sou a voz que vai ler as respostas do ChatCode.", settings, done)

    private suspend fun playGoogle(text: String, s: VoiceSettings) {
        val key = s.googleKey ?: return
        val chunks = GeminiVoices.splitForSpeech(text)
        if (chunks.isEmpty()) return
        // Busca o próximo pedaço enquanto o atual toca.
        coroutineScope {
            var next: Deferred<ByteArray> = async(Dispatchers.IO) { google.synthesize(key, chunks[0], s.googleVoice) }
            for (i in chunks.indices) {
                val pcm = next.await()
                if (i + 1 < chunks.size) {
                    val c = chunks[i + 1]
                    next = async(Dispatchers.IO) { google.synthesize(key, c, s.googleVoice) }
                }
                playPcm(pcm, s.rate)
            }
        }
    }

    private suspend fun playPcm(pcm: ByteArray, rate: Float) = withContext(Dispatchers.IO) {
        val minBuf = AudioTrack.getMinBufferSize(
            GeminiVoices.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(GeminiVoices.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(maxOf(minBuf * 4, 32768))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        try {
            if (rate != 1f) runCatching { t.playbackParams = PlaybackParams().setSpeed(rate) }
            t.play()
            var offset = 0
            while (offset < pcm.size && isActive) {
                val n = t.write(pcm, offset, minOf(8192, pcm.size - offset))
                if (n <= 0) break
                offset += n
            }
            val frames = pcm.size / 2
            while (isActive && t.playbackHeadPosition < frames) delay(40)
        } finally {
            runCatching { t.stop() }
            runCatching { t.release() }
            if (track === t) track = null
        }
    }

    fun stop() {
        job?.cancel(); job = null
        track?.let { runCatching { it.pause(); it.flush() } }
        device.stop()
    }

    fun shutdown() {
        stop()
        scope.cancel()
        device.shutdown()
    }
}
