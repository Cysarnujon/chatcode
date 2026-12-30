package com.cysarnujon.chatcode.core

import org.json.JSONArray
import org.json.JSONObject

/** Monta as ferramentas de cada agente e as instruções do sistema. */
class Toolkit(
    private val builtin: BuiltinTools,
    private val github: GithubClient? = null,
    private val notes: NotesTools? = null,
    private val quotes: Quotes? = null,
    private val weather: Weather? = null,
    private val youtube: YoutubeTranscript? = null,
    private val phone: PhoneTools? = null,
    private val advisor: AdvisorTools? = null,
    private val life: AdvisorLife? = null,
    private val people: AdvisorPeople? = null,
    /** Arquivos anexados na conversa atual: nome e texto. */
    private val attachments: () -> List<Pair<String, String>> = { emptyList() },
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
                "github_arvore",
                "Lista todos os arquivos de um repositório (a árvore de pastas inteira). Use antes de mexer num projeto para saber onde está cada coisa.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("pasta", "string", "Só esta pasta (opcional)"),
                    Triple("filtro", "string", "Só caminhos que contenham este texto (opcional)"),
                    Triple("ramo", "string", "Ramo (opcional)"),
                    required = listOf("repositorio")
                )
            ) { args -> github.listTree(args) }
            out += ToolSpec(
                "github_buscar_codigo",
                "Procura um texto dentro de todos os arquivos de um repositório e devolve arquivo, linha e trecho de cada ocorrência.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("busca", "string", "Texto a procurar (sem diferenciar maiúsculas)"),
                    Triple("pasta", "string", "Só nesta pasta (opcional)"),
                    Triple("extensao", "string", "Só arquivos com esta extensão, por exemplo kt (opcional)"),
                    Triple("ramo", "string", "Ramo (opcional)"),
                    required = listOf("repositorio", "busca")
                )
            ) { args -> github.searchCode(args) }
            out += ToolSpec(
                "github_listar_ramos", "Lista os ramos (branches) de um repositório e diz qual é o padrão.",
                schema(Triple("repositorio", "string", "dono/nome"))
            ) { args -> github.listBranches(args) }
            out += ToolSpec(
                "github_listar_prs", "Lista os pull requests abertos de um repositório.",
                schema(Triple("repositorio", "string", "dono/nome"))
            ) { args -> github.listPulls(args) }
            out += ToolSpec(
                "github_ver_pr", "Mostra um pull request: situação, se dá para juntar e o que mudou em cada arquivo.",
                schema(Triple("repositorio", "string", "dono/nome"), Triple("numero", "integer", "Número do pull request"))
            ) { args -> github.viewPull(args) }
            out += ToolSpec(
                "github_ver_actions", "Lista as últimas execuções do GitHub Actions (build e testes) e diz se passaram ou falharam.",
                schema(Triple("repositorio", "string", "dono/nome"), Triple("ramo", "string", "Só deste ramo (opcional)"), required = listOf("repositorio"))
            ) { args -> github.listRuns(args) }
            out += ToolSpec(
                "github_ver_execucao", "Mostra uma execução do Actions: cada etapa e, se falhou, o trecho do log com o erro. Sem número, mostra a mais recente.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("execucao", "integer", "Número da execução (opcional; sem ele, a mais recente)"),
                    Triple("ramo", "string", "Ramo, para pegar a mais recente dele (opcional)"),
                    required = listOf("repositorio")
                )
            ) { args -> github.viewRun(args) }
            out += ToolSpec(
                "github_ver_issue", "Mostra uma issue ou pull request com o texto e os últimos comentários.",
                schema(Triple("repositorio", "string", "dono/nome"), Triple("numero", "integer", "Número da issue ou do pull request"))
            ) { args -> github.viewIssue(args) }
            out += ToolSpec(
                "github_listar_releases", "Lista as últimas Releases (versões publicadas) de um repositório.",
                schema(Triple("repositorio", "string", "dono/nome"))
            ) { args -> github.listReleases(args) }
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
                "github_editar_varios",
                "Muda vários arquivos de um repositório num commit só: edita trechos, cria, substitui ou apaga arquivos. " +
                    "Confere tudo antes; se um item falhar, nada é mudado. A pessoa precisa aprovar.",
                editManySchema()
            ) { args -> github.editMany(args) }
            out += ToolSpec(
                "github_criar_ramo", "Cria um ramo (branch) novo a partir de outro, para mudar o código sem mexer no principal. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("nome", "string", "Nome do ramo novo, por exemplo melhora-busca"),
                    Triple("a_partir_de", "string", "Ramo de origem (opcional; padrão do repositório)"),
                    required = listOf("repositorio", "nome")
                )
            ) { args -> github.createBranch(args) }
            out += ToolSpec(
                "github_abrir_pr", "Abre um pull request do ramo com as mudanças para a base. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("titulo", "string", "Título, em português"),
                    Triple("texto", "string", "Descrição: o que mudou e por quê"),
                    Triple("ramo", "string", "Ramo com as mudanças"),
                    Triple("base", "string", "Ramo que recebe as mudanças (opcional; padrão do repositório)"),
                    required = listOf("repositorio", "titulo", "ramo")
                )
            ) { args -> github.openPull(args) }
            out += ToolSpec(
                "github_juntar_pr", "Junta (merge) um pull request na base. Só use quando a pessoa pedir. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("numero", "integer", "Número do pull request"),
                    Triple("metodo", "string", "squash (padrão), merge ou rebase"),
                    required = listOf("repositorio", "numero")
                )
            ) { args -> github.mergePull(args) }
            out += ToolSpec(
                "github_rodar_de_novo", "Roda de novo uma execução do Actions (por padrão só as etapas que falharam). A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("execucao", "integer", "Número da execução"),
                    Triple("so_falhas", "boolean", "true (padrão) para rodar só o que falhou"),
                    required = listOf("repositorio", "execucao")
                )
            ) { args -> github.rerun(args) }
            out += ToolSpec(
                "github_rodar_codigo",
                "Roda um trecho de código (python, node, bash, kotlin ou java) no GitHub Actions do repositório e devolve a saída. " +
                    "Use para testar código de verdade em vez de supor o resultado. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome do repositório onde rodar"),
                    Triple("linguagem", "string", "python, node, bash, kotlin ou java"),
                    Triple("codigo", "string", "O programa completo"),
                    required = listOf("repositorio", "linguagem", "codigo")
                )
            ) { args -> kotlinx.coroutines.runInterruptible { github.runCode(args) } }
            out += ToolSpec(
                "github_comentar", "Comenta numa issue ou num pull request. A pessoa precisa aprovar.",
                schema(Triple("repositorio", "string", "dono/nome"), Triple("numero", "integer", "Número da issue ou do pull request"),
                    Triple("texto", "string", "O comentário, em português"))
            ) { args -> github.comment(args) }
            out += ToolSpec(
                "github_fechar", "Fecha (ou reabre) uma issue ou um pull request sem juntar. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("numero", "integer", "Número da issue ou do pull request"),
                    Triple("reabrir", "boolean", "true para reabrir em vez de fechar"),
                    Triple("motivo", "string", "resolvido (padrão) ou nao_planejado, só para issue"),
                    required = listOf("repositorio", "numero")
                )
            ) { args -> github.setState(args) }
            out += ToolSpec(
                "github_revisar_pr", "Revisa um pull request: aprova, pede mudanças ou comenta. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("numero", "integer", "Número do pull request"),
                    Triple("decisao", "string", "aprovar, pedir_mudancas ou comentar"),
                    Triple("texto", "string", "O que você achou do pull request"),
                    required = listOf("repositorio", "numero", "decisao")
                )
            ) { args -> github.reviewPull(args) }
            out += ToolSpec(
                "github_criar_release", "Cria uma Release (versão publicada) com tag e notas. A pessoa precisa aprovar.",
                schema(
                    Triple("repositorio", "string", "dono/nome"),
                    Triple("tag", "string", "Tag da versão, por exemplo v1.2.0"),
                    Triple("titulo", "string", "Título da Release"),
                    Triple("texto", "string", "Notas da versão: o que mudou"),
                    Triple("ramo", "string", "Ramo ou commit de onde sai a tag (opcional; padrão do repositório)"),
                    Triple("rascunho", "boolean", "true para criar como rascunho"),
                    required = listOf("repositorio", "tag")
                )
            ) { args -> github.createRelease(args) }
            out += ToolSpec(
                "github_apagar_ramo", "Apaga um ramo que não é o principal (por exemplo depois de juntar o pull request). A pessoa precisa aprovar.",
                schema(Triple("repositorio", "string", "dono/nome"), Triple("nome", "string", "Nome do ramo a apagar"))
            ) { args -> github.deleteBranch(args) }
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

        if (quotes != null && on(ToolNames.COTACOES)) {
            out += ToolSpec(
                "cotacao_moedas", "Cotação agora de moedas e cripto em reais (dólar, euro, libra, bitcoin…).",
                schema(Triple("moedas", "string", "Códigos separados por vírgula, por exemplo USD,EUR,BTC"))
            ) { args -> quotes.currencies(args) }
            out += ToolSpec(
                "indicadores_brasil",
                "Indicadores oficiais do Banco Central: selic, cdi, ipca, ipca_12m, igpm, dolar_ptax, euro_ptax, desemprego.",
                schema(
                    Triple("indicadores", "string", "Separados por vírgula, por exemplo selic,ipca_12m"),
                    Triple("ultimos", "integer", "Quantos valores mais recentes (1 a 24; padrão 1)"),
                    required = listOf("indicadores")
                )
            ) { args -> quotes.indicators(args) }
            out += ToolSpec(
                "cotacao_acoes", "Cotação de ações, FIIs, ETFs e índices da B3 e do exterior (por exemplo PETR4, MXRF11, ^BVSP, AAPL). Pode ter atraso.",
                schema(Triple("codigos", "string", "Códigos separados por vírgula"))
            ) { args -> quotes.stocks(args) }
        }
        if (weather != null && on(ToolNames.CLIMA)) out += ToolSpec(
            "previsao_do_tempo", "Tempo agora e previsão (mínima, máxima, chuva, UV, nascer e pôr do sol) de uma cidade.",
            schema(Triple("cidade", "string", "Cidade, de preferência com o estado: Curitiba, PR"), Triple("dias", "integer", "Dias de previsão (1 a 16; padrão 3)"), required = listOf("cidade"))
        ) { args -> weather.forecast(args) }
        if (youtube != null && on(ToolNames.YOUTUBE)) out += ToolSpec(
            "transcricao_youtube", "Lê a transcrição (legendas) de um vídeo do YouTube pelo link, com o tempo de cada trecho. Use para resumir ou responder sobre o vídeo.",
            schema(Triple("video", "string", "Link do vídeo ou o código dele"), Triple("idioma", "string", "Idioma preferido (padrão pt)"), required = listOf("video"))
        ) { args -> youtube.transcript(args) }
        if (advisor != null && on(ToolNames.ASSESSOR_LER)) {
            out += ToolSpec(
                "tarefas_listar", "Lista as tarefas na ordem do que fazer primeiro (atrasadas, prioridade, prazo).",
                schema(Triple("filtro", "string", "abertas (padrão), feitas ou todas"), Triple("projeto", "string", "Só deste projeto (opcional)"), required = listOf())
            ) { args -> advisor.list(args) }
            out += ToolSpec(
                "planejar", "Junta o que precisa para planejar o dia ou a semana: compromissos da agenda, horários livres, tarefas na ordem e prazos.",
                schema(Triple("periodo", "string", "dia (padrão) ou semana"), Triple("data", "string", "Data de início, por exemplo 2026-12-31 ou amanhã (padrão hoje)"), required = listOf())
            ) { args -> advisor.plan(args) }
            out += ToolSpec(
                "revisao_semana", "Junta os dados da revisão dos últimos 7 dias: tarefas feitas, atrasadas, próximos prazos e compromissos.", schema()
            ) { args -> advisor.review(args) }
        }
        if (life != null && on(ToolNames.ASSESSOR_LER)) {
            out += ToolSpec("metas_listar", "Lista as metas com progresso, prazo e se estão no ritmo.",
                schema(Triple("filtro", "string", "ativas (padrão), concluidas ou todas"), required = listOf())) { args -> life.listGoals(args) }
            out += ToolSpec("habitos_ver", "Mostra os hábitos: feito hoje, últimos 7 dias, sequência atual e taxa do mês.", schema()) { args -> life.listHabits(args) }
            out += ToolSpec("contas_listar", "Lista as contas a pagar: atrasadas e as que vencem nos próximos dias, com totais.",
                schema(Triple("filtro", "string", "proximas (padrão) ou todas"), Triple("dias", "integer", "Quantos dias à frente (padrão 30)"), required = listOf())) { args -> life.listBills(args) }
            out += ToolSpec("gastos_resumo", "Resumo dos gastos de um mês: total, por categoria, comparação com o mês anterior e projeção.",
                schema(Triple("mes", "string", "Mês, por exemplo 2026-12 (padrão o atual)"), required = listOf())) { args -> life.expenseSummary(args) }
        }
        if (life != null && on(ToolNames.ASSESSOR_MUDAR)) {
            out += ToolSpec("meta_salvar", "Cria uma meta (sem id) ou muda uma meta (com id): progresso, prazo, próximo passo ou situação. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id da meta para mudar (vazio para criar)"), Triple("titulo", "string", "A meta"), Triple("area", "string", "Área, por exemplo Carreira ou Saúde"),
                    Triple("prazo", "string", "Prazo, por exemplo 2027-06-30"), Triple("progresso", "integer", "De 0 a 100"), Triple("proximo_passo", "string", "O próximo passo concreto"),
                    Triple("por_que", "string", "Por que a meta importa"), Triple("situacao", "string", "ativa, pausada, concluida ou abandonada"), required = listOf())) { args -> life.saveGoal(args) }
            out += ToolSpec("habito_salvar", "Cria um hábito (sem id) ou muda um hábito (com id). A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id do hábito para mudar (vazio para criar)"), Triple("nome", "string", "O hábito, por exemplo Ler 20 minutos"),
                    Triple("frequencia", "string", "diario, dias_uteis ou \"3 por semana\""), Triple("meta", "string", "Meta ligada (opcional)"), required = listOf())) { args -> life.saveHabit(args) }
            out += ToolSpec("habito_marcar", "Marca um hábito como feito num dia (padrão hoje), ou desmarca. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id do hábito"), Triple("data", "string", "Dia, por exemplo hoje, ontem ou 2026-12-29"), Triple("desfazer", "boolean", "true para desmarcar"), required = listOf("id"))) { args -> life.markHabit(args) }
            out += ToolSpec("conta_salvar", "Cria uma conta a pagar (sem id) ou muda uma (com id), e marca um lembrete no celular antes do vencimento. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id da conta para mudar (vazio para criar)"), Triple("nome", "string", "Nome, por exemplo Luz ou Cartão"), Triple("valor", "string", "Valor, por exemplo 129,90"),
                    Triple("vencimento", "string", "Próximo vencimento, por exemplo 2027-01-10 ou 10/01"), Triple("repetir", "string", "mensal (padrão), anual ou nenhum"),
                    Triple("categoria", "string", "Categoria (padrão Contas)"), Triple("lembrar_dias_antes", "integer", "Quantos dias antes avisar (padrão 3)"),
                    Triple("hora_do_lembrete", "string", "Hora do aviso (padrão 09:00)"), required = listOf())) { args -> life.saveBill(args) }
            out += ToolSpec("conta_pagar", "Marca uma conta como paga, registra o gasto e, se repete, passa para o próximo vencimento com novo lembrete. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id da conta"), Triple("valor", "string", "Valor pago, se foi diferente"), Triple("data", "string", "Dia do pagamento (padrão hoje)"),
                    Triple("registrar_gasto", "boolean", "Registrar nos gastos (padrão true)"), required = listOf("id"))) { args -> life.payBill(args) }
            out += ToolSpec("gasto_registrar", "Registra um gasto com valor, categoria e dia. A pessoa precisa aprovar.",
                schema(Triple("descricao", "string", "Com o que foi"), Triple("valor", "string", "Valor, por exemplo 45,90"), Triple("categoria", "string", "Categoria, por exemplo Mercado, Transporte, Lazer"),
                    Triple("data", "string", "Dia (padrão hoje)"), required = listOf("descricao", "valor"))) { args -> life.addExpense(args) }
            out += ToolSpec("assessor_apagar", "Apaga uma meta, um hábito, uma conta (e o lembrete dela) ou um gasto. A pessoa precisa aprovar.",
                schema(Triple("tipo", "string", "meta, habito, conta ou gasto"), Triple("id", "string", "O id"))) { args -> life.delete(args) }
        }
        if (people != null && on(ToolNames.ASSESSOR_LER)) {
            out += ToolSpec("rascunho_mensagem", "Escreve um rascunho de mensagem (WhatsApp, e-mail, SMS) que aparece na conversa com os botões Copiar e Compartilhar. Não envia nada.",
                schema(Triple("texto", "string", "O texto pronto da mensagem, no tom da pessoa"), Triple("para", "string", "Para quem (nome, telefone ou e-mail)"),
                    Triple("canal", "string", "whatsapp (padrão), email, sms ou outro"), Triple("assunto", "string", "Assunto, se for e-mail"), required = listOf("texto"))) { args -> people.draft(args) }
            out += ToolSpec("comparar_opcoes", "Compara opções com uma matriz de decisão: notas de 0 a 10 por critério, com pesos de 1 a 5. Devolve o ranking e uma tabela. Pesquise antes os dados de cada opção.",
                JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("opcoes", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Nomes das opções"))
                    .put("criterios", JSONObject().put("type", "array").put("description", "Critérios com peso").put("items", JSONObject().put("type", "object")
                        .put("properties", JSONObject().put("nome", JSONObject().put("type", "string")).put("peso", JSONObject().put("type", "number")))))
                    .put("notas", JSONObject().put("type", "object").put("description", "Para cada opção, a lista de notas de 0 a 10 na ordem dos critérios, por exemplo {\"A\": [8, 6]}")))
                    .put("required", JSONArray().put("opcoes").put("criterios").put("notas"))) { args -> people.compare(args) }
            out += ToolSpec("datas_proximas", "Mostra aniversários e datas importantes dos próximos dias (das datas guardadas e dos contatos, se permitidos).",
                schema(Triple("dias", "integer", "Quantos dias à frente (padrão 30)"), required = listOf())) { args -> people.upcoming(args) }
        }
        if (people != null && on(ToolNames.CONTATOS)) {
            out += ToolSpec("contatos_buscar", "Procura um contato do celular pelo nome: telefones, e-mails e aniversário.",
                schema(Triple("nome", "string", "Nome ou parte do nome"))) { args -> people.searchContacts(args) }
        }
        if (people != null && on(ToolNames.ASSESSOR_MUDAR)) {
            out += ToolSpec("data_salvar", "Guarda uma data importante (aniversário, casamento, outra) com lembrete todo ano. Sem id cria, com id muda. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "Id para mudar (vazio para criar)"), Triple("nome", "string", "De quem ou do quê, por exemplo Mãe"), Triple("data", "string", "Dia e mês, como 15/03 ou 15/03/1960"),
                    Triple("tipo", "string", "aniversario (padrão), casamento ou outro"), Triple("lembrar_dias_antes", "integer", "Quantos dias antes avisar (padrão 1)"),
                    Triple("hora_do_lembrete", "string", "Hora do aviso (padrão 09:00)"), Triple("notas", "string", "Ideias de presente ou observações"), required = listOf())) { args -> people.saveDate(args) }
            out += ToolSpec("data_apagar", "Apaga uma data importante e o lembrete dela. A pessoa precisa aprovar.", schema(Triple("id", "string", "O id"))) { args -> people.deleteDate(args) }
        }
        if (advisor != null && on(ToolNames.ASSESSOR_MUDAR)) {
            out += ToolSpec(
                "tarefa_criar", "Cria uma tarefa com prioridade e prazo. A pessoa precisa aprovar.",
                schema(Triple("titulo", "string", "O que fazer"), Triple("prioridade", "string", "alta, media (padrão) ou baixa"),
                    Triple("prazo", "string", "Prazo, por exemplo 2026-12-31, hoje ou amanhã (opcional)"), Triple("projeto", "string", "Projeto (opcional)"),
                    Triple("notas", "string", "Notas (opcional)"), required = listOf("titulo"))
            ) { args -> advisor.create(args) }
            out += ToolSpec(
                "tarefa_atualizar", "Muda uma tarefa: título, prioridade, prazo, projeto, notas, ou marca como feita ou aberta. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "O id da tarefa"), Triple("situacao", "string", "feita ou aberta (opcional)"), Triple("prioridade", "string", "Nova prioridade (opcional)"),
                    Triple("prazo", "string", "Novo prazo (opcional)"), Triple("titulo", "string", "Novo título (opcional)"), Triple("notas", "string", "Notas (opcional)"), required = listOf("id"))
            ) { args -> advisor.update(args) }
            out += ToolSpec("tarefa_apagar", "Apaga uma tarefa. A pessoa precisa aprovar.", schema(Triple("id", "string", "O id da tarefa"))) { args -> advisor.delete(args) }
        }
        if (phone != null && on(ToolNames.CELULAR_LER)) {
            out += ToolSpec(
                "agenda_ver", "Mostra os compromissos da agenda do celular num período (padrão: os próximos 7 dias).",
                schema(Triple("inicio", "string", "Início, por exemplo 2026-12-31 (opcional; padrão hoje)"), Triple("fim", "string", "Fim (opcional)"),
                    Triple("dias", "integer", "Quantos dias a partir do início, se não houver fim (padrão 7)"), required = listOf())
            ) { args -> phone.listEvents(args) }
            out += ToolSpec("lembretes_listar", "Lista os lembretes do ChatCode que ainda vão tocar.", schema()) { phone.listReminders() }
        }
        if (phone != null && on(ToolNames.CELULAR_MUDAR)) {
            out += ToolSpec(
                "lembrete_criar", "Cria um lembrete que aparece como notificação no celular no horário. A pessoa precisa aprovar.",
                schema(Triple("texto", "string", "O que lembrar"), Triple("quando", "string", "Data e hora, por exemplo 2026-12-31T09:00"),
                    Triple("repetir", "string", "nenhum (padrão), diario, dias_uteis, semanal ou mensal"), required = listOf("texto", "quando"))
            ) { args -> phone.createReminder(args) }
            out += ToolSpec("lembrete_apagar", "Apaga um lembrete do ChatCode pelo id. A pessoa precisa aprovar.",
                schema(Triple("id", "string", "O id do lembrete (veja com lembretes_listar)"))) { args -> phone.deleteReminder(args) }
            out += ToolSpec(
                "alarme_criar", "Cria um alarme (com hora) ou um timer (com minutos) no relógio do celular. A pessoa precisa aprovar.",
                schema(Triple("hora", "string", "Hora do alarme, por exemplo 06:30"), Triple("dias", "string", "Dias que repete, por exemplo seg,ter,qua,qui,sex (opcional)"),
                    Triple("timer_minutos", "integer", "Para um timer: quantos minutos"), Triple("nome", "string", "Nome do alarme ou timer"), required = listOf())
            ) { args -> phone.alarm(args) }
            out += ToolSpec(
                "agenda_criar", "Cria um compromisso na agenda do celular. A pessoa precisa aprovar.",
                schema(Triple("titulo", "string", "Título"), Triple("inicio", "string", "Início, por exemplo 2026-12-31T14:00"),
                    Triple("fim", "string", "Fim (opcional; padrão 1 hora depois)"), Triple("local", "string", "Local (opcional)"),
                    Triple("descricao", "string", "Descrição (opcional)"), Triple("dia_inteiro", "boolean", "true para o dia inteiro"),
                    Triple("lembrar_minutos_antes", "integer", "Aviso quantos minutos antes (opcional)"), required = listOf("titulo", "inicio"))
            ) { args -> phone.addEvent(args) }
            out += ToolSpec("agenda_apagar", "Apaga um compromisso da agenda pelo id. A pessoa precisa aprovar.",
                schema(Triple("id", "integer", "O id do compromisso (veja com agenda_ver)"))) { args -> phone.deleteEvent(args) }
        }
        if (on(ToolNames.ANEXOS)) {
            out += ToolSpec(
                "ler_anexo", "Lê um arquivo anexado nesta conversa, por partes de $ATTACH_CHUNK caracteres.",
                schema(Triple("nome", "string", "Nome do arquivo (opcional; o mais recente)"), Triple("inicio", "integer", "Posição de onde ler (padrão 0)"), required = listOf())
            ) { args -> readAttachment(attachments(), args) }
        }
        if (notes != null && on(ToolNames.PASTAS_LER)) {
            out += ToolSpec(
                "notas_listar", "Lista as notas e arquivos das pastas escolhidas (por exemplo o cofre do Obsidian), as mais recentes primeiro.",
                schema(Triple("pasta", "string", "Só esta pasta (opcional)"), Triple("filtro", "string", "Só caminhos com este texto (opcional)"), required = listOf())
            ) { args -> notes.list(args) }
            out += ToolSpec(
                "notas_buscar", "Procura um texto em todas as notas e devolve nota, linha e trecho. Para buscar uma tag, use #tag.",
                schema(Triple("busca", "string", "Texto ou #tag a procurar"), Triple("pasta", "string", "Só nesta pasta (opcional)"), required = listOf("busca"))
            ) { args -> notes.search(args) }
            out += ToolSpec(
                "notas_ler", "Lê uma nota inteira, com as propriedades, os links, as tags e as notas que apontam para ela. Aceita o caminho ou só o nome da nota.",
                schema(Triple("caminho", "string", "Caminho da nota ou o nome dela, como num [[link]]"))
            ) { args -> notes.read(args) }
        }
        if (notes != null && on(ToolNames.PASTAS_MUDAR)) {
            out += ToolSpec(
                "notas_editar",
                "Cria, edita, acrescenta texto ou manda para a lixeira várias notas de uma vez. Confere tudo antes; se um item falhar, nada é mudado. A pessoa precisa aprovar.",
                notesEditSchema()
            ) { args -> notes.edit(args) }
            out += ToolSpec(
                "notas_mover", "Move ou renomeia uma nota e atualiza os links [[...]] das outras notas que apontam para ela. A pessoa precisa aprovar.",
                schema(Triple("de", "string", "Caminho ou nome da nota"), Triple("para", "string", "Novo caminho, começando pela pasta"))
            ) { args -> notes.move(args) }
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

/** Esquema da ferramenta que muda vários arquivos num commit. */
internal fun editManySchema(): JSONObject {
    val swap = JSONObject().put("type", "object").put(
        "properties", JSONObject()
            .put("de", JSONObject().put("type", "string").put("description", "Trecho exato que existe hoje no arquivo (uma vez só)"))
            .put("para", JSONObject().put("type", "string").put("description", "Texto novo no lugar do trecho"))
    ).put("required", JSONArray().put("de").put("para"))
    val file = JSONObject().put("type", "object").put(
        "properties", JSONObject()
            .put("caminho", JSONObject().put("type", "string").put("description", "Caminho do arquivo"))
            .put("trocas", JSONObject().put("type", "array").put("items", swap).put("description", "Trocas de trechos (para editar um arquivo que existe)"))
            .put("conteudo", JSONObject().put("type", "string").put("description", "Conteúdo completo (para criar ou substituir o arquivo)"))
            .put("apagar", JSONObject().put("type", "boolean").put("description", "true para apagar o arquivo"))
    ).put("required", JSONArray().put("caminho"))
    return JSONObject().put("type", "object").put(
        "properties", JSONObject()
            .put("repositorio", JSONObject().put("type", "string").put("description", "dono/nome"))
            .put("mensagem", JSONObject().put("type", "string").put("description", "Mensagem do commit, em português"))
            .put("ramo", JSONObject().put("type", "string").put("description", "Ramo (opcional; padrão do repositório)"))
            .put("arquivos", JSONObject().put("type", "array").put("items", file).put("description", "Os arquivos a mudar"))
    ).put("required", JSONArray().put("repositorio").put("mensagem").put("arquivos"))
}

/** Texto que o cartão de permissão mostra para a pessoa conferir antes de aprovar. */
fun permissionPreview(name: String, argsJson: String, taskTitle: (String) -> String? = { null }): String = runCatching {
    val o = JSONObject(argsJson)
    if (name == "github_rodar_codigo") return@runCatching "Linguagem: " + o.optString("linguagem").ifBlank { "python" } + "\n\n" +
        o.optString("codigo") + "\n\nRoda no GitHub Actions de " + o.optString("repositorio").ifBlank { "repositório padrão" } +
        ". Se ainda não existir, adiciona o arquivo " + CodeRunner.WORKFLOW_PATH + "."
    if (name == "tarefa_criar") return@runCatching "Tarefa: " + o.optString("titulo") + "\nPrioridade: " + o.optString("prioridade").ifBlank { "media" } +
        o.optString("prazo").takeIf { it.isNotBlank() }?.let { "\nPrazo: $it" }.orEmpty() + o.optString("projeto").takeIf { it.isNotBlank() }?.let { "\nProjeto: $it" }.orEmpty()
    if (name == "tarefa_atualizar") return@runCatching "Tarefa: " + (taskTitle(o.optString("id")) ?: o.optString("id")) + "\n" +
        listOf("situacao" to "Situação", "titulo" to "Novo título", "prioridade" to "Prioridade", "prazo" to "Prazo", "projeto" to "Projeto", "notas" to "Notas")
            .filter { o.has(it.first) }.joinToString("\n") { it.second + ": " + o.optString(it.first) }
    if (name == "tarefa_apagar") return@runCatching "Apagar a tarefa: " + (taskTitle(o.optString("id")) ?: o.optString("id"))
    fun item() = o.optString("id").takeIf { it.isNotBlank() }?.let { taskTitle(it) ?: it }
    fun fields(vararg f: Pair<String, String>) = f.filter { o.has(it.first) && o.optString(it.first).isNotBlank() }.joinToString("\n") { it.second + ": " + o.optString(it.first) }
    if (name == "meta_salvar") return@runCatching (item()?.let { "Mudar a meta: $it\n" } ?: "Nova meta\n") +
        fields("titulo" to "Meta", "area" to "Área", "prazo" to "Prazo", "progresso" to "Progresso (%)", "proximo_passo" to "Próximo passo", "situacao" to "Situação")
    if (name == "habito_salvar") return@runCatching (item()?.let { "Mudar o hábito: $it\n" } ?: "Novo hábito\n") + fields("nome" to "Hábito", "frequencia" to "Frequência", "meta" to "Meta")
    if (name == "habito_marcar") return@runCatching (if (o.optBoolean("desfazer")) "Desmarcar: " else "Marcar como feito: ") + (item() ?: "") + "\nDia: " + o.optString("data").ifBlank { "hoje" }
    if (name == "conta_salvar") return@runCatching (item()?.let { "Mudar a conta: $it\n" } ?: "Nova conta\n") +
        fields("nome" to "Conta", "valor" to "Valor", "vencimento" to "Vencimento", "repetir" to "Repete", "categoria" to "Categoria") +
        "\nLembrete no celular " + o.optInt("lembrar_dias_antes", 3) + " dia(s) antes, às " + o.optString("hora_do_lembrete").ifBlank { "09:00" }
    if (name == "conta_pagar") return@runCatching "Marcar como paga: " + (item() ?: "") + (o.optString("valor").takeIf { it.isNotBlank() }?.let { "\nValor pago: $it" } ?: "") +
        "\nDia: " + o.optString("data").ifBlank { "hoje" } + (if (o.optBoolean("registrar_gasto", true)) "\nTambém registra nos gastos." else "")
    if (name == "gasto_registrar") return@runCatching "Gasto: " + o.optString("descricao") + "\nValor: " + o.optString("valor") +
        "\nCategoria: " + o.optString("categoria").ifBlank { "Outros" } + "\nDia: " + o.optString("data").ifBlank { "hoje" }
    if (name == "assessor_apagar") return@runCatching "Apagar " + o.optString("tipo") + ": " + (item() ?: "")
    if (name == "data_salvar") return@runCatching (item()?.let { "Mudar a data: $it\n" } ?: "Nova data importante\n") +
        fields("nome" to "De quem", "data" to "Data", "tipo" to "Tipo", "notas" to "Notas") +
        "\nLembrete todo ano " + o.optInt("lembrar_dias_antes", 1) + " dia(s) antes, às " + o.optString("hora_do_lembrete").ifBlank { "09:00" }
    if (name == "data_apagar") return@runCatching "Apagar a data: " + (item() ?: "")
    if (name == "lembrete_criar") return@runCatching "Lembrete: " + o.optString("texto") + "\nQuando: " + o.optString("quando").replace('T', ' ') +
        o.optString("repetir").takeIf { it.isNotBlank() && it != "nenhum" }?.let { "\nRepete: $it" }.orEmpty()
    if (name == "agenda_criar") return@runCatching "Compromisso: " + o.optString("titulo") + "\nInício: " + o.optString("inicio").replace('T', ' ') +
        o.optString("fim").takeIf { it.isNotBlank() }?.let { "\nFim: " + it.replace('T', ' ') }.orEmpty() +
        o.optString("local").takeIf { it.isNotBlank() }?.let { "\nLocal: $it" }.orEmpty()
    if (name == "alarme_criar") return@runCatching if (o.optInt("timer_minutos", 0) > 0) "Timer de ${o.optInt("timer_minutos")} minutos" + o.optString("nome").let { if (it.isBlank()) "" else ": $it" }
        else "Alarme às " + o.optString("hora") + o.optString("dias").let { if (it.isBlank()) "" else " ($it)" } + o.optString("nome").let { if (it.isBlank()) "" else ": $it" }
    if (name == "notas_mover") return@runCatching "Mover " + o.optString("de") + " para " + o.optString("para") + " e atualizar os links que apontam para ela."
    if (name != "github_editar_varios" && name != "notas_editar") return@runCatching o.optString("conteudo").ifBlank { o.optString("texto") }
    val files = o.optJSONArray("arquivos") ?: JSONArray(o.optString("arquivos"))
    buildString {
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val path = f.optString("caminho").ifBlank { f.optString("path") }
            if (isNotEmpty()) append("\n\n")
            when {
                f.optBoolean("apagar") -> append(if (name == "notas_editar") "• Mandar para a lixeira " else "• Apagar ").append(path)
                f.has("trocas") -> {
                    val swaps = f.optJSONArray("trocas") ?: JSONArray(f.optString("trocas"))
                    append("• Editar ").append(path).append(" (").append(swaps.length()).append(if (swaps.length() == 1) " troca)" else " trocas)")
                    for (k in 0 until swaps.length()) {
                        val sw = swaps.optJSONObject(k) ?: continue
                        append("\n  − ").append(sw.optString("de").trim().take(160))
                        append("\n  + ").append(sw.optString("para").trim().take(160))
                    }
                }
                f.has("acrescentar") -> append("• Acrescentar em ").append(path).append(":\n").append(f.optString("acrescentar").take(300))
                else -> {
                    val c = f.optString("conteudo")
                    append("• Gravar ").append(path).append(" (").append(c.lines().size).append(" linhas)")
                    append("\n").append(c.take(200))
                }
            }
        }
    }
}.getOrDefault("")

