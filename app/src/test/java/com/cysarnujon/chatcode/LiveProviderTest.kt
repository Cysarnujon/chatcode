package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.AgentRunner
import com.cysarnujon.chatcode.core.BuiltinTools
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.Endpoint
import com.cysarnujon.chatcode.core.HistoryItem
import com.cysarnujon.chatcode.core.LlmClient
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.Toolkit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Testes de verdade, pela internet, com o provedor Kilo (sem chave).
 * Rodam no GitHub Actions; pule com -DsemInternet=true.
 */
class LiveProviderTest {
    private val client = LlmClient()
    private val kilo = DEFAULT_PROVIDERS.first { it.id == "kilo" }
    private val endpoint = Endpoint(kilo.baseUrl, null)

    private fun online() = assumeTrue(System.getProperty("semInternet") != "true")

    /** Tenta os modelos do Kilo em ordem até um responder. */
    private fun <T> withAnyModel(block: (String) -> T): T {
        val errors = mutableListOf<String>()
        for (model in kilo.models) {
            try {
                return block(model)
            } catch (e: Exception) {
                errors += "$model: ${LlmClient.friendlyError(e)}"
            }
        }
        throw AssertionError("Nenhum modelo do Kilo respondeu: $errors")
    }

    @Test fun kiloListaModelos() {
        online()
        val models = client.listModels(endpoint)
        println("Kilo: ${models.size} modelos; ex.: ${models.take(5)}")
        assertTrue(models.isNotEmpty())
    }

    @Test fun kiloRespondeEmTempoReal() {
        online()
        val text = withAnyModel { model ->
            val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "Responda só com a palavra: funcionando"))
            val r = client.complete(endpoint, model, msgs, null, null, {}, {})
            println("[$model] $r")
            check(r.text.isNotBlank()) { "resposta vazia" }
            r.text
        }
        assertTrue(text.isNotBlank())
    }

    @Test fun agentePrincipalComFerramentasNoKilo() = runBlocking {
        online()
        val toolkit = Toolkit(BuiltinTools()) { "ok" }
        val specs = toolkit.specs(
            setOf("calculadora", "data_hora"),
            mapOf("calculadora" to ToolPolicy.LIBERADA, "data_hora" to ToolPolicy.LIBERADA),
            emptyList(), null
        )
        val errors = mutableListOf<String>()
        for (model in kilo.models) {
            try {
                val r = AgentRunner(client).run(
                    endpoint, model,
                    "Você é um assistente. Use a ferramenta calculadora para qualquer conta e responda em português.",
                    listOf(HistoryItem("user", "Quanto é 1234 vezes 5678? Use a calculadora.")),
                    specs, null, needsPermission = { false }, askPermission = { true }, onUpdate = {}
                )
                println("[$model] ferramentas=${r.tools.map { it.name + ":" + it.status }} texto=${r.text.take(300)}")
                if (r.text.isNotBlank()) {
                    // O número certo deve aparecer (com ou sem separador de milhar).
                    val digits = r.text.replace(".", "").replace(",", "").replace(" ", "")
                    if (digits.contains("7006652")) return@runBlocking
                    errors += "$model: resposta sem o resultado certo"
                } else errors += "$model: resposta vazia"
            } catch (e: Exception) {
                errors += "$model: ${LlmClient.friendlyError(e)}"
            }
        }
        throw AssertionError("Nenhum modelo do Kilo fez a conta com a ferramenta: $errors")
    }

    @Test fun buscaNaInternet() {
        online()
        val results = BuiltinTools().search("Kotlin linguagem de programação")
        println("Busca: ${results.map { it.title + " | " + it.url }}")
        assertTrue(results.isNotEmpty())
    }

    @Test fun abrePagina() {
        online()
        val out = JSONObject(BuiltinTools().openPage("https://pt.wikipedia.org/wiki/Kotlin"))
        println("Página: ${out.optString("titulo")} (${out.optString("texto").length} letras)")
        assertTrue(out.optString("texto").contains("Kotlin"))
    }
}

/** Leitura de verdade no GitHub com o token do próprio Actions (só quando ele existe). */
class LiveGithubTest {
    @org.junit.Test fun leOReadmeDoChatCode() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val gh = com.cysarnujon.chatcode.core.GithubClient({ token })
        val out = JSONObject(gh.readFile(JSONObject().put("repositorio", "Cysarnujon/chatcode").put("caminho", "README.md")))
        println("GitHub: ${out.optString("caminho")} ${out.optString("conteudo").take(40)}")
        assertTrue(out.optString("conteudo").contains("ChatCode"))
    }
}

class LiveGithubListaTest {
    @org.junit.Test fun listaRepositoriosComTokenDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val out = JSONObject(com.cysarnujon.chatcode.core.GithubClient({ token }).listRepos())
        println("GitHub listar: ${out.toString().take(300)}")
        assertTrue(out.toString(), out.optJSONArray("repositorios")?.toString()?.contains("chatcode") == true)
    }
}

class LiveGithubCodigoTest {
    @org.junit.Test fun arvoreEBuscaNoRepositorioDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val gh = com.cysarnujon.chatcode.core.GithubClient({ token })
        val tree = JSONObject(gh.listTree(JSONObject().put("repositorio", "Cysarnujon/chatcode").put("filtro", "GithubClient")))
        println("GitHub árvore: ${tree.toString().take(300)}")
        assertTrue(tree.toString(), tree.optJSONArray("arquivos")?.toString()?.contains("core/GithubClient.kt") == true)
        val found = JSONObject(gh.searchCode(JSONObject().put("repositorio", "Cysarnujon/chatcode").put("busca", "fun normalizeRepo").put("pasta", "app/src/main")))
        println("GitHub busca: ${found.toString().take(300)}")
        assertTrue(found.toString(), found.optJSONArray("resultados")?.toString()?.contains("GithubClient.kt") == true)
    }
}

