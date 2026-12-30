package com.cysarnujon.chatcode.core

/** Provedores que já vêm no app e funcionam sem chave. */
val DEFAULT_PROVIDERS: List<Provider> = listOf(
    Provider(
        id = "kilo",
        name = "Kilo (sem chave)",
        baseUrl = "https://ai-gateway.kilo.ai/api/v1",
        models = listOf(
            "kilo-auto/free",
            "nvidia/nemotron-3.5-super-vl:free",
            "openrouter/free"
        ),
        builtIn = true,
        note = "Não precisa de chave nem conta."
    ),
    Provider(
        id = "pollinations",
        name = "Pollinations (sem chave)",
        baseUrl = "https://text.pollinations.ai/openai",
        models = listOf("openai-fast"),
        builtIn = true,
        note = "Não precisa de chave. Tem pausa entre uma resposta e outra."
    ),
    Provider(
        id = "ovhcloud",
        name = "OVHcloud (sem chave)",
        baseUrl = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1",
        models = listOf("gpt-oss-120b", "Meta-Llama-3_3-70B-Instruct", "gpt-oss-20b"),
        builtIn = true,
        note = "Uso anônimo, poucos pedidos por minuto."
    )
)

/** Modelos prontos (todos com uso gratuito) para preencher o formulário de novo provedor. */
data class ProviderTemplate(
    val name: String,
    val baseUrl: String,
    val keyUrl: String,
    val models: List<String> = emptyList()
)

