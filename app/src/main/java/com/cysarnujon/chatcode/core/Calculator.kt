package com.cysarnujon.chatcode.core

import kotlin.math.PI
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/**
 * Calculadora de expressões: + - * / ^ %, parênteses, vírgula decimal
 * e funções (raiz, sqrt, sen, cos, tan, log, ln, abs, arred).
 */
object Calculator {

    class CalcException(message: String) : Exception(message)

    fun evaluate(expression: String): Double {
        val parser = Parser(normalize(expression))
        val value = parser.parseExpression()
        parser.skipSpaces()
        if (!parser.atEnd()) throw CalcException("Símbolo inesperado em \"${parser.rest()}\"")
        if (value.isNaN() || value.isInfinite()) throw CalcException("Resultado indefinido (divisão por zero?)")
        return value
    }

    fun format(value: Double): String {
        if (abs(value - Math.rint(value)) < 1e-9 && abs(value) < 1e15) return Math.rint(value).toLong().toString()
        val s = "%.10f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.')
        return s
    }

    private fun normalize(raw: String): String {
        var s = raw.trim()
            .replace("×", "*").replace("÷", "/").replace("−", "-")
            .replace("**", "^")
        // "1.234,56" (jeito brasileiro) -> "1234.56"; "2,5" -> "2.5"
        s = s.replace(Regex("\\d{1,3}(?:\\.\\d{3})+,\\d+")) { m ->
            m.value.replace(".", "").replace(",", ".")
        }
        s = s.replace(Regex("(\\d),(\\d)")) { "${it.groupValues[1]}.${it.groupValues[2]}" }
        return s
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun atEnd() = pos >= s.length
        fun rest() = s.substring(pos)
        fun skipSpaces() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        private fun peek(): Char? { skipSpaces(); return if (pos < s.length) s[pos] else null }

        fun parseExpression(): Double {
            var v = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> { pos++; v += parseTerm() }
                    '-' -> { pos++; v -= parseTerm() }
                    else -> return v
                }
            }
        }

        private fun parseTerm(): Double {
            var v = parseFactor()
            while (true) {
                when (peek()) {
                    '*', 'x' -> {
                        if (peek() == 'x' && pos + 1 < s.length && s[pos + 1].isLetter()) return v
                        pos++; v *= parseFactor()
                    }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        if (d == 0.0) throw CalcException("Divisão por zero")
                        v /= d
                    }
                    else -> return v
                }
            }
        }

        private fun parseFactor(): Double {
            val base = parseUnary()
            return if (peek() == '^') {
                pos++
                base.pow(parseFactor())
            } else base
        }

        private fun parseUnary(): Double = when (peek()) {
            '-' -> { pos++; -parseUnary() }
            '+' -> { pos++; parseUnary() }
            else -> parsePostfix(parsePrimary())
        }

        private fun parsePostfix(value: Double): Double {
            var v = value
            while (peek() == '%') { pos++; v /= 100.0 }
            return v
        }

        private fun parsePrimary(): Double {
            val c = peek() ?: throw CalcException("Expressão incompleta")
            if (c == '(') {
                pos++
                val v = parseExpression()
                if (peek() != ')') throw CalcException("Falta fechar parêntese")
                pos++
                return v
            }
            if (c.isDigit() || c == '.') {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E') && pos + 1 < s.length &&
                    (s[pos + 1].isDigit() || s[pos + 1] == '-' || s[pos + 1] == '+')
                ) {
                    pos += 2
                    while (pos < s.length && s[pos].isDigit()) pos++
                }
                return s.substring(start, pos).toDoubleOrNull() ?: throw CalcException("Número inválido")
            }
            if (c.isLetter()) {
                val start = pos
                while (pos < s.length && (s[pos].isLetter() || s[pos] == '_')) pos++
                val name = s.substring(start, pos).lowercase()
                when (name) {
                    "pi" -> return PI
                    "e" -> return E
                }
                if (peek() != '(') throw CalcException("Função \"$name\" precisa de parênteses")
                pos++
                val arg = parseExpression()
                if (peek() != ')') throw CalcException("Falta fechar parêntese")
                pos++
                return when (name) {
                    "raiz", "sqrt" -> kotlin.math.sqrt(arg)
                    "sen", "sin" -> kotlin.math.sin(arg)
                    "cos" -> kotlin.math.cos(arg)
                    "tan", "tg" -> kotlin.math.tan(arg)
                    "log" -> kotlin.math.log10(arg)
                    "ln" -> kotlin.math.ln(arg)
                    "abs" -> abs(arg)
                    "arred", "round" -> Math.rint(arg)
                    "piso", "floor" -> floor(arg)
                    else -> throw CalcException("Função desconhecida: $name")
                }
            }
            throw CalcException("Símbolo inesperado: $c")
        }
    }
}
