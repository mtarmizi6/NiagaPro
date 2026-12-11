package com.example.util

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.local.CategoryType
import com.example.data.local.DailyEntryEntity
import com.example.data.local.DailySummaryEntity
import com.example.data.local.MonthlySheetEntity
import com.example.data.repository.CashReconciliationMetrics
import com.example.data.repository.PeriodPnl
import com.example.data.repository.SalesRepository
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class TutupBukuPdfCashCheck(
    val cashOpening: Double,
    val dailyCashBalance: Double,
    val cashWithdrawn: Double,
    val cashExpected: Double,
    val cashCounted: Double?,
    val cashVariance: Double?,
    val isClosed: Boolean
)

data class TutupBukuPdfRequest(
    val businessName: String,
    val periodType: String,
    val periodKey: String,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val isClosed: Boolean,
    val closedAt: String?,
    val pnl: PeriodPnl,
    val cashCheck: TutupBukuPdfCashCheck,
    val summaries: List<DailySummaryEntity>,
    val summariesByDate: Map<LocalDate, DailySummaryEntity> = emptyMap()
)

enum class PdfTextStyle {
    TITLE,
    SUBHEADER,
    BODY,
    MUTED,
    TABLE_HEADER,
    TABLE_CELL,
    SUMMARY_LABEL,
    SUMMARY_VALUE,
    SUMMARY_BOLD,
    SUMMARY_ACCENT,
    SUMMARY_WARNING
}

enum class PdfAlign {
    LEFT,
    RIGHT
}

interface TutupBukuPdfPage {
    val pageWidth: Int
    val pageHeight: Int
    val pageNumber: Int
    fun drawText(text: String, x: Float, y: Float, style: PdfTextStyle, align: PdfAlign = PdfAlign.LEFT)
    fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float)
    fun drawHeaderBand(left: Float, top: Float, right: Float, bottom: Float)
    fun drawSummaryBox(left: Float, top: Float, right: Float, bottom: Float)
}

interface TutupBukuPdfSurface {
    fun startPage(width: Int, height: Int, pageNumber: Int): TutupBukuPdfPage
    fun finishPage(page: TutupBukuPdfPage)
}

object ReportExportManager {

    fun formatCurrency(amount: Double): String {
        return String.format(Locale.US, "RM %.2f", amount)
    }

    fun formatCurrencyGrouped(amount: Double): String {
        return String.format(Locale.US, "RM %,.2f", amount)
    }

    fun formatNumberClean(amount: Double): String {
        return if (amount % 1.0 == 0.0) {
            amount.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", amount).trimEnd('0').trimEnd('.')
        }
    }

    fun formatTimestampMalay(timestampMs: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
        return sdf.format(Date(timestampMs))
    }

    fun formatTime24(timestampMs: Long): String {
        return SimpleDateFormat("HH:mm", Locale.US).format(Date(timestampMs))
    }