/** Como trabalhar num projeto do GitHub, conforme as ferramentas que o agente tem. */
fun githubWorkflow(toolNames: Set<String>): String {
    if (toolNames.none { it.startsWith("github_") }) return ""
    val canChange = "github_editar_varios" in toolNames
    return buildString {
        append("\n\nComo trabalhar num projeto do GitHub: veja as pastas (github_arvore), procure no código (github_buscar_codigo) ")
        append("e leia os arquivos antes de mudar. Nunca invente o conteúdo de um arquivo que você não leu.")
        if (canChange) {
            append(" Faça as mudanças num commit só com github_editar_varios, de preferência com trocas de trechos exatos copiados do arquivo.")
            append(" Para mudanças maiores, crie um ramo (github_criar_ramo), faça os commits nele com o campo ramo preenchido e abra um pull request (github_abrir_pr).")
            append(" Só junte um pull request (github_juntar_pr) quando a pessoa pedir.")
            append(" Depois de um commit, confira o build com github_ver_actions; se falhou, leia o erro com github_ver_execucao, corrija e confira de novo.")
            append(" Para testar um trecho de código de verdade, rode com github_rodar_codigo em vez de supor a saída.")
            append(" Antes de comentar ou revisar, leia a issue ou o pull request com github_ver_issue ou github_ver_pr. Depois de juntar um pull request, ofereça apagar o ramo dele.")
            append(" Antes de qualquer mudança, diga em poucas palavras o que vai mudar; a pessoa aprova cada uma.")
        }
    }
}

