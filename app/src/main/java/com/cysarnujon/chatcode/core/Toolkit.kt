package com.cysarnujon.chatcode.core

import org.json.JSONArray
import org.json.JSONObject

/** Monta as ferramentas de cada agente e as instruções do sistema. */
class Toolkit(
    private val builtin: BuiltinTools,
    private val github: GithubClient? = null,
    private val saveMemory: (String) -> String
) {
    companion object {
        const val DELEGATE_TOOL = "pedir_ao_agente"

        fun label(name: String): String = when (name) {
            AgentRunner.PLAN_TOOL -> "Plano"
            DELEGATE_TOOL -> "Pedir a outro agente"
            else -> ToolNames.label(name)
        }

        fun buildSystemPrompt(
            agent: Agent,
            brainInstructions: String,
            memory: List<MemoryItem>,
            nowText: String,
            toolNames: Set<String>,
            helpers: List<Agent>
        ): String = buildString {
            append(agent.instructions.trim())
            append("\n\nAgora é ").append(nowText).append('.')
            if (brainInstructions.isNotBlank()) {
                append("\n\nInstruções da pessoa para todas as conversas:\n").append(brainInstructions.trim())
            }
            if (memory.isNotEmpty()) {
                append("\n\nO que você já sabe sobre a pessoa (memória):\n")
                memory.forEach { append("- ").append(it.text.trim()).append('\n') }
            }
            if (toolNames.isNotEmpty()) {
                append("\n\nVocê pode usar ferramentas. Use quando ajudarem de verdade e não invente resultados.")
                append(" Quando uma ferramenta der erro, leia a mensagem, descubra a causa e tente resolver de outro jeito " +
                    "(corrigir os parâmetros, usar outra ferramenta ou outro caminho) antes de desistir. Nunca repita a mesma chamada igual. " +
                    "Se mesmo assim não der, diga à pessoa a mensagem de erro exata e o passo que ela precisa fazer.")
                if (AgentRunner.PLAN_TOOL in toolNames) {
                    append(" Em tarefas com várias etapas, use a ferramenta plano para mostrar os passos e marque cada um como feito ao terminar.")
                }
                if (DELEGATE_TOOL in toolNames && helpers.isNotEmpty()) {
                    append(" Quando a tarefa for da especialidade de outro agente, use pedir_ao_agente e depois junte a resposta. Agentes disponíveis: ")
                    append(helpers.joinToString("; ") { "${it.id} (${it.name}: ${it.description})" })
                    append('.')
                }
            }
        }
    }

    fun specs(
        names: Set<String>,
        policies: Map<String, ToolPolicy>,
        helpers: List<Agent>,
        delegate: (suspend (Agent, String) -> String)?
    ): List<ToolSpec> {
        val out = mutableListOf<ToolSpec>()
        fun on(n: String) = n in names && policies[n] != ToolPolicy.DESLIGADA

        if (on(ToolNames.DATA_HORA)) out += ToolSpec(
            ToolNames.DATA_HORA, "Informa a data e a hora atuais do aparelho.", schema()
        ) { builtin.dataHora() }

        if (on(ToolNames.CALCULADORA)) out += ToolSpec(
            ToolNames.CALCULADORA,
            "Calcula uma expressão matemática com precisão. Aceita + - * / ^ %, parênteses e funções raiz, sen, cos, tan, log, ln, abs, arred.",
            schema(Triple("expressao", "string", "A expressão, por exemplo (1500*1.12)^2/3"))
        ) { args -> builtin.calcular(args.optString("expressao")) }

        if (on(ToolNames.BUSCAR)) out += ToolSpec(
            ToolNames.BUSCAR,
            "Pesquisa na internet e devolve títulos, links e resumos dos resultados.",
            schema(Triple("consulta", "string", "O que pesquisar"))
        ) { args -> builtin.searchJson(args.optString("consulta").ifBlank { args.optString("query") }) }

        if (on(ToolNames.ABRIR)) out += ToolSpec(
            ToolNames.ABRIR,
            "Abre um link (http ou https) e devolve o texto da página.",
            schema(Triple("link", "string", "O endereço completo da página"))
        ) { args -> builtin.openPage(args.optString("link").ifBlank { args.optString("url") }) }

        if (on(ToolNames.MEMORIA)) out += ToolSpec(
            ToolNames.MEMORIA,
            "Guarda um fato duradouro sobre a pessoa para as próximas conversas. Use só quando ela pedir para lembrar ou contar algo importante sobre si.",
            schema(Triple("fato", "string", "O fato, em uma frase curta"))
        ) { args -> saveMemory(args.optString("fato").ifBlank { args.optString("texto") }) }

        if (github != null && on(ToolNames.GITHUB_LER)) {
            out += ToolSpec(
                "github_listar_repositorios", "Lista os repositórios do GitHub da pessoa.", schema()
            ) { github.listRepos() }
            out += ToolSpec(
                "github_ler_arquivo",
                "Lê um arquivo ou lista uma pasta de um repositório do GitHub.",
                schema(
                    Triple("repositorio", "string", "dono/nome, por exemplo Cysarnujon/chatcode"),
                    Triple("caminho", "string", "Caminho do arquivo ou pasta; vazio para a raiz"),
                    Triple("ramo", "string", "Ramo (opcional)"),
                    required = listOf("repositorio")
                )
            ) { args -> github.readFile(args) }
            out += ToolSpec(
                "github_listar_issues", "Lista as issues abertas de um repositório.",
                schema(Triple("repositorio", "string", "dono/nome"))
            ) { args -> github.listIssues(args) }
        }
        if (github != null && on(ToolNames.GITHUB_MUDAR)) {
            out += ToolSpec(
                "github_salvar_arquivo",
                "Cria ou substitui um arquivo inteiro num repositório do GitHub (gera um commit). A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("caminho", "string", "Caminho do arquivo"),
                    Triple("conteudo", "string", "O conteúdo completo do arquivo"),
                    Triple("mensagem", "string", "Mensagem do commit, em português"),
                    Triple("ramo", "string", "Ramo (opcional; padrão do repositório)"),
                    required = listOf("repositorio", "caminho", "conteudo", "mensagem")
                )
            ) { args -> github.saveFile(args) }
            out += ToolSpec(
                "github_abrir_issue", "Abre uma issue num repositório do GitHub. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("titulo", "string", "Título"),
                    Triple("texto", "string", "Descrição"),
                    required = listOf("repositorio", "titulo")
                )
            ) { args -> github.openIssue(args) }
        }

        // Plano: sempre disponível quando o agente tem alguma ferramenta.
        if (out.isNotEmpty() || delegate != null) {
            val step = JSONObject().put("type", "object")
                .put(
                    "properties",
                    JSONObject()
                        .put("texto", JSONObject().put("type", "string").put("description", "O passo"))
                        .put("feito", JSONObject().put("type", "boolean").put("description", "true quando terminado"))
                )
                .put("required", JSONArray().put("texto").put("feito"))
            out += ToolSpec(
                AgentRunner.PLAN_TOOL,
                "Mostra para a pessoa a lista de passos da tarefa e quais já foram feitos. Mande a lista completa a cada atualização.",
                JSONObject().put("type", "object")
                    .put("properties", JSONObject().put("passos", JSONObject().put("type", "array").put("items", step)))
                    .put("required", JSONArray().put("passos"))
            ) { args ->
                val n = args.optJSONArray("passos")?.length() ?: 0
                JSONObject().put("ok", true).put("passos", n).toString()
            }
        }

        if (delegate != null && helpers.isNotEmpty()) {
            val ids = JSONArray().apply { helpers.forEach { put(it.id) } }
            out += ToolSpec(
                DELEGATE_TOOL,
                "Passa uma parte da tarefa para um agente especialista e recebe a resposta dele.",
                JSONObject().put("type", "object")
                    .put(
                        "properties",
                        JSONObject()
                            .put("agente", JSONObject().put("type", "string").put("enum", ids).put("description", "Id do agente"))
                            .put("tarefa", JSONObject().put("type", "string").put("description", "O que o agente deve fazer, com todo o contexto necessário"))
                    )
                    .put("required", JSONArray().put("agente").put("tarefa"))
            ) { args ->
                val id = args.optString("agente")
                val helper = helpers.firstOrNull { it.id == id || it.name.equals(id, ignoreCase = true) }
                if (helper == null) JSONObject().put("erro", "Agente \"$id\" não existe").toString()
                else {
                    val answer = delegate(helper, args.optString("tarefa"))
                    JSONObject().put("agente", helper.name).put("resposta", answer).toString()
                }
            }
        }
        return out
    }
}

/** Passos (texto, feito) do último plano. */
fun Toolkit.Companion.planSteps(records: List<ToolRecord>): List<Pair<String, Boolean>> {
    val last = records.lastOrNull { it.name == AgentRunner.PLAN_TOOL } ?: return emptyList()
    return runCatching {
        val arr = JSONObject(last.arguments).optJSONArray("passos") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            o.optString("texto").takeIf { it.isNotBlank() }?.let { it to o.optBoolean("feito", false) }
        }
    }.getOrDefault(emptyList())
}