    fun shareDailyReportToWhatsApp(
        context: Context,
        businessName: String,
        sheet: MonthlySheetEntity,
        dayOfMonth: Int,
        entries: List<DailyEntryEntity>,
        metrics: CashReconciliationMetrics,
        notes: String,
        statusText: String
    ) {
        val salesItems = entries.filter { it.categoryType == CategoryType.SALES.name }
        val expenseItems = entries.filter { it.categoryType == CategoryType.EXPENSE.name }
        val capitalItems = entries.filter { it.categoryType == CategoryType.CAPITAL.name }

        val sb = StringBuilder()
        sb.appendLine("📊 *${businessName.uppercase()}*")
        sb.appendLine("📁 *Lokasi Fail:* `${sheet.drivePathDisplay}`")
        sb.appendLine("📅 *Bulan:* ${sheet.displayName} | *Hari Ke-$dayOfMonth*")
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        sb.appendLine("💵 *PENYESUAIAN KUTIPAN TUNAI (CASH):*")
        sb.appendLine("• Baki Cash Di Tangan: *${formatCurrency(metrics.cashInHand)}*")
        sb.appendLine("• (+) Kos Dibayar Guna Cash: *${formatCurrency(metrics.cashLinkedExpenses)}*")
        sb.appendLine("👉 *Jumlah Kutipan Cash Sebenar:* *${formatCurrency(metrics.totalCashCollection)}*")
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        sb.appendLine("💰 *REKOD JUALAN (MASUK):*")
        salesItems.forEach { item ->
            val label = if (item.categoryName.equals("CASH", ignoreCase = true)) {
                "CASH (Baki Di Tangan)"
            } else {
                item.categoryName
            }
            sb.appendLine(
                "• $label: *${formatCurrency(item.currentData)}* (Kemaskini: ${formatNumberClean(item.updateData)})"
            )
        }
        sb.appendLine("➕ *Jumlah Jualan Kasar Sebenar:* *${formatCurrency(metrics.grossSales)}*")
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        sb.appendLine("🧾 *REKOD KOS & GAJI (KELUAR):*")
        expenseItems.forEach { item ->
            val sourceTag = if (item.isPaidFromCash) "[🔗 Guna Cash]" else "[🏦 Bank/Modal]"
            sb.appendLine(
                "• ${item.categoryName} $sourceTag: *${formatCurrency(item.currentData)}*"
            )
        }
        sb.appendLine("➖ *Jumlah Kos Operasi:* *${formatCurrency(metrics.totalExpenses)}*")
        if (capitalItems.isNotEmpty() && metrics.totalCapital > 0.0) {
            sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
            sb.appendLine("💼 *MODAL (KIRAAN CLOSING SAHAJA):*")
            capitalItems.forEach { item ->
                sb.appendLine("• ${item.categoryName}: *${formatCurrency(item.currentData)}* (Tidak ditolak dari Jualan Harian)")
            }
        }
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        val profitSign = if (metrics.netProfit >= 0) "✅" else "⚠️"
        sb.appendLine("$profitSign *UNTUNG OPERASI HARIAN:* *${formatCurrency(metrics.netProfit)}*")
        if (notes.isNotBlank()) {
            sb.appendLine("📝 *Catatan:* $notes")
        }
        sb.appendLine("🏷️ *Status:* $statusText")

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Laporan Jualan Hari $dayOfMonth - ${sheet.displayName}")
            putExtra(Intent.EXTRA_TEXT, sb.toString())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val chooser = Intent.createChooser(sendIntent, "Kongsi Laporan Teks ke WhatsApp").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun exportAndSharePngReceipt(
        context: Context,
        businessName: String,
        sheet: MonthlySheetEntity,
        dayOfMonth: Int,
        entries: List<DailyEntryEntity>,
        metrics: CashReconciliationMetrics,
        notes: String,
        statusText: String
    ): Result<File> {
        return try {
            val width = 920
            val baseHeight = 1010
            val rowHeight = 56
            val extraNotesHeight = if (notes.isNotBlank()) 90 else 0
            val height = baseHeight + (entries.size * rowHeight) + extraNotesHeight

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            canvas.drawColor(Color.rgb(244, 251, 247))

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(RectF(32f, 32f, width - 32f, height - 32f), 32f, 32f, cardPaint)

            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(6, 95, 70)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(RectF(32f, 32f, width - 32f, 235f), 32f, 32f, headerPaint)

            val whiteTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 34f
                isFakeBoldText = true
            }
            val whiteSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(209, 250, 229)
                textSize = 21f
            }

            canvas.drawText(businessName.uppercase(), 70f, 95f, whiteTitlePaint)
            canvas.drawText("PENYATA JUALAN & PENYESUAIAN TUNAI HARIAN", 70f, 132f, whiteSubPaint)
            canvas.drawText(
                "Folder Drive: ${sheet.drivePathDisplay}  |  Hari Ke-$dayOfMonth",
                70f,
                172f,
                whiteSubPaint
            )
            canvas.drawText(
                "Masa Dijana: ${formatTimestampMalay(System.currentTimeMillis())}",
                70f,
                206f,
                whiteSubPaint
            )

            var y = 285f

            val cashBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(236, 253, 245)
                style = Paint.Style.FILL
            }
            val cashBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(16, 185, 129)
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val cashRect = RectF(64f, y - 30f, width - 64f, y + 125f)
            canvas.drawRoundRect(cashRect, 20f, 20f, cashBoxPaint)
            canvas.drawRoundRect(cashRect, 20f, 20f, cashBorderPaint)

