package com.example.ui.screens

import android.annotation.SuppressLint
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.PeriodClosingEntity
import com.example.data.repository.PeriodPnl
import com.example.data.repository.PostCloseVariance
import com.example.data.repository.SalesRepository
import com.example.data.repository.isCurrentlyClosed
import com.example.ui.SalesUiState
import com.example.ui.WeeklySummaryItem
import com.example.util.ReportExportManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

private enum class TutupBukuTab(val title: String) {
    MINGGU("Minggu"),
    BULAN("Bulan")
}

private val MALAY_SHORT_MONTHS = arrayOf(
    "Jan", "Feb", "Mac", "Apr", "Mei", "Jun",
    "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis"
)

private fun malayShortMonth(monthNumber: Int): String =
    MALAY_SHORT_MONTHS.getOrElse((monthNumber - 1).coerceIn(0, 11)) { "Bulan" }

private fun formatRmNoBreak(amount: Double): String {
    val formatted = String.format(Locale.US, "%,.2f", abs(amount))
    return if (amount < -0.004) "-RM\u00A0$formatted" else "RM\u00A0$formatted"
}

private fun formatClosingStatusBadge(closedAt: String): String {
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val parsed = parser.parse(closedAt) ?: return "Ditutup $closedAt"
        val cal = Calendar.getInstance().apply { time = parsed }
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val monthShort = malayShortMonth(cal.get(Calendar.MONTH) + 1)
        val timeText = SimpleDateFormat("h:mm a", Locale.US).format(parsed)
        "Ditutup $day $monthShort, $timeText"
    } catch (_: Exception) {
        "Ditutup $closedAt"
    }
}

@SuppressLint("NewApi")
private fun formatWeekHeaderTitle(weekItem: WeeklySummaryItem): String {
    val start = runCatching { LocalDate.parse(weekItem.periodStart) }.getOrNull()
    val end = runCatching { LocalDate.parse(weekItem.periodEnd) }.getOrNull()
    return if (start != null && end != null) {
        if (start.monthValue == end.monthValue) {
            "${weekItem.weekLabel} (${start.dayOfMonth}-${end.dayOfMonth} ${malayShortMonth(end.monthValue)})"
        } else {
            "${weekItem.weekLabel} (${start.dayOfMonth} ${malayShortMonth(start.monthValue)}-${end.dayOfMonth} ${malayShortMonth(end.monthValue)})"
        }
    } else {
        "${weekItem.weekLabel} (${weekItem.dayRangeLabel})"
    }
}

private fun sanitizeDecimalInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    val parts = filtered.split('.')
    return if (parts.size <= 2) {
        filtered
    } else {
        parts[0] + "." + parts.drop(1).joinToString("")
    }
}

internal data class TutupBukuCashPreview(
    val cashExpected: Double,
    val cashVariance: Double?
)

