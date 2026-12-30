package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.permissionPreview
import java.util.Base64
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** GitHub falso com a API de dados do git, para testar o agente de código sem mexer em repositório de verdade. */
class FakeGit(val files: MutableMap<String, String>) : Dispatcher() {
    val posts = mutableListOf<Pair<String, JSONObject>>()
    var patchedSha: String? = null
    var patchStatus = 200
    private fun sha(path: String) = "b_" + path.replace('/', '_')
    private fun json(code: Int, o: Any) = MockResponse().setResponseCode(code).setBody(o.toString())

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val p = path.substringBefore('?')
        return when {
            request.method == "GET" && p == "/repos/o/r" -> json(200, JSONObject().put("default_branch", "main"))
            request.method == "GET" && p == "/repos/o/r/git/ref/heads/main" -> json(200, JSONObject().put("object", JSONObject().put("sha", "c1")))
            request.method == "GET" && p.startsWith("/repos/o/r/git/ref/heads/") -> json(404, JSONObject().put("message", "Not Found"))
            request.method == "GET" && p == "/repos/o/r/git/trees/main" -> json(200, JSONObject().put("truncated", false).put("tree", JSONArray().apply {
                put(JSONObject().put("path", "app").put("type", "tree").put("sha", "t_app"))
                files.forEach { (k, v) -> put(JSONObject().put("path", k).put("type", "blob").put("sha", sha(k)).put("size", v.length).put("mode", "100644")) }
            }))
            request.method == "GET" && p.startsWith("/repos/o/r/git/trees/") -> json(404, JSONObject().put("message", "Not Found"))
            request.method == "GET" && p.startsWith("/repos/o/r/git/blobs/") -> {
                val k = files.keys.first { sha(it) == p.substringAfterLast('/') }
                json(200, JSONObject().put("content", Base64.getMimeEncoder().encodeToString(files.getValue(k).toByteArray())).put("encoding", "base64"))
            }
            request.method == "GET" && p == "/repos/o/r/git/commits/c1" -> json(200, JSONObject().put("tree", JSONObject().put("sha", "t1")))
            request.method == "POST" && p == "/repos/o/r/git/trees" -> { posts += p to JSONObject(request.body.readUtf8()); json(201, JSONObject().put("sha", "t2")) }
            request.method == "POST" && p == "/repos/o/r/git/commits" -> { posts += p to JSONObject(request.body.readUtf8()); json(201, JSONObject().put("sha", "c2").put("html_url", "https://github.com/o/r/commit/c2")) }
            request.method == "PATCH" && p == "/repos/o/r/git/refs/heads/main" -> {
                patchedSha = JSONObject(request.body.readUtf8()).optString("sha")
                json(patchStatus, JSONObject().put("ok", true))
            }
            else -> json(404, JSONObject().put("message", "rota não simulada: ${request.method} $path"))
        }
    }
}

class AgenteDeCodigoTest {
    private lateinit var server: MockWebServer
    private lateinit var git: FakeGit

