package it.grg.flighttimeapp.crewjobs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max

/**
 * English resume PDF (A4 595 × 842 pt, same layout as iOS CrewCvPdfRenderer). With a photo, it sits at the
 * top right of page 1 at 90 × 90 pt with the name and role to its left (spec §2b).
 */
object CrewCvPdf {

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 48f
    private const val PHOTO = 90f

    /** Text sections of the CV, shared by the PDF and the on-screen preview. */
    fun sections(cv: CrewCv): List<Pair<String, String>> {
        fun lines(list: List<String>) = list.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        return listOf(
            "Professional summary" to cv.summary.trim(),
            "Licences" to lines(cv.licences),
            "Type ratings" to lines(cv.typeRatings),
            "Flight hours" to hoursText(cv),
            "Employment history" to lines(cv.employers),
            "Training" to lines(cv.training),
            "Languages" to lines(cv.languages)
        ).filter { it.second.isNotEmpty() }
    }

    fun hoursText(cv: CrewCv): String {
        val merged = CrewHours.merge(cv.hoursEntries)
        val total = CrewHours.totalTime(cv)
        val note = cv.hoursNote.trim()
        if (merged.isEmpty() && total <= 0 && note.isEmpty()) return ""
        val out = mutableListOf("Total time: ${CrewHours.format1(total)} h")
        merged.sortedWith(compareBy<HoursEntry> { it.type }.thenBy { CrewPosition.order(it.position) }).forEach {
            out += "${it.type} – ${CrewPosition.fromCode(it.position).englishLabel}: ${CrewHours.format1(it.hours)} h"
        }
        // Spec rule 4: a total per family that groups more than one row, before the position totals.
        for (f in CrewHours.totalsByFamily(merged)) {
            if (merged.count { CrewHours.familyKey(it.type) == f.family } > 1) out += "Total ${f.label}: ${CrewHours.format1(f.hours)} h"
        }
        val byPos = CrewHours.totalsByPosition(merged)
        if (byPos.size > 1) {
            out += byPos.joinToString("  ·  ") { (p, h) -> "${CrewPosition.fromCode(p).englishLabel} ${CrewHours.format1(h)} h" }
        }
        if (note.isNotEmpty()) out += note
        return out.joinToString("\n")
    }

    fun contactLine(cv: CrewCv): String {
        val parts = mutableListOf<String>()
        if (cv.email.isNotBlank()) parts += cv.email.trim()
        if (cv.phone.isNotBlank()) parts += cv.phone.trim()
        if (cv.base.isNotBlank()) parts += "Base: ${cv.base.trim()}"
        return parts.joinToString("  ·  ")
    }

    fun fileName(cv: CrewCv): String {
        val raw = cv.fullName.trim().ifEmpty { "Crew_CV" }
        val safe = raw.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(40)
        return "Crew_CV_${safe.ifEmpty { "Crew" }}.pdf"
    }

    fun generate(context: Context, cv: CrewCv, photo: Bitmap?): File {
        val dir = File(context.cacheDir, "crew_jobs").apply { mkdirs() }
        val file = File(dir, fileName(cv))
        val doc = PdfDocument()
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
        var canvas: Canvas = page.canvas
        var y = MARGIN
        val fullWidth = PAGE_W - 2 * MARGIN

        fun paint(size: Float, color: Int = Color.BLACK, style: Int = Typeface.NORMAL) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(Typeface.SANS_SERIF, style)
        }

        fun layout(text: String, p: TextPaint, width: Float): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()

        fun draw(text: String, p: TextPaint, spacing: Float, width: Float = fullWidth) {
            val l = layout(text, p, width)
            if (y + l.height > PAGE_H - MARGIN && y > MARGIN) {
                doc.finishPage(page)
                pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create())
                canvas = page.canvas
                y = MARGIN
            }
            canvas.save()
            canvas.translate(MARGIN, y)
            l.draw(canvas)
            canvas.restore()
            y += ceil(l.height.toFloat()) + spacing
        }

        // Header: name, role, contact; photo top right when present.
        val headerWidth = if (photo != null) fullWidth - PHOTO - 16f else fullWidth
        if (photo != null) {
            val dst = RectF(PAGE_W - MARGIN - PHOTO, MARGIN, PAGE_W - MARGIN, MARGIN + PHOTO)
            canvas.drawBitmap(photo, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        val name = cv.fullName.trim()
        draw(name.ifEmpty { "Curriculum Vitae" }, paint(22f, style = Typeface.BOLD), 6f, headerWidth)
        if (cv.roleTitle.isNotBlank()) draw(cv.roleTitle.trim(), paint(14f, Color.DKGRAY), 4f, headerWidth)
        val contact = contactLine(cv)
        if (contact.isNotEmpty()) draw(contact, paint(11f, Color.GRAY), 16f, headerWidth)
        if (photo != null) y = max(y, MARGIN + PHOTO + 12f)

        val rule = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.5f }
        canvas.drawLine(MARGIN, y, PAGE_W - MARGIN, y, rule)
        y += 16f

        val titlePaint = paint(13f, Color.DKGRAY, Typeface.BOLD)
        val bodyPaint = paint(12f)
        for ((title, body) in sections(cv)) {
            draw(title, titlePaint, 4f)
            draw(body, bodyPaint, 14f)
        }
        draw(
            "Generated by FlightTime — Crew Jobs. English resume for aviation applications.",
            paint(9f, Color.GRAY, Typeface.ITALIC),
            0f
        )

        doc.finishPage(page)
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
        return file
    }

    /** Print adapter that hands an already generated PDF to the Android print framework. */
    class PrintAdapter(private val file: File) : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder(file.name)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback
        ) {
            try {
                file.inputStream().use { input ->
                    FileOutputStream(destination.fileDescriptor).use { output -> input.copyTo(output) }
                }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            }
        }
    }
}
