package com.example.ui

import android.annotation.SuppressLint
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryType
import com.example.data.local.DailyEntryEntity
import com.example.data.local.DailySummaryEntity
import com.example.data.local.MonthlySheetEntity
import com.example.data.local.PeriodClosingEntity
import com.example.data.preferences.UserAppConfig
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.AutoGenerateSheetResult
import com.example.data.remote.GoogleSheetsSyncService
import com.example.data.remote.SheetSyncResult
import com.example.data.repository.CashReconciliationMetrics
import com.example.data.repository.PeriodPnl
import com.example.data.repository.PostCloseVariance
import com.example.data.repository.RestoreDayMismatch
import com.example.data.repository.SalesRepository
import com.example.data.repository.isCurrentlyClosed
import com.example.data.repository.toPeriodPnl
import com.example.ui.theme.AppThemePreset
import com.example.util.ReportExportManager
import com.example.util.TutupBukuPdfCashCheck
import com.example.util.TutupBukuPdfRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Calendar

data class EditableRowState(
    val categoryId: Int,
    val categoryName: String,
    val categoryType: String,
    val subGroup: String,
    val isPaidFromCash: Boolean,
    val isCashBalanceCategory: Boolean,
    val isOverhead: Boolean = false,
    val isBelianGoods: Boolean = false,
    val currentData: Double,
    val updateDataText: String,
    val currentDataText: String
) {
    val parsedUpdateData: Double
        get() = updateDataText.toDoubleOrNull() ?: 0.0

    val parsedCurrentData: Double
        get() = currentDataText.toDoubleOrNull() ?: currentData
}

data class WeeklySummaryItem(
    val weekLabel: String,
    val dayRangeLabel: String,
    val daysRecorded: Int,
    val totalCashCollection: Double,
    val totalSales: Double,
    val totalExpenses: Double,
    val netProfit: Double,        // Untung Operasi Mingguan (tanpa Modal)
    val totalCapital: Double,     // Jumlah Modal direkod dalam minggu tersebut
    val closingPnl: Double,       // PnL Closing Mingguan = PeriodPnl.netProfit atau Snapshot
    val periodPnl: PeriodPnl? = null,
    val periodKey: String = "",
    val periodStart: String = "",
    val periodEnd: String = "",
    val periodCashInHand: Double = 0.0,
    val cashOpening: Double = 0.0,
    val closingSnapshot: PeriodClosingEntity? = null,
    val isClosed: Boolean = false,
    val postCloseVariance: PostCloseVariance? = null
)

