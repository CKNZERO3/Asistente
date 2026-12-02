package com.miasistente.app.comandos

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.miasistente.app.ui.ChatAttachment
import com.miasistente.app.ui.saveUriToIrisMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GeneradorDocumentosLocal(context: Context) {

    private val appContext = context.applicationContext
    private val carpetaDocs = File(appContext.filesDir, "iris_documentos").apply { mkdirs() }

    suspend fun generar(
        tituloRaw: String,
        contenidoRaw: String,
        formatoRaw: String = "pdf"
    ): Result<ChatAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val titulo = tituloRaw.trim().ifBlank { "Documento_Iris" }.take(60)
            val contenido = contenidoRaw.trim()
            require(contenido.isNotEmpty()) { "El contenido del documento está vacío." }

            val ext = when (formatoRaw.trim().lowercase()) {
                "txt", "texto" -> "txt"
                "md", "markdown" -> "md"
                else -> "pdf"
            }
            val mime = when (ext) {
                "txt" -> "text/plain"
                "md" -> "text/markdown"
                else -> "application/pdf"
            }

            val slug = titulo
                .replace(Regex("""[^\p{L}\p{N}\-_ ]"""), "")
                .trim()
                .replace(Regex("""\s+"""), "_")
                .ifBlank { "Documento_Iris" }
            val sello = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            val nombreArchivo = "${slug}_$sello.$ext"
            val archivo = File(carpetaDocs, nombreArchivo)

            if (ext == "pdf") {
                escribirPdfPaginado(archivo, titulo, contenido)
            } else {
                val cabecera = if (ext == "md") "# $titulo\n\n" else "$titulo\n${"=".repeat(titulo.length)}\n\n"
                archivo.writeText(cabecera + contenido, Charsets.UTF_8)
            }

            val fileUri = Uri.fromFile(archivo)
            saveUriToIrisMedia(appContext, fileUri, "file")

            ChatAttachment(
                uri = fileUri.toString(),
                name = nombreArchivo,
                mime = mime,
                sizeBytes = archivo.length()
            )
        }
    }

    private fun escribirPdfPaginado(destino: File, titulo: String, contenido: String) {
        val pageWidth = 595 // A4 en puntos (72 dpi)
        val pageHeight = 842
        val marginX = 48f
        val marginTop = 56f
        val marginBottom = 56f
        val usableWidth = (pageWidth - marginX * 2).toInt()

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 24, 38)
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(110, 110, 128)
            textSize = 9.5f
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(38, 38, 46)
            textSize = 11.5f
        }
        val linePaint = Paint().apply {
            color = Color.rgb(215, 215, 225)
            strokeWidth = 1f
        }

        val fechaTexto = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.forLanguageTag("es")).format(Date())
        val tituloLayout = StaticLayout.Builder
            .obtain(titulo, 0, titulo.length, titlePaint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()

        val bodyLayout = StaticLayout.Builder
            .obtain(contenido, 0, contenido.length, bodyPaint, usableWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.15f)
            .build()

        val pdf = PdfDocument()
        try {
            var pageNum = 1
            var lineIdx = 0
            val totalLines = bodyLayout.lineCount

            while (lineIdx < totalLines || pageNum == 1) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                var cursorY = marginTop

                if (pageNum == 1) {
                    canvas.save()
                    canvas.translate(marginX, cursorY)
                    tituloLayout.draw(canvas)
                    canvas.restore()
                    cursorY += tituloLayout.height + 6f

                    canvas.drawText("Generado por Iris · $fechaTexto", marginX, cursorY + 10f, metaPaint)
                    cursorY += 20f
                    canvas.drawLine(marginX, cursorY, pageWidth - marginX, cursorY, linePaint)
                    cursorY += 16f
                }

                val maxY = pageHeight - marginBottom
                while (lineIdx < totalLines) {
                    val lineTop = bodyLayout.getLineTop(lineIdx)
                    val lineBottom = bodyLayout.getLineBottom(lineIdx)
                    val lineH = (lineBottom - lineTop).toFloat()
                    if (cursorY + lineH > maxY && lineIdx > 0) break

                    val start = bodyLayout.getLineStart(lineIdx)
                    val end = bodyLayout.getLineEnd(lineIdx)
                    val lineaTexto = contenido.substring(start, end).trimEnd('\n')
                    val baseline = cursorY + (bodyLayout.getLineBaseline(lineIdx) - lineTop)
                    canvas.drawText(lineaTexto, marginX, baseline, bodyPaint)

                    cursorY += lineH
                    lineIdx++
                }

                canvas.drawText("Página $pageNum", pageWidth - marginX - 50f, pageHeight - 28f, metaPaint)
                pdf.finishPage(page)
                pageNum++
                if (lineIdx >= totalLines) break
            }

            destino.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }
}