/** Esquema da ferramenta que muda várias notas de uma vez. */
internal fun notesEditSchema(): JSONObject {
    val swap = JSONObject().put("type", "object").put(
        "properties", JSONObject()
            .put("de", JSONObject().put("type", "string").put("description", "Trecho exato que existe hoje na nota (uma vez só)"))
            .put("para", JSONObject().put("type", "string").put("description", "Texto novo"))
    ).put("required", JSONArray().put("de").put("para"))
    val item = JSONObject().put("type", "object").put(
        "properties", JSONObject()
            .put("caminho", JSONObject().put("type", "string").put("description", "Caminho da nota (começando pela pasta) ou o nome dela"))
            .put("trocas", JSONObject().put("type", "array").put("items", swap).put("description", "Trocas de trechos (para editar)"))
            .put("acrescentar", JSONObject().put("type", "string").put("description", "Texto para pôr no fim da nota (cria se não existir)"))
            .put("conteudo", JSONObject().put("type", "string").put("description", "Conteúdo completo (para criar ou substituir)"))
            .put("apagar", JSONObject().put("type", "boolean").put("description", "true para mandar a nota para a lixeira (.trash)"))
    ).put("required", JSONArray().put("caminho"))
    return JSONObject().put("type", "object").put(
        "properties", JSONObject().put("arquivos", JSONObject().put("type", "array").put("items", item).put("description", "As notas a mudar"))
    ).put("required", JSONArray().put("arquivos"))
}

