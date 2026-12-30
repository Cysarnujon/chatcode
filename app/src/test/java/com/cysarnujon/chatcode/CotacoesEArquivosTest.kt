package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.ATTACH_CHUNK
import com.cysarnujon.chatcode.core.FileText
import com.cysarnujon.chatcode.core.Quotes
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.messageWithAttachment
import com.cysarnujon.chatcode.core.readAttachment
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CotacoesTest {
    private lateinit var server: MockWebServer
    var awesomeDown = false
    var bcbFlaky = 0
    val paths = mutableListOf<String>()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty(); paths += p
                fun ok(b: Any) = MockResponse().setBody(b.toString())
                return when {
                    p.startsWith("/json/last/") -> if (awesomeDown) MockResponse().setResponseCode(429) else ok(JSONObject()
                        .put("USDBRL", JSONObject().put("name", "Dólar Americano/Real Brasileiro").put("bid", "6.1234").put("ask", "6.1300").put("pctChange", "-0.5").put("create_date", "2026-12-30 10:00:00"))
                        .put("BTCBRL", JSONObject().put("name", "Bitcoin/Real Brasileiro").put("bid", "550000").put("ask", "551000").put("pctChange", "1.2")))
                    p.contains("CotacaoMoedaDia") && p.contains("12-30-2026") -> ok(JSONObject().put("value", JSONArray()))
                    p.contains("CotacaoMoedaDia") -> ok(JSONObject().put("value", JSONArray().put(JSONObject().put("cotacaoCompra", 6.0).put("cotacaoVenda", 6.01).put("dataHoraCotacao", "2026-12-29 13:00"))))
                    p.startsWith("/dados/serie/bcdata.sgs.432/dados/ultimos") && bcbFlaky > 0 -> { bcbFlaky--; MockResponse().setResponseCode(304) }
                    p.startsWith("/dados/serie/bcdata.sgs.189/dados/ultimos") -> MockResponse().setResponseCode(500)
                    p.startsWith("/dados/serie/bcdata.sgs.189/dados?") -> ok(JSONArray().put(JSONObject().put("data", "01/10/2026").put("valor", "0.1")).put(JSONObject().put("data", "01/11/2026").put("valor", "0.3")))
                    p.startsWith("/dados/serie/bcdata.sgs.432/") -> ok(JSONArray().put(JSONObject().put("data", "30/12/2026").put("valor", "15.00")))
                    p.startsWith("/dados/serie/bcdata.sgs.13522/") -> ok(JSONArray().put(JSONObject().put("data", "01/11/2026").put("valor", "4.42")).put(JSONObject().put("data", "01/12/2026").put("valor", "4.30")))
                    p.startsWith("/v8/finance/chart/PETR4.SA") -> ok(JSONObject().put("chart", JSONObject().put("result", JSONArray().put(JSONObject().put("meta",
                        JSONObject().put("regularMarketPrice", 38.5).put("chartPreviousClose", 38.0).put("currency", "BRL").put("longName", "Petróleo Brasileiro S.A.").put("regularMarketTime", 1767096000))))))
                    p.startsWith("/v8/finance/chart/") -> MockResponse().setResponseCode(404).setBody("{\"chart\":{\"error\":{\"description\":\"No data found\"}}}")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }
    @After fun tearDown() { server.shutdown() }
    private fun q(): Quotes { val u = server.url("").toString().trimEnd('/'); return Quotes(awesome = u, bcb = u, olinda = u, yahoo = u, today = { LocalDate.of(2026, 12, 30) }).also { it.retrySleep = {} } }

    @Test fun bancoCentralInstavelTentaDeNovoEPeloPeriodo() {
        bcbFlaky = 2
        val selic = JSONObject(q().indicators(JSONObject().put("indicadores", "selic"))).getJSONArray("indicadores").getJSONObject(0)
        assertEquals(selic.toString(), 15.0, selic.getJSONArray("valores").getJSONObject(0).getDouble("valor"), 0.0)
        val igpm = JSONObject(q().indicators(JSONObject().put("indicadores", "igpm"))).getJSONArray("indicadores").getJSONObject(0)
        assertEquals(igpm.toString(), 0.3, igpm.getJSONArray("valores").getJSONObject(0).getDouble("valor"), 0.0)
        assertTrue(paths.any { it.contains("dataInicial=") })
    }

    @Test fun moedasEmReaisComNomesComuns() {
        val o = JSONObject(q().currencies(JSONObject().put("moedas", "dólar, bitcoin")))
        val arr = o.getJSONArray("cotacoes_em_reais")
        assertEquals("USD", arr.getJSONObject(0).getString("moeda")); assertEquals(6.13, arr.getJSONObject(0).getDouble("venda"), 0.001)
        assertEquals("BTC", arr.getJSONObject(1).getString("moeda"))
        assertTrue(o.getString("aviso").contains("não são recomendação"))
    }

    @Test fun semAwesomeApiUsaAPtaxDoBancoCentral() {
        awesomeDown = true
        val o = JSONObject(q().currencies(JSONObject().put("moedas", "USD")))
        val usd = o.getJSONArray("cotacoes_em_reais").getJSONObject(0)
        assertEquals(6.01, usd.getDouble("venda"), 0.001)
        assertTrue("voltou um dia útil", paths.any { it.contains("12-29-2026") })
    }

    @Test fun indicadoresDoBancoCentral() {
        val o = JSONObject(q().indicators(JSONObject().put("indicadores", "Selic, IPCA 12 meses, xyz").put("ultimos", 2)))
        val ind = o.getJSONArray("indicadores")
        assertEquals("Selic meta", ind.getJSONObject(0).getString("indicador"))
        assertEquals(15.0, ind.getJSONObject(0).getJSONArray("valores").getJSONObject(0).getDouble("valor"), 0.0)
        assertEquals(2, ind.getJSONObject(1).getJSONArray("valores").length())
        assertTrue(o.getJSONArray("nao_conheco").toString().contains("xyz"))
    }

    @Test fun acoesDaB3GanhamSufixoECodigoErradoAvisa() {
        assertEquals("PETR4.SA", Quotes.yahooSymbol("petr4")); assertEquals("MXRF11.SA", Quotes.yahooSymbol("MXRF11")); assertEquals("AAPL", Quotes.yahooSymbol("AAPL"))
        val arr = JSONObject(q().stocks(JSONObject().put("codigos", "PETR4, ZZZZ9"))).getJSONArray("cotacoes")
        assertEquals(38.5, arr.getJSONObject(0).getDouble("preco"), 0.0); assertEquals(1.32, arr.getJSONObject(0).getDouble("variacao_porcento"), 0.001)
        assertTrue(arr.getJSONObject(1).getString("erro").contains("Não achei"))
    }

    @Test fun cotacoesSoLeem() {
        assertEquals(ToolNames.COTACOES, ToolNames.groupOf("cotacao_acoes"))
        assertTrue(ToolNames.COTACOES !in ToolNames.ALWAYS_ASK)
    }
}