    @Before fun setUp() {
        git = FakeGit(
            mutableMapOf(
                "README.md" to "# Projeto\nUm app de exemplo.\n",
                "app/src/Main.kt" to "fun main() {\n    println(\"Ola\")\n    val total = soma(1, 2)\n}\n",
                "app/src/Soma.kt" to "fun soma(a: Int, b: Int) = a + b\n",
                "app/logo.png" to "soma soma soma"
            )
        )
        server = MockWebServer(); server.dispatcher = git; server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun gh() = GithubClient({ "tok" }, { "o/r" }, api = server.url("").toString().trimEnd('/'))

    @Test fun mostraArvoreDePastas() {
        val all = JSONObject(gh().listTree(JSONObject()))
        assertEquals("main", all.getString("ramo"))
        assertEquals(4, all.getInt("total"))
        assertFalse("pasta não é arquivo", all.getJSONArray("arquivos").toString().contains("\"app\""))
        val only = JSONObject(gh().listTree(JSONObject().put("pasta", "app/src")))
        assertEquals(listOf("app/src/Main.kt", "app/src/Soma.kt"), (0 until only.getJSONArray("arquivos").length()).map { only.getJSONArray("arquivos").getString(it) })
    }

    @Test fun buscaNoCodigoComLinhaEIgnoraImagens() {
        val out = JSONObject(gh().searchCode(JSONObject().put("busca", "SOMA")))
        val res = out.getJSONArray("resultados")
        val hits = (0 until res.length()).map { res.getJSONObject(it).let { r -> r.getString("caminho") + ":" + r.getInt("linha") } }
        assertTrue(hits.toString(), "app/src/Main.kt:3" in hits)
        assertTrue(hits.toString(), "app/src/Soma.kt:1" in hits)
        assertFalse("não devia ler a imagem: $hits", hits.any { it.startsWith("app/logo.png") })
        assertTrue(out.getJSONArray("arquivos_com_esse_nome").toString().contains("Soma.kt"))
    }

    @Test fun buscaSemResultadoDaDica() {
        val out = JSONObject(gh().searchCode(JSONObject().put("busca", "naoexiste")))
        assertEquals(0, out.getInt("encontrados"))
        assertTrue(out.optString("dica").isNotBlank())
    }

    @Test fun editaVariosArquivosNumCommitSo() {
        val args = JSONObject().put("mensagem", "Renomeia soma").put(
            "arquivos", JSONArray()
                .put(JSONObject().put("caminho", "app/src/Main.kt").put("trocas", JSONArray().put(JSONObject().put("de", "soma(1, 2)").put("para", "somar(1, 2)"))))
                .put(JSONObject().put("caminho", "app/src/Soma.kt").put("trocas", JSONArray().put(JSONObject().put("de", "fun soma(").put("para", "fun somar("))))
                .put(JSONObject().put("caminho", "app/src/Novo.kt").put("conteudo", "// novo\n"))
                .put(JSONObject().put("caminho", "README.md").put("apagar", true))
        )
        val out = JSONObject(gh().editMany(args))
        assertTrue(out.toString(), out.optBoolean("ok"))
        assertEquals("https://github.com/o/r/commit/c2", out.getString("commit"))
        val tree = git.posts.first { it.first.endsWith("/git/trees") }.second
        assertEquals("t1", tree.getString("base_tree"))
        val entries = tree.getJSONArray("tree").let { a -> (0 until a.length()).associate { a.getJSONObject(it).let { e -> e.getString("path") to e } } }
        assertTrue(entries.getValue("app/src/Main.kt").getString("content").contains("somar(1, 2)"))
        assertTrue(entries.getValue("app/src/Main.kt").getString("content").contains("println(\"Ola\")"))
        assertEquals("fun somar(a: Int, b: Int) = a + b\n", entries.getValue("app/src/Soma.kt").getString("content"))
        assertEquals("// novo\n", entries.getValue("app/src/Novo.kt").getString("content"))
        assertTrue(entries.getValue("README.md").isNull("sha"))
        val commit = git.posts.first { it.first.endsWith("/git/commits") }.second
        assertEquals("c1", commit.getJSONArray("parents").getString(0))
        assertEquals("c2", git.patchedSha)
    }

    @Test fun trechoQueNaoExisteNaoMudaNada() {
        val args = JSONObject().put("mensagem", "x").put(
            "arquivos", JSONArray()
                .put(JSONObject().put("caminho", "app/src/Soma.kt").put("conteudo", "ok"))
                .put(JSONObject().put("caminho", "app/src/Main.kt").put("trocas", JSONArray().put(JSONObject().put("de", "nao tem isso").put("para", "y"))))
        )
        val out = JSONObject(gh().editMany(args))
        assertTrue(out.optString("erro").contains("não achei o trecho"))
        assertTrue(out.optString("erro").contains("Nada foi mudado"))
        assertTrue("não devia gravar nada", git.posts.isEmpty())
        assertEquals(null, git.patchedSha)
    }

    @Test fun trechoRepetidoPedeTrechoMaior() {
        git.files["app/src/Dup.kt"] = "x = 1\nx = 1\n"
        val args = JSONObject().put("mensagem", "x").put("arquivos", JSONArray()
            .put(JSONObject().put("caminho", "app/src/Dup.kt").put("trocas", JSONArray().put(JSONObject().put("de", "x = 1").put("para", "x = 2")))))
        val out = JSONObject(gh().editMany(args))
        assertTrue(out.toString(), out.optString("erro").contains("aparece 2 vezes"))
        assertTrue(git.posts.isEmpty())
    }

    @Test fun aceitaListaMandadaComoTextoERamoQueNaoExiste() {
        val asText = JSONObject().put("mensagem", "x").put("arquivos", JSONArray().put(JSONObject().put("caminho", "a.txt").put("conteudo", "oi")).toString())
        assertTrue(JSONObject(gh().editMany(asText)).optBoolean("ok"))
        val badBranch = JSONObject(gh().editMany(JSONObject(asText.toString()).put("ramo", "outro")))
        assertTrue(badBranch.toString(), badBranch.optString("erro").contains("não existe"))
    }

    @Test fun ramoQueMudouNoMeioAvisa() {
        git.patchStatus = 422
        val out = JSONObject(gh().editMany(JSONObject().put("mensagem", "x").put("arquivos", JSONArray().put(JSONObject().put("caminho", "a.txt").put("conteudo", "oi")))))
        assertTrue(out.toString(), out.optString("erro").contains("mudou enquanto eu editava"))
    }

    @Test fun cartaoDePermissaoMostraCadaMudanca() {
        val args = JSONObject().put("arquivos", JSONArray()
            .put(JSONObject().put("caminho", "app/src/Main.kt").put("trocas", JSONArray().put(JSONObject().put("de", "soma(1, 2)").put("para", "somar(1, 2)"))))
            .put(JSONObject().put("caminho", "README.md").put("apagar", true))
            .put(JSONObject().put("caminho", "novo.txt").put("conteudo", "a\nb")))
        val text = permissionPreview("github_editar_varios", args.toString(2))
        assertTrue(text, text.contains("Editar app/src/Main.kt (1 troca)"))
        assertTrue(text, text.contains("− soma(1, 2)") && text.contains("+ somar(1, 2)"))
        assertTrue(text, text.contains("Apagar README.md"))
        assertTrue(text, text.contains("Gravar novo.txt (2 linhas)"))
    }

    @Test fun editarVariosSempreEsperaOSim() {
        assertEquals(ToolNames.GITHUB_MUDAR, ToolNames.groupOf("github_editar_varios"))
        assertEquals(ToolNames.GITHUB_LER, ToolNames.groupOf("github_buscar_codigo"))
        assertEquals(ToolNames.GITHUB_LER, ToolNames.groupOf("github_arvore"))
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("github_editar_varios", mapOf(ToolNames.GITHUB_MUDAR to ToolPolicy.LIBERADA)))
    }
}

class CaminhosLegiveisTest {
    @Test fun barraEscapadaVoltaAoNormalSemMudarOSentido() {
        val android = "{\"arquivos\":[\"app\\/src\\/Main.kt\"],\"regex\":\"a\\\\\\/b\"}"
        val fixed = com.cysarnujon.chatcode.core.readablePaths(android)
        assertTrue(fixed, fixed.contains("app/src/Main.kt"))
        val a = JSONObject(android); val b = JSONObject(fixed)
        assertEquals(a.getJSONArray("arquivos").getString(0), b.getJSONArray("arquivos").getString(0))
        assertEquals(a.getString("regex"), b.getString("regex"))
    }
}
