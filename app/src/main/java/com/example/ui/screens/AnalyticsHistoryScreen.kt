package com.example.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.DailySummaryEntity
import com.example.data.local.PeriodClosingEntity
import com.example.data.repository.PeriodPnl
import com.example.data.repository.PostCloseVariance
import com.example.data.repository.SalesRepository
import com.example.data.repository.isCurrentlyClosed
import com.example.ui.SalesUiState
import com.example.ui.WeeklySummaryItem
import com.example.ui.theme.ExpenseRed
import com.example.ui.theme.ProfitGreen
import com.example.util.ReportExportManager
import java.time.LocalDate
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max

private data class ClosingDialogTarget(
    val title: String,
    val periodType: String,
    val periodKey: String,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val pnl: PeriodPnl,
    val periodCashInHand: Double,
    val previousSnapshot: PeriodClosingEntity?
)

@SuppressLint("NewApi")
@Composable
fun AnalyticsHistoryScreen(
    uiState: SalesUiState,
    onSelectDayToEdit: (Int) -> Unit,
    onShareMonthlyWhatsApp: () -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit,
    onCetakPdf: () -> Unit = {},
    onDismissCetakError: () -> Unit = {},
    onClosePeriod: (String, String, LocalDate, LocalDate, Double, Double, Double, String) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onReopenPeriod: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    var dialogTarget by remember { mutableStateOf<ClosingDialogTarget?>(null) }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("analytics_history_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Monthly Overview Card
        item {
            MonthlyOverviewSummaryCard(
                uiState = uiState,
                onShareMonthlyWhatsApp = onShareMonthlyWhatsApp,
                onExportCsv = onExportCsv,
                onExportPdf = onExportPdf,
                onCetakPdf = onCetakPdf,
                onDismissCetakError = onDismissCetakError,
                onOpenCloseMonthDialog = {
                    val sheet = uiState.selectedSheet
                    val year = sheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
                    val month = (sheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
                    val start = LocalDate.of(year, month, 1)
                    val end = start.withDayOfMonth(start.lengthOfMonth())
                    val key = SalesRepository.formatMonthKey(year, month)
                    val livePnl = uiState.monthLivePeriodPnl ?: uiState.monthPeriodPnl ?: PeriodPnl(
                        periodStart = start,
                        periodEnd = end,
                        grossSales = uiState.monthGrossSales,
                        costOfSales = uiState.monthTotalExpenses,
                        grossProfit = uiState.monthGrossSales - uiState.monthTotalExpenses,
                        bulkStock = uiState.monthTotalCapital,
                        operatingProfit = uiState.monthGrossSales - uiState.monthTotalExpenses - uiState.monthTotalCapital,
                        overhead = 0.0,
                        netProfit = uiState.monthClosingPnl
                    )
                    dialogTarget = ClosingDialogTarget(
                        title = "Tutup Buku Bulanan (${sheet?.displayName ?: key})",
                        periodType = SalesRepository.PERIOD_TYPE_MONTH,
                        periodKey = key,
                        periodStart = start,
                        periodEnd = end,
                        pnl = livePnl,
                        periodCashInHand = uiState.monthCashInHand,
                        previousSnapshot = uiState.monthClosingSnapshot
                    )
                },
                onReopenMonth = {
                    val sheet = uiState.selectedSheet
                    val year = sheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
                    val month = (sheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
                    val key = SalesRepository.formatMonthKey(year, month)
                    onReopenPeriod(SalesRepository.PERIOD_TYPE_MONTH, key)
                }
            )
        }

        // 2. Visual Daily Bar Chart (Jualan vs Kos & Untung Bersih)
        item {
            MonthlySalesChartCard(summaries = uiState.monthSummaries)
        }

        // 3. Weekly Breakdown Section
        item {
            Text(
                text = "Ringkasan Mingguan (${uiState.selectedSheet?.displayName ?: ""})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(uiState.weeklySummaries) { weekItem ->
            WeeklySummaryRowCard(
                weekItem = weekItem,
                onCloseWeek = {
                    if (weekItem.periodStart.isNotBlank() && weekItem.periodEnd.isNotBlank()) {
                        val start = LocalDate.parse(weekItem.periodStart)
                        val end = LocalDate.parse(weekItem.periodEnd)
                        val pnl = weekItem.periodPnl ?: PeriodPnl(
                            periodStart = start,
                            periodEnd = end,
                            grossSales = weekItem.totalSales,
                            costOfSales = weekItem.totalExpenses,
                            grossProfit = weekItem.totalSales - weekItem.totalExpenses,
                            bulkStock = weekItem.totalCapital,
                            operatingProfit = weekItem.totalSales - weekItem.totalExpenses - weekItem.totalCapital,
                            overhead = 0.0,
                            netProfit = weekItem.closingPnl
                        )
                        dialogTarget = ClosingDialogTarget(
                            title = "Tutup Buku ${weekItem.weekLabel} (${weekItem.dayRangeLabel})",
                            periodType = SalesRepository.PERIOD_TYPE_WEEK,
                            periodKey = weekItem.periodKey,
                            periodStart = start,
                            periodEnd = end,
                            pnl = pnl,
                            periodCashInHand = weekItem.periodCashInHand,
                            previousSnapshot = weekItem.closingSnapshot
                        )
                    }
                },
                onReopenWeek = {
                    if (weekItem.periodKey.isNotBlank()) {
                        onReopenPeriod(SalesRepository.PERIOD_TYPE_WEEK, weekItem.periodKey)
                    }
                }
            )
        }

        // 4. Daily History List (Hari 1 .. 31)
        item {
            Text(
                text = "Sejarah Rekod Harian (Klik untuk sunting)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        if (uiState.monthSummaries.isEmpty()) {
            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Analytics,
                            contentDescription = "Tiada rekod",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Tiada rekod harian disimpan untuk bulan ini lagi.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        } else {
            items(uiState.monthSummaries.sortedByDescending { it.dayOfMonth }) { summary ->
                DailyHistoryItemCard(
                    summary = summary,
                    onClick = { onSelectDayToEdit(summary.dayOfMonth) }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    dialogTarget?.let { target ->
        ClosePeriodDialog(
            target = target,
            onDismiss = { dialogTarget = null },
            onConfirm = { cashOpening, cashWithdrawn, cashCounted, notes ->
                onClosePeriod(
                    target.periodType,
                    target.periodKey,
                    target.periodStart,
                    target.periodEnd,
                    cashOpening,
                    cashWithdrawn,
                    cashCounted,
                    notes
                )
                dialogTarget = null
            }
        )
    }
}

@Composable
private fun MonthlyOverviewSummaryCard(
    uiState: SalesUiState,
    onShareMonthlyWhatsApp: () -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit,
    onCetakPdf: () -> Unit,
    onDismissCetakError: () -> Unit,
    onOpenCloseMonthDialog: () -> Unit,
    onReopenMonth: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = "Bulan",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Prestasi Bulanan: ${uiState.selectedSheet?.displayName ?: "November 2026"}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Folder,
                                contentDescription = "Folder Drive",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${uiState.selectedSheet?.drivePathDisplay ?: "2026/Rekod_Jualan_Nov_2026"} • ${uiState.monthSummaries.size} Hari",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBox(
                    label = "Kutipan Cash",
                    value = ReportExportManager.formatCurrency(uiState.monthTotalCashCollection),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    label = "Jualan Kasar",
                    value = ReportExportManager.formatCurrency(uiState.monthGrossSales),
                    accentColor = ProfitGreen,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    label = "Untung Operasi",
                    value = ReportExportManager.formatCurrency(uiState.monthNetProfit),
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBox(
                    label = "Kos & Gaji",
                    value = ReportExportManager.formatCurrency(uiState.monthTotalExpenses),
                    accentColor = ExpenseRed,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    label = "Modal (Closing)",
                    value = ReportExportManager.formatCurrency(uiState.monthTotalCapital),
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    label = "PnL Closing Bersih",
                    value = ReportExportManager.formatCurrency(uiState.monthClosingPnl),
                    accentColor = if (uiState.monthClosingPnl >= 0) ProfitGreen else ExpenseRed,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("monthly_closing_pnl_box")
                )
            }

            val monthSnapshot = uiState.monthClosingSnapshot
            if (monthSnapshot != null && monthSnapshot.isCurrentlyClosed) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Snapshot Ditutup (${monthSnapshot.closedAt})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "Tunai Dijangka: ${ReportExportManager.formatCurrency(monthSnapshot.cashExpected)} • Dikira: ${ReportExportManager.formatCurrency(monthSnapshot.cashCounted)} • Varian: ${ReportExportManager.formatCurrency(monthSnapshot.cashVariance)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            } else if (monthSnapshot?.reopenedAt != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Dibuka semula pada ${monthSnapshot.reopenedAt} (bacaan data hidup)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            uiState.monthPostCloseVariance?.let { variance ->
                Spacer(modifier = Modifier.height(8.dp))
                PostCloseWarningLine(variance = variance)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (uiState.isMonthClosed) {
                    OutlinedButton(
                        onClick = onReopenMonth,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reopen_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.LockOpen,
                            contentDescription = "Buka Semula",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Buka Semula Bulan Ini")
                    }
                } else {
                    Button(
                        onClick = onOpenCloseMonthDialog,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("close_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Tutup Buku",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Tutup Buku Bulan Ini")
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onShareMonthlyWhatsApp,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("share_monthly_whatsapp_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "WhatsApp Bulanan",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("WhatsApp", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onExportCsv,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_monthly_csv_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = "CSV",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("CSV", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onExportPdf,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_monthly_pdf_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = "PDF",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("PDF", style = MaterialTheme.typography.labelLarge)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onCetakPdf,
                enabled = uiState.cetakProgressText == null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cetak_monthly_pdf_button")
            ) {
                if (uiState.cetakProgressText != null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Print,
                        contentDescription = "Cetak PDF Google Sheet",
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (uiState.cetakProgressText != null) "Menjana PDF..." else "Cetak",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            uiState.cetakProgressText?.let { progressMsg ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cetak_progress_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = progressMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            uiState.cetakErrorMessage?.let { errorMsg ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cetak_error_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Ralat cetak PDF",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = errorMsg,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = onDismissCetakError) {
                                Text("Tutup", color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Button(
                                onClick = onCetakPdf,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Cuba Lagi", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = accentColor.copy(alpha = 0.1f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                color = accentColor,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun MonthlySalesChartCard(summaries: List<DailySummaryEntity>) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Carta Aliran Jualan Kasar vs Kos Harian",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(color = ProfitGreen, label = "Jualan Kasar")
                    LegendDot(color = ExpenseRed, label = "Kos/Gaji")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val sorted = summaries.sortedBy { it.dayOfMonth }
            if (sorted.isEmpty()) {
                Text(
                    text = "Rekodkan sekurang-kurangnya 1 hari untuk melihat carta aliran.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val maxVal = max(
                    sorted.maxOfOrNull { max(it.grossSales, it.totalExpenses) } ?: 100.0,
                    50.0
                )

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val count = sorted.size
                    val slotWidth = size.width / max(count, 1)
                    val barWidth = (slotWidth * 0.34f).coerceAtMost(28f)

                    sorted.forEachIndexed { idx, item ->
                        val centerX = idx * slotWidth + slotWidth / 2f
                        val salesRatio = (item.grossSales / maxVal).toFloat().coerceIn(0.04f, 1f)
                        val expRatio = (item.totalExpenses / maxVal).toFloat().coerceIn(0.04f, 1f)

                        val salesHeight = size.height * salesRatio
                        val expHeight = size.height * expRatio

                        // Sales bar
                        drawRoundRect(
                            color = ProfitGreen,
                            topLeft = Offset(centerX - barWidth - 2f, size.height - salesHeight),
                            size = Size(barWidth, salesHeight),
                            cornerRadius = CornerRadius(6f, 6f)
                        )

                        // Expenses bar
                        drawRoundRect(
                            color = ExpenseRed,
                            topLeft = Offset(centerX + 2f, size.height - expHeight),
                            size = Size(barWidth, expHeight),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    sorted.forEach { item ->
                        Text(
                            text = "H${item.dayOfMonth}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun WeeklySummaryRowCard(
    weekItem: WeeklySummaryItem,
    onCloseWeek: () -> Unit = {},
    onReopenWeek: () -> Unit = {}
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${weekItem.weekLabel} (${weekItem.dayRangeLabel})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (weekItem.isClosed) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "Ditutup",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${weekItem.daysRecorded} hari • Cash: ${ReportExportManager.formatCurrency(weekItem.totalCashCollection)} • Jualan: ${ReportExportManager.formatCurrency(weekItem.totalSales)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (weekItem.totalCapital > 0.0) {
                            "Untung Operasi: ${ReportExportManager.formatCurrency(weekItem.netProfit)} • Modal (Closing): -${ReportExportManager.formatCurrency(weekItem.totalCapital)}"
                        } else {
                            "Untung Operasi: ${ReportExportManager.formatCurrency(weekItem.netProfit)} • Tiada Modal direkod"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "PnL Closing",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = ReportExportManager.formatCurrency(weekItem.closingPnl),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (weekItem.closingPnl >= 0) ProfitGreen else ExpenseRed
                    )
                }
            }

            weekItem.postCloseVariance?.let { variance ->
                Spacer(modifier = Modifier.height(8.dp))
                PostCloseWarningLine(variance = variance)
            }

            if (weekItem.periodKey.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (weekItem.isClosed) {
                        TextButton(
                            onClick = onReopenWeek,
                            modifier = Modifier.testTag("reopen_week_button_${weekItem.periodKey}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.LockOpen,
                                contentDescription = "Buka Semula",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Buka Semula")
                        }
                    } else {
                        TextButton(
                            onClick = onCloseWeek,
                            modifier = Modifier.testTag("close_week_button_${weekItem.periodKey}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Tutup Buku",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tutup Buku")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PostCloseWarningLine(variance: PostCloseVariance) {
    val diff = variance.displayDiffAmount
    val sign = if (diff >= 0) "+" else "-"
    val formattedDiff = "$sign${ReportExportManager.formatCurrency(abs(diff))}"
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("post_close_variance_warning")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Amaran perubahan",
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Rekod berubah selepas tutup (Beza: $formattedDiff)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun ClosePeriodDialog(
    target: ClosingDialogTarget,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, Double, String) -> Unit
) {
    var cashOpeningText by remember {
        mutableStateOf(
            target.previousSnapshot?.cashOpening?.let { ReportExportManager.formatNumberClean(it) } ?: "0"
        )
    }
    var cashWithdrawnText by remember {
        mutableStateOf(
            target.previousSnapshot?.cashWithdrawn?.let { ReportExportManager.formatNumberClean(it) } ?: "0"
        )
    }
    val cashOpeningVal = cashOpeningText.toDoubleOrNull() ?: 0.0
    val cashWithdrawnVal = cashWithdrawnText.toDoubleOrNull() ?: 0.0
    val cashExpectedVal = cashOpeningVal + target.periodCashInHand - cashWithdrawnVal

    var cashCountedText by remember {
        mutableStateOf(
            target.previousSnapshot?.cashCounted?.let { ReportExportManager.formatNumberClean(it) }
                ?: ReportExportManager.formatNumberClean(cashExpectedVal)
        )
    }
    var notesText by remember { mutableStateOf(target.previousSnapshot?.notes ?: "") }
    val cashCountedVal = cashCountedText.toDoubleOrNull() ?: 0.0
    val varianceVal = cashCountedVal - cashExpectedVal

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = target.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Tempoh: ${target.periodStart} hingga ${target.periodEnd}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PnlLine("Jualan Kasar", target.pnl.grossSales)
                        PnlLine("(-) Belian", target.pnl.belianGoods)
                        PnlLine("(-) Kos Jualan", target.pnl.costOfSales)
                        PnlLine("Untung Kasar", target.pnl.grossProfit, bold = true)
                        PnlLine("(-) Belian Stok Pukal", target.pnl.bulkStock)
                        PnlLine("Untung Operasi", target.pnl.operatingProfit, bold = true)
                        PnlLine("(-) Overhead", target.pnl.overhead)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        PnlLine("Untung Bersih", target.pnl.netProfit, bold = true)
                    }
                }

                OutlinedTextField(
                    value = cashOpeningText,
                    onValueChange = { cashOpeningText = it },
                    label = { Text("Tunai Awal Tempoh (RM)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cashWithdrawnText,
                    onValueChange = { cashWithdrawnText = it },
                    label = { Text("Wang Dikeluarkan Sendiri (RM)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Tunai Dijangka Sistem: ${ReportExportManager.formatCurrency(cashExpectedVal)}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                OutlinedTextField(
                    value = cashCountedText,
                    onValueChange = { cashCountedText = it },
                    label = { Text("Tunai Dikira Masa Tutup (RM)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Varian Tunai: ${ReportExportManager.formatCurrency(varianceVal)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (abs(varianceVal) < 0.01) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    label = { Text("Catatan Tutup Buku") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(cashOpeningVal, cashWithdrawnVal, cashCountedVal, notesText) },
                modifier = Modifier.testTag("confirm_close_period_button")
            ) {
                Text("Sahkan Tutup Buku")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

@Composable
private fun PnlLine(label: String, amount: Double, bold: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = ReportExportManager.formatCurrency(amount),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DailyHistoryItemCard(
    summary: DailySummaryEntity,
    onClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("history_day_card_${summary.dayOfMonth}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Hari ${summary.dayOfMonth}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "Jualan Kasar: ${ReportExportManager.formatCurrency(summary.grossSales)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Baki Cash: ${ReportExportManager.formatCurrency(summary.cashInHand)} + Kos Cash: ${ReportExportManager.formatCurrency(summary.cashLinkedExpenses)} = Kutipan Cash: ${ReportExportManager.formatCurrency(summary.totalCashCollection)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = ReportExportManager.formatCurrency(summary.netProfit),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (summary.netProfit >= 0) ProfitGreen else ExpenseRed
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Status",
                            tint = ProfitGreen,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = summary.statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = ProfitGreen
                        )
                    }
                }
            }

            if (summary.totalCapital > 0.0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "💼 Modal (Kiraan Closing Sahaja): ${ReportExportManager.formatCurrency(summary.totalCapital)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (summary.notes.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "📝 Catatan: ${summary.notes}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