class ArquivosTest {
    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, c) in entries) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test fun leWord() {
        val doc = zip("word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Plano de estudos</w:t></w:r></w:p><w:p><w:r><w:t>Renda fixa &amp; Tesouro</w:t><w:tab/><w:t>ok</w:t></w:r></w:p></w:body></w:document>")
        assertEquals("Plano de estudos\nRenda fixa & Tesouro\tok", FileText.extract("plano.docx", null, doc))
    }

    @Test fun leExcelComNomesDasPlanilhas() {
        val x = zip(
            "xl/workbook.xml" to "<workbook><sheets><sheet name=\"Gastos\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"rId1\" Type=\"x\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
            "xl/sharedStrings.xml" to "<sst><si><t>Item</t></si><si><t>Valor</t></si><si><t>Aluguel</t></si></sst>",
            "xl/worksheets/sheet1.xml" to "<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>" +
                "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c><c r=\"C2\"><v>1500.5</v></c></row></sheetData></worksheet>"
        )
        assertEquals("## Planilha: Gastos\nItem\tValor\nAluguel\t\t1500.5", FileText.extract("gastos.xlsx", null, x))
    }

    @Test fun lePowerPointETexto() {
        val p = zip("ppt/slides/slide2.xml" to "<p:sld><a:p><a:t>Segundo</a:t></a:p></p:sld>", "ppt/slides/slide1.xml" to "<p:sld><a:p><a:t>Título</a:t></a:p><a:p><a:t>Item</a:t></a:p></p:sld>")
        assertEquals("## Slide 1\nTítulo\nItem\n\n## Slide 2\nSegundo", FileText.extract("aula.pptx", null, p))
        assertEquals("a;b\n1;2", FileText.extract("dados.csv", "text/csv", "\uFEFFa;b\n1;2".toByteArray()))
        assertEquals("ação", FileText.extract("velho.txt", null, "ação".toByteArray(Charsets.ISO_8859_1)))
        val err = runCatching { FileText.extract("foto.heic", "image/heic", byteArrayOf(0, 1, 2, 0)) }.exceptionOrNull()
        assertTrue(err is FileText.Unsupported && err.message!!.contains("PDF"))
    }

    @Test fun anexoVaiNaMensagemEOAgenteLeORestoPorPartes() {
        val big = "x".repeat(ATTACH_CHUNK + 500)
        val m = messageWithAttachment("Resuma", "relatorio.pdf", big, true)
        assertTrue(m.contains("[Arquivo anexado: relatorio.pdf, ${big.length} caracteres]") && m.contains("inicio=$ATTACH_CHUNK"))
        assertTrue(!messageWithAttachment("Oi", "a.txt", "conteudo", false).contains("conteudo"))
        val part = JSONObject(readAttachment(listOf("relatorio.pdf" to big), JSONObject().put("inicio", ATTACH_CHUNK)))
        assertEquals(500, part.getString("texto").length); assertEquals(big.length, part.getInt("fim"))
        assertTrue(JSONObject(readAttachment(emptyList(), JSONObject())).getString("erro").contains("botão +"))
        assertEquals("b.md", JSONObject(readAttachment(listOf("a.txt" to "1", "b.md" to "2"), JSONObject().put("nome", "b"))).getString("arquivo"))
    }
}
