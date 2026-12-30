package com.cysarnujon.chatcode.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cysarnujon.chatcode.core.MarkdownParser
import com.cysarnujon.chatcode.core.MarkdownParser.Span
import com.cysarnujon.chatcode.core.MdBlock

fun inlineText(text: String, base: Color = Palette.Text): AnnotatedString = buildAnnotatedString {
    MarkdownParser.spans(text).forEach { span ->
        when (span) {
            is Span.Plain -> append(span.text)
            is Span.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = base)) { append(span.text) }
            is Span.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(span.text) }
            is Span.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(span.text) }
            is Span.Code -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, background = Palette.SurfaceHigher, fontSize = 14.sp)
            ) { append(" ${span.text} ") }
            is Span.Link -> withLink(
                LinkAnnotation.Url(
                    span.url,
                    TextLinkStyles(SpanStyle(color = Color(0xFF93C5FD), textDecoration = TextDecoration.Underline))
                )
            ) { append(span.text) }
        }
    }
}

@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier, color: Color = Palette.Text) {
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Paragraph -> Text(
                    inlineText(block.text, color), style = MaterialTheme.typography.bodyLarge, color = color
                )
                is MdBlock.Heading -> Text(
                    inlineText(block.text, color),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    },
                    color = color
                )
                is MdBlock.ListItem -> Row(Modifier.padding(start = (block.indent * 16).dp)) {
                    Text(
                        if (block.marker == "•") "•" else block.marker,
                        style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted,
                        modifier = Modifier.widthIn(min = 18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(inlineText(block.text, color), style = MaterialTheme.typography.bodyLarge, color = color)
                }
                is MdBlock.Quote -> Row {
                    Box(Modifier.width(3.dp).padding(vertical = 2.dp).background(Palette.Border).size(3.dp, 20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(inlineText(block.text, color), style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted)
                }
                is MdBlock.Code -> CodeBlock(block.language, block.code)
                is MdBlock.Table -> TableBlock(block.header, block.rows)
                MdBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Palette.Border).size(1.dp))
            }
        }
    }
}

@Composable
fun CodeBlock(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth()
            .background(Palette.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, Palette.Border, RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                language.ifBlank { "código" }, style = MaterialTheme.typography.labelMedium,
                color = Palette.TextMuted, modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                clipboard.setText(AnnotatedString(code))
                Toast.makeText(context, "Código copiado", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar código", modifier = Modifier.size(18.dp), tint = Palette.TextMuted)
            }
        }
        Text(
            code,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = Palette.Text,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
        )
    }
}

@Composable
private fun TableBlock(header: List<String>, rows: List<List<String>>) {
    val cols = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0)
    Column(
        Modifier.horizontalScroll(rememberScrollState())
            .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
    ) {
        TableRow(header, cols, true)
        rows.forEach { TableRow(it, cols, false) }
    }
}

@Composable
private fun TableRow(cells: List<String>, cols: Int, bold: Boolean) {
    Row(Modifier.background(if (bold) Palette.SurfaceHigh else Color.Transparent)) {
        for (c in 0 until cols) {
            Text(
                inlineText(cells.getOrElse(c) { "" }),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                color = Palette.Text,
                modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}