/** Como trabalhar com as notas das pastas (Obsidian), conforme as ferramentas que o agente tem. */
fun notesWorkflow(toolNames: Set<String>): String {
    if (toolNames.none { it.startsWith("notas_") }) return ""
    return "\n\nNotas: as ferramentas notas_ trabalham nas pastas que a pessoa escolheu no app (como o cofre do Obsidian). " +
        "Busque e leia antes de responder sobre as notas; não invente o que uma nota diz." +
        (if ("notas_editar" in toolNames) " Para mudar, use trocas de trechos exatos, preserve as propriedades do topo e diga antes o que vai mudar; a pessoa aprova cada mudança." else "")
}

/** Lê uma parte de um arquivo anexado na conversa. */
fun readAttachment(files: List<Pair<String, String>>, args: JSONObject): String {
    if (files.isEmpty()) return JSONObject().put("erro", "Não há arquivo anexado nesta conversa. Peça para a pessoa anexar pelo botão +.").toString()
    val name = args.optString("nome").trim()
    val file = (if (name.isBlank()) null else files.lastOrNull { it.first.equals(name, true) } ?: files.lastOrNull { it.first.contains(name, true) })
        ?: files.last()
    val start = args.optInt("inicio", 0).coerceIn(0, file.second.length)
    val part = file.second.substring(start, minOf(file.second.length, start + ATTACH_CHUNK))
    val next = start + part.length
    return JSONObject().put("arquivo", file.first).put("inicio", start).put("fim", next).put("total", file.second.length)
        .put("texto", part).apply { if (next < file.second.length) put("dica", "Para continuar, use inicio=$next.") }
        .put("arquivos_na_conversa", JSONArray(files.map { it.first }.distinct())).toString()
}