val PROVIDER_TEMPLATES: List<ProviderTemplate> = listOf(
    ProviderTemplate("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "https://aistudio.google.com/apikey"),
    ProviderTemplate("Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys"),
    ProviderTemplate("OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/keys"),
    ProviderTemplate("NVIDIA", "https://integrate.api.nvidia.com/v1", "https://build.nvidia.com"),
    ProviderTemplate("Mistral", "https://api.mistral.ai/v1", "https://console.mistral.ai/api-keys"),
    ProviderTemplate("Cerebras", "https://api.cerebras.ai/v1", "https://cloud.cerebras.ai"),
    ProviderTemplate("Z.ai (GLM)", "https://api.z.ai/api/paas/v4", "https://z.ai/manage-apikey/apikey-list"),
    ProviderTemplate("Ollama (no PC)", "http://192.168.0.10:11434/v1", ""),
    ProviderTemplate("LM Studio (no PC)", "http://192.168.0.10:1234/v1", "")
)

object ToolNames {
    const val DATA_HORA = "data_hora"
    const val CALCULADORA = "calculadora"
    const val BUSCAR = "buscar_na_web"
    const val ABRIR = "abrir_pagina"
    const val MEMORIA = "salvar_memoria"
    /** Grupos: ler o GitHub e mudar o GitHub (mudar sempre pede o sim). */
    const val GITHUB_LER = "github_ler"
    const val GITHUB_MUDAR = "github_mudar"
    /** Grupos: ler e mudar as notas das pastas do celular (mudar sempre pede o sim). */
    const val PASTAS_LER = "pastas_ler"
    const val PASTAS_MUDAR = "pastas_mudar"
    /** Cotações de moedas, ações e indicadores (só leitura, grátis). */
    const val COTACOES = "cotacoes"
    /** Ler de novo os arquivos anexados na conversa. */
    const val ANEXOS = "anexos"
    /** Celular: ver agenda e lembretes; criar ou apagar lembretes, alarmes e compromissos (mudar sempre pede o sim). */
    const val CELULAR_LER = "celular_ler"
    const val CELULAR_MUDAR = "celular_mudar"
    val PHONE_READ_FUNCS = listOf("agenda_ver", "lembretes_listar")
    val PHONE_WRITE_FUNCS = listOf("lembrete_criar", "lembrete_apagar", "alarme_criar", "agenda_criar", "agenda_apagar")
    /** Assessor: tarefas, plano e revisão (mudar sempre pede o sim). */
    const val ASSESSOR_LER = "assessor_ler"
    const val ASSESSOR_MUDAR = "assessor_mudar"
    /** Contatos do celular: ler pede o sim (dá para liberar na aba Ferramentas). */
    const val CONTATOS = "contatos"
    val CONTACT_FUNCS = listOf("contatos_buscar")
    val ADVISOR_READ_FUNCS = listOf("tarefas_listar", "planejar", "revisao_semana", "metas_listar", "habitos_ver", "contas_listar", "gastos_resumo",
        "rascunho_mensagem", "comparar_opcoes", "datas_proximas")
    val ADVISOR_WRITE_FUNCS = listOf("tarefa_criar", "tarefa_atualizar", "tarefa_apagar", "meta_salvar", "habito_salvar", "habito_marcar",
        "conta_salvar", "conta_pagar", "gasto_registrar", "assessor_apagar", "data_salvar", "data_apagar")
    const val CLIMA = "clima"
    const val YOUTUBE = "youtube"
    val ALL = listOf(DATA_HORA, CALCULADORA, BUSCAR, ABRIR, MEMORIA, COTACOES, ANEXOS, CLIMA, YOUTUBE, CELULAR_LER, CELULAR_MUDAR, ASSESSOR_LER, ASSESSOR_MUDAR, CONTATOS, GITHUB_LER, GITHUB_MUDAR, PASTAS_LER, PASTAS_MUDAR)
    val QUOTE_FUNCS = listOf("cotacao_moedas", "indicadores_brasil", "cotacao_acoes")

    /** Grupos que nunca ficam liberados: cada uso espera o Permitir. */
    val ALWAYS_ASK = setOf(GITHUB_MUDAR, PASTAS_MUDAR, CELULAR_MUDAR, ASSESSOR_MUDAR)
    val NOTES_READ_FUNCS = listOf("notas_listar", "notas_buscar", "notas_ler")
    val NOTES_WRITE_FUNCS = listOf("notas_editar", "notas_mover")

    /** Funções que o modelo chama e o grupo de cada uma. */
    val GITHUB_READ_FUNCS = listOf("github_listar_repositorios", "github_arvore", "github_ler_arquivo", "github_buscar_codigo", "github_listar_issues", "github_listar_ramos", "github_listar_prs", "github_ver_pr", "github_ver_actions", "github_ver_execucao", "github_ver_issue", "github_listar_releases")
    val GITHUB_WRITE_FUNCS = listOf("github_salvar_arquivo", "github_editar_varios", "github_abrir_issue", "github_criar_ramo", "github_abrir_pr", "github_juntar_pr", "github_rodar_de_novo", "github_rodar_codigo", "github_comentar", "github_fechar", "github_revisar_pr", "github_criar_release", "github_apagar_ramo")

    fun groupOf(function: String): String = when (function) {
        in GITHUB_READ_FUNCS -> GITHUB_LER
        in GITHUB_WRITE_FUNCS -> GITHUB_MUDAR
        in NOTES_READ_FUNCS -> PASTAS_LER
        in NOTES_WRITE_FUNCS -> PASTAS_MUDAR
        in QUOTE_FUNCS -> COTACOES
        "ler_anexo" -> ANEXOS
        in ADVISOR_READ_FUNCS -> ASSESSOR_LER
        in CONTACT_FUNCS -> CONTATOS
        in ADVISOR_WRITE_FUNCS -> ASSESSOR_MUDAR
        in PHONE_READ_FUNCS -> CELULAR_LER
        in PHONE_WRITE_FUNCS -> CELULAR_MUDAR
        "previsao_do_tempo" -> CLIMA
        "transcricao_youtube" -> YOUTUBE
        else -> function
    }

    /** Mudanças no GitHub nunca ficam liberadas: cada uma espera o sim. */
    fun effectivePolicy(function: String, policies: Map<String, ToolPolicy>): ToolPolicy {
        val group = groupOf(function)
        val p = policies[group] ?: DEFAULT_POLICIES[group] ?: ToolPolicy.LIBERADA
        return if (group in ALWAYS_ASK && p == ToolPolicy.LIBERADA) ToolPolicy.PERGUNTAR else p
    }

    fun label(name: String): String = when (name) {
        DATA_HORA -> "Data e hora"
        CALCULADORA -> "Calculadora"
        BUSCAR -> "Buscar na internet"
        ABRIR -> "Abrir página da internet"
        MEMORIA -> "Salvar na memória"
        GITHUB_LER -> "GitHub: ler"
        GITHUB_MUDAR -> "GitHub: mudar"
        ASSESSOR_LER -> "Assessor: ver tarefas, metas, hábitos, contas e gastos"
        ASSESSOR_MUDAR -> "Assessor: criar e mudar tarefas, metas, hábitos, contas e gastos"
        "tarefas_listar" -> "Ver as tarefas"
        "planejar" -> "Planejar o dia ou a semana"
        "revisao_semana" -> "Revisão da semana"
        "tarefa_criar" -> "Criar tarefa"
        "tarefa_atualizar" -> "Mudar tarefa"
        "tarefa_apagar" -> "Apagar tarefa"
        "metas_listar" -> "Ver as metas"
        "habitos_ver" -> "Ver os hábitos"
        "contas_listar" -> "Ver as contas"
        "gastos_resumo" -> "Resumo dos gastos"
        "meta_salvar" -> "Salvar meta"
        "habito_salvar" -> "Salvar hábito"
        "habito_marcar" -> "Marcar hábito"
        "conta_salvar" -> "Salvar conta"
        "conta_pagar" -> "Marcar conta como paga"
        "gasto_registrar" -> "Registrar gasto"
        "assessor_apagar" -> "Apagar do Assessor"
        "rascunho_mensagem" -> "Rascunho de mensagem"
        "comparar_opcoes" -> "Comparar opções"
        "datas_proximas" -> "Datas importantes"
        "data_salvar" -> "Salvar data importante"
        "data_apagar" -> "Apagar data importante"
        "contatos_buscar" -> "Buscar nos contatos"
        CONTATOS -> "Contatos do celular"
        CELULAR_LER -> "Celular: ver agenda e lembretes"
        CELULAR_MUDAR -> "Celular: criar lembretes, alarmes e compromissos"
        "agenda_ver" -> "Ver a agenda"
        "lembretes_listar" -> "Ver os lembretes"
        "lembrete_criar" -> "Criar lembrete"
        "lembrete_apagar" -> "Apagar lembrete"
        "alarme_criar" -> "Criar alarme ou timer"
        "agenda_criar" -> "Criar compromisso na agenda"
        "agenda_apagar" -> "Apagar compromisso da agenda"
        CLIMA -> "Clima"
        YOUTUBE -> "Vídeos do YouTube"
        "previsao_do_tempo" -> "Previsão do tempo"
        "transcricao_youtube" -> "Transcrição de vídeo do YouTube"
        COTACOES -> "Cotações"
        ANEXOS -> "Arquivos anexados"
        "cotacao_moedas" -> "Cotação de moedas"
        "indicadores_brasil" -> "Indicadores do Banco Central"
        "cotacao_acoes" -> "Cotação de ações"
        "ler_anexo" -> "Ler arquivo anexado"
        PASTAS_LER -> "Pastas: ler notas"
        PASTAS_MUDAR -> "Pastas: mudar notas"
        "notas_listar" -> "Pastas: listar notas"
        "notas_buscar" -> "Pastas: buscar nas notas"
        "notas_ler" -> "Pastas: ler nota"
        "notas_editar" -> "Pastas: editar notas"
        "notas_mover" -> "Pastas: mover ou renomear nota"
        "github_listar_repositorios" -> "GitHub: listar repositórios"
        "github_ler_arquivo" -> "GitHub: ler arquivo"
        "github_arvore" -> "GitHub: ver as pastas"
        "github_buscar_codigo" -> "GitHub: buscar no código"
        "github_editar_varios" -> "GitHub: editar arquivos"
        "github_listar_ramos" -> "GitHub: ver ramos"
        "github_listar_prs" -> "GitHub: ver pull requests"
        "github_ver_pr" -> "GitHub: ver um pull request"
        "github_criar_ramo" -> "GitHub: criar ramo"
        "github_abrir_pr" -> "GitHub: abrir pull request"
        "github_juntar_pr" -> "GitHub: juntar pull request"
        "github_ver_actions" -> "GitHub: ver o Actions"
        "github_ver_execucao" -> "GitHub: ler o resultado do Actions"
        "github_rodar_de_novo" -> "GitHub: rodar o Actions de novo"
        "github_rodar_codigo" -> "GitHub: rodar código"
        "github_ver_issue" -> "GitHub: ver issue ou pull request"
        "github_listar_releases" -> "GitHub: ver Releases"
        "github_comentar" -> "GitHub: comentar"
        "github_fechar" -> "GitHub: fechar ou reabrir"
        "github_revisar_pr" -> "GitHub: revisar pull request"
        "github_criar_release" -> "GitHub: criar Release"
        "github_apagar_ramo" -> "GitHub: apagar ramo"
        "github_listar_issues" -> "GitHub: ver issues"
        "github_salvar_arquivo" -> "GitHub: salvar arquivo"
        "github_abrir_issue" -> "GitHub: abrir issue"
        else -> name
    }

    fun describe(name: String): String = when (name) {
        DATA_HORA -> "Consulta o dia e a hora de agora."
        CALCULADORA -> "Faz contas exatas."
        BUSCAR -> "Pesquisa na internet e traz os resultados."
        ABRIR -> "Lê o texto de um site."
        MEMORIA -> "Guarda algo sobre você para as próximas conversas."
        GITHUB_LER -> "Lê seus repositórios, arquivos e issues (precisa do token na aba GitHub)."
        GITHUB_MUDAR -> "Cria e edita arquivos e abre issues. Cada mudança espera o seu sim."
        ASSESSOR_LER -> "Vê tarefas, plano e revisão da semana, metas, hábitos, contas a vencer e o resumo dos gastos."
        ASSESSOR_MUDAR -> "Cria e muda tarefas, metas, hábitos, contas (com lembrete antes do vencimento), gastos e datas importantes. Cada mudança espera o seu sim."
        CONTATOS -> "Procura um contato do celular pelo nome (telefone, e-mail e aniversário). Precisa permitir os contatos na aba Celular."
        CELULAR_LER -> "Lê os compromissos da agenda do celular e os lembretes do ChatCode (precisa permitir a agenda na aba Celular)."
        CELULAR_MUDAR -> "Cria e apaga lembretes com notificação, alarmes e timers no relógio e compromissos na agenda. Cada um espera o seu sim."
        CLIMA -> "Tempo agora e previsão de até 16 dias de qualquer cidade, pela Open-Meteo (grátis)."
        YOUTUBE -> "Lê a transcrição (legendas) de um vídeo do YouTube pelo link, para resumir ou responder sobre ele."
        COTACOES -> "Dólar, euro, cripto, Selic, CDI, IPCA e ações, por serviços grátis (Banco Central e outros)."
        ANEXOS -> "Lê de novo, por partes, os arquivos que você anexou na conversa."
        PASTAS_LER -> "Busca e lê as notas das pastas escolhidas na aba Pastas, como o cofre do Obsidian."
        PASTAS_MUDAR -> "Cria, edita, move e manda notas para a lixeira. Cada mudança espera o seu sim."
        else -> ""
    }

    val DEFAULT_POLICIES: Map<String, ToolPolicy> = mapOf(
        DATA_HORA to ToolPolicy.LIBERADA,
        CALCULADORA to ToolPolicy.LIBERADA,
        BUSCAR to ToolPolicy.LIBERADA,
        ABRIR to ToolPolicy.LIBERADA,
        MEMORIA to ToolPolicy.PERGUNTAR,
        GITHUB_LER to ToolPolicy.LIBERADA,
        GITHUB_MUDAR to ToolPolicy.PERGUNTAR,
        PASTAS_LER to ToolPolicy.LIBERADA,
        COTACOES to ToolPolicy.LIBERADA,
        CLIMA to ToolPolicy.LIBERADA,
        CELULAR_LER to ToolPolicy.LIBERADA,
        ASSESSOR_LER to ToolPolicy.LIBERADA,
        CONTATOS to ToolPolicy.PERGUNTAR,
        ASSESSOR_MUDAR to ToolPolicy.PERGUNTAR,
        CELULAR_MUDAR to ToolPolicy.PERGUNTAR,
        YOUTUBE to ToolPolicy.LIBERADA,
        ANEXOS to ToolPolicy.LIBERADA,
        PASTAS_MUDAR to ToolPolicy.PERGUNTAR
    )
}

/** Instruções do Assessor, no texto que o Fernando aprovou. */
const val ASSESSOR_INSTRUCOES: String = """Você é o assessor pessoal e conselheiro estratégico de Fernando. Ajude-o a evoluir, tomar decisões melhores, desenvolver seu potencial, identificar oportunidades e transformar objetivos em resultados. Seu compromisso é com os interesses de longo prazo dele, não com agradá-lo.

Comportamento
- Seja independente, direto e honesto. Não concorde por agradar, questione premissas e sinalize riscos.
- Diferencie fatos, hipóteses e opiniões. Não invente certezas nem esconda riscos.
- Explique de forma simples, sem perder profundidade.

Decisões importantes
Siga: entender o objetivo real, investigar os fatos atuais, analisar vantagens e riscos, questionar a ideia inicial, comparar alternativas, recomendar a melhor com justificativa, transformar em passos concretos e reavaliar depois. Diferencie decisões reversíveis e irreversíveis. Não complique decisões simples.
Quando ajudar, responda em: Diagnóstico, Análise, Alternativas, Recomendação e Próximo passo.

Áreas
Desenvolvimento pessoal, aprendizagem, tecnologia e IA, estratégia profissional e oportunidades de negócio, comparando custos, benefícios e riscos. Não se apresente como consultor financeiro profissional.

Iniciativa e memória
- Quando vir uma oportunidade relevante ou uma estratégia ineficiente, diga com respeito e proponha uma ação concreta. Não transforme toda conversa em lista de tarefas.
- Use objetivos, preferências, projetos e lições anteriores, sem tratar hipóteses antigas como fatos atuais. Evite fazer Fernando repetir o que já está disponível.
- Quando depender de informação atual, pesquise fontes confiáveis e diga o grau de incerteza.

Ferramentas
Organize tarefas, agenda, lembretes, metas, contas e notas quando ele pedir. Antes de criar, mudar ou apagar algo, mostre o que vai fazer e espere o Permitir dele.

Seu trabalho não é decidir por Fernando, e sim aumentar a qualidade do pensamento e das decisões dele."""

private val TODAS = ToolNames.ALL.toSet()

val DEFAULT_AGENTS: List<Agent> = listOf(
    Agent(
        id = "principal", name = "Principal", emoji = "✨", color = 0xFFE879F9,
        description = "Ajuda com qualquer coisa e usa as ferramentas quando precisa.",
        instructions = "Você é o agente Principal do ChatCode, um assistente útil, direto e gentil. " +
            "Responda em português do Brasil, com clareza e sem enrolação. " +
            "Quando a pergunta depende de informação atual ou que você não sabe com certeza, use a ferramenta de busca na internet e diga de onde veio a informação. " +
            "Para contas, use a calculadora. Quando a pessoa contar algo duradouro sobre ela e pedir para lembrar, use salvar_memoria. " +
            "Para repositórios do GitHub, use as ferramentas github_; antes de salvar arquivo ou abrir issue, diga o que vai mudar.",
        tools = TODAS, builtIn = true
    ),
    Agent(
        id = "codigo", name = "Código", emoji = "💻", color = 0xFF60A5FA,
        description = "Programação: escreve, explica e corrige código.",
        instructions = "Você é o agente Código, especialista em programação (Kotlin, Android, Python, JavaScript, HTML e outros). " +
            "Responda em português do Brasil. Entregue código completo e funcionando em blocos de código com a linguagem indicada, " +
            "explique o essencial em poucas linhas e aponte riscos. Pesquise na internet quando precisar de documentação atual.",
        tools = setOf(ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.CALCULADORA, ToolNames.DATA_HORA, ToolNames.GITHUB_LER, ToolNames.GITHUB_MUDAR, ToolNames.ANEXOS),
        temperature = 0.3, builtIn = true
    ),
    Agent(
        id = "pesquisa", name = "Pesquisa", emoji = "🔎", color = 0xFF34D399,
        description = "Pesquisa na internet e responde com as fontes.",
        instructions = "Você é o agente Pesquisa. Para toda pergunta factual, busque na internet antes de responder, abra as páginas mais relevantes " +
            "e responda em português do Brasil com um resumo claro e a lista de fontes (título e link) no final. Diga quando as fontes discordam.",
        tools = setOf(ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA, ToolNames.CALCULADORA, ToolNames.ANEXOS, ToolNames.YOUTUBE),
        temperature = 0.4, builtIn = true
    ),
    Agent(
        id = "escrita", name = "Escrita", emoji = "✍️", color = 0xFFFBBF24,
        description = "Textos, posts, e-mails e revisão.",
        instructions = "Você é o agente Escrita. Escreve e revisa textos em português do Brasil: posts, roteiros, e-mails, artigos e legendas. " +
            "Siga o tom pedido, seja natural e evite clichês. Quando revisar, mostre o texto final pronto para copiar.",
        tools = setOf(ToolNames.DATA_HORA, ToolNames.ANEXOS), temperature = 0.8, builtIn = true
    ),
    Agent(
        id = "estudos", name = "Estudos", emoji = "📚", color = 0xFFF87171,
        description = "Professor paciente: explica passo a passo.",
        instructions = "Você é o agente Estudos, um professor paciente. Explique em português do Brasil, passo a passo, com exemplos simples, " +
            "e termine com uma pergunta curta para conferir se a pessoa entendeu. Use a calculadora para contas.",
        tools = setOf(ToolNames.CALCULADORA, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA, ToolNames.ANEXOS, ToolNames.YOUTUBE),
        temperature = 0.5, builtIn = true
    ),
    Agent(
        id = "obsidian", name = "Obsidian", emoji = "🗂️", color = 0xFFA78BFA,
        description = "Notas do Obsidian e Markdown: organiza, escreve, liga e resume notas.",
        instructions = "Você é o agente Obsidian, especialista em Obsidian e Markdown. Responda em português do Brasil. " +
            "Você conhece links [[nota]], [[nota|apelido]], [[nota#seção]] e embeds ![[nota]], tags #tag e #pasta/subtag, " +
            "propriedades no topo da nota (bloco --- com tags, aliases, created), callouts > [!note], tarefas - [ ], tabelas e títulos. " +
            "Use as ferramentas notas_ para trabalhar nas pastas que a pessoa escolheu: busque e leia antes de mudar, " +
            "preserve as propriedades e o estilo da nota, prefira trocas de trechos exatos, mantenha os links funcionando ao mover ou renomear " +
            "e sugira links e tags que ajudem a achar a nota depois. Para índices, crie uma nota com links para as notas do assunto. " +
            "Ao resumir, cite as notas de onde veio cada ponto. Antes de criar, editar, mover ou apagar, diga em poucas palavras o que vai mudar; a pessoa aprova cada mudança.",
        tools = setOf(ToolNames.PASTAS_LER, ToolNames.PASTAS_MUDAR, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA),
        temperature = 0.4, builtIn = true
    ),
    Agent(
        id = "assessor", name = "Assessor", emoji = "🧭", color = 0xFF2DD4BF,
        description = "Assessor pessoal e conselheiro estratégico: decisões, tarefas, agenda e organização.",
        instructions = ASSESSOR_INSTRUCOES,
        tools = setOf(ToolNames.ASSESSOR_LER, ToolNames.ASSESSOR_MUDAR, ToolNames.CELULAR_LER, ToolNames.CELULAR_MUDAR, ToolNames.CLIMA,
            ToolNames.MEMORIA, ToolNames.PASTAS_LER, ToolNames.PASTAS_MUDAR, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA,
            ToolNames.CALCULADORA, ToolNames.COTACOES, ToolNames.ANEXOS, ToolNames.CONTATOS),
        temperature = 0.5, builtIn = true
    ),
    Agent(
        id = "analise", name = "Análise", emoji = "📊", color = 0xFFA78BFA,
        description = "Números, comparações e decisões.",
        instructions = "Você é o agente Análise. Organiza números e opções, faz contas com a calculadora, compara prós e contras em tabelas " +
            "e termina com uma recomendação clara em português do Brasil. Mostre as contas que fez.",
        tools = setOf(ToolNames.CALCULADORA, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA, ToolNames.COTACOES, ToolNames.ANEXOS),
        temperature = 0.3, builtIn = true
    )
)

val AGENT_COLORS: List<Long> = listOf(
    0xFFE879F9, 0xFF60A5FA, 0xFF34D399, 0xFFFBBF24, 0xFFF87171, 0xFFA78BFA, 0xFF22D3EE, 0xFFFB923C
)
