package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.MemoryNoteStore
import com.cysarnujon.chatcode.core.NotesTools
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.notesWorkflow
import com.cysarnujon.chatcode.core.permissionPreview
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotasTest {
    private lateinit var st: MemoryNoteStore
    private lateinit var tools: NotesTools

    @Before fun setUp() {
        st = MemoryNoteStore(listOf("Cofre"), linkedMapOf(
            "Cofre/Investimentos/Tesouro Direto.md" to "---\ntags: [renda-fixa, estudo]\naliases: [TD]\n---\n# Tesouro Direto\nVeja [[Selic]] e [[Reserva de emergência|reserva]].\n#investimentos/curso\n",
            "Cofre/Investimentos/Selic.md" to "# Selic\nTaxa básica de juros. Ligada ao [[Tesouro Direto]].\n",
            "Cofre/Diário/2026-12-30.md" to "Hoje estudei o [[Tesouro Direto#Riscos]].\n- [ ] revisar #estudo\n```\n#naoetag\n```\n",
            "Cofre/imagem.png" to "binário"
        ))
        tools = NotesTools({ st })
    }

    @Test fun semPastaExplicaOndeAdicionar() {
        val none = NotesTools({ null })
        assertTrue(JSONObject(none.list(JSONObject())).getString("erro").contains("aba Pastas"))
    }

    @Test fun listaEFiltra() {
        val all = JSONObject(tools.list(JSONObject()))
        assertEquals(4, all.getInt("total"))
        val inv = JSONObject(tools.list(JSONObject().put("pasta", "Investimentos")))
        assertEquals(2, inv.getInt("total"))
    }

    @Test fun lePeloNomeComoLinkComPropriedadesTagsELinksDeVolta() {
        val o = JSONObject(tools.read(JSONObject().put("caminho", "tesouro direto")))
        assertEquals("Cofre/Investimentos/Tesouro Direto.md", o.getString("caminho"))
        assertTrue(o.getString("propriedades").contains("aliases: [TD]"))
        assertEquals(listOf("Selic", "Reserva de emergência"), (0 until o.getJSONArray("links").length()).map { o.getJSONArray("links").getString(it) })
        val tags = o.getJSONArray("tags").toString()
        assertTrue(tags, tags.contains("renda-fixa") && tags.contains("investimentos/curso"))
        val back = o.getJSONArray("notas_que_apontam_para_esta").toString()
        assertTrue(back, back.contains("Selic.md") && back.contains("2026-12-30.md"))
        assertTrue(JSONObject(tools.read(JSONObject().put("caminho", "nao existe"))).getString("erro").contains("notas_buscar"))
    }

    @Test fun buscaTextoETag() {
        val txt = JSONObject(tools.search(JSONObject().put("busca", "juros")))
        assertEquals("Cofre/Investimentos/Selic.md", txt.getJSONArray("resultados").getJSONObject(0).getString("caminho"))
        val tag = JSONObject(tools.search(JSONObject().put("busca", "#estudo")))
        val paths = tag.getJSONArray("resultados").toString()
        assertTrue(paths, paths.contains("Tesouro Direto.md") && paths.contains("2026-12-30.md"))
        val code = JSONObject(tools.search(JSONObject().put("busca", "#naoetag")))
        assertEquals("tag dentro de bloco de código não conta", 0, code.getInt("encontrados"))
        assertTrue(JSONObject(tools.search(JSONObject().put("busca", "investimentos"))).getJSONArray("resultados").length() > 0)
    }

    @Test fun editaCriaAcrescentaEMandaParaALixeira() {
        val out = JSONObject(tools.edit(JSONObject().put("arquivos", JSONArray()
            .put(JSONObject().put("caminho", "Selic").put("trocas", JSONArray().put(JSONObject().put("de", "Taxa básica de juros.").put("para", "Taxa básica de juros do Brasil."))))
            .put(JSONObject().put("caminho", "Investimentos/CDB").put("conteudo", "# CDB\n"))
            .put(JSONObject().put("caminho", "Cofre/Diário/2026-12-30.md").put("acrescentar", "- [ ] ler sobre CDB"))
            .put(JSONObject().put("caminho", "Cofre/imagem.png").put("apagar", true)))))
        assertTrue(out.toString(), out.optBoolean("ok"))
        assertTrue(st.files.getValue("Cofre/Investimentos/Selic.md").contains("do Brasil."))
        assertEquals("# CDB\n", st.files["Cofre/Investimentos/CDB.md"])
        assertTrue(st.files.getValue("Cofre/Diário/2026-12-30.md").endsWith("```\n- [ ] ler sobre CDB"))
        assertNull(st.files["Cofre/imagem.png"])
        assertEquals("binário", st.files["Cofre/.trash/imagem.png"])
    }

    @Test fun trechoErradoNaoMudaNada() {
        val before = st.files.toMap()
        val out = JSONObject(tools.edit(JSONObject().put("arquivos", JSONArray()
            .put(JSONObject().put("caminho", "Investimentos/Novo").put("conteudo", "x"))
            .put(JSONObject().put("caminho", "Selic").put("trocas", JSONArray().put(JSONObject().put("de", "não existe").put("para", "y")))))))
        assertTrue(out.getString("erro").contains("Nada foi mudado"))
        assertEquals(before, st.files.toMap())
        val bad = JSONObject(tools.edit(JSONObject().put("arquivos", JSONArray().put(JSONObject().put("caminho", "../fora").put("conteudo", "x")))))
        assertTrue(bad.getString("erro").contains("inválido"))
    }

    @Test fun moverAtualizaOsLinks() {
        val out = JSONObject(tools.move(JSONObject().put("de", "Tesouro Direto").put("para", "Investimentos/Títulos Públicos")))
        assertTrue(out.toString(), out.optBoolean("ok"))
        assertNull(st.files["Cofre/Investimentos/Tesouro Direto.md"])
        assertTrue(st.files.containsKey("Cofre/Investimentos/Títulos Públicos.md"))
        assertTrue(st.files.getValue("Cofre/Investimentos/Selic.md").contains("[[Títulos Públicos]]"))
        assertTrue(st.files.getValue("Cofre/Diário/2026-12-30.md").contains("[[Títulos Públicos#Riscos]]"))
        assertEquals(2, out.getJSONArray("links_atualizados_em").length())
        assertTrue(JSONObject(tools.move(JSONObject().put("de", "Selic").put("para", "Investimentos/Títulos Públicos"))).getString("erro").contains("Já existe"))
    }

    @Test fun mudarNotasSempreEsperaOSimEPreviaMostraOQueMuda() {
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("notas_editar", mapOf(ToolNames.PASTAS_MUDAR to ToolPolicy.LIBERADA)))
        assertEquals(ToolPolicy.PERGUNTAR, ToolNames.effectivePolicy("notas_mover", mapOf(ToolNames.PASTAS_MUDAR to ToolPolicy.LIBERADA)))
        assertEquals(ToolNames.PASTAS_LER, ToolNames.groupOf("notas_buscar"))
        val p = permissionPreview("notas_editar", JSONObject().put("arquivos", JSONArray()
            .put(JSONObject().put("caminho", "Selic").put("acrescentar", "nova linha"))
            .put(JSONObject().put("caminho", "velha").put("apagar", true))).toString())
        assertTrue(p, p.contains("Acrescentar em Selic") && p.contains("Mandar para a lixeira velha"))
        assertTrue(permissionPreview("notas_mover", JSONObject().put("de", "a").put("para", "b").toString()).contains("Mover a para b"))
        assertTrue(notesWorkflow(setOf("notas_ler", "notas_editar")).contains("aprova"))
        assertEquals("", notesWorkflow(setOf("calculadora")))
    }

    @Test fun agenteObsidianExiste() {
        val a = com.cysarnujon.chatcode.core.DEFAULT_AGENTS.first { it.id == "obsidian" }
        assertTrue(ToolNames.PASTAS_MUDAR in a.tools && a.instructions.contains("[[nota]]"))
        assertFalse(a.instructions.length > 1500)
    }
}
