package com.cysarnujon.chatcode

import com.cysarnujon.chatcode.core.MarkdownParser
import com.cysarnujon.chatcode.core.MarkdownParser.Span
import com.cysarnujon.chatcode.core.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test fun blocos() {
        val md = "# Título\n\nTexto **forte** e `código`.\n\n- um\n- dois\n\n```kotlin\nval a = 1\n```\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n> citação"
        val b = MarkdownParser.parse(md)
        assertEquals(MdBlock.Heading(1, "Título"), b[0])
        assertEquals(MdBlock.Paragraph("Texto **forte** e `código`."), b[1])
        assertEquals(MdBlock.ListItem("um", "•", 0), b[2])
        assertEquals(MdBlock.Code("kotlin", "val a = 1"), b[4])
        assertEquals(MdBlock.Table(listOf("A", "B"), listOf(listOf("1", "2"))), b[5])
        assertEquals(MdBlock.Quote("citação"), b[6])
    }

    @Test fun estilos() {
        val s = MarkdownParser.spans("Veja **isto**, `x` e [site](https://a.com) *aqui*")
        assertEquals(Span.Bold("isto"), s[1])
        assertEquals(Span.Code("x"), s[3])
        assertEquals(Span.Link("site", "https://a.com"), s[5])
        assertEquals(Span.Italic("aqui"), s[7])
    }
}
