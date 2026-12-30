package com.cysarnujon.chatcode.core

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Cotações e indicadores por serviços grátis, sem chave: AwesomeAPI, Banco Central e Yahoo Finance. */
class Quotes(
    private val http: OkHttpClient = LlmClient.defaultHttp(),
    private val awesome: String = "https://economia.awesomeapi.com.br",
    private val bcb: String = "https://api.bcb.gov.br",
    private val olinda: String = "https://olinda.bcb.gov.br",
    private val yahoo: String = "https://query1.finance.yahoo.com",
    private val today: () -> LocalDate = { LocalDate.now() }
) {
    private fun err(msg: String) = JSONObject().put("erro", msg).toString()
    private val agent = "Mozilla/5.0 (Linux; Android 14) ChatCode"

    private fun get(url: String): Pair<Int, String> = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", agent).header("Accept", "application/json")
            .header("Cache-Control", "no-cache").header("Pragma", "no-cache").build())
            .execute().use { it.code to (it.body?.string().orEmpty()) }
    }.getOrElse { 0 to (it.message ?: it.javaClass.simpleName) }

    /** A API do Banco Central às vezes falha (304, 5xx ou página de erro): tenta de novo e, por fim, pelo período de datas. */
    private fun series(code: Int, last: Int, sleep: (Long) -> Unit): Pair<Int, String> {
        var res = 0 to ""
        for (attempt in 0 until 3) {
            res = get("$bcb/dados/serie/bcdata.sgs.$code/dados/ultimos/$last?formato=json")
            if (res.first == 200 && res.second.trimStart().startsWith("[")) return res
            sleep(700L * (attempt + 1))
        }
        val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        val from = today().minusDays(if (last > 3) 800 else 400).format(fmt)
        val r = get("$bcb/dados/serie/bcdata.sgs.$code/dados?formato=json&dataInicial=$from&dataFinal=${today().format(fmt)}")
        if (r.first == 200 && r.second.trimStart().startsWith("[")) {
            val arr = JSONArray(r.second)
            return 200 to JSONArray((maxOf(0, arr.length() - last) until arr.length()).map { arr.get(it) }).toString()
        }
        return res
    }

    var retrySleep: (Long) -> Unit = { Thread.sleep(it) }

    companion object {
        const val AVISO = "Dados só para informação, não são recomendação de investimento."

        /** Séries do Banco Central (SGS). */
        val SERIES = linkedMapOf(
            "selic" to Triple(432, "Selic meta", "% ao ano"),
            "selic_diaria" to Triple(11, "Selic diária", "% ao dia"),
            "cdi" to Triple(4389, "CDI anualizado", "% ao ano"),
            "ipca" to Triple(433, "IPCA do mês", "%"),
            "ipca_12m" to Triple(13522, "IPCA em 12 meses", "%"),
            "igpm" to Triple(189, "IGP-M do mês", "%"),
            "dolar_ptax" to Triple(1, "Dólar PTAX (venda)", "R$"),
            "euro_ptax" to Triple(21619, "Euro PTAX (venda)", "R$"),
            "desemprego" to Triple(24369, "Taxa de desemprego (PNAD)", "%")
        )
        private val ALIASES = mapOf(
            "dolar" to "USD", "dólar" to "USD", "euro" to "EUR", "libra" to "GBP", "iene" to "JPY", "peso" to "ARS",
            "bitcoin" to "BTC", "ethereum" to "ETH", "franco" to "CHF", "yuan" to "CNY"
        )

        fun currencyCodes(raw: String): List<String> = raw.split(',', ';', ' ', '/').map { it.trim() }.filter { it.isNotEmpty() }
            .map { ALIASES[it.lowercase()] ?: it.uppercase().removeSuffix("BRL").removeSuffix("-") }.distinct().take(10)

        /** Ações brasileiras (PETR4, MXRF11) ganham ".SA" para o Yahoo. */
        fun yahooSymbol(raw: String): String {
            val t = raw.trim().uppercase()
            return if (Regex("^[A-Z]{4}\\d{1,2}[A-Z]?$").matches(t)) "$t.SA" else t
        }

        fun seriesKey(raw: String): String? {
            val t = raw.trim().lowercase().replace(" ", "_").replace("-", "_")
                .replace("í", "i").replace("ó", "o").replace("ç", "c").replace("á", "a")
            return when {
                t in SERIES -> t
                t == "selic_meta" -> "selic"
                t.startsWith("ipca") && (t.contains("12") || t.contains("ano")) -> "ipca_12m"
                t.startsWith("ipca") -> "ipca"
                t.startsWith("igp") -> "igpm"
                t.startsWith("cdi") -> "cdi"
                t == "ptax" || t == "dolar" -> "dolar_ptax"
                t == "euro" -> "euro_ptax"
                else -> null
            }
        }
    }

    /** Moedas e cripto em reais, agora. */
    fun currencies(args: JSONObject): String {
        val codes = currencyCodes(args.optString("moedas").ifBlank { "USD,EUR" })
        if (codes.isEmpty()) return err("Diga as moedas, por exemplo USD, EUR ou BTC.")
        val (c, b) = get("$awesome/json/last/" + codes.joinToString(",") { "$it-BRL" })
        val out = JSONArray()
        if (c == 200) {
            val o = JSONObject(b)
            for (code in codes) {
                val q = o.optJSONObject("${code}BRL") ?: continue
                out.put(JSONObject().put("moeda", code).put("nome", q.optString("name"))
                    .put("compra", q.optString("bid").toDoubleOrNull()).put("venda", q.optString("ask").toDoubleOrNull())
                    .put("variacao_dia_porcento", q.optString("pctChange").toDoubleOrNull())
                    .put("quando", q.optString("create_date")))
            }
        }
        if (out.length() == 0) {
            // Plano B: PTAX do Banco Central (fechamento oficial), para dólar e euro.
            for (code in codes.filter { it in setOf("USD", "EUR", "GBP", "JPY", "CHF", "CAD", "AUD", "DKK", "NOK", "SEK") }) ptax(code)?.let { out.put(it) }
        }
        if (out.length() == 0) return err("Não consegui as cotações agora (${if (c == 0) b else "erro $c"}). Tente de novo em instantes.")
        return JSONObject().put("cotacoes_em_reais", out).put("fonte", "AwesomeAPI e Banco Central").put("aviso", AVISO).toString()
    }

    private fun ptax(code: String): JSONObject? {
        for (back in 0..6) {
            val d = today().minusDays(back.toLong()).format(DateTimeFormatter.ofPattern("MM-dd-yyyy"))
            val url = "$olinda/olinda/servico/PTAX/versao/v1/odata/CotacaoMoedaDia(moeda=@moeda,dataCotacao=@dataCotacao)" +
                "?@moeda='$code'&@dataCotacao='$d'&\$format=json"
            val (c, b) = get(url)
            if (c != 200) continue
            val arr = JSONObject(b).optJSONArray("value") ?: continue
            if (arr.length() == 0) continue
            val last = arr.getJSONObject(arr.length() - 1)
            return JSONObject().put("moeda", code).put("nome", "$code PTAX (Banco Central)")
                .put("compra", last.optDouble("cotacaoCompra")).put("venda", last.optDouble("cotacaoVenda"))
                .put("quando", last.optString("dataHoraCotacao"))
        }
        return null
    }

    /** Indicadores do Banco Central: Selic, CDI, IPCA, IGP-M, PTAX. */
    fun indicators(args: JSONObject): String {
        val asked = args.optString("indicadores").ifBlank { "selic,ipca_12m,cdi" }.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val last = args.optInt("ultimos", 1).coerceIn(1, 24)
        val out = JSONArray()
        val unknown = mutableListOf<String>()
        for (a in asked.take(8)) {
            val key = seriesKey(a) ?: run { unknown += a; null } ?: continue
            val (code, name, unit) = SERIES.getValue(key)
            val (c, b) = series(code, last, retrySleep)
            if (c != 200) { out.put(JSONObject().put("indicador", name).put("erro", "O Banco Central não respondeu (${if (c == 0) b else c}).")); continue }
            val arr = runCatching { JSONArray(b) }.getOrNull() ?: JSONArray()
            out.put(JSONObject().put("indicador", name).put("unidade", unit).put("valores", JSONArray((0 until arr.length()).map {
                val v = arr.getJSONObject(it)
                JSONObject().put("data", v.optString("data")).put("valor", v.optString("valor").toDoubleOrNull())
            })))
        }
        if (out.length() == 0) return err("Não conheço ${unknown.joinToString()}. Use: ${SERIES.keys.joinToString()}.")
        return JSONObject().put("indicadores", out).put("fonte", "Banco Central do Brasil (SGS)").put("aviso", AVISO)
            .apply { if (unknown.isNotEmpty()) put("nao_conheco", JSONArray(unknown)).put("opcoes", JSONArray(SERIES.keys)) }.toString()
    }

    /** Ações, FIIs, ETFs e índices (B3 e exterior). */
    fun stocks(args: JSONObject): String {
        val codes = args.optString("codigos").split(',', ';', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10)
        if (codes.isEmpty()) return err("Diga os códigos, por exemplo PETR4, MXRF11, ^BVSP ou AAPL.")
        val out = JSONArray()
        for (code in codes) {
            val sym = yahooSymbol(code)
            val (c, b) = get("$yahoo/v8/finance/chart/${java.net.URLEncoder.encode(sym, "UTF-8")}?range=5d&interval=1d")
            val meta = if (c == 200) runCatching { JSONObject(b).getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta") }.getOrNull() else null
            if (meta == null) {
                out.put(JSONObject().put("codigo", code).put("erro", if (c == 404 || b.contains("No data found")) "Não achei esse código." else "Não consegui a cotação agora (${if (c == 0) b else c}).")); continue
            }
            val price = meta.optDouble("regularMarketPrice")
            val prev = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose"))
            out.put(JSONObject().put("codigo", code).put("nome", meta.optString("longName").ifBlank { meta.optString("shortName") })
                .put("preco", price).put("moeda", meta.optString("currency"))
                .put("fechamento_anterior", prev)
                .put("variacao_porcento", if (prev > 0) Math.round((price / prev - 1) * 10000) / 100.0 else JSONObject.NULL)
                .put("quando", java.time.Instant.ofEpochSecond(meta.optLong("regularMarketTime")).toString()))
        }
        return JSONObject().put("cotacoes", out).put("fonte", "Yahoo Finance (pode ter atraso)").put("aviso", AVISO).toString()
    }
}