internal fun computeTutupBukuCashPreview(
    cashOpening: Double,
    dailyCashBalance: Double,
    cashWithdrawnText: String,
    cashCountedText: String
): TutupBukuCashPreview {
    val withdrawn = cashWithdrawnText.trim().toDoubleOrNull() ?: 0.0
    val expected = cashOpening + dailyCashBalance - withdrawn
    val counted = cashCountedText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    return TutupBukuCashPreview(
        cashExpected = expected,
        cashVariance = counted?.let { it - expected }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("NewApi")
@Composable
fun TutupBukuScreen(
    uiState: SalesUiState,
    onClosePeriod: (
        periodType: String,
        periodKey: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        cashOpening: Double,
        cashWithdrawn: Double,
        cashCounted: Double,
        notes: String
    ) -> Unit,
    onReopenPeriod: (periodType: String, periodKey: String) -> Unit,
    onExportPdf: (
        periodType: String,
        periodKey: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        isClosed: Boolean,
        closedAt: String?,
        pnl: PeriodPnl,
        cashOpening: Double,
        dailyCashBalance: Double,
        cashWithdrawn: Double,
        cashExpected: Double,
        cashCounted: Double?,
        cashVariance: Double?
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
    onCetakPdf: () -> Unit = {},
    onDismissCetakError: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(TutupBukuTab.MINGGU) }
    val allWeeks = uiState.monthAllWeeks
    val defaultWeekIdx = remember(uiState.selectedSheet?.sheetId, uiState.selectedDay, allWeeks.size) {
        val day = uiState.selectedDay
        val idx = when {
            day <= 7 -> 0
            day <= 14 -> 1
            day <= 21 -> 2
            day <= 28 -> 3
            else -> 4
        }
        if (allWeeks.isEmpty()) 0 else idx.coerceIn(0, allWeeks.lastIndex)
    }
    var selectedWeekIndex by remember(uiState.selectedSheet?.sheetId) {
        mutableIntStateOf(defaultWeekIdx)
    }
    val safeWeekIndex = if (allWeeks.isEmpty()) 0 else selectedWeekIndex.coerceIn(0, allWeeks.lastIndex)

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val sheet = uiState.selectedSheet
    val year = sheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
    val monthNumber = (sheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
    val monthStart = LocalDate.of(year, monthNumber, 1)
    val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())
    val monthKey = SalesRepository.formatMonthKey(year, monthNumber)

    val activeWeek = allWeeks.getOrNull(safeWeekIndex)

    val periodType: String
    val periodKey: String
    val periodStart: LocalDate
    val periodEnd: LocalDate
    val periodTitle: String
    val periodPnl: PeriodPnl
    val closingSnapshot: PeriodClosingEntity?
    val isClosed: Boolean
    val postCloseVariance: PostCloseVariance?
    val liveCashInHand: Double
    val resolvedCashOpening: Double

    if (selectedTab == TutupBukuTab.MINGGU && activeWeek != null) {
        periodType = SalesRepository.PERIOD_TYPE_WEEK
        periodKey = activeWeek.periodKey
        periodStart = runCatching { LocalDate.parse(activeWeek.periodStart) }.getOrElse { monthStart }
        periodEnd = runCatching { LocalDate.parse(activeWeek.periodEnd) }.getOrElse { monthStart }
        periodTitle = formatWeekHeaderTitle(activeWeek)
        periodPnl = activeWeek.periodPnl ?: PeriodPnl(
            periodStart = periodStart,
            periodEnd = periodEnd,
            grossSales = activeWeek.totalSales,
            costOfSales = activeWeek.totalExpenses,
            grossProfit = activeWeek.totalSales - activeWeek.totalExpenses,
            bulkStock = activeWeek.totalCapital,
            operatingProfit = activeWeek.netProfit,
            overhead = 0.0,
            netProfit = activeWeek.closingPnl
        )
        closingSnapshot = activeWeek.closingSnapshot
        isClosed = activeWeek.isClosed
        postCloseVariance = activeWeek.postCloseVariance
        liveCashInHand = activeWeek.periodCashInHand
        resolvedCashOpening = activeWeek.cashOpening
    } else {
        periodType = SalesRepository.PERIOD_TYPE_MONTH
        periodKey = monthKey
        periodStart = monthStart
        periodEnd = monthEnd
        val monthTitleBase = sheet?.displayName ?: "${SalesRepository.getMalayMonthName(monthNumber)} $year"
        periodTitle = "$monthTitleBase (1-${monthEnd.dayOfMonth} ${malayShortMonth(monthNumber)})"
        periodPnl = uiState.monthPeriodPnl ?: uiState.monthLivePeriodPnl ?: PeriodPnl(
            periodStart = monthStart,
            periodEnd = monthEnd,
            grossSales = uiState.monthGrossSales,
            costOfSales = uiState.monthTotalExpenses,
            grossProfit = uiState.monthGrossSales - uiState.monthTotalExpenses,
            bulkStock = uiState.monthTotalCapital,
            operatingProfit = uiState.monthNetProfit - uiState.monthTotalCapital,
            overhead = 0.0,
            netProfit = uiState.monthClosingPnl
        )
        closingSnapshot = uiState.monthClosingSnapshot
        isClosed = uiState.isMonthClosed
        postCloseVariance = uiState.monthPostCloseVariance
        liveCashInHand = uiState.monthCashInHand
        resolvedCashOpening = uiState.monthCashOpening
    }

    val activeSnapshot = closingSnapshot?.takeIf { it.isCurrentlyClosed }
    val stateResetKey = Triple(periodType, periodKey, activeSnapshot?.closedAt ?: closingSnapshot?.reopenedAt ?: "OPEN")

    var cashWithdrawnText by remember(stateResetKey) {
        mutableStateOf(
            if (activeSnapshot != null) {
                ReportExportManager.formatNumberClean(activeSnapshot.cashWithdrawn)
            } else {
                ""
            }
        )
    }
    var cashCountedText by remember(stateResetKey) {
        mutableStateOf(
            if (activeSnapshot != null) {
                ReportExportManager.formatNumberClean(activeSnapshot.cashCounted)
            } else {
                ""
            }
        )
    }

    var showCloseConfirmDialog by remember { mutableStateOf(false) }
    var showReopenConfirmDialog by remember { mutableStateOf(false) }

    val parsedCashCounted = cashCountedText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val parsedCashWithdrawn = cashWithdrawnText.trim().toDoubleOrNull() ?: 0.0

    val displayedCashOpening = activeSnapshot?.cashOpening ?: resolvedCashOpening
    val displayedDailyCash = if (activeSnapshot != null) {
        activeSnapshot.cashExpected - activeSnapshot.cashOpening + activeSnapshot.cashWithdrawn
    } else {
        liveCashInHand
    }
    val liveCashPreview = computeTutupBukuCashPreview(
        cashOpening = resolvedCashOpening,
        dailyCashBalance = liveCashInHand,
        cashWithdrawnText = cashWithdrawnText,
        cashCountedText = cashCountedText
    )
    val displayedCashExpected = activeSnapshot?.cashExpected ?: liveCashPreview.cashExpected
    val displayedVariance = activeSnapshot?.cashVariance ?: liveCashPreview.cashVariance

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("tutup_buku_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                TutupBukuTab.entries.forEach { tab ->
                    val tag = if (tab == TutupBukuTab.MINGGU) {
                        "tutup_buku_tab_minggu"
                    } else {
                        "tutup_buku_tab_bulan"
                    }
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(tag),
                        text = {
                            Text(
                                text = tab.title,
                                fontSize = 14.sp,
                                fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (selectedTab == TutupBukuTab.MINGGU && allWeeks.isNotEmpty()) {
                    item {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(allWeeks) { idx, week ->
                                FilterChip(
                                    selected = idx == safeWeekIndex,
                                    onClick = { selectedWeekIndex = idx },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("tutup_buku_week_chip_${idx + 1}"),
                                    label = {
                                        Text(
                                            text = week.weekLabel,
                                            fontSize = 14.sp,
                                            maxLines = 1
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // 1. Tajuk tempoh + status
                item {
                    PeriodHeaderStatusCard(
                        periodTitle = periodTitle,
                        isClosed = isClosed,
                        closedAt = activeSnapshot?.closedAt,
                        postCloseVariance = postCloseVariance
                    )
                }

                // 2. Kad PnL
                item {
                    PnlWaterfallCard(
                        pnl = periodPnl,
                        isSnapshot = isClosed
                    )
                }

                // 3. Semakan Tunai
                item {
                    CashCheckCard(
                        isClosed = isClosed,
                        cashOpening = displayedCashOpening,
                        dailyCashBalance = displayedDailyCash,
                        cashWithdrawnText = cashWithdrawnText,
                        onCashWithdrawnChange = { cashWithdrawnText = sanitizeDecimalInput(it) },
                        cashExpected = displayedCashExpected,
                        cashCountedText = cashCountedText,
                        onCashCountedChange = { cashCountedText = sanitizeDecimalInput(it) },
                        variance = displayedVariance
                    )
                }

                // 4. Butang TUTUP BUKU & Buka Semula
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showCloseConfirmDialog = true },
                            enabled = !isClosed && parsedCashCounted != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("tutup_buku_submit_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Tutup Buku",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "TUTUP BUKU",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (isClosed) {
                            OutlinedButton(
                                onClick = { showReopenConfirmDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("tutup_buku_reopen_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LockOpen,
                                    contentDescription = "Buka Semula",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Buka Semula",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                onExportPdf(
                                    periodType,
                                    periodKey,
                                    periodStart,
                                    periodEnd,
                                    isClosed,
                                    activeSnapshot?.closedAt,
                                    periodPnl,
                                    displayedCashOpening,
                                    displayedDailyCash,
                                    activeSnapshot?.cashWithdrawn ?: parsedCashWithdrawn,
                                    displayedCashExpected,
                                    activeSnapshot?.cashCounted ?: parsedCashCounted,
                                    displayedVariance
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("tutup_buku_export_pdf_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = "Eksport PDF",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Eksport PDF Tutup Buku",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        if (selectedTab == TutupBukuTab.BULAN) {
                            Button(
                                onClick = onCetakPdf,
                                enabled = uiState.cetakProgressText == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("tutup_buku_cetak_pdf_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (uiState.cetakProgressText != null) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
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
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            uiState.cetakProgressText?.let { progressMsg ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("tutup_buku_cetak_progress")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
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
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            uiState.cetakErrorMessage?.let { errorMsg ->
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("tutup_buku_cetak_error")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Warning,
                                                contentDescription = "Ralat cetak PDF",
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = errorMsg,
                                                fontSize = 13.sp,
                                                color = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = onDismissCetakError,
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text(
                                                    text = "Tutup",
                                                    fontSize = 14.sp,
                                                    color = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Button(
                                                onClick = onCetakPdf,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.error,
                                                    contentColor = MaterialTheme.colorScheme.onError
                                                ),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text(
                                                    text = "Cuba Lagi",
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Senarai ringkas minggu dalam bulan itu
                if (allWeeks.isNotEmpty()) {
                    item {
                        Text(
                            text = "Senarai Minggu Bulan Ini",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    itemsIndexed(allWeeks) { idx, weekItem ->
                        WeekSummaryCompactRow(
                            weekItem = weekItem,
                            isSelected = selectedTab == TutupBukuTab.MINGGU && idx == safeWeekIndex,
                            onClick = {
                                selectedWeekIndex = idx
                                selectedTab = TutupBukuTab.MINGGU
                                scope.launch {
                                    listState.animateScrollToItem(0)
                                }
                            },
                            modifier = Modifier.testTag("tutup_buku_week_item_${idx + 1}")
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    if (showCloseConfirmDialog && parsedCashCounted != null) {
        AlertDialog(
            onDismissRequest = { showCloseConfirmDialog = false },
            title = {
                Text(
                    text = "Sahkan Tutup Buku?",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Rekod PnL dan semakan tunai untuk $periodTitle akan dibekukan.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCloseConfirmDialog = false
                        onClosePeriod(
                            periodType,
                            periodKey,
                            periodStart,
                            periodEnd,
                            resolvedCashOpening,
                            parsedCashWithdrawn,
                            parsedCashCounted,
                            ""
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("tutup_buku_confirm_close_button")
                ) {
                    Text(text = "Ya, Tutup Buku", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCloseConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(text = "Batal", fontSize = 14.sp)
                }
            }
        )
    }

    if (showReopenConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showReopenConfirmDialog = false },
            title = {
                Text(
                    text = "Buka Semula Tempoh?",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Laporan untuk $periodTitle akan kembali membaca rekod harian hidup sehingga ditutup semula.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showReopenConfirmDialog = false
                        onReopenPeriod(periodType, periodKey)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("tutup_buku_confirm_reopen_button")
                ) {
                    Text(text = "Buka Semula", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showReopenConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(text = "Batal", fontSize = 14.sp)
                }
            }
        )
    }
}

@Composable
private fun PeriodHeaderStatusCard(
    periodTitle: String,
    isClosed: Boolean,
    closedAt: String?,
    postCloseVariance: PostCloseVariance?
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = periodTitle,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("tutup_buku_period_title")
            )

            Surface(
                color = if (isClosed) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isClosed) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = if (isClosed) "Ditutup" else "Belum ditutup",
                        tint = if (isClosed) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isClosed && !closedAt.isNullOrBlank()) {
                            formatClosingStatusBadge(closedAt)
                        } else {
                            "Belum ditutup"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isClosed) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.testTag("tutup_buku_status_badge")
                    )
                }
            }

            if (postCloseVariance != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Amaran perubahan rekod",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Rekod berubah selepas tutup (${formatRmNoBreak(postCloseVariance.displayDiffAmount)}). Tekan Buka Semula jika mahu kemaskini.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PnlWaterfallCard(
    pnl: PeriodPnl,
    isSnapshot: Boolean
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tutup_buku_pnl_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (isSnapshot) "Untung & Rugi (Rekod Beku)" else "Untung & Rugi",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            PnlLineRow(
                label = "Jualan Kasar",
                amount = pnl.grossSales,
                weight = FontWeight.Medium,
                isPrimaryAccent = false
            )
            PnlLineRow(
                label = "\u2212 Belian",
                amount = pnl.belianGoods,
                weight = FontWeight.Normal,
                isPrimaryAccent = false,
                isSubtleLabel = true
            )
            PnlLineRow(
                label = "\u2212 Kos Jualan",
                amount = pnl.costOfSales,
                weight = FontWeight.Normal,
                isPrimaryAccent = false,
                isSubtleLabel = true
            )
            PnlLineRow(
                label = "= Untung Kasar",
                amount = pnl.grossProfit,
                weight = FontWeight.Bold,
                isPrimaryAccent = false
            )
            PnlLineRow(
                label = "\u2212 Belian Stok Pukal",
                amount = pnl.bulkStock,
                weight = FontWeight.Normal,
                isPrimaryAccent = false,
                isSubtleLabel = true
            )
            PnlLineRow(
                label = "= Untung Operasi",
                amount = pnl.operatingProfit,
                weight = FontWeight.Bold,
                isPrimaryAccent = false
            )
            PnlLineRow(
                label = "\u2212 Overhead",
                amount = pnl.overhead,
                weight = FontWeight.Normal,
                isPrimaryAccent = false,
                isSubtleLabel = true
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            PnlLineRow(
                label = "= Untung Bersih",
                amount = pnl.netProfit,
                weight = FontWeight.ExtraBold,
                isPrimaryAccent = true,
                fontSizeSp = 16
            )
        }
    }
}

@Composable
private fun PnlLineRow(
    label: String,
    amount: Double,
    weight: FontWeight,
    isPrimaryAccent: Boolean,
    isSubtleLabel: Boolean = false,
    fontSizeSp: Int = 14
) {
    val labelColor = when {
        isPrimaryAccent -> MaterialTheme.colorScheme.primary
        isSubtleLabel -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val valueColor = if (isPrimaryAccent) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = fontSizeSp.sp,
            fontWeight = weight,
            color = labelColor,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Text(
            text = formatRmNoBreak(amount),
            fontSize = fontSizeSp.sp,
            fontWeight = weight,
            color = valueColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CashCheckCard(
    isClosed: Boolean,
    cashOpening: Double,
    dailyCashBalance: Double,
    cashWithdrawnText: String,
    onCashWithdrawnChange: (String) -> Unit,
    cashExpected: Double,
    cashCountedText: String,
    onCashCountedChange: (String) -> Unit,
    variance: Double?
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tutup_buku_cash_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Semakan Tunai",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "Baki harian ialah tunai bersih di tangan hujung hari selepas belanja tunai dibayar.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            StaticMoneyRow(
                label = "Tunai awal",
                amount = cashOpening,
                testTag = "tutup_buku_cash_opening"
            )

            StaticMoneyRow(
                label = "Baki harian",
                amount = dailyCashBalance,
                testTag = "tutup_buku_cash_daily"
            )

            OutlinedTextField(
                value = cashWithdrawnText,
                onValueChange = onCashWithdrawnChange,
                enabled = !isClosed,
                singleLine = true,
                label = {
                    Text(text = "Wang dikeluarkan (RM)", fontSize = 14.sp)
                },
                placeholder = {
                    Text(text = "0", fontSize = 14.sp)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tutup_buku_cash_withdrawn_input")
            )

            StaticMoneyRow(
                label = "Sepatutnya",
                amount = cashExpected,
                isBold = true,
                testTag = "tutup_buku_cash_expected"
            )

            OutlinedTextField(
                value = cashCountedText,
                onValueChange = onCashCountedChange,
                enabled = !isClosed,
                singleLine = true,
                label = {
                    Text(text = "Tunai dikira (RM)", fontSize = 14.sp)
                },
                placeholder = {
                    Text(text = "Isi jumlah tunai yang dikira", fontSize = 14.sp)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tutup_buku_cash_counted_input")
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            val varianceText = when {
                variance == null -> "—"
                abs(variance) < 0.005 -> formatRmNoBreak(0.0)
                else -> formatRmNoBreak(variance)
            }
            val varianceValueColor = when {
                variance == null -> MaterialTheme.colorScheme.onSurfaceVariant
                abs(variance) < 0.01 -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.tertiary
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Beza",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                )
                Text(
                    text = varianceText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = varianceValueColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("tutup_buku_cash_variance")
                )
            }

            if (variance != null) {
                val matched = abs(variance) < 0.01
                val containerColor = if (matched) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                }
                val contentColor = if (matched) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                }
                Surface(
                    color = containerColor,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tutup_buku_variance_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (matched) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = if (matched) "Tunai sepadan" else "Beza tunai",
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (matched) {
                                "Tunai sepadan"
                            } else {
                                "Ada ${formatRmNoBreak(abs(variance))} tak direkod. Semak belanja tunai atau duit keluar."
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = contentColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StaticMoneyRow(
    label: String,
    amount: Double,
    isBold: Boolean = false,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
            color = if (isBold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Text(
            text = formatRmNoBreak(amount),
            fontSize = 14.sp,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
private fun WeekSummaryCompactRow(
    weekItem: WeeklySummaryItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = if (isSelected) 2.dp else 1.dp,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatWeekHeaderTitle(weekItem),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                val statusText = if (weekItem.isClosed && weekItem.closingSnapshot?.closedAt != null) {
                    formatClosingStatusBadge(weekItem.closingSnapshot.closedAt)
                } else {
                    "Belum ditutup"
                }
                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else if (weekItem.isClosed) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Text(
                text = formatRmNoBreak(weekItem.closingPnl),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