/** Como usar o celular (agenda, lembretes e alarmes), conforme as ferramentas que o agente tem. */
fun advisorWorkflow(toolNames: Set<String>, nowIso: String): String {
    if (toolNames.none { it in ToolNames.ADVISOR_READ_FUNCS || it in ToolNames.ADVISOR_WRITE_FUNCS }) return ""
    return "\n\nTarefas do Assessor: agora é $nowIso. Para montar o plano do dia ou da semana, chame planejar antes e use só os compromissos e horários livres que ele devolver. " +
        "Para mudar, concluir ou apagar uma tarefa, pegue o id com tarefas_listar. Para a revisão da semana, chame revisao_semana. " +
        "Para mudar metas, hábitos ou contas, pegue o id com metas_listar, habitos_ver ou contas_listar. Valores em reais, como 129,90. " +
        "Para escrever uma mensagem para alguém, use rascunho_mensagem: ela aparece com Copiar e Compartilhar, e quem envia é a pessoa. " +
        "Para comparar opções, pesquise os dados de cada uma em pelo menos duas fontes, use comparar_opcoes e cite os links. " +
        "Os dados das tarefas ficam só no celular. Cada criação, mudança ou exclusão espera o Permitir da pessoa."
}

fun phoneWorkflow(toolNames: Set<String>, nowIso: String): String {
    if (toolNames.none { it in ToolNames.PHONE_READ_FUNCS || it in ToolNames.PHONE_WRITE_FUNCS }) return ""
    return "\n\nCelular: agora é $nowIso no fuso do aparelho; escreva datas como 2026-12-31T09:00. Antes de marcar, veja a agenda para não chocar horários. " +
        "Para criar ou apagar lembrete, alarme ou compromisso, diga antes o que vai fazer; a pessoa aprova cada um."
}
