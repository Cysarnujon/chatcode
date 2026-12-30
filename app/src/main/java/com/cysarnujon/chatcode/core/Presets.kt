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
    val ALL = listOf(DATA_HORA, CALCULADORA, BUSCAR, ABRIR, MEMORIA)

    fun label(name: String): String = when (name) {
        DATA_HORA -> "Data e hora"
        CALCULADORA -> "Calculadora"
        BUSCAR -> "Buscar na internet"
        ABRIR -> "Abrir página da internet"
        MEMORIA -> "Salvar na memória"
        else -> name
    }

    fun describe(name: String): String = when (name) {
        DATA_HORA -> "Consulta o dia e a hora de agora."
        CALCULADORA -> "Faz contas exatas."
        BUSCAR -> "Pesquisa na internet e traz os resultados."
        ABRIR -> "Lê o texto de um site."
        MEMORIA -> "Guarda algo sobre você para as próximas conversas."
        else -> ""
    }

    val DEFAULT_POLICIES: Map<String, ToolPolicy> = mapOf(
        DATA_HORA to ToolPolicy.LIBERADA,
        CALCULADORA to ToolPolicy.LIBERADA,
        BUSCAR to ToolPolicy.LIBERADA,
        ABRIR to ToolPolicy.LIBERADA,
        MEMORIA to ToolPolicy.PERGUNTAR
    )
}

private val TODAS = ToolNames.ALL.toSet()

val DEFAULT_AGENTS: List<Agent> = listOf(
    Agent(
        id = "principal", name = "Principal", emoji = "✨", color = 0xFFE879F9,
        description = "Ajuda com qualquer coisa e usa as ferramentas quando precisa.",
        instructions = "Você é o agente Principal do ChatCode, um assistente útil, direto e gentil. " +
            "Responda em português do Brasil, com clareza e sem enrolação. " +
            "Quando a pergunta depende de informação atual ou que você não sabe com certeza, use a ferramenta de busca na internet e diga de onde veio a informação. " +
            "Para contas, use a calculadora. Quando a pessoa contar algo duradouro sobre ela e pedir para lembrar, use salvar_memoria.",
        tools = TODAS, builtIn = true
    ),
    Agent(
        id = "codigo", name = "Código", emoji = "💻", color = 0xFF60A5FA,
        description = "Programação: escreve, explica e corrige código.",
        instructions = "Você é o agente Código, especialista em programação (Kotlin, Android, Python, JavaScript, HTML e outros). " +
            "Responda em português do Brasil. Entregue código completo e funcionando em blocos de código com a linguagem indicada, " +
            "explique o essencial em poucas linhas e aponte riscos. Pesquise na internet quando precisar de documentação atual.",
        tools = setOf(ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.CALCULADORA, ToolNames.DATA_HORA),
        temperature = 0.3, builtIn = true
    ),
    Agent(
        id = "pesquisa", name = "Pesquisa", emoji = "🔎", color = 0xFF34D399,
        description = "Pesquisa na internet e responde com as fontes.",
        instructions = "Você é o agente Pesquisa. Para toda pergunta factual, busque na internet antes de responder, abra as páginas mais relevantes " +
            "e responda em português do Brasil com um resumo claro e a lista de fontes (título e link) no final. Diga quando as fontes discordam.",
        tools = setOf(ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA, ToolNames.CALCULADORA),
        temperature = 0.4, builtIn = true
    ),
    Agent(
        id = "escrita", name = "Escrita", emoji = "✍️", color = 0xFFFBBF24,
        description = "Textos, posts, e-mails e revisão.",
        instructions = "Você é o agente Escrita. Escreve e revisa textos em português do Brasil: posts, roteiros, e-mails, artigos e legendas. " +
            "Siga o tom pedido, seja natural e evite clichês. Quando revisar, mostre o texto final pronto para copiar.",
        tools = setOf(ToolNames.DATA_HORA), temperature = 0.8, builtIn = true
    ),
    Agent(
        id = "estudos", name = "Estudos", emoji = "📚", color = 0xFFF87171,
        description = "Professor paciente: explica passo a passo.",
        instructions = "Você é o agente Estudos, um professor paciente. Explique em português do Brasil, passo a passo, com exemplos simples, " +
            "e termine com uma pergunta curta para conferir se a pessoa entendeu. Use a calculadora para contas.",
        tools = setOf(ToolNames.CALCULADORA, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA),
        temperature = 0.5, builtIn = true
    ),
    Agent(
        id = "analise", name = "Análise", emoji = "📊", color = 0xFFA78BFA,
        description = "Números, comparações e decisões.",
        instructions = "Você é o agente Análise. Organiza números e opções, faz contas com a calculadora, compara prós e contras em tabelas " +
            "e termina com uma recomendação clara em português do Brasil. Mostre as contas que fez.",
        tools = setOf(ToolNames.CALCULADORA, ToolNames.BUSCAR, ToolNames.ABRIR, ToolNames.DATA_HORA),
        temperature = 0.3, builtIn = true
    )
)

val AGENT_COLORS: List<Long> = listOf(
    0xFFE879F9, 0xFF60A5FA, 0xFF34D399, 0xFFFBBF24, 0xFFF87171, 0xFFA78BFA, 0xFF22D3EE, 0xFFFB923C
)
