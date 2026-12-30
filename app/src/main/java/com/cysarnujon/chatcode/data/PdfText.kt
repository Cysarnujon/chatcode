package com.cysarnujon.chatcode.data

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/** Tira o texto de um PDF, página por página. */
object PdfText {
    fun extract(context: Context, bytes: ByteArray): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        val doc = try { PDDocument.load(bytes) } catch (e: InvalidPasswordException) {
            throw IllegalStateException("Esse PDF tem senha. Tire a senha e anexe de novo.")
        }
        doc.use { d ->
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            val sb = StringBuilder()
            for (page in 1..d.numberOfPages) {
                stripper.startPage = page; stripper.endPage = page
                val text = stripper.getText(d).trim()
                if (text.isNotEmpty()) sb.append("## Página ").append(page).append('\n').append(text).append("\n\n")
                if (sb.length > com.cysarnujon.chatcode.core.FileText.MAX_CHARS) break
            }
            val out = sb.toString().trim()
            if (out.isEmpty()) throw IllegalStateException("Esse PDF não tem texto para ler (parece ser só imagem escaneada). Mande as páginas como imagem.")
            return out
        }
    }
}