class LiveGithubRamosTest {
    @org.junit.Test fun listaRamosEPullRequestsDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val gh = com.cysarnujon.chatcode.core.GithubClient({ token })
        val br = JSONObject(gh.listBranches(JSONObject().put("repositorio", "Cysarnujon/chatcode")))
        println("GitHub ramos: ${br.toString().take(300)}")
        assertTrue(br.toString(), br.optString("ramo_padrao") == "main")
        val prs = JSONObject(gh.listPulls(JSONObject().put("repositorio", "Cysarnujon/chatcode")))
        assertTrue(prs.toString(), prs.has("pull_requests"))
    }
}

class LiveGithubActionsTest {
    @org.junit.Test fun leUmaExecucaoQueFalhouDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val gh = com.cysarnujon.chatcode.core.GithubClient({ token })
        val runs = JSONObject(gh.listRuns(JSONObject().put("repositorio", "Cysarnujon/chatcode")))
        println("GitHub Actions: ${runs.toString().take(300)}")
        assertTrue(runs.toString(), (runs.optJSONArray("execucoes")?.length() ?: 0) > 0)
        // A execução 52677940100 falhou de verdade num teste de tela (versão 1.0.5).
        val failed = JSONObject(gh.viewRun(JSONObject().put("repositorio", "Cysarnujon/chatcode").put("execucao", 52677940100L)))
        println("GitHub execução: ${failed.toString().take(1500)}")
        assertTrue(failed.toString(), failed.optString("situacao") == "falhou")
        assertTrue(failed.toString().take(3000), failed.toString().contains("FAILED") || failed.toString().contains("AssertionError"))
    }
}

class LiveGithubRodarTest {
    @org.junit.Test fun rodaPythonNoActionsDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val gh = com.cysarnujon.chatcode.core.GithubClient({ token })
        val out = JSONObject(gh.runCode(JSONObject().put("repositorio", "Cysarnujon/chatcode").put("linguagem", "python").put("codigo", "print(sum(range(1, 11)))")))
        println("GitHub rodar: $out")
        assertTrue(out.toString(), out.optString("saida") == "55")
    }
}

class LiveGithubReleasesTest {
    @org.junit.Test fun listaReleasesDeVerdade() {
        val token = System.getenv("GITHUB_TOKEN")
        org.junit.Assume.assumeTrue(!token.isNullOrBlank())
        val out = JSONObject(com.cysarnujon.chatcode.core.GithubClient({ token }).listReleases(JSONObject().put("repositorio", "Cysarnujon/chatcode")))
        println("GitHub releases: ${out.toString().take(300)}")
        assertTrue(out.toString(), out.optJSONArray("releases")?.toString()?.contains("chatcode-v1.0.") == true)
    }
}

class LiveCotacoesTest {
    private fun online() = org.junit.Assume.assumeTrue(System.getProperty("semInternet") != "true")
    @org.junit.Test fun dolarSelicEAcaoDeVerdade() {
        online()
        val q = com.cysarnujon.chatcode.core.Quotes()
        val usd = JSONObject(q.currencies(JSONObject().put("moedas", "USD")))
        println("Cotação USD: $usd")
        assertTrue(usd.toString(), usd.getJSONArray("cotacoes_em_reais").getJSONObject(0).optDouble("venda") > 1)
        val selic = JSONObject(q.indicators(JSONObject().put("indicadores", "selic")))
        println("Selic: $selic")
        assertTrue(selic.toString(), selic.getJSONArray("indicadores").getJSONObject(0).getJSONArray("valores").getJSONObject(0).optDouble("valor") > 0)
        val petr = JSONObject(q.stocks(JSONObject().put("codigos", "PETR4")))
        println("PETR4: $petr")
        assertTrue(petr.toString(), petr.getJSONArray("cotacoes").getJSONObject(0).optDouble("preco") > 0)
    }
}

class LiveClimaEYoutubeTest {
    private fun online() = org.junit.Assume.assumeTrue(System.getProperty("semInternet") != "true")
    @org.junit.Test fun climaDeVerdade() {
        online()
        val o = JSONObject(com.cysarnujon.chatcode.core.Weather().forecast(JSONObject().put("cidade", "São Paulo, SP").put("dias", 2)))
        println("Clima: ${o.toString().take(400)}")
        assertTrue(o.toString(), o.optString("cidade").startsWith("São Paulo") && o.getJSONArray("previsao").length() == 2)
    }
    @org.junit.Test fun youtubeDeVerdade() {
        online()
        // Vídeo antigo e muito conhecido, com legendas em inglês.
        val o = JSONObject(com.cysarnujon.chatcode.core.YoutubeTranscript().transcript(JSONObject().put("video", "https://www.youtube.com/watch?v=jNQXAC9IVRw")))
        println("YouTube: ${o.toString().take(600)}")
        // O YouTube costuma bloquear servidores de nuvem (como o do GitHub Actions); no celular a leitura é de casa.
        org.junit.Assume.assumeTrue("YouTube bloqueou o servidor de testes: ${o.optString("erro")}", o.optString("erro").isBlank())
        assertTrue(o.toString(), o.optString("transcricao").isNotBlank())
    }
}
