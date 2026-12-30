package com.cysarnujon.chatcode.core

import java.io.IOException
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Vozes do Google pela API do Gemini (camada grátis do AI Studio, sem cartão).
 * Devolve áudio PCM 16 bits, mono, 24 kHz.
 */
class GeminiVoices(
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta"
) {
    companion object {
        const val SAMPLE_RATE = 24000
        val MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts", "gemini-2.5-flash-preview-tts")

        /** Nome da voz na API e como ela soa. */
        val VOICES: List<Pair<String, String>> = listOf(
            "Kore" to "Firme", "Puck" to "Animada", "Charon" to "Informativa", "Fenrir" to "Empolgada",
            "Leda" to "Jovem", "Aoede" to "Leve", "Zephyr" to "Brilhante", "Orus" to "Firme e grave",
            "Callirrhoe" to "Descontraída", "Autonoe" to "Brilhante", "Enceladus" to "Suave, com respiro",
            "Iapetus" to "Clara", "Umbriel" to "Descontraída e grave", "Algieba" to "Suave",
            "Despina" to "Suave", "Erinome" to "Clara", "Algenib" to "Rouca", "Rasalgethi" to "Informativa",
            "Laomedeia" to "Animada", "Achernar" to "Suave", "Alnilam" to "Firme", "Schedar" to "Equilibrada",
            "Gacrux" to "Madura", "Pulcherrima" to "Direta", "Achird" to "Amigável", "Zubenelgenubi" to "Casual",
            "Vindemiatrix" to "Gentil", "Sadachbia" to "Viva", "Sadaltager" to "Sábia", "Sulafat" to "Calorosa"
        )

        /** Divide o texto em pedaços que terminam em fim de frase, para começar a falar mais rápido. */
        fun splitForSpeech(text: String, max: Int = 700): List<String> {
            val out = mutableListOf<String>()
            val sentences = Regex("(?<=[.!?…])\\s+|\\n+").split(text.trim()).filter { it.isNotBlank() }
            val current = StringBuilder()
            for (s in sentences) {
                if (current.isNotEmpty() && current.length + s.length + 1 > max) {
                    out += current.toString().trim(); current.setLength(0)
                }
                if (s.length > max) {
                    s.chunked(max).forEach { out += it.trim() }
                } else {
                    current.append(s).append(' ')
                }
            }
            if (current.isNotBlank()) out += current.toString().trim()
            // O primeiro pedaço curto faz a voz começar logo.
            if (out.isNotEmpty() && out[0].length > 220) {
                val first = out[0]
                val cut = first.lastIndexOf(' ', 200).takeIf { it > 80 } ?: 200
                out[0] = first.substring(cut).trim()
                out.add(0, first.substring(0, cut).trim())
            }
            return out.filter { it.isNotBlank() }
        }
    }

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** Converte um pedaço de texto em áudio, tentando os modelos em ordem. */
    fun synthesize(apiKey: String, text: String, voice: String): ByteArray {
        var last: Exception? = null
        for (model in MODELS) {
            try {
                return synthesizeWith(apiKey, model, text, voice)
            } catch (e: ApiException) {
                last = e
                // Chave recusada não melhora trocando de modelo.
                if (e.code == 401 || e.code == 403) throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("O Google não devolveu áudio.")
    }

    fun synthesizeWith(apiKey: String, model: String, text: String, voice: String): ByteArray {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put(
                "generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig", JSONObject().put(
                            "voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
                        )
                    )
            )
        val request = Request.Builder()
            .url("$baseUrl/models/$model:generateContent")
            .header("x-goog-api-key", apiKey.trim())
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}", raw)
            val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IOException("O Google não devolveu áudio.")
            for (i in 0 until parts.length()) {
                val data = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data").orEmpty()
                if (data.isNotBlank()) return Base64.getMimeDecoder().decode(data)
            }
            throw IOException("O Google não devolveu áudio desta vez.")
        }
    }
}