            val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(6, 78, 59)
                textSize = 22f
                isFakeBoldText = true
            }
            val bodyBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(15, 23, 42)
                textSize = 21f
                isFakeBoldText = true
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(51, 65, 85)
                textSize = 20f
            }

            canvas.drawText("KIRAAN HUBUNGKAIT KUTIPAN TUNAI (CASH)", 90f, y + 8f, sectionTitlePaint)
            canvas.drawText(
                "Baki Cash Di Tangan (${formatCurrency(metrics.cashInHand)})  +  Kos Guna Cash (${formatCurrency(metrics.cashLinkedExpenses)})",
                90f,
                y + 48f,
                bodyPaint
            )
            canvas.drawText(
                "= JUMLAH KUTIPAN CASH SEBENAR: ${formatCurrency(metrics.totalCashCollection)}",
                90f,
                y + 92f,
                bodyBoldPaint
            )

            y += 180f

            val tableHeaderBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(241, 245, 249)
            }
            canvas.drawRoundRect(RectF(64f, y - 32f, width - 64f, y + 20f), 12f, 12f, tableHeaderBg)

            canvas.drawText("KATEGORI", 84f, y, bodyBoldPaint)
            canvas.drawText("HUBUNGKAIT", 340f, y, bodyBoldPaint)
            canvas.drawText("SEMASA", 590f, y, bodyBoldPaint)
            canvas.drawText("KEMASKINI", 725f, y, bodyBoldPaint)

            y += 52f

            val dividerPaint = Paint().apply {
                color = Color.rgb(226, 232, 240)
                strokeWidth = 1.5f
            }

            entries.forEach { entry ->
                val linkTag = when {
                    entry.categoryType == CategoryType.CAPITAL.name -> "💼 Modal (Closing)"
                    entry.categoryName.equals("CASH", ignoreCase = true) -> "Baki Tunai Laci"
                    entry.categoryType == CategoryType.SALES.name -> "Jualan Masuk (+)"
                    entry.isPaidFromCash -> "🔗 Guna Cash (-)"
                    else -> "🏦 Bank/Modal (-)"
                }
                canvas.drawText(entry.categoryName, 84f, y, bodyBoldPaint)
                canvas.drawText(linkTag, 340f, y, bodyPaint)
                canvas.drawText(formatCurrency(entry.currentData), 580f, y, bodyPaint)
                canvas.drawText(formatNumberClean(entry.updateData), 745f, y, bodyBoldPaint)

                y += 18f
                canvas.drawLine(64f, y, width - 64f, y, dividerPaint)
                y += 38f
            }

            y += 15f

            val footerRect = RectF(64f, y, width - 64f, y + 210f)
            val footerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(15, 23, 42)
            }
            canvas.drawRoundRect(footerRect, 22f, 22f, footerBg)

            val footerLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(203, 213, 225)
                textSize = 21f
            }
            val footerValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 23f
                isFakeBoldText = true
            }
            val profitHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(52, 211, 153)
                textSize = 30f
                isFakeBoldText = true
            }

            canvas.drawText("Jumlah Jualan Kasar (Cash Sebenar + QR):", 90f, y + 48f, footerLabelPaint)
            canvas.drawText(formatCurrency(metrics.grossSales), 640f, y + 48f, footerValPaint)

            canvas.drawText("Jumlah Kos Operasi & Gaji Pekerja:", 90f, y + 90f, footerLabelPaint)
            canvas.drawText(formatCurrency(metrics.totalExpenses), 640f, y + 90f, footerValPaint)

            canvas.drawText("Modal Direkod (Kiraan Closing PnL Sahaja):", 90f, y + 132f, footerLabelPaint)
            canvas.drawText(formatCurrency(metrics.totalCapital), 640f, y + 132f, footerValPaint)

            canvas.drawText("UNTUNG OPERASI HARI KE-$dayOfMonth:", 90f, y + 182f, footerValPaint)
            canvas.drawText(formatCurrency(metrics.netProfit), 610f, y + 182f, profitHighlightPaint)

            y += 245f

            if (notes.isNotBlank()) {
                canvas.drawText("Catatan Harian: $notes", 70f, y, bodyPaint)
                y += 45f
            }

            val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(5, 150, 105)
                textSize = 22f
                isFakeBoldText = true
            }
            canvas.drawText("✓ $statusText  •  RekodNiaga Pro", 70f, y, statusPaint)

            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val pngFile = File(reportsDir, "Penyata_${sheet.sheetId}_Hari_$dayOfMonth.png")
            FileOutputStream(pngFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            shareGeneratedFile(
                context = context,
                file = pngFile,
                mimeType = "image/png",
                chooserTitle = "Kongsi Resit Bergambar (PNG) ke WhatsApp"
            )
            Result.success(pngFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generates a monthly closing summary WhatsApp text including Capital & Closing PnL.
     */
    fun shareMonthlySummaryToWhatsApp(
        context: Context,
        businessName: String,
        sheet: MonthlySheetEntity,
        summaries: List<DailySummaryEntity>,
        periodPnl: PeriodPnl? = null
    ) {
        val totalCashInHand = summaries.sumOf { it.cashInHand }
        val totalCashCollection = summaries.sumOf { it.totalCashCollection }
        val totalSales = periodPnl?.grossSales ?: summaries.sumOf { it.grossSales }
        val totalExpenses = periodPnl?.let { it.belianGoods + it.costOfSales + it.overhead } ?: summaries.sumOf { it.totalExpenses }
        val totalOperatingProfit = summaries.sumOf { it.netProfit }
        val totalCapital = periodPnl?.bulkStock ?: summaries.sumOf { it.totalCapital }
        val closingPnl = periodPnl?.netProfit ?: (totalOperatingProfit - totalCapital)

        val sb = StringBuilder()
        sb.appendLine("📈 *LAPORAN CLOSING BULANAN: ${sheet.displayName.uppercase()}*")
        sb.appendLine("🏢 *$businessName*")
        sb.appendLine("📁 *Struktur Drive:* `${sheet.drivePathDisplay}`")
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        sb.appendLine("🗓️ *Jumlah Hari Direkod:* ${summaries.size} Hari")
        sb.appendLine("💵 *Jumlah Baki Cash Di Tangan:* ${formatCurrency(totalCashInHand)}")
        sb.appendLine("🔗 *Jumlah Kutipan Cash Sebenar:* ${formatCurrency(totalCashCollection)}")
        sb.appendLine("💰 *Jumlah Jualan Kasar (Cash + QR):* ${formatCurrency(totalSales)}")
        sb.appendLine("🧾 *Jumlah Kos & Gaji Operasi:* ${formatCurrency(totalExpenses)}")
        sb.appendLine("✅ *Untung Operasi (Sebelum Modal):* ${formatCurrency(totalOperatingProfit)}")
        sb.appendLine("💼 *Jumlah Modal (Closing):* -${formatCurrency(totalCapital)}")
        sb.appendLine("🏆 *PnL CLOSING BULANAN (SELEPAS MODAL):* *${formatCurrency(closingPnl)}*")
        sb.appendLine("━━━━━━━━━━━━━━━━━━━━")
        sb.appendLine("*Perincian Mengikut Hari:*")
        summaries.sortedBy { it.dayOfMonth }.forEach { daySum ->
            val modalNote = if (daySum.totalCapital > 0) " | Modal ${formatCurrency(daySum.totalCapital)}" else ""
            sb.appendLine(
                "• Hari ${daySum.dayOfMonth}: Jualan ${formatCurrency(daySum.grossSales)} | Untung Harian *${formatCurrency(daySum.netProfit)}*$modalNote"
            )
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(sendIntent, "Kongsi Ringkasan Closing Bulanan").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun exportAndShareCsv(
        context: Context,
        sheet: MonthlySheetEntity,
        selectedDay: Int,
        dayEntries: List<DailyEntryEntity>,
        metrics: CashReconciliationMetrics,
        dayStatusText: String,
        allSummaries: List<DailySummaryEntity>,
        periodPnl: PeriodPnl? = null
    ): Result<File> {
        return try {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val file = File(reportsDir, "${sheet.sheetFileName}_Hari_${selectedDay}.csv")

            val sb = StringBuilder()
            sb.appendLine(",Folder Tahun,${sheet.yearFolderName},Fail Bulanan,${sheet.sheetFileName}")
            sb.appendLine(",,,,")
            sb.appendLine(",Hari,$selectedDay,,")
            sb.appendLine(",Kategori,Data Semasa,Kemaskini Data,Hubungkait Tunai / Closing")
            dayEntries.forEach { entry ->
                val linkLabel = when {
                    entry.categoryType == CategoryType.CAPITAL.name -> "Modal (Closing Mingguan/Bulanan Sahaja)"
                    entry.categoryName.equals("CASH", ignoreCase = true) -> "Baki Cash Di Tangan"
                    entry.categoryType == CategoryType.SALES.name -> "Jualan QR/Bank"
                    entry.isPaidFromCash -> "Guna Duit Cash Jualan"
                    else -> "Guna Bank/Modal Luar"
                }
                sb.appendLine(
                    ",${entry.categoryName},${formatNumberClean(entry.currentData)},${formatNumberClean(entry.updateData)},$linkLabel"
                )
            }
            sb.appendLine(",,,,")
            sb.appendLine(",Baki Cash Di Tangan,${"%.2f".format(Locale.US, metrics.cashInHand)},Kos Guna Cash,${"%.2f".format(Locale.US, metrics.cashLinkedExpenses)}")
            sb.appendLine(",Jumlah Kutipan Cash Sebenar,${"%.2f".format(Locale.US, metrics.totalCashCollection)},Jumlah Jualan Kasar,${"%.2f".format(Locale.US, metrics.grossSales)}")
            sb.appendLine(",Jumlah Kos Operasi,${"%.2f".format(Locale.US, metrics.totalExpenses)},Untung Operasi Harian,${"%.2f".format(Locale.US, metrics.netProfit)}")
            sb.appendLine(",Modal Direkod (Closing Sahaja),${"%.2f".format(Locale.US, metrics.totalCapital)},Status,$dayStatusText")
            sb.appendLine(",,,,")

            sb.appendLine("RINGKASAN & PnL CLOSING BULAN ${sheet.displayName.uppercase()} (${sheet.drivePathDisplay}),,,,,")
            sb.appendLine("Hari,Baki Cash (RM),Kutipan Cash Sebenar (RM),Jumlah Jualan (RM),Kos Operasi (RM),Untung Operasi (RM),Modal Closing (RM)")
            allSummaries.sortedBy { it.dayOfMonth }.forEach { s ->
                sb.appendLine(
                    "Hari ${s.dayOfMonth},${"%.2f".format(Locale.US, s.cashInHand)},${"%.2f".format(Locale.US, s.totalCashCollection)},${"%.2f".format(Locale.US, s.grossSales)},${"%.2f".format(Locale.US, s.totalExpenses)},${"%.2f".format(Locale.US, s.netProfit)},${"%.2f".format(Locale.US, s.totalCapital)}"
                )
            }
            val totalOp = allSummaries.sumOf { it.netProfit }
            val totalCap = periodPnl?.bulkStock ?: allSummaries.sumOf { it.totalCapital }
            val closingPnl = periodPnl?.netProfit ?: (totalOp - totalCap)
            sb.appendLine("CLOSING BULANAN,Untung Operasi,${"%.2f".format(Locale.US, totalOp)},Jumlah Modal,${"%.2f".format(Locale.US, totalCap)},PnL Closing Bersih,${"%.2f".format(Locale.US, closingPnl)}")

            file.writeText(sb.toString())

            shareGeneratedFile(
                context = context,
                file = file,
                mimeType = "text/csv",
                chooserTitle = "Eksport & Kongsi Fail CSV (${sheet.sheetFileName})"
            )
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private const val PDF_A4_LANDSCAPE_WIDTH = 842
    private const val PDF_A4_LANDSCAPE_HEIGHT = 595
    private const val PDF_MARGIN_LEFT = 36f
    private const val PDF_MARGIN_RIGHT = 36f
    private const val PDF_MARGIN_TOP = 40f
    private const val PDF_MARGIN_BOTTOM = 40f
    private const val PDF_TABLE_ROW_HEIGHT = 14f
    private const val PDF_SUMMARY_GAP = 16f
    private const val PDF_SUMMARY_BOX_HEIGHT = 168f

    private val MALAY_SHORT_MONTHS = arrayOf(
        "Jan", "Feb", "Mac", "Apr", "Mei", "Jun",
        "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis"
    )

    private fun formatPdfDate(date: LocalDate): String {
        val shortMonth = MALAY_SHORT_MONTHS.getOrElse((date.monthValue - 1).coerceIn(0, 11)) { "Bulan" }
        return "${date.dayOfMonth} $shortMonth ${date.year}"
    }

    private fun formatPdfCurrency(amount: Double): String {
        val absFormatted = String.format(Locale.US, "%,.2f", abs(amount))
        return if (amount < -0.004) "-RM $absFormatted" else "RM $absFormatted"
    }

    fun buildTutupBukuPdfFileName(periodType: String, periodKey: String): String {
        val typeLabel = if (periodType == SalesRepository.PERIOD_TYPE_WEEK) "Minggu" else "Bulan"
        val safeKey = periodKey.trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .ifBlank { "Tempoh" }
        return "TutupBuku_${typeLabel}_${safeKey}.pdf"
    }

    @SuppressLint("NewApi")
    fun exportAndSharePdf(
        context: Context,
        businessName: String,
        sheet: MonthlySheetEntity,
        selectedDay: Int,
        dayEntries: List<DailyEntryEntity>,
        metrics: CashReconciliationMetrics,
        allSummaries: List<DailySummaryEntity>,
        periodPnl: PeriodPnl? = null,
        cashOpening: Double = 0.0,
        cashWithdrawn: Double = 0.0,
        cashCounted: Double? = null,
        cashVariance: Double? = null,
        isClosed: Boolean = false,
        closedAt: String? = null
    ): Result<File> {
        val monthStart = LocalDate.of(sheet.year, sheet.monthNumber.coerceIn(1, 12), 1)
        val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())
        val monthKey = SalesRepository.formatMonthKey(sheet.year, sheet.monthNumber)
        val resolvedPnl = periodPnl ?: run {
            val gross = allSummaries.sumOf { it.grossSales }
            val exp = allSummaries.sumOf { it.totalExpenses }
            val cap = allSummaries.sumOf { it.totalCapital }
            val opProfit = allSummaries.sumOf { it.netProfit }
            PeriodPnl(
                periodStart = monthStart,
                periodEnd = monthEnd,
                grossSales = gross,
                costOfSales = exp,
                grossProfit = gross - exp,
                bulkStock = cap,
                operatingProfit = opProfit - cap,
                overhead = 0.0,
                netProfit = opProfit - cap
            )
        }
        val dailyCash = allSummaries.sumOf { it.cashInHand }
        val expected = cashOpening + dailyCash - cashWithdrawn
        val request = TutupBukuPdfRequest(
            businessName = businessName,
            periodType = SalesRepository.PERIOD_TYPE_MONTH,
            periodKey = monthKey,
            periodStart = monthStart,
            periodEnd = monthEnd,
            isClosed = isClosed,
            closedAt = closedAt,
            pnl = resolvedPnl,
            cashCheck = TutupBukuPdfCashCheck(
                cashOpening = cashOpening,
                dailyCashBalance = dailyCash,
                cashWithdrawn = cashWithdrawn,
                cashExpected = expected,
                cashCounted = cashCounted,
                cashVariance = cashVariance,
                isClosed = isClosed
            ),
            summaries = allSummaries
        )
        return exportAndShareTutupBukuPdf(context = context, request = request)
    }

    @SuppressLint("NewApi")
    fun exportAndShareTutupBukuPdf(
        context: Context,
        request: TutupBukuPdfRequest
    ): Result<File> {
        return try {
            val pdfDocument = PdfDocument()
            val androidSurface = AndroidTutupBukuPdfSurface(pdfDocument)
            renderTutupBukuPdf(request = request, surface = androidSurface)

            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val fileName = buildTutupBukuPdfFileName(request.periodType, request.periodKey)
            val pdfFile = File(reportsDir, fileName)
            FileOutputStream(pdfFile).use { out ->
                pdfDocument.writeTo(out)
            }
            pdfDocument.close()

            shareGeneratedFile(
                context = context,
                file = pdfFile,
                mimeType = "application/pdf",
                chooserTitle = "Kongsi PDF Tutup Buku ($fileName)"
            )

            Result.success(pdfFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @SuppressLint("NewApi")
    internal fun renderTutupBukuPdf(
        request: TutupBukuPdfRequest,
        surface: TutupBukuPdfSurface
    ) {
        val pageWidth = PDF_A4_LANDSCAPE_WIDTH
        val pageHeight = PDF_A4_LANDSCAPE_HEIGHT
        val contentRight = pageWidth.toFloat() - PDF_MARGIN_RIGHT
        val contentBottom = pageHeight.toFloat() - PDF_MARGIN_BOTTOM

        val colTarikhX = PDF_MARGIN_LEFT + 6f
        val colJualanX = 330f
        val colKosX = 480f
        val colUntungX = 635f
        val colCashX = contentRight - 6f

        val storeName = request.businessName.trim().ifBlank { "REKODNIAGA" }.uppercase()
        val periodTypeText = if (request.periodType == SalesRepository.PERIOD_TYPE_WEEK) {
            "Mingguan"
        } else {
            "Bulanan"
        }
        val statusText = if (request.isClosed) {
            "Ditutup${request.closedAt?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}"
        } else {
            "Belum ditutup"
        }
        val dateRangeText = "${formatPdfDate(request.periodStart)} – ${formatPdfDate(request.periodEnd)}"
        val fileName = buildTutupBukuPdfFileName(request.periodType, request.periodKey)

        fun startPageWithHeaders(pageNumber: Int): Pair<TutupBukuPdfPage, Float> {
            val page = surface.startPage(pageWidth, pageHeight, pageNumber)
            var y = PDF_MARGIN_TOP + 12f
            page.drawText(storeName, PDF_MARGIN_LEFT, y, PdfTextStyle.TITLE, PdfAlign.LEFT)
            page.drawText("Halaman $pageNumber", contentRight, y, PdfTextStyle.MUTED, PdfAlign.RIGHT)

            y += 16f
            page.drawText(
                "Jenis Tempoh: $periodTypeText (${request.periodKey})  •  Status: $statusText",
                PDF_MARGIN_LEFT,
                y,
                PdfTextStyle.SUBHEADER,
                PdfAlign.LEFT
            )
            page.drawText(fileName, contentRight, y, PdfTextStyle.MUTED, PdfAlign.RIGHT)

            y += 14f
            page.drawText(
                "Julat Tarikh: $dateRangeText",
                PDF_MARGIN_LEFT,
                y,
                PdfTextStyle.BODY,
                PdfAlign.LEFT
            )

            y += 9f
            page.drawLine(PDF_MARGIN_LEFT, y, contentRight, y)

            y += 10f
            page.drawHeaderBand(PDF_MARGIN_LEFT, y, contentRight, y + 18f)
            val headerBaseline = y + 12f
            page.drawText("Tarikh", colTarikhX, headerBaseline, PdfTextStyle.TABLE_HEADER, PdfAlign.LEFT)
            page.drawText("Jualan", colJualanX, headerBaseline, PdfTextStyle.TABLE_HEADER, PdfAlign.RIGHT)
            page.drawText("Kos", colKosX, headerBaseline, PdfTextStyle.TABLE_HEADER, PdfAlign.RIGHT)
            page.drawText("Untung", colUntungX, headerBaseline, PdfTextStyle.TABLE_HEADER, PdfAlign.RIGHT)
            page.drawText("Kutipan Cash", colCashX, headerBaseline, PdfTextStyle.TABLE_HEADER, PdfAlign.RIGHT)

            y += 20f
            page.drawLine(PDF_MARGIN_LEFT, y, contentRight, y)
            val firstRowTop = y + 14f
            return page to firstRowTop
        }

        val summariesByDay = request.summaries.associateBy { it.dayOfMonth }
        val periodDays = mutableListOf<LocalDate>()
        var cursor = request.periodStart
        while (!cursor.isAfter(request.periodEnd)) {
            periodDays.add(cursor)
            cursor = cursor.plusDays(1)
        }

        var pageNumber = 1
        var (currentPage, y) = startPageWithHeaders(pageNumber)

        for (dayDate in periodDays) {
            if (y + PDF_TABLE_ROW_HEIGHT > contentBottom) {
                surface.finishPage(currentPage)
                pageNumber++
                val next = startPageWithHeaders(pageNumber)
                currentPage = next.first
                y = next.second
            }

            val daySummary = request.summariesByDate[dayDate] ?: summariesByDay[dayDate.dayOfMonth]
            val baseline = y + 10f
            currentPage.drawText(formatPdfDate(dayDate), colTarikhX, baseline, PdfTextStyle.TABLE_CELL, PdfAlign.LEFT)
            currentPage.drawText(
                formatPdfCurrency(daySummary?.grossSales ?: 0.0),
                colJualanX,
                baseline,
                PdfTextStyle.TABLE_CELL,
                PdfAlign.RIGHT
            )
            currentPage.drawText(
                formatPdfCurrency(daySummary?.totalExpenses ?: 0.0),
                colKosX,
                baseline,
                PdfTextStyle.TABLE_CELL,
                PdfAlign.RIGHT
            )
            currentPage.drawText(
                formatPdfCurrency(daySummary?.netProfit ?: 0.0),
                colUntungX,
                baseline,
                PdfTextStyle.TABLE_CELL,
                PdfAlign.RIGHT
            )
            currentPage.drawText(
                formatPdfCurrency(daySummary?.totalCashCollection ?: 0.0),
                colCashX,
                baseline,
                PdfTextStyle.TABLE_CELL,
                PdfAlign.RIGHT
            )

            currentPage.drawLine(PDF_MARGIN_LEFT, y + PDF_TABLE_ROW_HEIGHT, contentRight, y + PDF_TABLE_ROW_HEIGHT)
            y += PDF_TABLE_ROW_HEIGHT
        }

        if (y + PDF_SUMMARY_GAP + PDF_SUMMARY_BOX_HEIGHT > contentBottom) {
            surface.finishPage(currentPage)
            pageNumber++
            val next = startPageWithHeaders(pageNumber)
            currentPage = next.first
            y = next.second
        }

        val boxTop = y + PDF_SUMMARY_GAP
        val boxBottom = boxTop + PDF_SUMMARY_BOX_HEIGHT
        val gapBetweenBoxes = 24f
        val halfWidth = (contentRight - PDF_MARGIN_LEFT - gapBetweenBoxes) / 2f
        val leftBoxRight = PDF_MARGIN_LEFT + halfWidth
        val rightBoxLeft = leftBoxRight + gapBetweenBoxes

        // Left block: 3-Layer PnL Summary
        currentPage.drawSummaryBox(PDF_MARGIN_LEFT, boxTop, leftBoxRight, boxBottom)
        var py = boxTop + 18f
        currentPage.drawText("RINGKASAN PnL (3 LAPIS)", PDF_MARGIN_LEFT + 12f, py, PdfTextStyle.SUBHEADER, PdfAlign.LEFT)
        py += 8f
        currentPage.drawLine(PDF_MARGIN_LEFT + 12f, py, leftBoxRight - 12f, py)

        val pnlRows = listOf(
            Triple("Jualan Kasar", formatPdfCurrency(request.pnl.grossSales), PdfTextStyle.SUMMARY_VALUE),
            Triple("− Belian", formatPdfCurrency(request.pnl.belianGoods), PdfTextStyle.SUMMARY_VALUE),
            Triple("− Kos Jualan", formatPdfCurrency(request.pnl.costOfSales), PdfTextStyle.SUMMARY_VALUE),
            Triple("= Untung Kasar", formatPdfCurrency(request.pnl.grossProfit), PdfTextStyle.SUMMARY_BOLD),
            Triple("− Belian Stok Pukal", formatPdfCurrency(request.pnl.bulkStock), PdfTextStyle.SUMMARY_VALUE),
            Triple("= Untung Operasi", formatPdfCurrency(request.pnl.operatingProfit), PdfTextStyle.SUMMARY_BOLD),
            Triple("− Overhead", formatPdfCurrency(request.pnl.overhead), PdfTextStyle.SUMMARY_VALUE),
            Triple("= Untung Bersih", formatPdfCurrency(request.pnl.netProfit), PdfTextStyle.SUMMARY_ACCENT)
        )
        for ((label, value, valueStyle) in pnlRows) {
            py += 16f
            val labelStyle = if (valueStyle == PdfTextStyle.SUMMARY_ACCENT) {
                PdfTextStyle.SUMMARY_ACCENT
            } else if (valueStyle == PdfTextStyle.SUMMARY_BOLD) {
                PdfTextStyle.SUMMARY_BOLD
            } else {
                PdfTextStyle.SUMMARY_LABEL
            }
            currentPage.drawText(label, PDF_MARGIN_LEFT + 12f, py, labelStyle, PdfAlign.LEFT)
            currentPage.drawText(value, leftBoxRight - 12f, py, valueStyle, PdfAlign.RIGHT)
        }

        // Right block: Semakan Tunai
        currentPage.drawSummaryBox(rightBoxLeft, boxTop, contentRight, boxBottom)
        var cy = boxTop + 18f
        currentPage.drawText("SEMAKAN TUNAI", rightBoxLeft + 12f, cy, PdfTextStyle.SUBHEADER, PdfAlign.LEFT)
        cy += 8f
        currentPage.drawLine(rightBoxLeft + 12f, cy, contentRight - 12f, cy)

        val cc = request.cashCheck
        val varianceValueText = cc.cashVariance?.let {
            if (abs(it) < 0.005) formatPdfCurrency(0.0) else formatPdfCurrency(it)
        } ?: "—"
        val varianceStyle = when {
            cc.cashVariance == null -> PdfTextStyle.SUMMARY_VALUE
            abs(cc.cashVariance) < 0.01 -> PdfTextStyle.SUMMARY_ACCENT
            else -> PdfTextStyle.SUMMARY_WARNING
        }
        val cashRows = listOf(
            Triple("Tunai awal", formatPdfCurrency(cc.cashOpening), PdfTextStyle.SUMMARY_VALUE),
            Triple("Baki harian", formatPdfCurrency(cc.dailyCashBalance), PdfTextStyle.SUMMARY_VALUE),
            Triple("Wang dikeluarkan", formatPdfCurrency(cc.cashWithdrawn), PdfTextStyle.SUMMARY_VALUE),
            Triple("Sepatutnya", formatPdfCurrency(cc.cashExpected), PdfTextStyle.SUMMARY_BOLD),
            Triple("Tunai dikira", cc.cashCounted?.let { formatPdfCurrency(it) } ?: "—", PdfTextStyle.SUMMARY_VALUE),
            Triple("Beza", varianceValueText, varianceStyle)
        )
        for ((label, value, valueStyle) in cashRows) {
            cy += 16f
            val labelStyle = if (valueStyle == PdfTextStyle.SUMMARY_BOLD) {
                PdfTextStyle.SUMMARY_BOLD
            } else {
                PdfTextStyle.SUMMARY_LABEL
            }
            currentPage.drawText(label, rightBoxLeft + 12f, cy, labelStyle, PdfAlign.LEFT)
            currentPage.drawText(value, contentRight - 12f, cy, valueStyle, PdfAlign.RIGHT)
        }

        cy += 18f
        val cashStatusNote = when {
            cc.cashVariance == null -> "Status Tunai: Belum dikira"
            abs(cc.cashVariance) < 0.01 -> "Status Tunai: Tunai sepadan"
            else -> "Amaran: Ada ${formatPdfCurrency(abs(cc.cashVariance))} tak direkod"
        }
        val cashNoteStyle = when {
            cc.cashVariance == null -> PdfTextStyle.MUTED
            abs(cc.cashVariance) < 0.01 -> PdfTextStyle.SUMMARY_ACCENT
            else -> PdfTextStyle.SUMMARY_WARNING
        }
        currentPage.drawText(cashStatusNote, rightBoxLeft + 12f, cy, cashNoteStyle, PdfAlign.LEFT)

        surface.finishPage(currentPage)
    }

    private class AndroidTutupBukuPdfPage(
        val rawPage: PdfDocument.Page,
        override val pageWidth: Int,
        override val pageHeight: Int,
        override val pageNumber: Int
    ) : TutupBukuPdfPage {
        private val canvas: Canvas = rawPage.canvas

        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(6, 95, 70)
            textSize = 13f
            isFakeBoldText = true
        }
        private val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 9.5f
            isFakeBoldText = true
        }
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(51, 65, 85)
            textSize = 9f
        }
        private val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            textSize = 8.5f
        }
        private val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 8.5f
            isFakeBoldText = true
        }
        private val tableCellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 41, 59)
            textSize = 8.5f
        }
        private val summaryLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 8.5f
        }
        private val summaryValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 8.5f
        }
        private val summaryBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 8.5f
            isFakeBoldText = true
        }
        private val summaryAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(6, 95, 70)
            textSize = 9f
            isFakeBoldText = true
        }
        private val summaryWarningPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(180, 83, 9)
            textSize = 8.5f
            isFakeBoldText = true
        }
        private val linePaint = Paint().apply {
            color = Color.rgb(203, 213, 225)
            strokeWidth = 0.8f
        }
        private val headerBandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(241, 245, 249)
            style = Paint.Style.FILL
        }
        private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(248, 250, 252)
            style = Paint.Style.FILL
        }
        private val boxBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(203, 213, 225)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        override fun drawText(
            text: String,
            x: Float,
            y: Float,
            style: PdfTextStyle,
            align: PdfAlign
        ) {
            val paint = when (style) {
                PdfTextStyle.TITLE -> titlePaint
                PdfTextStyle.SUBHEADER -> subHeaderPaint
                PdfTextStyle.BODY -> bodyPaint
                PdfTextStyle.MUTED -> mutedPaint
                PdfTextStyle.TABLE_HEADER -> tableHeaderPaint
                PdfTextStyle.TABLE_CELL -> tableCellPaint
                PdfTextStyle.SUMMARY_LABEL -> summaryLabelPaint
                PdfTextStyle.SUMMARY_VALUE -> summaryValuePaint
                PdfTextStyle.SUMMARY_BOLD -> summaryBoldPaint
                PdfTextStyle.SUMMARY_ACCENT -> summaryAccentPaint
                PdfTextStyle.SUMMARY_WARNING -> summaryWarningPaint
            }
            paint.textAlign = if (align == PdfAlign.RIGHT) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(text, x, y, paint)
        }

        override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float) {
            canvas.drawLine(startX, startY, stopX, stopY, linePaint)
        }

        override fun drawHeaderBand(left: Float, top: Float, right: Float, bottom: Float) {
            canvas.drawRoundRect(RectF(left, top, right, bottom), 4f, 4f, headerBandPaint)
        }

        override fun drawSummaryBox(left: Float, top: Float, right: Float, bottom: Float) {
            val rect = RectF(left, top, right, bottom)
            canvas.drawRoundRect(rect, 8f, 8f, boxFillPaint)
            canvas.drawRoundRect(rect, 8f, 8f, boxBorderPaint)
        }
    }

    private class AndroidTutupBukuPdfSurface(
        private val pdfDocument: PdfDocument
    ) : TutupBukuPdfSurface {
        override fun startPage(width: Int, height: Int, pageNumber: Int): TutupBukuPdfPage {
            val pageInfo = PdfDocument.PageInfo.Builder(width, height, pageNumber).create()
            val page = pdfDocument.startPage(pageInfo)
            return AndroidTutupBukuPdfPage(page, width, height, pageNumber)
        }

        override fun finishPage(page: TutupBukuPdfPage) {
            pdfDocument.finishPage((page as AndroidTutupBukuPdfPage).rawPage)
        }
    }

    fun saveAndOpenPrintedMonthPdf(
        context: Context,
        monthName: String,
        year: Int,
        pdfBytes: ByteArray
    ): Result<File> {
        return try {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            val safeMonth = monthName.trim().ifBlank { "Bulan" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val file = File(reportsDir, "RekodNiaga $safeMonth $year.pdf")
            FileOutputStream(file).use { out ->
                out.write(pdfBytes)
            }
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val canView = viewIntent.resolveActivity(context.packageManager) != null
            if (canView) {
                context.startActivity(viewIntent)
            } else {
                shareGeneratedFile(
                    context = context,
                    file = file,
                    mimeType = "application/pdf",
                    chooserTitle = "Buka atau Kongsi ${file.name}"
                )
            }
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun shareGeneratedFile(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String
    ) {
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
