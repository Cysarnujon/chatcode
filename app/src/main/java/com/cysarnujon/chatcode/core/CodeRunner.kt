package com.cysarnujon.chatcode.core

/** O workflow que o ChatCode coloca no repositório para rodar código no GitHub Actions. */
object CodeRunner {
    const val WORKFLOW_PATH = ".github/workflows/chatcode-rodar.yml"
    const val WORKFLOW_FILE = "chatcode-rodar.yml"
    val LANGUAGES = listOf("python", "node", "bash", "kotlin", "java")
    const val MAX_CODE = 60_000

    /** O código vai por variável de ambiente, nunca dentro do script, para não virar comando. */
    val WORKFLOW_YAML = """
name: ChatCode rodar código
run-name: ChatCode ${'$'}{{ inputs.pedido }}

on:
  workflow_dispatch:
    inputs:
      linguagem:
        description: "python, node, bash, kotlin ou java"
        required: true
        default: python
      codigo:
        description: "Código a rodar"
        required: true
      pedido:
        description: "Identificador do pedido do ChatCode"
        required: true

permissions:
  contents: read

jobs:
  rodar:
    runs-on: ubuntu-latest
    timeout-minutes: 10
    steps:
      - name: Rodar o código
        env:
          LINGUAGEM: ${'$'}{{ inputs.linguagem }}
          CODIGO: ${'$'}{{ inputs.codigo }}
        run: |
          mkdir -p /tmp/rodar && cd /tmp/rodar
          case "${'$'}LINGUAGEM" in
            python) printf '%s\n' "${'$'}CODIGO" > main.py; CMD="python3 main.py" ;;
            node|javascript) printf '%s\n' "${'$'}CODIGO" > main.js; CMD="node main.js" ;;
            bash|shell) printf '%s\n' "${'$'}CODIGO" > main.sh; CMD="bash main.sh" ;;
            kotlin) printf '%s\n' "${'$'}CODIGO" > main.kts; CMD="kotlinc -script main.kts" ;;
            java) printf '%s\n' "${'$'}CODIGO" > Main.java; CMD="java Main.java" ;;
            *) echo "Linguagem não suportada: ${'$'}LINGUAGEM"; exit 2 ;;
          esac
          echo "===INICIO==="
          set +e
          timeout 120 ${'$'}CMD 2>&1
          code=${'$'}?
          echo "===FIM==="
          echo "===CODIGO=${'$'}code==="
          exit 0
""".trimStart()

    private val TIME = Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z ?")
    private val EXIT = Regex("^===CODIGO=(\\d+)===$")

    data class Output(val text: String, val exitCode: Int?)

    /** Tira do log só a saída do programa e o código de saída. */
    fun parseLog(log: String, maxChars: Int = 8000): Output? {
        val lines = log.lines().map { it.replace(TIME, "").trimEnd() }
        val start = lines.indexOfFirst { it == "===INICIO===" }
        if (start < 0) return null
        val end = lines.indexOfFirst { it == "===FIM===" }.takeIf { it > start } ?: lines.size
        val code = lines.firstNotNullOfOrNull { EXIT.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val text = lines.subList(start + 1, end).joinToString("\n").trim()
        return Output(if (text.length > maxChars) "[…]\n" + text.takeLast(maxChars) else text, code)
    }

    fun normalizeLanguage(raw: String): String? = when (raw.trim().lowercase()) {
        "python", "py", "python3" -> "python"
        "node", "javascript", "js", "nodejs" -> "node"
        "bash", "shell", "sh" -> "bash"
        "kotlin", "kt", "kts" -> "kotlin"
        "java" -> "java"
        else -> null
    }
}