data class SalesUiState(
    val isInitialized: Boolean = false,
    val userConfig: UserAppConfig = UserAppConfig(),
    val sheets: List<MonthlySheetEntity> = emptyList(),
    val selectedSheet: MonthlySheetEntity? = null,
    val selectedDay: Int = 1,
    val activeCategories: List<CategoryEntity> = emptyList(),
    val editableRows: List<EditableRowState> = emptyList(),
    val focusedCategoryId: Int? = null,
    val dayNotesText: String = "",
    val daySummary: DailySummaryEntity? = null,
    val previousDaySummary: DailySummaryEntity? = null,
    val monthSummaries: List<DailySummaryEntity> = emptyList(),
    val monthEntries: List<DailyEntryEntity> = emptyList(),
    val allCategories: List<CategoryEntity> = emptyList(),
    val monthPeriodPnl: PeriodPnl? = null,
    val monthLivePeriodPnl: PeriodPnl? = null,
    val monthClosings: List<PeriodClosingEntity> = emptyList(),
    val monthClosingSnapshot: PeriodClosingEntity? = null,
    val monthCashInHand: Double = 0.0,
    val monthCashOpening: Double = 0.0,
    val monthPostCloseVariance: PostCloseVariance? = null,
    val weeklySummaries: List<WeeklySummaryItem> = emptyList(),
    val monthAllWeeks: List<WeeklySummaryItem> = emptyList(),
    val statusBannerText: String = "STATUS: SEDIA (0.00)",
    val isSyncing: Boolean = false,
    val restoreProgressText: String? = null,
    val backfillProgressText: String? = null,
    val restoreMismatches: List<RestoreDayMismatch> = emptyList(),
    val cetakProgressText: String? = null,
    val cetakErrorMessage: String? = null,
    val toastMessage: String? = null,
    val toastActionCategoryId: Int? = null,
    val applyUpdateAsCurrentOnSubmit: Boolean = true
) {
    val savedMetrics: CashReconciliationMetrics
        get() = computeSavedMetrics()

    /**
     * Live Metrics for "Data Semasa" (Daily Sales & Operating Profit EXCLUDING Capital/Modal):
     */
    val currentMetrics: CashReconciliationMetrics
        get() = computeMetrics(useUpdate = false)

    /**
     * Live Metrics for "Kemaskini Data" (Daily Sales & Operating Profit EXCLUDING Capital/Modal):
     */
    val updateMetrics: CashReconciliationMetrics
        get() = computeMetrics(useUpdate = true)

    val liveCurrentGrossSales: Double get() = savedMetrics.grossSales
    val liveCurrentTotalExpenses: Double get() = savedMetrics.totalExpenses
    val liveCurrentNetProfit: Double get() = savedMetrics.netProfit
    val liveCurrentTotalCapital: Double get() = savedMetrics.totalCapital

    // Daily Sales Target & Progress (0f .. 1f)
    val dailySalesTarget: Double
        get() = selectedSheet?.dailySalesTarget ?: 350.0

    val targetProgressRatio: Float
        get() = if (dailySalesTarget <= 0.0) 0f else (liveCurrentGrossSales / dailySalesTarget).toFloat().coerceIn(0f, 1f)

    val targetProgressPercent: Int
        get() = if (dailySalesTarget <= 0.0) 0 else ((liveCurrentGrossSales / dailySalesTarget) * 100.0).toInt()

    // Performance comparison vs Previous Day
    val vsYesterdayPercentChange: Double?
        get() {
            val prevSales = previousDaySummary?.grossSales ?: return null
            if (prevSales <= 0.0) return null
            return ((liveCurrentGrossSales - prevSales) / prevSales) * 100.0
        }

    // Monthly totals & Closing PnL (Snapshot when closed, live otherwise)
    val isMonthClosed: Boolean
        get() = monthClosingSnapshot?.isCurrentlyClosed == true

    val monthTotalCashCollection: Double
        get() = monthSummaries.sumOf { it.totalCashCollection }

    val monthGrossSales: Double
        get() = monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }?.grossSales
            ?: monthSummaries.sumOf { it.grossSales }

    val monthTotalExpenses: Double
        get() = monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }
            ?.let { it.belianGoods + it.costOfSales + it.overhead }
            ?: monthSummaries.sumOf { it.totalExpenses }

    val monthNetProfit: Double
        get() = monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }
            ?.let { it.grossSales - (it.belianGoods + it.costOfSales + it.overhead) }
            ?: monthSummaries.sumOf { it.netProfit }

    val monthTotalCapital: Double
        get() = monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }?.bulkStock
            ?: monthSummaries.sumOf { it.totalCapital }

    val monthClosingPnl: Double
        @SuppressLint("NewApi")
        get() = monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }?.netProfit
            ?: monthPeriodPnl?.netProfit
            ?: if (monthEntries.isNotEmpty()) {
                val sheet = selectedSheet
                val year = sheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
                val month = (sheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
                val start = LocalDate.of(year, month, 1)
                val end = start.withDayOfMonth(start.lengthOfMonth())
                val sheetsById = sheet?.let { mapOf(it.sheetId to it) } ?: emptyMap()
                val recorded = if (monthSummaries.isNotEmpty()) {
                    monthSummaries.groupBy { it.sheetId }
                        .mapValues { (_, list) -> list.map { it.dayOfMonth }.toSet() }
                } else {
                    null
                }
                SalesRepository.calculatePeriodPnl(
                    periodStart = start,
                    periodEnd = end,
                    entries = monthEntries,
                    categories = allCategories.ifEmpty { activeCategories },
                    sheetsById = sheetsById,
                    recordedDaysBySheet = recorded
                ).netProfit
            } else {
                monthNetProfit - monthTotalCapital
            }

    private fun computeMetrics(useUpdate: Boolean): CashReconciliationMetrics {
        val valueOf: (EditableRowState) -> Double = {
            if (useUpdate) it.parsedUpdateData else it.parsedCurrentData
        }
        val cashRow = editableRows.find {
            it.categoryType == CategoryType.SALES.name &&
                (it.isCashBalanceCategory ||
                    it.categoryName.equals("CASH", ignoreCase = true) ||
                    it.categoryName.contains("TUNAI", ignoreCase = true))
        }
        val cashInHand = cashRow?.let(valueOf) ?: 0.0
        val nonCashSales = editableRows
            .filter { it.categoryType == CategoryType.SALES.name && it.categoryId != cashRow?.categoryId }
            .sumOf(valueOf)

        val expenseRows = editableRows.filter { it.categoryType == CategoryType.EXPENSE.name }
        val capitalRows = editableRows.filter { it.categoryType == CategoryType.CAPITAL.name }
        val cashLinkedExpenses = expenseRows
            .filter { it.isPaidFromCash }
            .sumOf(valueOf) +
            capitalRows
                .filter { it.isPaidFromCash }
                .sumOf(valueOf)
        val belianGoods = expenseRows.filter { !it.isOverhead && it.isBelianGoods }.sumOf(valueOf)
        val costOfSales = expenseRows.filter { !it.isOverhead && !it.isBelianGoods }.sumOf(valueOf)
        val overhead = expenseRows.filter { it.isOverhead }.sumOf(valueOf)
        val totalExpenses = belianGoods + costOfSales + overhead

        // CAPITAL (Belian Stok Pukal) is tracked separately for Weekly/Monthly Closing PnL ONLY
        val totalCapital = capitalRows.sumOf(valueOf)

        val totalCashCollection = cashInHand + cashLinkedExpenses
        val grossSales = totalCashCollection + nonCashSales
        val netProfit = grossSales - totalExpenses

        return CashReconciliationMetrics(
            cashInHand = cashInHand,
            cashLinkedExpenses = cashLinkedExpenses,
            totalCashCollection = totalCashCollection,
            nonCashSales = nonCashSales,
            grossSales = grossSales,
            totalExpenses = totalExpenses,
            netProfit = netProfit,
            totalCapital = totalCapital,
            belianGoods = belianGoods,
            costOfSales = costOfSales,
            overhead = overhead
        )
    }

    private fun computeSavedMetrics(): CashReconciliationMetrics {
        val valueOf: (EditableRowState) -> Double = { it.currentData }
        val cashRow = editableRows.find {
            it.categoryType == CategoryType.SALES.name &&
                (it.isCashBalanceCategory ||
                    it.categoryName.equals("CASH", ignoreCase = true) ||
                    it.categoryName.contains("TUNAI", ignoreCase = true))
        }
        val cashInHand = cashRow?.let(valueOf) ?: 0.0
        val nonCashSales = editableRows
            .filter { it.categoryType == CategoryType.SALES.name && it.categoryId != cashRow?.categoryId }
            .sumOf(valueOf)

        val expenseRows = editableRows.filter { it.categoryType == CategoryType.EXPENSE.name }
        val capitalRows = editableRows.filter { it.categoryType == CategoryType.CAPITAL.name }
        val cashLinkedExpenses = expenseRows
            .filter { it.isPaidFromCash }
            .sumOf(valueOf) +
            capitalRows
                .filter { it.isPaidFromCash }
                .sumOf(valueOf)
        val belianGoods = expenseRows.filter { !it.isOverhead && it.isBelianGoods }.sumOf(valueOf)
        val costOfSales = expenseRows.filter { !it.isOverhead && !it.isBelianGoods }.sumOf(valueOf)
        val overhead = expenseRows.filter { it.isOverhead }.sumOf(valueOf)
        val totalExpenses = belianGoods + costOfSales + overhead

        // CAPITAL (Belian Stok Pukal) is tracked separately for Weekly/Monthly Closing PnL ONLY
        val totalCapital = capitalRows.sumOf(valueOf)

        val totalCashCollection = cashInHand + cashLinkedExpenses
        val grossSales = totalCashCollection + nonCashSales
        val netProfit = grossSales - totalExpenses

        return CashReconciliationMetrics(
            cashInHand = cashInHand,
            cashLinkedExpenses = cashLinkedExpenses,
            totalCashCollection = totalCashCollection,
            nonCashSales = nonCashSales,
            grossSales = grossSales,
            totalExpenses = totalExpenses,
            netProfit = netProfit,
            totalCapital = totalCapital,
            belianGoods = belianGoods,
            costOfSales = costOfSales,
            overhead = overhead
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SalesViewModel(
    private val repository: SalesRepository,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val selectedSheetIdFlow = MutableStateFlow("")
    private val selectedDayFlow = MutableStateFlow(1)
    private val localEditsFlow = MutableStateFlow<Map<Int, Pair<String, String>>>(emptyMap())
    private val focusedCategoryIdFlow = MutableStateFlow<Int?>(null)
    private val localNotesEditFlow = MutableStateFlow<String?>(null)
    private val statusBannerFlow = MutableStateFlow("STATUS: SEDIA (0.00)")
    private val isSyncingFlow = MutableStateFlow(false)
    private val restoreProgressFlow = MutableStateFlow<String?>(null)
    private val backfillProgressFlow = MutableStateFlow<String?>(null)
    private val restoreMismatchesFlow = MutableStateFlow<List<RestoreDayMismatch>>(emptyList())
    private val cetakProgressFlow = MutableStateFlow<String?>(null)
    private val cetakErrorFlow = MutableStateFlow<String?>(null)
    private val toastMessageFlow = MutableStateFlow<ToastEvent?>(null)
    private val applyUpdateModeFlow = MutableStateFlow(true)

    private val currentDayEntriesFlow = combine(
        selectedSheetIdFlow,
        selectedDayFlow
    ) { sheetId, day -> Pair(sheetId, day) }
        .flatMapLatest { (sheetId, day) ->
            if (sheetId.isBlank()) {
                MutableStateFlow(emptyList())
            } else {
                repository.observeEntriesForDay(sheetId, day)
            }
        }

    private val currentDaySummaryFlow = combine(
        selectedSheetIdFlow,
        selectedDayFlow
    ) { sheetId, day -> Pair(sheetId, day) }
        .flatMapLatest { (sheetId, day) ->
            if (sheetId.isBlank()) {
                MutableStateFlow(null)
            } else {
                repository.observeSummaryForDay(sheetId, day)
            }
        }

    private val currentMonthSummariesFlow = selectedSheetIdFlow
        .flatMapLatest { sheetId ->
            if (sheetId.isBlank()) {
                MutableStateFlow(emptyList())
            } else {
                repository.observeSummariesForSheet(sheetId)
            }
        }

    private val currentMonthEntriesFlow = selectedSheetIdFlow
        .flatMapLatest { sheetId ->
            if (sheetId.isBlank()) {
                MutableStateFlow(emptyList())
            } else {
                repository.observeAllEntriesForSheet(sheetId)
            }
        }

    private val currentMonthClosingsFlow = combine(
        selectedSheetIdFlow,
        repository.allSheetsFlow
    ) { sheetId, sheets ->
        val sheet = sheets.find { it.sheetId == sheetId } ?: sheets.firstOrNull()
        val prefix = sheet?.let { SalesRepository.formatMonthKey(it.year, it.monthNumber) }.orEmpty()
        Pair(sheet?.sheetId ?: sheetId, prefix)
    }.flatMapLatest { (sheetId, prefix) ->
        if (sheetId.isBlank() || prefix.isBlank()) {
            MutableStateFlow(emptyList())
        } else {
            repository.observeClosingsByMonth(sheetId, prefix)
        }
    }

    private val baseDataFlow = combine(
        preferencesRepository.userConfigFlow,
        repository.allSheetsFlow,
        repository.activeCategoriesFlow,
        selectedSheetIdFlow,
        selectedDayFlow
    ) { config, sheets, categories, selectedSheetId, selectedDay ->
        BaseStateTuple(config, sheets, categories, selectedSheetId, selectedDay)
    }

    private val dayDataFlow = combine(
        currentDayEntriesFlow,
        currentDaySummaryFlow,
        currentMonthSummariesFlow,
        localEditsFlow,
        localNotesEditFlow
    ) { entries, daySummary, monthSummaries, localEdits, notesEdit ->
        DayStateTuple(entries, daySummary, monthSummaries, localEdits, notesEdit)
    }

    private val syncUiFlow = combine(
        isSyncingFlow,
        restoreProgressFlow,
        backfillProgressFlow,
        restoreMismatchesFlow,
        cetakProgressFlow,
        cetakErrorFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        SyncUiTuple(
            syncing = values[0] as Boolean,
            restoreProgress = values[1] as String?,
            backfillProgress = values[2] as String?,
            restoreMismatches = values[3] as List<RestoreDayMismatch>,
            cetakProgress = values[4] as String?,
            cetakError = values[5] as String?
        )
    }

    private val metaUiFlow = combine(
        statusBannerFlow,
        syncUiFlow,
        toastMessageFlow,
        applyUpdateModeFlow,
        focusedCategoryIdFlow
    ) { banner, syncUi, toast, applyMode, focusedCatId ->
        MetaStateTuple(
            banner = banner,
            syncing = syncUi.syncing,
            restoreProgress = syncUi.restoreProgress,
            backfillProgress = syncUi.backfillProgress,
            restoreMismatches = syncUi.restoreMismatches,
            cetakProgress = syncUi.cetakProgress,
            cetakError = syncUi.cetakError,
            toast = toast,
            applyMode = applyMode,
            focusedCategoryId = focusedCatId
        )
    }

    private val periodDataFlow = combine(
        currentMonthEntriesFlow,
        repository.allCategoriesFlow,
        currentMonthClosingsFlow,
        repository.allActiveClosingsFlow
    ) { monthEntries, allCategories, closings, allActiveClosings ->
        PeriodStateTuple(monthEntries, allCategories, closings, allActiveClosings)
    }

    @SuppressLint("NewApi")
    val uiState: StateFlow<SalesUiState> = combine(
        baseDataFlow,
        dayDataFlow,
        metaUiFlow,
        periodDataFlow
    ) { base, dayData, meta, periodData ->
        val selectedSheet = base.sheets.find { it.sheetId == base.selectedSheetId }
            ?: base.sheets.firstOrNull()

        val entriesByCat = dayData.entries.associateBy { it.categoryId }

        val rows = base.categories.map { cat ->
            val dbEntry = entriesByCat[cat.id]
            val currentVal = dbEntry?.currentData ?: cat.defaultAmount
            val updateVal = dbEntry?.updateData ?: currentVal
            val paidCash = dbEntry?.isPaidFromCash ?: cat.isPaidFromCash

            val editedPair = dayData.localEdits[cat.id]
            val currentStr = editedPair?.first ?: ReportExportManager.formatNumberClean(currentVal)
            val updateStr = editedPair?.second ?: ReportExportManager.formatNumberClean(updateVal)

            EditableRowState(
                categoryId = cat.id,
                categoryName = cat.name,
                categoryType = cat.categoryType,
                subGroup = cat.subGroup,
                isPaidFromCash = paidCash,
                isCashBalanceCategory = cat.isCashBalanceCategory || cat.name.equals("CASH", ignoreCase = true),
                isOverhead = cat.isOverhead,
                isBelianGoods = cat.isBelianGoods,
                currentData = currentVal,
                currentDataText = currentStr,
                updateDataText = updateStr
            )
        }

        val prevDaySummary = dayData.monthSummaries.find { it.dayOfMonth == (base.selectedDay - 1) }
        val sheetYear = selectedSheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
        val sheetMonth = (selectedSheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
        val monthStart = LocalDate.of(sheetYear, sheetMonth, 1)
        val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())
        val monthKey = SalesRepository.formatMonthKey(sheetYear, sheetMonth)
        val sheetsById = selectedSheet?.let { mapOf(it.sheetId to it) } ?: emptyMap()
        val recordedDaysBySheet = selectedSheet?.let {
            mapOf(it.sheetId to dayData.monthSummaries.map { s -> s.dayOfMonth }.toSet())
        } ?: dayData.monthSummaries.groupBy { it.sheetId }
            .mapValues { (_, list) -> list.map { it.dayOfMonth }.toSet() }
        val liveMonthPeriodPnl = SalesRepository.calculatePeriodPnl(
            periodStart = monthStart,
            periodEnd = monthEnd,
            entries = periodData.monthEntries,
            categories = periodData.allCategories,
            sheetsById = sheetsById,
            recordedDaysBySheet = recordedDaysBySheet
        )
        val monthClosingEntity = periodData.closings.find {
            it.periodType == SalesRepository.PERIOD_TYPE_MONTH && it.periodKey == monthKey
        }
        val activeMonthSnapshot = monthClosingEntity?.takeIf { it.isCurrentlyClosed }
        val effectiveMonthPeriodPnl = activeMonthSnapshot?.toPeriodPnl() ?: liveMonthPeriodPnl
        val monthCashInHand = SalesRepository.calculatePeriodCashInHand(
            periodStart = monthStart,
            periodEnd = monthEnd,
            entries = periodData.monthEntries,
            categories = periodData.allCategories,
            sheetsById = sheetsById,
            recordedDaysBySheet = recordedDaysBySheet
        )
        val monthCashOpening = SalesRepository.resolveCashOpeningFromClosings(
            periodType = SalesRepository.PERIOD_TYPE_MONTH,
            periodStart = monthStart,
            activeClosings = periodData.allActiveClosings
        )
        val monthPostCloseVariance = SalesRepository.detectPostCloseChange(
            closing = activeMonthSnapshot,
            livePnl = liveMonthPeriodPnl
        )
        val weekly = buildWeeklySummaries(
            summaries = dayData.monthSummaries,
            monthEntries = periodData.monthEntries,
            categories = periodData.allCategories,
            sheet = selectedSheet,
            closings = periodData.closings,
            allActiveClosings = periodData.allActiveClosings,
            includeEmptyWeeks = false
        )
        val allWeeks = buildWeeklySummaries(
            summaries = dayData.monthSummaries,
            monthEntries = periodData.monthEntries,
            categories = periodData.allCategories,
            sheet = selectedSheet,
            closings = periodData.closings,
            allActiveClosings = periodData.allActiveClosings,
            includeEmptyWeeks = true
        )
        val notesText = dayData.localNotesEdit ?: dayData.daySummary?.notes.orEmpty()

        SalesUiState(
            isInitialized = selectedSheet != null,
            userConfig = base.config,
            sheets = base.sheets,
            selectedSheet = selectedSheet,
            selectedDay = base.selectedDay,
            activeCategories = base.categories,
            editableRows = rows,
            focusedCategoryId = meta.focusedCategoryId ?: rows.firstOrNull()?.categoryId,
            dayNotesText = notesText,
            daySummary = dayData.daySummary,
            previousDaySummary = prevDaySummary,
            monthSummaries = dayData.monthSummaries,
            monthEntries = periodData.monthEntries,
            allCategories = periodData.allCategories,
            monthPeriodPnl = effectiveMonthPeriodPnl,
            monthLivePeriodPnl = liveMonthPeriodPnl,
            monthClosings = periodData.closings,
            monthClosingSnapshot = monthClosingEntity,
            monthCashInHand = monthCashInHand,
            monthCashOpening = monthCashOpening,
            monthPostCloseVariance = monthPostCloseVariance,
            weeklySummaries = weekly,
            monthAllWeeks = allWeeks,
            statusBannerText = dayData.daySummary?.statusText ?: meta.banner,
            isSyncing = meta.syncing,
            restoreProgressText = meta.restoreProgress,
            backfillProgressText = meta.backfillProgress,
            restoreMismatches = meta.restoreMismatches,
            cetakProgressText = meta.cetakProgress,
            cetakErrorMessage = meta.cetakError,
            toastMessage = meta.toast?.message,
            toastActionCategoryId = meta.toast?.actionCategoryId,
            applyUpdateAsCurrentOnSubmit = meta.applyMode
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = SalesUiState()
    )

    init {
        viewModelScope.launch {
            val initialSheet = repository.ensureInitialized(UserAppConfig.DEFAULT_SPREADSHEET_ID)
            selectedSheetIdFlow.value = initialSheet.sheetId
            repository.ensureDayEntriesInitialized(initialSheet.sheetId, 1)
        }
    }

    fun resetAllDataToZero(
        resetCategoriesToDefault: Boolean,
        unlinkGoogleSheetAndAccount: Boolean = true
    ) {
        viewModelScope.launch {
            isSyncingFlow.value = true
            if (unlinkGoogleSheetAndAccount) {
                preferencesRepository.clearGoogleAccount(unlinkSheet = true)
            }
            val targetSheetId = if (unlinkGoogleSheetAndAccount) "" else uiState.value.userConfig.spreadsheetId
            val freshSheet = repository.resetAllDataToZero(
                defaultSpreadsheetId = targetSheetId,
                resetCategoriesToDefault = resetCategoriesToDefault
            )
            selectedSheetIdFlow.value = freshSheet.sheetId
            selectedDayFlow.value = 1
            localEditsFlow.value = emptyMap()
            localNotesEditFlow.value = null
            statusBannerFlow.value = "STATUS: SEDIA (0.00)"
            repository.ensureDayEntriesInitialized(freshSheet.sheetId, 1)
            isSyncingFlow.value = false
            val msg = when {
                unlinkGoogleSheetAndAccount && resetCategoriesToDefault ->
                    "Reset Penuh Berjaya! Semua data, kategori & pautan Sheet lama telah dipadam (100% Sedia Untuk Bisnes Baru)."
                resetCategoriesToDefault ->
                    "Semua data & kategori telah dipadam! Aplikasi kini bermula dari 0 (Templat Kosong)."
                else ->
                    "Semua rekod jualan telah dipadam dan ditetapkan semula kepada 0!"
            }
            showToast(msg)
        }
    }

    fun selectDay(day: Int) {
        val coerced = day.coerceIn(1, 31)
        selectedDayFlow.value = coerced
        localEditsFlow.value = emptyMap()
        localNotesEditFlow.value = null
        val sheetId = selectedSheetIdFlow.value
        if (sheetId.isNotBlank()) {
            viewModelScope.launch {
                repository.ensureDayEntriesInitialized(sheetId, coerced)
            }
        }
    }

    fun jumpToToday() {
        val cal = Calendar.getInstance()
        val todayDay = cal.get(Calendar.DAY_OF_MONTH).coerceIn(1, 31)
        val todayMonth = cal.get(Calendar.MONTH) + 1
        val todayYear = cal.get(Calendar.YEAR)
        val targetSheetId = SalesRepository.formatSheetId(todayMonth, todayYear)

        viewModelScope.launch {
            val existing = uiState.value.sheets.find { it.sheetId == targetSheetId }
            if (existing == null) {
                repository.createOrGetMonthlySheet(todayMonth, todayYear, uiState.value.userConfig)
            }
            selectedSheetIdFlow.value = targetSheetId
            selectDay(todayDay)
            showToast("Melompat ke Hari Ini: Hari $todayDay (${SalesRepository.getMalayMonthName(todayMonth)} $todayYear)")
        }
    }

    fun selectSheet(sheetId: String) {
        selectedSheetIdFlow.value = sheetId
        localEditsFlow.value = emptyMap()
        localNotesEditFlow.value = null
        viewModelScope.launch {
            repository.ensureDayEntriesInitialized(sheetId, selectedDayFlow.value)
        }
    }

    fun setFocusedCategory(categoryId: Int) {
        focusedCategoryIdFlow.value = categoryId
    }

    fun onUpdateDataChanged(categoryId: Int, newText: String) {
        focusedCategoryIdFlow.value = categoryId
        val sanitized = sanitizeNumericInput(newText)
        val currentRow = uiState.value.editableRows.find { it.categoryId == categoryId }
        val existingCurrentStr = currentRow?.currentDataText ?: "0"
        localEditsFlow.update { map ->
            map + (categoryId to Pair(existingCurrentStr, sanitized))
        }
    }

    fun onCurrentDataChanged(categoryId: Int, newText: String) {
        focusedCategoryIdFlow.value = categoryId
        val sanitized = sanitizeNumericInput(newText)
        val currentRow = uiState.value.editableRows.find { it.categoryId == categoryId }
        val existingUpdateStr = currentRow?.updateDataText ?: "0"
        localEditsFlow.update { map ->
            map + (categoryId to Pair(sanitized, existingUpdateStr))
        }
    }

    fun toggleRowPaidFromCash(categoryId: Int) {
        val state = uiState.value
        val sheetId = state.selectedSheet?.sheetId ?: return
        val row = state.editableRows.find { it.categoryId == categoryId } ?: return
        if (row.categoryType != CategoryType.EXPENSE.name) return
        val newFlag = !row.isPaidFromCash

        viewModelScope.launch {
            repository.toggleCategoryPaidFromCash(
                sheetId = sheetId,
                dayOfMonth = state.selectedDay,
                categoryId = categoryId,
                paidFromCash = newFlag
            )
            val label = if (newFlag) "Ditambah ke Kutipan Cash (Dibayar Guna Cash)" else "Dibayar Guna Bank / Modal Luar"
            showToastWithDefaultAction("${row.categoryName}: $label", categoryId, newFlag)
        }
    }

    fun applyCashDefaultFromToast() {
        val event = toastMessageFlow.value ?: return
        val categoryId = event.actionCategoryId ?: return
        val paidFromCash = event.actionPaidFromCash
        val categoryName = uiState.value.activeCategories
            .find { it.id == categoryId }
            ?.name
            ?: uiState.value.editableRows.find { it.categoryId == categoryId }?.categoryName
            ?: "Kategori"

        viewModelScope.launch {
            repository.setCategoryPaidFromCashDefault(categoryId, paidFromCash)
            showToast("Lalai dikemaskini: $categoryName")
        }
    }

    fun onDayNotesChanged(newNotes: String) {
        localNotesEditFlow.value = newNotes
    }

    fun updateDailySalesTarget(newTarget: Double) {
        val sheetId = uiState.value.selectedSheet?.sheetId ?: return
        viewModelScope.launch {
            repository.updateDailySalesTarget(sheetId, newTarget)
            showToast("Sasaran jualan harian dikemaskini: ${ReportExportManager.formatCurrency(newTarget)}")
        }
    }

    fun copyCurrentToUpdateAll() {
        val updatedMap = mutableMapOf<Int, Pair<String, String>>()
        uiState.value.editableRows.forEach { row ->
            updatedMap[row.categoryId] = Pair(row.currentDataText, row.currentDataText)
        }
        localEditsFlow.value = updatedMap
        showToast("Nilai Data Semasa telah disalin ke Kemaskini Data")
    }

    fun toggleApplyUpdateMode(applyUpdateToCurrent: Boolean) {
        applyUpdateModeFlow.value = applyUpdateToCurrent
    }

    fun submitCurrentDayData() {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        val day = state.selectedDay

        viewModelScope.launch {
            isSyncingFlow.value = true
            val editsMap = state.editableRows.associate { row ->
                row.categoryId to Pair(row.parsedCurrentData, row.parsedUpdateData)
            }
            val paidCashMap = state.editableRows.associate { row ->
                row.categoryId to row.isPaidFromCash
            }

            val result = repository.submitDailyRecord(
                sheet = sheet,
                dayOfMonth = day,
                editedValues = editsMap,
                paidFromCashMap = paidCashMap,
                applyUpdateAsCurrent = state.applyUpdateAsCurrentOnSubmit,
                notes = state.dayNotesText,
                config = state.userConfig
            )

            localEditsFlow.value = emptyMap()
            localNotesEditFlow.value = null
            statusBannerFlow.value = "STATUS: BERJAYA"
            isSyncingFlow.value = false

            when (result) {
                is SheetSyncResult.Success -> {
                    showToast("STATUS: BERJAYA! ${result.message}")
                }
                is SheetSyncResult.OfflineSaved -> {
                    showToast("STATUS: BERJAYA! (${result.reason})")
                }
            }
        }
    }

    fun createNewMonthlySheet(monthNumber: Int, year: Int) {
        val config = uiState.value.userConfig
        viewModelScope.launch {
            isSyncingFlow.value = true
            val (newSheet, syncRes) = repository.createOrGetMonthlySheet(monthNumber, year, config)
            selectedSheetIdFlow.value = newSheet.sheetId
            selectedDayFlow.value = 1
            localEditsFlow.value = emptyMap()
            localNotesEditFlow.value = null
            isSyncingFlow.value = false

            val msg = when (syncRes) {
                is SheetSyncResult.Success -> syncRes.message
                is SheetSyncResult.OfflineSaved -> syncRes.reason
            }
            showToast(msg)
        }
    }

    fun pullLatestFromGoogleSheet() {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        viewModelScope.launch {
            isSyncingFlow.value = true
            val res = repository.pullFromGoogleSheet(
                sheet = sheet,
                spreadsheetId = state.userConfig.spreadsheetId,
                oauthAccessToken = state.userConfig.googleAccessToken,
                dayOfMonth = state.selectedDay
            )
            localEditsFlow.value = emptyMap()
            isSyncingFlow.value = false

            res.onSuccess { parsedDay ->
                selectedDayFlow.value = parsedDay.dayOfMonth
                statusBannerFlow.value = "STATUS: BERJAYA"
                showToast("Berjaya memuat turun data Hari ${parsedDay.dayOfMonth} dari Google Sheets!")
            }.onFailure { err ->
                showToast("Mod Offline (${err.localizedMessage ?: "Tiada sambungan"})")
            }
        }
    }

    fun restoreMonthFromGoogleSheet() {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        viewModelScope.launch {
            isSyncingFlow.value = true
            restoreMismatchesFlow.value = emptyList()
            restoreProgressFlow.value = "Menyemak tab Google Sheet..."
            val res = repository.restoreMonthFromSheet(
                sheet = sheet,
                spreadsheetId = state.userConfig.spreadsheetId,
                oauthAccessToken = state.userConfig.googleAccessToken,
                onProgress = { progressMsg ->
                    restoreProgressFlow.value = progressMsg
                }
            )
            localEditsFlow.value = emptyMap()
            localNotesEditFlow.value = null
            restoreProgressFlow.value = null
            isSyncingFlow.value = false

            res.onSuccess { outcome ->
                repository.ensureDayEntriesInitialized(sheet.sheetId, state.selectedDay)
                restoreMismatchesFlow.value = outcome.mismatches
                val msg = if (outcome.mismatches.isEmpty()) {
                    "Berjaya memulihkan ${outcome.restoredDaysCount} hari dari tab Butiran (semakan tab bulan sepadan sepenuhnya)."
                } else {
                    "Berjaya memulihkan ${outcome.restoredDaysCount} hari, tetapi ${outcome.mismatches.size} hari berbeza dengan tab bulan."
                }
                showToast(msg)
            }.onFailure { err ->
                showToast("Gagal memulihkan bulan (${err.localizedMessage ?: "Ralat sambungan"})")
            }
        }
    }

    fun dismissRestoreMismatches() {
        restoreMismatchesFlow.value = emptyList()
    }

    fun backfillButiranToGoogleSheet() {
        val state = uiState.value
        val targetYear = state.selectedSheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
        viewModelScope.launch {
            isSyncingFlow.value = true
            backfillProgressFlow.value = "Menyediakan rekod tahun $targetYear..."
            val res = repository.backfillButiranForYear(
                year = targetYear,
                fallbackSpreadsheetId = state.userConfig.spreadsheetId,
                oauthAccessToken = state.userConfig.googleAccessToken,
                onProgress = { progressMsg ->
                    backfillProgressFlow.value = progressMsg
                }
            )
            backfillProgressFlow.value = null
            isSyncingFlow.value = false

            res.onSuccess { writtenDays ->
                showToast("Berjaya menulis semula $writtenDays hari ke tab Butiran.")
            }.onFailure { err ->
                showToast("Gagal menulis semula Butiran (${err.localizedMessage ?: "Ralat sambungan"})")
            }
        }
    }

    fun addCategory(
        name: String,
        type: CategoryType,
        subGroup: String,
        defaultAmount: Double,
        isPaidFromCash: Boolean,
        isOverhead: Boolean = false,
        isBelianGoods: Boolean = false
    ) {
        if (name.isBlank()) return
        val currentConfig = uiState.value.userConfig
        viewModelScope.launch {
            val previousBelianNames = repository.addCustomCategory(
                name = name,
                categoryType = type,
                subGroup = subGroup,
                defaultAmount = defaultAmount,
                isPaidFromCash = isPaidFromCash,
                isOverhead = isOverhead,
                isBelianGoods = isBelianGoods,
                config = currentConfig
            )
            val sheetId = selectedSheetIdFlow.value
            if (sheetId.isNotBlank()) {
                repository.ensureDayEntriesInitialized(sheetId, selectedDayFlow.value)
            }
            val upperName = name.trim().uppercase()
            val msg = if (previousBelianNames.isNotEmpty()) {
                "Kategori '$upperName' ditambah. Flag Belian (barang runcit) dipindahkan daripada '${previousBelianNames.joinToString()}'."
            } else {
                "Kategori '$upperName' berjaya ditambah"
            }
            showToast(msg)
        }
    }

    fun updateCategory(category: CategoryEntity) {
        val currentConfig = uiState.value.userConfig
        viewModelScope.launch {
            val previousBelianNames = repository.updateCategory(category, config = currentConfig)
            val msg = if (previousBelianNames.isNotEmpty()) {
                "Kategori '${category.name}' dikemaskini. Flag Belian (barang runcit) dipindahkan daripada '${previousBelianNames.joinToString()}'."
            } else {
                "Kategori '${category.name}' dikemaskini"
            }
            showToast(msg)
        }
    }

    fun deleteCategory(categoryId: Int, categoryName: String) {
        val currentConfig = uiState.value.userConfig
        viewModelScope.launch {
            repository.deleteCategory(categoryId, config = currentConfig)
            showToast("Kategori '$categoryName' telah dipadam")
        }
    }

    fun selectTheme(preset: AppThemePreset) {
        viewModelScope.launch {
            preferencesRepository.setThemePreset(preset)
            showToast("Tema ditukar kepada ${preset.title}")
        }
    }

    /**
     * Saves user business profile + Google OAuth session, and automatically creates
     * the Business Folder + Monthly Google Sheet in Google Drive via OAuth (or Apps Script).
     */
    fun loginAndAutoGenerateBusinessSheet(
        email: String,
        displayName: String,
        businessName: String,
        oauthAccessToken: String,
        appsScriptUrl: String
    ) {
        viewModelScope.launch {
            isSyncingFlow.value = true
            val cleanBiz = businessName.trim().ifBlank {
                displayName.trim().ifBlank { "Bisnes Saya" }
            }
            val effectiveToken = oauthAccessToken.trim()
                .ifBlank { uiState.value.userConfig.googleAccessToken }
            val effectiveScriptUrl = appsScriptUrl.trim()
                .ifBlank { uiState.value.userConfig.appsScriptWebAppUrl }

            val currentSheet = uiState.value.selectedSheet
                ?: repository.ensureInitialized("")

            val result = repository.autoGenerateAndLinkBusinessSheet(
                sheet = currentSheet,
                businessName = cleanBiz,
                oauthAccessToken = effectiveToken,
                appsScriptWebAppUrl = effectiveScriptUrl
            )

            when (result) {
                is AutoGenerateSheetResult.Created -> {
                    preferencesRepository.saveLoginAndLinkedBusinessSheet(
                        email = email,
                        userName = displayName,
                        businessName = cleanBiz,
                        oauthAccessToken = effectiveToken,
                        appsScriptUrl = effectiveScriptUrl,
                        generatedSpreadsheetId = result.spreadsheetId,
                        generatedSpreadsheetUrl = result.spreadsheetUrl
                    )
                    showToast("Berjaya! Folder & Google Sheet bisnes telah dicipta di Google Drive anda!")
                }
                is AutoGenerateSheetResult.NeedsRemoteSetup -> {
                    preferencesRepository.saveLoginAndLinkedBusinessSheet(
                        email = email,
                        userName = displayName,
                        businessName = cleanBiz,
                        oauthAccessToken = effectiveToken,
                        appsScriptUrl = effectiveScriptUrl,
                        generatedSpreadsheetId = "",
                        generatedSpreadsheetUrl = ""
                    )
                    showToast(result.reason)
                }
                is AutoGenerateSheetResult.Failed -> {
                    preferencesRepository.saveLoginAndLinkedBusinessSheet(
                        email = email,
                        userName = displayName,
                        businessName = cleanBiz,
                        oauthAccessToken = effectiveToken,
                        appsScriptUrl = effectiveScriptUrl,
                        generatedSpreadsheetId = "",
                        generatedSpreadsheetUrl = ""
                    )
                    showToast("Profil disimpan Offline. Ralat jana Google Sheet: ${result.errorMessage}")
                }
            }
            isSyncingFlow.value = false
        }
    }

    fun refreshOAuthAccessTokenSilently(accessToken: String) {
        if (accessToken.isBlank()) return
        viewModelScope.launch {
            preferencesRepository.updateOAuthAccessToken(accessToken)
        }
    }

    fun signOutGoogleAccount() {
        viewModelScope.launch {
            preferencesRepository.clearGoogleAccount(unlinkSheet = false)
            showToast("Profil akaun telah dilog keluar (Mod Offline Aktif)")
        }
    }

    fun saveSpreadsheetSettings(
        spreadsheetInput: String,
        appsScriptUrl: String,
        businessName: String,
        autoSync: Boolean,
        autoCreateMonthly: Boolean
    ) {
        viewModelScope.launch {
            preferencesRepository.updateSpreadsheetConfig(
                spreadsheetInput = spreadsheetInput,
                appsScriptUrl = appsScriptUrl,
                businessName = businessName,
                autoSync = autoSync,
                autoCreateMonthly = autoCreateMonthly
            )
            showToast("Tetapan Google Sheets & Bisnes berjaya disimpan!")
        }
    }

    fun shareCurrentDayToWhatsApp(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        val entries = buildCurrentEntriesList(state, sheet.sheetId)
        ReportExportManager.shareDailyReportToWhatsApp(
            context = context,
            businessName = state.userConfig.businessName,
            sheet = sheet,
            dayOfMonth = state.selectedDay,
            entries = entries,
            metrics = state.currentMetrics,
            notes = state.dayNotesText,
            statusText = state.statusBannerText
        )
    }

    fun sharePngReceiptToWhatsApp(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        val entries = buildCurrentEntriesList(state, sheet.sheetId)
        val res = ReportExportManager.exportAndSharePngReceipt(
            context = context,
            businessName = state.userConfig.businessName,
            sheet = sheet,
            dayOfMonth = state.selectedDay,
            entries = entries,
            metrics = state.currentMetrics,
            notes = state.dayNotesText,
            statusText = state.statusBannerText
        )
        res.onFailure {
            showToast("Gagal menjana imej resit PNG: ${it.localizedMessage}")
        }
    }

    fun shareMonthlySummaryToWhatsApp(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        ReportExportManager.shareMonthlySummaryToWhatsApp(
            context = context,
            businessName = state.userConfig.businessName,
            sheet = sheet,
            summaries = state.monthSummaries,
            periodPnl = state.monthPeriodPnl
        )
    }

    fun exportCsvReport(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        val entries = buildCurrentEntriesList(state, sheet.sheetId)
        val res = ReportExportManager.exportAndShareCsv(
            context = context,
            sheet = sheet,
            selectedDay = state.selectedDay,
            dayEntries = entries,
            metrics = state.currentMetrics,
            dayStatusText = state.statusBannerText,
            allSummaries = state.monthSummaries,
            periodPnl = state.monthPeriodPnl
        )
        res.onFailure {
            showToast("Gagal menjana CSV: ${it.localizedMessage}")
        }
    }

    fun exportPdfReport(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        val entries = buildCurrentEntriesList(state, sheet.sheetId)
        val activeSnapshot = state.monthClosingSnapshot?.takeIf { it.isCurrentlyClosed }
        val res = ReportExportManager.exportAndSharePdf(
            context = context,
            businessName = state.userConfig.businessName,
            sheet = sheet,
            selectedDay = state.selectedDay,
            dayEntries = entries,
            metrics = state.currentMetrics,
            allSummaries = state.monthSummaries,
            periodPnl = state.monthPeriodPnl,
            cashOpening = activeSnapshot?.cashOpening ?: state.monthCashOpening,
            cashWithdrawn = activeSnapshot?.cashWithdrawn ?: 0.0,
            cashCounted = activeSnapshot?.cashCounted,
            cashVariance = activeSnapshot?.cashVariance,
            isClosed = activeSnapshot != null,
            closedAt = activeSnapshot?.closedAt
        )
        res.onFailure {
            showToast("Gagal menjana PDF: ${it.localizedMessage}")
        }
    }

    @SuppressLint("NewApi")
    fun exportTutupBukuPdf(
        context: Context,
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
    ) {
        val state = uiState.value
        val sheet = state.selectedSheet
        val summariesByDate = if (sheet != null) {
            state.monthSummaries.mapNotNull { sum ->
                runCatching { LocalDate.of(sheet.year, sheet.monthNumber.coerceIn(1, 12), sum.dayOfMonth) }
                    .getOrNull()
                    ?.let { it to sum }
            }.toMap()
        } else {
            emptyMap()
        }
        val request = TutupBukuPdfRequest(
            businessName = state.userConfig.businessName,
            periodType = periodType,
            periodKey = periodKey,
            periodStart = periodStart,
            periodEnd = periodEnd,
            isClosed = isClosed,
            closedAt = closedAt,
            pnl = pnl,
            cashCheck = TutupBukuPdfCashCheck(
                cashOpening = cashOpening,
                dailyCashBalance = dailyCashBalance,
                cashWithdrawn = cashWithdrawn,
                cashExpected = cashExpected,
                cashCounted = cashCounted,
                cashVariance = cashVariance,
                isClosed = isClosed
            ),
            summaries = state.monthSummaries,
            summariesByDate = summariesByDate
        )
        val res = ReportExportManager.exportAndShareTutupBukuPdf(context = context, request = request)
        res.onFailure {
            showToast("Gagal menjana PDF Tutup Buku: ${it.localizedMessage}")
        }
    }

    private fun buildCurrentEntriesList(state: SalesUiState, sheetId: String): List<DailyEntryEntity> {
        return state.editableRows.map { row ->
            DailyEntryEntity(
                sheetId = sheetId,
                dayOfMonth = state.selectedDay,
                categoryId = row.categoryId,
                categoryName = row.categoryName,
                categoryType = row.categoryType,
                isPaidFromCash = row.isPaidFromCash,
                currentData = row.parsedCurrentData,
                updateData = row.parsedUpdateData
            )
        }
    }

    fun clearToast() {
        toastMessageFlow.value = null
    }

    private fun showToast(message: String) {
        toastMessageFlow.value = ToastEvent(message)
    }

    private fun showToastWithDefaultAction(
        message: String,
        categoryId: Int,
        paidFromCash: Boolean
    ) {
        toastMessageFlow.value = ToastEvent(
            message = message,
            actionCategoryId = categoryId,
            actionPaidFromCash = paidFromCash
        )
    }

    private fun sanitizeNumericInput(input: String): String {
        val filtered = input.filter { it.isDigit() || it == '.' }
        val parts = filtered.split('.')
        return if (parts.size <= 2) {
            filtered
        } else {
            parts[0] + "." + parts.drop(1).joinToString("")
        }
    }

    fun cetakMonthPdf(context: Context) {
        val state = uiState.value
        val sheet = state.selectedSheet ?: return
        if (cetakProgressFlow.value != null) return

        viewModelScope.launch {
            cetakErrorFlow.value = null
            cetakProgressFlow.value = "Menjana PDF dari Google Sheet..."
            val monthName = GoogleSheetsSyncService.getMonthTabName(sheet.monthNumber)
            val pdfRes = repository.exportMonthSheetToPdfBytes(
                sheet = sheet,
                fallbackSpreadsheetId = state.userConfig.spreadsheetId,
                oauthAccessToken = state.userConfig.googleAccessToken
            )
            pdfRes.onSuccess { bytes ->
                cetakProgressFlow.value = "Membuka fail PDF..."
                val saveRes = ReportExportManager.saveAndOpenPrintedMonthPdf(
                    context = context,
                    monthName = monthName,
                    year = sheet.year,
                    pdfBytes = bytes
                )
                cetakProgressFlow.value = null
                saveRes.onSuccess { file ->
                    showToast("PDF '${file.name}' sedia untuk dicetak.")
                }.onFailure { err ->
                    cetakErrorFlow.value = "Gagal membuka fail PDF: ${err.localizedMessage ?: "Tiada aplikasi pembaca PDF ditemui"}"
                }
            }.onFailure { err ->
                cetakProgressFlow.value = null
                cetakErrorFlow.value = err.localizedMessage ?: "Gagal memuat turun PDF dari Google Sheet."
            }
        }
    }

    fun dismissCetakError() {
        cetakErrorFlow.value = null
    }

    @SuppressLint("NewApi")
    fun closePeriod(
        periodType: String,
        periodKey: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        cashOpening: Double,
        cashWithdrawn: Double,
        cashCounted: Double,
        notes: String
    ) {
        val state = uiState.value
        val sheetId = state.selectedSheet?.sheetId ?: return
        viewModelScope.launch {
            repository.closePeriod(
                sheetId = sheetId,
                periodType = periodType,
                periodKey = periodKey,
                periodStart = periodStart,
                periodEnd = periodEnd,
                cashOpening = cashOpening,
                cashWithdrawn = cashWithdrawn,
                cashCounted = cashCounted,
                notes = notes,
                config = state.userConfig
            )
            showToast("Tempoh $periodKey berjaya ditutup dan snapshot disimpan")
        }
    }

    fun reopenPeriod(periodType: String, periodKey: String) {
        val sheetId = uiState.value.selectedSheet?.sheetId ?: return
        viewModelScope.launch {
            repository.reopenPeriod(
                sheetId = sheetId,
                periodType = periodType,
                periodKey = periodKey
            )
            showToast("Tempoh $periodKey dibuka semula (kembali ke data hidup)")
        }
    }

    private fun buildWeeklySummaries(summaries: List<DailySummaryEntity>): List<WeeklySummaryItem> =
        buildWeeklySummaries(
            summaries = summaries,
            monthEntries = emptyList(),
            categories = emptyList(),
            sheet = null,
            closings = emptyList()
        )

    @SuppressLint("NewApi")
    private fun buildWeeklySummaries(
        summaries: List<DailySummaryEntity>,
        monthEntries: List<DailyEntryEntity>,
        categories: List<CategoryEntity>,
        sheet: MonthlySheetEntity?,
        closings: List<PeriodClosingEntity> = emptyList(),
        allActiveClosings: List<PeriodClosingEntity> = emptyList(),
        includeEmptyWeeks: Boolean = false
    ): List<WeeklySummaryItem> {
        val year = sheet?.year ?: Calendar.getInstance().get(Calendar.YEAR)
        val monthNumber = (sheet?.monthNumber ?: (Calendar.getInstance().get(Calendar.MONTH) + 1)).coerceIn(1, 12)
        val monthLength = LocalDate.of(year, monthNumber, 1).lengthOfMonth()

        val ranges = listOf(
            Triple("Minggu 1", "Hari 1 – 7", 1..7),
            Triple("Minggu 2", "Hari 8 – 14", 8..14),
            Triple("Minggu 3", "Hari 15 – 21", 15..21),
            Triple("Minggu 4", "Hari 22 – 28", 22..28),
            Triple("Minggu 5", "Hari 29 – 31", 29..31)
        )
        return ranges.mapNotNull { (title, rangeLabel, intRange) ->
            if (intRange.first > monthLength) {
                return@mapNotNull null
            }
            val matching = summaries.filter { it.dayOfMonth in intRange }
            if (!includeEmptyWeeks && matching.isEmpty() && intRange.first > 7) {
                null
            } else {
                val startDay = intRange.first.coerceAtMost(monthLength)
                val endDay = intRange.last.coerceAtMost(monthLength)
                val weekStart = LocalDate.of(year, monthNumber, startDay)
                val weekEnd = LocalDate.of(year, monthNumber, endDay)
                val weekKey = SalesRepository.formatWeekKey(weekStart)
                val sheetsById = sheet?.let { mapOf(it.sheetId to it) } ?: emptyMap()
                val recordedDaysMap = sheet?.let {
                    mapOf(it.sheetId to matching.map { s -> s.dayOfMonth }.toSet())
                } ?: summaries.groupBy { it.sheetId }
                    .mapValues { (_, list) ->
                        list.filter { it.dayOfMonth in intRange }.map { it.dayOfMonth }.toSet()
                    }
                val liveWeekPnl = SalesRepository.calculatePeriodPnl(
                    periodStart = weekStart,
                    periodEnd = weekEnd,
                    entries = monthEntries,
                    categories = categories,
                    sheetsById = sheetsById,
                    recordedDaysBySheet = recordedDaysMap
                )
                val weekCashInHand = SalesRepository.calculatePeriodCashInHand(
                    periodStart = weekStart,
                    periodEnd = weekEnd,
                    entries = monthEntries,
                    categories = categories,
                    sheetsById = sheetsById,
                    recordedDaysBySheet = recordedDaysMap
                )
                val weekCashOpening = SalesRepository.resolveCashOpeningFromClosings(
                    periodType = SalesRepository.PERIOD_TYPE_WEEK,
                    periodStart = weekStart,
                    activeClosings = allActiveClosings
                )
                val closingEntity = closings.find {
                    it.periodType == SalesRepository.PERIOD_TYPE_WEEK && it.periodKey == weekKey
                }
                val activeSnapshot = closingEntity?.takeIf { it.isCurrentlyClosed }
                val effectivePnl = activeSnapshot?.toPeriodPnl() ?: liveWeekPnl
                val variance = SalesRepository.detectPostCloseChange(activeSnapshot, liveWeekPnl)

                val operatingProfit = activeSnapshot?.let {
                    it.grossSales - (it.belianGoods + it.costOfSales + it.overhead)
                } ?: matching.sumOf { it.netProfit }
                val capital = activeSnapshot?.bulkStock
                    ?: if (monthEntries.isNotEmpty()) liveWeekPnl.bulkStock else matching.sumOf { it.totalCapital }
                val closingPnlValue = if (activeSnapshot != null) {
                    activeSnapshot.netProfit
                } else if (monthEntries.isNotEmpty() || matching.isEmpty()) {
                    liveWeekPnl.netProfit
                } else {
                    operatingProfit - capital
                }

                WeeklySummaryItem(
                    weekLabel = title,
                    dayRangeLabel = rangeLabel,
                    daysRecorded = matching.size,
                    totalCashCollection = matching.sumOf { it.totalCashCollection },
                    totalSales = activeSnapshot?.grossSales
                        ?: if (monthEntries.isNotEmpty()) liveWeekPnl.grossSales else matching.sumOf { it.grossSales },
                    totalExpenses = activeSnapshot?.let { it.belianGoods + it.costOfSales + it.overhead }
                        ?: if (monthEntries.isNotEmpty()) {
                            liveWeekPnl.belianGoods + liveWeekPnl.costOfSales + liveWeekPnl.overhead
                        } else {
                            matching.sumOf { it.totalExpenses }
                        },
                    netProfit = operatingProfit,
                    totalCapital = capital,
                    closingPnl = closingPnlValue,
                    periodPnl = effectivePnl,
                    periodKey = weekKey,
                    periodStart = weekStart.toString(),
                    periodEnd = weekEnd.toString(),
                    periodCashInHand = weekCashInHand,
                    cashOpening = weekCashOpening,
                    closingSnapshot = closingEntity,
                    isClosed = activeSnapshot != null,
                    postCloseVariance = variance
                )
            }
        }
    }

    private data class BaseStateTuple(
        val config: UserAppConfig,
        val sheets: List<MonthlySheetEntity>,
        val categories: List<CategoryEntity>,
        val selectedSheetId: String,
        val selectedDay: Int
    )

    private data class DayStateTuple(
        val entries: List<DailyEntryEntity>,
        val daySummary: DailySummaryEntity?,
        val monthSummaries: List<DailySummaryEntity>,
        val localEdits: Map<Int, Pair<String, String>>,
        val localNotesEdit: String?
    )

    private data class ToastEvent(
        val message: String,
        val actionCategoryId: Int? = null,
        val actionPaidFromCash: Boolean = false
    )

    private data class SyncUiTuple(
        val syncing: Boolean,
        val restoreProgress: String?,
        val backfillProgress: String?,
        val restoreMismatches: List<RestoreDayMismatch>,
        val cetakProgress: String?,
        val cetakError: String?
    )

    private data class MetaStateTuple(
        val banner: String,
        val syncing: Boolean,
        val restoreProgress: String?,
        val backfillProgress: String?,
        val restoreMismatches: List<RestoreDayMismatch>,
        val cetakProgress: String?,
        val cetakError: String?,
        val toast: ToastEvent?,
        val applyMode: Boolean,
        val focusedCategoryId: Int?
    )

    private data class PeriodStateTuple(
        val monthEntries: List<DailyEntryEntity>,
        val allCategories: List<CategoryEntity>,
        val closings: List<PeriodClosingEntity>,
        val allActiveClosings: List<PeriodClosingEntity>
    )

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val db = AppDatabase.getInstance(context.applicationContext)
            val syncService = GoogleSheetsSyncService()
            val repo = SalesRepository(db.salesDao(), syncService)
            val prefs = UserPreferencesRepository(context.applicationContext)
            return SalesViewModel(repo, prefs) as T
        }
    }
}
