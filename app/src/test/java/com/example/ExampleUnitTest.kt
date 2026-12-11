package com.example

import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryType
import com.example.data.local.DailyEntryEntity
import com.example.data.local.DailySummaryEntity
import com.example.data.local.MonthlySheetEntity
import com.example.data.local.PeriodClosingEntity
import com.example.data.local.SalesDao
import com.example.data.preferences.UserAppConfig
import com.example.data.remote.GoogleSheetsSyncService
import com.example.data.remote.SheetSyncResult
import com.example.data.repository.SalesRepository
import com.example.ui.EditableRowState
import com.example.ui.SalesUiState
import com.example.ui.screens.computeTutupBukuCashPreview
import com.example.data.repository.PeriodPnl
import com.example.util.PdfAlign
import com.example.util.PdfTextStyle
import com.example.util.ReportExportManager
import com.example.util.TutupBukuPdfCashCheck
import com.example.util.TutupBukuPdfPage
import com.example.util.TutupBukuPdfRequest
import com.example.util.TutupBukuPdfSurface
import com.squareup.moshi.Moshi
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.LocalDate

class ExampleUnitTest {

    @Test
    fun calculateLinkedMetrics_separatesCostOfSalesOverheadAndCapital() {
        val entries = listOf(
            DailyEntryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1,
                categoryName = "CASH", categoryType = CategoryType.SALES.name,
                isPaidFromCash = false, currentData = 200.0, updateData = 200.0
            ),
            DailyEntryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 2,
                categoryName = "QR", categoryType = CategoryType.SALES.name,
                isPaidFromCash = false, currentData = 100.0, updateData = 100.0
            ),
            DailyEntryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 9,
                categoryName = "GAJI HARIAN", categoryType = CategoryType.EXPENSE.name,
                isPaidFromCash = true, currentData = 50.0, updateData = 50.0
            ),
            DailyEntryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 11,
                categoryName = "SEWA", categoryType = CategoryType.EXPENSE.name,
                isPaidFromCash = false, currentData = 80.0, updateData = 80.0
            ),
            DailyEntryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8,
                categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name,
                isPaidFromCash = true, currentData = 40.0, updateData = 40.0
            )
        )

        val metrics = SalesRepository.calculateLinkedMetricsFromEntries(
            entries = entries,
            useUpdateColumn = false,
            overheadCategoryIds = setOf(11)
        )

        assertEquals(50.0, metrics.costOfSales, 0.001)
        assertEquals(80.0, metrics.overhead, 0.001)
        assertEquals(130.0, metrics.totalExpenses, 0.001)
        assertEquals(40.0, metrics.totalCapital, 0.001)
        assertEquals(90.0, metrics.cashLinkedExpenses, 0.001)
        assertEquals(290.0, metrics.totalCashCollection, 0.001)
        assertEquals(390.0, metrics.grossSales, 0.001)
        assertEquals(260.0, metrics.netProfit, 0.001)
    }

    @Test
    fun salesUiState_savedMetrics_computesKosJualanAndOverheadWithoutUsingLiveEdits() {
        val state = SalesUiState(
            editableRows = listOf(
                EditableRowState(
                    categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name,
                    subGroup = "BAKI TUNAI DI TANGAN", isPaidFromCash = false,
                    isCashBalanceCategory = true, isOverhead = false,
                    currentData = 150.0, updateDataText = "999", currentDataText = "999"
                ),
                EditableRowState(
                    categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name,
                    subGroup = "BAHAN MENTAH", isPaidFromCash = true,
                    isCashBalanceCategory = false, isOverhead = false,
                    currentData = 20.0, updateDataText = "99", currentDataText = "20"
                ),
                EditableRowState(
                    categoryId = 14, categoryName = "PEMBUNGKUSAN", categoryType = CategoryType.EXPENSE.name,
                    subGroup = "OVERHEAD", isPaidFromCash = true,
                    isCashBalanceCategory = false, isOverhead = true,
                    currentData = 30.0, updateDataText = "99", currentDataText = "30"
                ),
                EditableRowState(
                    categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name,
                    subGroup = "STOK & BELIAN", isPaidFromCash = false,
                    isCashBalanceCategory = false, isOverhead = false,
                    currentData = 100.0, updateDataText = "500", currentDataText = "100"
                )
            )
        )

        val saved = state.savedMetrics
        assertEquals(20.0, saved.costOfSales, 0.001)
        assertEquals(30.0, saved.overhead, 0.001)
        assertEquals(50.0, saved.totalExpenses, 0.001)
        assertEquals(100.0, saved.totalCapital, 0.001)
        assertEquals(50.0, saved.cashLinkedExpenses, 0.001)
        assertEquals(200.0, saved.totalCashCollection, 0.001)
        assertEquals(200.0, saved.grossSales, 0.001)
        assertEquals(150.0, saved.netProfit, 0.001)
    }

    @Test
    fun calculatePeriodPnl_matchesWaterfallAndExistingNetProfitMinusCapital() {
        val categories = listOf(
            CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true),
            CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false),
            CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = false),
            CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, isOverhead = false),
            CategoryEntity(id = 11, name = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, isOverhead = true),
            CategoryEntity(id = 14, name = "PEMBUNGKUSAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = true)
        )

        val entries = listOf(
            // Day 1 (Dis 2026)
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 200.0, updateData = 200.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 2, categoryName = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 100.0, updateData = 100.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 20.0, updateData = 20.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = true, currentData = 40.0, updateData = 40.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 11, categoryName = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 80.0, updateData = 80.0),
            // Day 2 (Dis 2026) - AIS toggled to Bank (false), BELIAN STOK PUKAL is Bank (false)
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 150.0, updateData = 150.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 2, categoryName = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 50.0, updateData = 50.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 10.0, updateData = 10.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, currentData = 60.0, updateData = 60.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 14, categoryName = "PEMBUNGKUSAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 30.0, updateData = 30.0),
            // Day 10 (outside Week 1)
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 10, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 500.0, updateData = 500.0)
        )

        val overheadIds = categories.filter { it.isOverhead }.map { it.id }.toSet()
        val day1Metrics = SalesRepository.calculateLinkedMetricsFromEntries(
            entries.filter { it.dayOfMonth == 1 }, useUpdateColumn = false, overheadCategoryIds = overheadIds
        )
        val day2Metrics = SalesRepository.calculateLinkedMetricsFromEntries(
            entries.filter { it.dayOfMonth == 2 }, useUpdateColumn = false, overheadCategoryIds = overheadIds
        )

        val week1Start = LocalDate.of(2026, 12, 1)
        val week1End = LocalDate.of(2026, 12, 7)
        val pnl = SalesRepository.calculatePeriodPnl(
            periodStart = week1Start,
            periodEnd = week1End,
            entries = entries,
            categories = categories
        )

        // Day 1 gross = 200+20+40+100 = 360; Day 2 gross = 150+30+50 = 230; total = 590
        assertEquals(day1Metrics.grossSales + day2Metrics.grossSales, pnl.grossSales, 0.001)
        assertEquals(590.0, pnl.grossSales, 0.001)
        // costOfSales = AIS (20 + 10) = 30
        assertEquals(30.0, pnl.costOfSales, 0.001)
        assertEquals(560.0, pnl.grossProfit, 0.001)
        // bulkStock = 40 + 60 = 100
        assertEquals(100.0, pnl.bulkStock, 0.001)
        assertEquals(460.0, pnl.operatingProfit, 0.001)
        // overhead = SEWA (80) + PEMBUNGKUSAN (30) = 110
        assertEquals(110.0, pnl.overhead, 0.001)
        // netProfit = 460 - 110 = 350
        assertEquals(350.0, pnl.netProfit, 0.001)
        val expectedNetProfit = (day1Metrics.netProfit + day2Metrics.netProfit) - (day1Metrics.totalCapital + day2Metrics.totalCapital)
        assertEquals(expectedNetProfit, pnl.netProfit, 0.001)
    }

    @Test
    fun calculatePeriodPnl_supportsMultiMonthRangeAndUiStateMonthClosingPnl() {
        val categories = listOf(
            CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true),
            CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = false),
            CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, isOverhead = false),
            CategoryEntity(id = 11, name = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, isOverhead = true)
        )
        val entries = listOf(
            DailyEntryEntity(sheetId = "Nov_2026", dayOfMonth = 30, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 100.0, updateData = 100.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 200.0, updateData = 200.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 25.0, updateData = 25.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, currentData = 50.0, updateData = 50.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 11, categoryName = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 40.0, updateData = 40.0)
        )

        val crossMonthPnl = SalesRepository.calculatePeriodPnl(
            periodStart = LocalDate.of(2026, 11, 30),
            periodEnd = LocalDate.of(2026, 12, 2),
            entries = entries,
            categories = categories
        )
        // grossSales = 100 + (200 + 25) = 325; costOfSales = 25; grossProfit = 300; bulkStock = 50; operatingProfit = 250; overhead = 40; netProfit = 210
        assertEquals(325.0, crossMonthPnl.grossSales, 0.001)
        assertEquals(25.0, crossMonthPnl.costOfSales, 0.001)
        assertEquals(300.0, crossMonthPnl.grossProfit, 0.001)
        assertEquals(50.0, crossMonthPnl.bulkStock, 0.001)
        assertEquals(250.0, crossMonthPnl.operatingProfit, 0.001)
        assertEquals(40.0, crossMonthPnl.overhead, 0.001)
        assertEquals(210.0, crossMonthPnl.netProfit, 0.001)

        val disSheet = MonthlySheetEntity(
            sheetId = "Dis_2026", monthNumber = 12, year = 2026, displayName = "Disember 2026", spreadsheetId = ""
        )
        val uiState = SalesUiState(
            selectedSheet = disSheet,
            allCategories = categories,
            monthEntries = entries.filter { it.sheetId == "Dis_2026" },
            monthSummaries = listOf(
                DailySummaryEntity(
                    sheetId = "Dis_2026", dayOfMonth = 1, cashInHand = 200.0, cashLinkedExpenses = 25.0,
                    totalCashCollection = 225.0, nonCashSales = 0.0, grossSales = 225.0,
                    totalExpenses = 65.0, netProfit = 160.0, totalCapital = 50.0, statusText = "STATUS: BERJAYA"
                )
            )
        )
        // Dec 1 only: grossSales = 225, costOfSales = 25, bulkStock = 50, overhead = 40 -> netProfit = 110 (== 160 - 50)
        assertEquals(110.0, uiState.monthClosingPnl, 0.001)
    }

    @Test
    fun periodClosing_readsFrozenSnapshot_detectsPostCloseVariance_reopensToLive_andOverwritesOnSecondClose() = runBlocking {
        val disSheet = MonthlySheetEntity(
            sheetId = "Dis_2026", monthNumber = 12, year = 2026, displayName = "Disember 2026", spreadsheetId = ""
        )
        val categories = listOf(
            CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true),
            CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = false),
            CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, isOverhead = false),
            CategoryEntity(id = 11, name = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, isOverhead = true)
        )
        val entries = mutableListOf(
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 200.0, updateData = 200.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 25.0, updateData = 25.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, currentData = 50.0, updateData = 50.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 11, categoryName = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 40.0, updateData = 40.0)
        )
        val summaries = mutableListOf(
            DailySummaryEntity(
                sheetId = "Dis_2026", dayOfMonth = 1, cashInHand = 200.0, cashLinkedExpenses = 25.0,
                totalCashCollection = 225.0, nonCashSales = 0.0, grossSales = 225.0,
                totalExpenses = 65.0, netProfit = 160.0, totalCapital = 50.0, statusText = "STATUS: BERJAYA"
            )
        )
        val fakeDao = FakePeriodSalesDao(disSheet, categories, entries, summaries)
        val repo = SalesRepository(fakeDao, GoogleSheetsSyncService())

        val start = LocalDate.of(2026, 12, 1)
        val end = LocalDate.of(2026, 12, 31)

        // 1. Close period with cashOpening = 100, cashWithdrawn = 30, cashCounted = 265
        // cashExpected = 100 + 200 - 30 = 270; cashVariance = 265 - 270 = -5
        val closed = repo.closePeriod(
            sheetId = "Dis_2026",
            periodType = SalesRepository.PERIOD_TYPE_MONTH,
            periodKey = "2026-12",
            periodStart = start,
            periodEnd = end,
            cashOpening = 100.0,
            cashWithdrawn = 30.0,
            cashCounted = 265.0,
            notes = "Tutup Disember"
        )
        assertNull(closed.reopenedAt)
        assertEquals(225.0, closed.grossSales, 0.001)
        assertEquals(110.0, closed.netProfit, 0.001)
        assertEquals(270.0, closed.cashExpected, 0.001)
        assertEquals(-5.0, closed.cashVariance, 0.001)

        // 2. Modify live data after close (CASH increases from 200 -> 260)
        entries[0] = entries[0].copy(currentData = 260.0, updateData = 260.0)
        summaries[0] = summaries[0].copy(cashInHand = 260.0, totalCashCollection = 285.0, grossSales = 285.0, netProfit = 220.0)

        val liveAfterEdit = repo.calculatePeriodPnl(start, end)
        assertEquals(285.0, liveAfterEdit.grossSales, 0.001)
        assertEquals(170.0, liveAfterEdit.netProfit, 0.001)

        // UI state still reads frozen snapshot (225 / 110) and detects post-close variance (+60)
        val closedUiState = SalesUiState(
            selectedSheet = disSheet,
            allCategories = categories,
            monthEntries = entries,
            monthSummaries = summaries,
            monthClosingSnapshot = closed
        )
        assertEquals(225.0, closedUiState.monthGrossSales, 0.001)
        assertEquals(110.0, closedUiState.monthClosingPnl, 0.001)
        val variance = SalesRepository.detectPostCloseChange(closed, liveAfterEdit)
        assertNotNull(variance)
        assertEquals(60.0, variance!!.displayDiffAmount, 0.001)

        // 3. Reopen: reopenedAt becomes non-null, report switches back to live numbers, no post-close warning
        val reopened = repo.reopenPeriod("Dis_2026", SalesRepository.PERIOD_TYPE_MONTH, "2026-12")
        assertNotNull(reopened?.reopenedAt)
        assertNull(SalesRepository.detectPostCloseChange(reopened, liveAfterEdit))

        val reopenedUiState = closedUiState.copy(monthClosingSnapshot = reopened)
        assertEquals(285.0, reopenedUiState.monthGrossSales, 0.001)
        assertEquals(170.0, reopenedUiState.monthClosingPnl, 0.001)

        // 4. Close a second time: overwrites snapshot with updated live figures and clears reopenedAt
        val reclosed = repo.closePeriod(
            sheetId = "Dis_2026",
            periodType = SalesRepository.PERIOD_TYPE_MONTH,
            periodKey = "2026-12",
            periodStart = start,
            periodEnd = end,
            cashOpening = 100.0,
            cashWithdrawn = 30.0,
            cashCounted = 330.0,
            notes = "Tutup semula"
        )
        assertNull(reclosed.reopenedAt)
        assertEquals(closed.id, reclosed.id)
        assertEquals(285.0, reclosed.grossSales, 0.001)
        assertEquals(170.0, reclosed.netProfit, 0.001)
        assertEquals(330.0, reclosed.cashExpected, 0.001)
        assertEquals(0.0, reclosed.cashVariance, 0.001)
        val listed = repo.listClosingsByMonth("Dis_2026", "2026-12")
        assertTrue(listed.size == 1)
    }

    @Test
    fun semakanTunai_acceptanceTests_abc_carryOverAndWithdrawalsWorkWithoutDoubleSubtraction() = runBlocking {
        val disSheet = MonthlySheetEntity(
            sheetId = "Dis_2026", monthNumber = 12, year = 2026, displayName = "Disember 2026", spreadsheetId = ""
        )
        val categories = listOf(
            CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true),
            CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, isOverhead = false)
        )
        // Period 1 (Week 1: Dec 1-7): cash sales 1000, bulk stock 200 from external capital, Baki Cash = 1000
        // Period 2 (Week 2: Dec 8-14): Day 8 has 0 sales, Baki Cash = 0
        // Period 3 (Week 3: Dec 15-21): Day 15 has cash sales 500, took 300 for self -> Baki Cash = 200
        val entries = mutableListOf(
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 1000.0, updateData = 1000.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, currentData = 200.0, updateData = 200.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 8, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 0.0, updateData = 0.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 15, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 200.0, updateData = 200.0)
        )
        val summaries = mutableListOf(
            DailySummaryEntity(sheetId = "Dis_2026", dayOfMonth = 1, cashInHand = 1000.0, cashLinkedExpenses = 0.0, totalCashCollection = 1000.0, nonCashSales = 0.0, grossSales = 1000.0, totalExpenses = 0.0, netProfit = 1000.0, totalCapital = 200.0, statusText = "STATUS: BERJAYA"),
            DailySummaryEntity(sheetId = "Dis_2026", dayOfMonth = 8, cashInHand = 0.0, cashLinkedExpenses = 0.0, totalCashCollection = 0.0, nonCashSales = 0.0, grossSales = 0.0, totalExpenses = 0.0, netProfit = 0.0, totalCapital = 0.0, statusText = "STATUS: BERJAYA"),
            DailySummaryEntity(sheetId = "Dis_2026", dayOfMonth = 15, cashInHand = 200.0, cashLinkedExpenses = 0.0, totalCashCollection = 200.0, nonCashSales = 0.0, grossSales = 200.0, totalExpenses = 0.0, netProfit = 200.0, totalCapital = 0.0, statusText = "STATUS: BERJAYA")
        )
        val fakeDao = FakePeriodSalesDao(disSheet, categories, entries, summaries)
        val repo = SalesRepository(fakeDao, GoogleSheetsSyncService())

        // Test (a): Tunai awal 0, Baki Cash 1000 -> Sepatutnya 1000, Tunai dikira 1000, Beza 0
        val w1Start = LocalDate.of(2026, 12, 1)
        val w1End = LocalDate.of(2026, 12, 7)
        val w1Opening = repo.getPreviousClosedCashCounted(SalesRepository.PERIOD_TYPE_WEEK, w1Start)
        assertEquals(0.0, w1Opening, 0.001)
        val w1Closed = repo.closePeriod(
            sheetId = "Dis_2026",
            periodType = SalesRepository.PERIOD_TYPE_WEEK,
            periodKey = SalesRepository.formatWeekKey(w1Start),
            periodStart = w1Start,
            periodEnd = w1End,
            cashOpening = w1Opening,
            cashWithdrawn = 0.0,
            cashCounted = 1000.0
        )
        assertEquals(1000.0, w1Closed.cashExpected, 0.001)
        assertEquals(0.0, w1Closed.cashVariance, 0.001)

        // Test (b): Period 2, 0 sales, 0 withdrawn, Baki Cash 0 -> Tunai awal 1000, Sepatutnya stays 1000 (not 2000)
        val w2Start = LocalDate.of(2026, 12, 8)
        val w2End = LocalDate.of(2026, 12, 14)
        val w2Opening = repo.getPreviousClosedCashCounted(SalesRepository.PERIOD_TYPE_WEEK, w2Start)
        assertEquals(1000.0, w2Opening, 0.001)
        val w2Closed = repo.closePeriod(
            sheetId = "Dis_2026",
            periodType = SalesRepository.PERIOD_TYPE_WEEK,
            periodKey = SalesRepository.formatWeekKey(w2Start),
            periodStart = w2Start,
            periodEnd = w2End,
            cashOpening = w2Opening,
            cashWithdrawn = 0.0,
            cashCounted = 1000.0
        )
        assertEquals(1000.0, w2Closed.cashExpected, 0.001)
        assertEquals(0.0, w2Closed.cashVariance, 0.001)

        // Test (c): Period 3, sales 500, took 300 -> Baki Cash 200, Wang dikeluarkan 300 -> Sepatutnya 900, Beza 0
        val w3Start = LocalDate.of(2026, 12, 15)
        val w3End = LocalDate.of(2026, 12, 21)
        val w3Opening = repo.getPreviousClosedCashCounted(SalesRepository.PERIOD_TYPE_WEEK, w3Start)
        assertEquals(1000.0, w3Opening, 0.001)
        val w3Closed = repo.closePeriod(
            sheetId = "Dis_2026",
            periodType = SalesRepository.PERIOD_TYPE_WEEK,
            periodKey = SalesRepository.formatWeekKey(w3Start),
            periodStart = w3Start,
            periodEnd = w3End,
            cashOpening = w3Opening,
            cashWithdrawn = 300.0,
            cashCounted = 900.0
        )
        assertEquals(900.0, w3Closed.cashExpected, 0.001)
        assertEquals(0.0, w3Closed.cashVariance, 0.001)
    }

    @Test
    fun tutupBukuCashPreview_steps5aTo5d_computeExpectedAndBezaWithEmptyWithdrawnAsZero() {
        // 5a: Baki harian 900, Wang dikeluarkan empty, Tunai dikira 800 -> Sepatutnya 900, Beza -100
        val stepA = computeTutupBukuCashPreview(
            cashOpening = 0.0,
            dailyCashBalance = 900.0,
            cashWithdrawnText = "",
            cashCountedText = "800"
        )
        assertEquals(900.0, stepA.cashExpected, 0.001)
        assertEquals(-100.0, stepA.cashVariance!!, 0.001)

        // 5b: Wang dikeluarkan empty, Tunai dikira 900 -> Sepatutnya 900, Beza 0
        val stepB = computeTutupBukuCashPreview(
            cashOpening = 0.0,
            dailyCashBalance = 900.0,
            cashWithdrawnText = "",
            cashCountedText = "900"
        )
        assertEquals(900.0, stepB.cashExpected, 0.001)
        assertEquals(0.0, stepB.cashVariance!!, 0.001)

        // 5c: Wang dikeluarkan 100, Tunai dikira 900 -> Sepatutnya 800, Beza 100
        val stepC = computeTutupBukuCashPreview(
            cashOpening = 0.0,
            dailyCashBalance = 900.0,
            cashWithdrawnText = "100",
            cashCountedText = "900"
        )
        assertEquals(800.0, stepC.cashExpected, 0.001)
        assertEquals(100.0, stepC.cashVariance!!, 0.001)

        // 5d: Clear Tunai dikira -> Sepatutnya 800, Beza null ("—")
        val stepD = computeTutupBukuCashPreview(
            cashOpening = 0.0,
            dailyCashBalance = 900.0,
            cashWithdrawnText = "100",
            cashCountedText = ""
        )
        assertEquals(800.0, stepD.cashExpected, 0.001)
        assertNull(stepD.cashVariance)
    }

    @Test
    fun tutupBukuPdf_31DayMonth_rendersA4LandscapeMultiplePagesWithRepeatingHeadersAll31DaysAndSummary() {
        val summaries = (1..31).map { day ->
            DailySummaryEntity(
                sheetId = "Dis_2026",
                dayOfMonth = day,
                cashInHand = 100.0 + day,
                cashLinkedExpenses = 20.0,
                totalCashCollection = 120.0 + day,
                nonCashSales = 50.0,
                grossSales = 170.0 + day,
                totalExpenses = 40.0,
                netProfit = 130.0 + day,
                totalCapital = 10.0,
                statusText = "STATUS: BERJAYA"
            )
        }
        val request = TutupBukuPdfRequest(
            businessName = "Kedai Kopi Harmoni",
            periodType = SalesRepository.PERIOD_TYPE_MONTH,
            periodKey = "2026-12",
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            isClosed = true,
            closedAt = "2026-12-31 21:40:00",
            pnl = PeriodPnl(
                periodStart = LocalDate.of(2026, 12, 1),
                periodEnd = LocalDate.of(2026, 12, 31),
                grossSales = 5766.0,
                costOfSales = 800.0,
                grossProfit = 4966.0,
                bulkStock = 310.0,
                operatingProfit = 4656.0,
                overhead = 440.0,
                netProfit = 4216.0
            ),
            cashCheck = TutupBukuPdfCashCheck(
                cashOpening = 500.0,
                dailyCashBalance = 3596.0,
                cashWithdrawn = 200.0,
                cashExpected = 3896.0,
                cashCounted = 3896.0,
                cashVariance = 0.0,
                isClosed = true
            ),
            summaries = summaries
        )

        val surface = RecordingTutupBukuPdfSurface()
        ReportExportManager.renderTutupBukuPdf(request, surface)

        // 1. Multi-page A4 landscape (842 x 595)
        assertTrue("Expected >= 2 pages for 31 days + summary, got ${surface.pages.size}", surface.pages.size >= 2)
        surface.pages.forEachIndexed { idx, page ->
            assertEquals(842, page.pageWidth)
            assertEquals(595, page.pageHeight)
            assertEquals(idx + 1, page.pageNumber)
            assertTrue("Page ${page.pageNumber} missing store title", page.texts.any { it.text == "KEDAI KOPI HARMONI" })
            assertTrue("Page ${page.pageNumber} missing period type", page.texts.any { it.text.contains("Bulanan") })
            assertTrue("Page ${page.pageNumber} missing date range", page.texts.any { it.text.contains("1 Dis 2026 – 31 Dis 2026") })
            assertTrue("Page ${page.pageNumber} missing Tarikh header", page.texts.any { it.style == PdfTextStyle.TABLE_HEADER && it.text == "Tarikh" })
            assertTrue("Page ${page.pageNumber} missing Jualan header", page.texts.any { it.style == PdfTextStyle.TABLE_HEADER && it.text == "Jualan" })
            assertTrue("Page ${page.pageNumber} missing Kos header", page.texts.any { it.style == PdfTextStyle.TABLE_HEADER && it.text == "Kos" })
            assertTrue("Page ${page.pageNumber} missing Untung header", page.texts.any { it.style == PdfTextStyle.TABLE_HEADER && it.text == "Untung" })
            assertTrue("Page ${page.pageNumber} missing Kutipan Cash header", page.texts.any { it.style == PdfTextStyle.TABLE_HEADER && it.text == "Kutipan Cash" })
            // No text drawn past page height minus bottom margin (595 - 40 = 555)
            page.texts.forEach { drawn ->
                assertTrue("Text '${drawn.text}' overflowed y=${drawn.y} on page ${page.pageNumber}", drawn.y <= 555f)
            }
        }

        // 2. All 31 days present across pages (no truncation at day 17)
        val allDrawnDates = surface.pages.flatMap { p ->
            p.texts.filter { it.style == PdfTextStyle.TABLE_CELL && it.align == PdfAlign.LEFT }.map { it.text }
        }
        assertEquals(31, allDrawnDates.size)
        for (day in 1..31) {
            assertTrue("Missing day $day Dis 2026 in PDF output", allDrawnDates.contains("$day Dis 2026"))
        }

        // 3. 3-layer PnL and Semakan Tunai blocks on the last page
        val lastPageTexts = surface.pages.last().texts.map { it.text }
        assertTrue(lastPageTexts.contains("RINGKASAN PnL (3 LAPIS)"))
        assertTrue(lastPageTexts.contains("= Untung Kasar"))
        assertTrue(lastPageTexts.contains("= Untung Operasi"))
        assertTrue(lastPageTexts.contains("= Untung Bersih"))
        assertTrue(lastPageTexts.contains("SEMAKAN TUNAI"))
        assertTrue(lastPageTexts.contains("Sepatutnya"))
        assertTrue(lastPageTexts.contains("Status Tunai: Tunai sepadan"))

        // 4. File naming
        assertEquals(
            "TutupBuku_Bulan_2026-12.pdf",
            ReportExportManager.buildTutupBukuPdfFileName(SalesRepository.PERIOD_TYPE_MONTH, "2026-12")
        )
        assertEquals(
            "TutupBuku_Minggu_2026-W49.pdf",
            ReportExportManager.buildTutupBukuPdfFileName(SalesRepository.PERIOD_TYPE_WEEK, "2026-W49")
        )
    }

    private data class DrawnPdfText(
        val text: String,
        val x: Float,
        val y: Float,
        val style: PdfTextStyle,
        val align: PdfAlign
    )

    private class RecordingTutupBukuPdfPage(
        override val pageWidth: Int,
        override val pageHeight: Int,
        override val pageNumber: Int
    ) : TutupBukuPdfPage {
        val texts = mutableListOf<DrawnPdfText>()
        override fun drawText(text: String, x: Float, y: Float, style: PdfTextStyle, align: PdfAlign) {
            texts.add(DrawnPdfText(text, x, y, style, align))
        }
        override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float) {}
        override fun drawHeaderBand(left: Float, top: Float, right: Float, bottom: Float) {}
        override fun drawSummaryBox(left: Float, top: Float, right: Float, bottom: Float) {}
    }

    private class RecordingTutupBukuPdfSurface : TutupBukuPdfSurface {
        val pages = mutableListOf<RecordingTutupBukuPdfPage>()
        override fun startPage(width: Int, height: Int, pageNumber: Int): TutupBukuPdfPage {
            val page = RecordingTutupBukuPdfPage(width, height, pageNumber)
            pages.add(page)
            return page
        }
        override fun finishPage(page: TutupBukuPdfPage) {}
    }

    private class FakePeriodSalesDao(
        private val sheet: MonthlySheetEntity,
        private val categories: List<CategoryEntity>,
        private val entries: MutableList<DailyEntryEntity>,
        private val summaries: MutableList<DailySummaryEntity>
    ) : SalesDao {
        private val closings = mutableListOf<PeriodClosingEntity>()
        private var nextClosingId = 1L

        override suspend fun getClosing(sheetId: String, periodType: String, periodKey: String): PeriodClosingEntity? =
            closings.find { it.sheetId == sheetId && it.periodType == periodType && it.periodKey == periodKey }

        override suspend fun upsertClosing(entity: PeriodClosingEntity): Long {
            val idx = closings.indexOfFirst {
                it.sheetId == entity.sheetId && it.periodType == entity.periodType && it.periodKey == entity.periodKey
            }
            return if (idx >= 0) {
                val id = if (entity.id != 0L) entity.id else closings[idx].id
                closings[idx] = entity.copy(id = id)
                id
            } else {
                val id = if (entity.id != 0L) entity.id else nextClosingId++
                closings.add(entity.copy(id = id))
                id
            }
        }

        override suspend fun listClosingsByMonth(sheetId: String, monthPrefix: String): List<PeriodClosingEntity> =
            closings.filter {
                it.sheetId == sheetId && (it.periodStart.startsWith(monthPrefix) || it.periodKey.startsWith(monthPrefix))
            }

        override fun observeClosingsByMonth(sheetId: String, monthPrefix: String): Flow<List<PeriodClosingEntity>> =
            MutableStateFlow(emptyList())

        override fun observeAllActiveClosings(): Flow<List<PeriodClosingEntity>> =
            MutableStateFlow(closings.filter { it.reopenedAt == null }.sortedByDescending { it.periodEnd })

        override suspend fun getPreviousClosedClosing(periodType: String, periodStart: String): PeriodClosingEntity? =
            closings.filter {
                it.reopenedAt == null && it.periodType == periodType && it.periodEnd < periodStart
            }.maxByOrNull { it.periodEnd }

        override fun observeAllSheets(): Flow<List<MonthlySheetEntity>> = MutableStateFlow(listOf(sheet))
        override suspend fun getAllSheetsOnce(): List<MonthlySheetEntity> = listOf(sheet)
        override suspend fun getSheetById(sheetId: String): MonthlySheetEntity? = if (sheet.sheetId == sheetId) sheet else null
        override suspend fun insertSheet(sheet: MonthlySheetEntity) {}
        override suspend fun updateSheetRemoteMetadata(sheetId: String, isCreated: Boolean, syncedAt: Long, folderId: String, spreadsheetId: String) {}
        override suspend fun updateSheetBusinessLink(sheetId: String, rootFolderName: String, sheetFileName: String, spreadsheetId: String, folderId: String, isCreated: Boolean, syncedAt: Long) {}
        override suspend fun updateSheetDailyTarget(sheetId: String, target: Double) {}
        override fun observeActiveCategories(): Flow<List<CategoryEntity>> = MutableStateFlow(categories)
        override fun observeAllCategories(): Flow<List<CategoryEntity>> = MutableStateFlow(categories)
        override suspend fun getActiveCategoriesOnce(): List<CategoryEntity> = categories
        override suspend fun getAllCategoriesOnce(): List<CategoryEntity> = categories
        override suspend fun getBelianGoodsCategoriesOnce(): List<CategoryEntity> = categories.filter { it.isBelianGoods }
        override suspend fun clearBelianGoodsExcept(keepCategoryId: Int) {}
        override suspend fun getCategoryCount(): Int = categories.size
        override suspend fun insertCategory(category: CategoryEntity): Long = 0L
        override suspend fun insertCategories(categories: List<CategoryEntity>) {}
        override suspend fun updateCategory(category: CategoryEntity) {}
        override suspend fun updateCategoryPaidFromCash(categoryId: Int, paidFromCash: Boolean) {}
        override suspend fun deleteCategory(categoryId: Int) {}
        override fun observeEntriesForDay(sheetId: String, day: Int): Flow<List<DailyEntryEntity>> = MutableStateFlow(emptyList())
        override suspend fun getEntriesForDayOnce(sheetId: String, day: Int): List<DailyEntryEntity> = entries.filter { it.sheetId == sheetId && it.dayOfMonth == day }
        override fun observeAllEntriesForSheet(sheetId: String): Flow<List<DailyEntryEntity>> = MutableStateFlow(entries.filter { it.sheetId == sheetId })
        override suspend fun getAllEntriesForSheetOnce(sheetId: String): List<DailyEntryEntity> = entries.filter { it.sheetId == sheetId }
        override suspend fun getEntriesForDayRangeOnce(sheetId: String, startDay: Int, endDay: Int): List<DailyEntryEntity> =
            entries.filter { it.sheetId == sheetId && it.dayOfMonth in startDay..endDay }
        override suspend fun insertDailyEntries(entries: List<DailyEntryEntity>) {}
        override suspend fun insertDailyEntry(entry: DailyEntryEntity) {}
        override suspend fun updateEntryPaidFromCash(sheetId: String, day: Int, categoryId: Int, paidFromCash: Boolean) {}
        override fun observeSummaryForDay(sheetId: String, day: Int): Flow<DailySummaryEntity?> = MutableStateFlow(null)
        override suspend fun getSummaryForDayOnce(sheetId: String, day: Int): DailySummaryEntity? = summaries.find { it.sheetId == sheetId && it.dayOfMonth == day }
        override fun observeSummariesForSheet(sheetId: String): Flow<List<DailySummaryEntity>> = MutableStateFlow(summaries.filter { it.sheetId == sheetId })
        override suspend fun getSummariesForSheetOnce(sheetId: String): List<DailySummaryEntity> = summaries.filter { it.sheetId == sheetId }
        override suspend fun getUnsyncedSummaries(): List<DailySummaryEntity> = emptyList()
        override suspend fun insertDailySummary(summary: DailySummaryEntity) {}
        override suspend fun markDaySynced(sheetId: String, day: Int, isSynced: Boolean) {}
        override suspend fun clearAllPeriodClosings() { closings.clear() }
        override suspend fun deleteEntriesForSheet(sheetId: String) { entries.removeAll { it.sheetId == sheetId } }
        override suspend fun deleteSummariesForSheet(sheetId: String) { summaries.removeAll { it.sheetId == sheetId } }
        override suspend fun clearAllDailyEntries() { entries.clear() }
        override suspend fun clearAllDailySummaries() { summaries.clear() }
        override suspend fun clearAllSheets() {}
        override suspend fun clearAllCategories() {}
    }

    @Test
    fun yearlySpreadsheet_hasExactlyTwelveMonthTabs_formatsInSingleBatchUpdate_andSeparatesYears() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)

            val config = UserAppConfig(
                businessName = "Kopi Klasik",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )

            // 1. Setup November 2026 -> creates Kopi Klasik - RekodNiaga / 2026 / Kopi_Klasik_RekodNiaga_2026
            val (novSheet, novRes) = repo.createOrGetMonthlySheet(11, 2026, config)
            assertTrue(novRes is SheetSyncResult.Success)
            val sheetId2026 = (novRes as SheetSyncResult.Success).spreadsheetId
            assertTrue(sheetId2026.isNotBlank())
            assertEquals("Kopi Klasik - RekodNiaga", novSheet.rootFolderName)
            assertEquals("2026", novSheet.yearFolderName)
            assertEquals("Kopi_Klasik_RekodNiaga_2026", novSheet.sheetFileName)

            // Verify exact 12 month tabs + Butiran + Kategori tabs (no Tutup Buku or Hari_1)
            val tabs2026 = fakeCloud.getTabNames(sheetId2026)
            assertEquals(GoogleSheetsSyncService.MONTH_TAB_NAMES + listOf("Butiran", "Kategori"), tabs2026)
            assertFalse(tabs2026.contains("Tutup Buku"))
            assertTrue(tabs2026.contains("Butiran"))
            assertTrue(tabs2026.contains("Kategori"))
            assertFalse(tabs2026.any { it.startsWith("Hari_") })

            // Verify formatting batchUpdate included all 6 required request types
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("updateSheetProperties"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("mergeCells"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("updateDimensionProperties"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("repeatCell"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("updateBorders"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("updateCells"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("addConditionalFormatRule"))
            assertTrue(fakeCloud.batchUpdateRequestTypes.contains("addChart"))

            // Verify zero :clear calls anywhere
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })

            // Verify charts and conditional rule were created in ONE batchUpdate call (12 tabs * (1 condRule + 3 charts))
            assertEquals(12, fakeCloud.conditionalFormatRulesAdded.size)
            assertEquals(36, fakeCloud.chartsAdded.size)

            // Inspect Disember (gid = 11) conditional format rule on B3:B33
            val disCondRule = fakeCloud.conditionalFormatRulesAdded.last()
            assertEquals(0, (disCondRule["index"] as Number).toInt())
            val ruleObj = disCondRule["rule"] as Map<*, *>
            val condRange = (ruleObj["ranges"] as List<*>).first() as Map<*, *>
            assertEquals(2, (condRange["startRowIndex"] as Number).toInt())
            assertEquals(33, (condRange["endRowIndex"] as Number).toInt())
            assertEquals(1, (condRange["startColumnIndex"] as Number).toInt())
            assertEquals(2, (condRange["endColumnIndex"] as Number).toInt())
            val gradRule = ruleObj["gradientRule"] as Map<*, *>
            assertEquals("MIN", (gradRule["minpoint"] as Map<*, *>)["type"])
            assertEquals("PERCENTILE", (gradRule["midpoint"] as Map<*, *>)["type"])
            assertEquals("MAX", (gradRule["maxpoint"] as Map<*, *>)["type"])

            // Inspect Disember (last 3 charts added)
            val disCharts = fakeCloud.chartsAdded.takeLast(3)
            val chart1 = disCharts[0]["chart"] as Map<*, *>
            val chart1Spec = chart1["spec"] as Map<*, *>
            assertEquals("Jualan Harian", chart1Spec["title"])
            val chart1Basic = chart1Spec["basicChart"] as Map<*, *>
            assertEquals("COLUMN", chart1Basic["chartType"])
            assertEquals("BOTTOM_LEGEND", chart1Basic["legendPosition"])
            val chart1Domain = ((((chart1Basic["domains"] as List<*>).first() as Map<*, *>)["domain"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>
            val c1d = chart1Domain.first() as Map<*, *>
            assertEquals(2, (c1d["startRowIndex"] as Number).toInt())
            assertEquals(33, (c1d["endRowIndex"] as Number).toInt())
            assertEquals(0, (c1d["startColumnIndex"] as Number).toInt())
            assertEquals(1, (c1d["endColumnIndex"] as Number).toInt())
            val chart1Series = ((((chart1Basic["series"] as List<*>).first() as Map<*, *>)["series"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>
            val c1s = chart1Series.first() as Map<*, *>
            assertEquals(2, (c1s["startRowIndex"] as Number).toInt())
            assertEquals(33, (c1s["endRowIndex"] as Number).toInt())
            assertEquals(1, (c1s["startColumnIndex"] as Number).toInt())
            assertEquals(2, (c1s["endColumnIndex"] as Number).toInt())
            val chart1Anchor = ((chart1["position"] as Map<*, *>)["overlayPosition"] as Map<*, *>)["anchorCell"] as Map<*, *>
            assertEquals(59, (chart1Anchor["rowIndex"] as Number).toInt()) // Row 60 (A60)
            assertEquals(0, (chart1Anchor["columnIndex"] as Number).toInt())

            val chart2 = disCharts[1]["chart"] as Map<*, *>
            val chart2Spec = chart2["spec"] as Map<*, *>
            assertEquals("Jualan dan Untung Mingguan", chart2Spec["title"])
            val chart2Basic = chart2Spec["basicChart"] as Map<*, *>
            assertEquals("COLUMN", chart2Basic["chartType"])
            assertEquals("BOTTOM_LEGEND", chart2Basic["legendPosition"])
            val chart2Domain = ((((chart2Basic["domains"] as List<*>).first() as Map<*, *>)["domain"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>
            val c2d = chart2Domain.first() as Map<*, *>
            assertEquals(52, (c2d["startRowIndex"] as Number).toInt())
            assertEquals(57, (c2d["endRowIndex"] as Number).toInt())
            assertEquals(0, (c2d["startColumnIndex"] as Number).toInt())
            assertEquals(1, (c2d["endColumnIndex"] as Number).toInt())
            val chart2SeriesList = chart2Basic["series"] as List<*>
            val c2s1 = (((chart2SeriesList[0] as Map<*, *>)["series"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>
            assertEquals(1, ((c2s1.first() as Map<*, *>)["startColumnIndex"] as Number).toInt()) // B53:B57
            assertEquals(2, ((c2s1.first() as Map<*, *>)["endColumnIndex"] as Number).toInt())
            val c2s2 = (((chart2SeriesList[1] as Map<*, *>)["series"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>
            assertEquals(6, ((c2s2.first() as Map<*, *>)["startColumnIndex"] as Number).toInt()) // G53:G57
            assertEquals(7, ((c2s2.first() as Map<*, *>)["endColumnIndex"] as Number).toInt())
            val chart2Anchor = ((chart2["position"] as Map<*, *>)["overlayPosition"] as Map<*, *>)["anchorCell"] as Map<*, *>
            assertEquals(78, (chart2Anchor["rowIndex"] as Number).toInt()) // Row 79 (A79)
            assertEquals(0, (chart2Anchor["columnIndex"] as Number).toInt())

            val chart3 = disCharts[2]["chart"] as Map<*, *>
            val chart3Spec = chart3["spec"] as Map<*, *>
            assertEquals("Pecahan Bulan Ini", chart3Spec["title"])
            val chart3Pie = chart3Spec["pieChart"] as Map<*, *>
            assertEquals("RIGHT_LEGEND", chart3Pie["legendPosition"])
            val chart3DomainRange = (((chart3Pie["domain"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>).first() as Map<*, *>
            assertEquals(37, (chart3DomainRange["startRowIndex"] as Number).toInt()) // Row 38 (A38:A42)
            assertEquals(42, (chart3DomainRange["endRowIndex"] as Number).toInt())
            assertEquals(0, (chart3DomainRange["startColumnIndex"] as Number).toInt())
            assertEquals(1, (chart3DomainRange["endColumnIndex"] as Number).toInt())
            val chart3SeriesRange = (((chart3Pie["series"] as Map<*, *>)["sourceRange"] as Map<*, *>)["sources"] as List<*>).first() as Map<*, *>
            assertEquals(37, (chart3SeriesRange["startRowIndex"] as Number).toInt()) // Row 38 (C38:C42)
            assertEquals(42, (chart3SeriesRange["endRowIndex"] as Number).toInt())
            assertEquals(2, (chart3SeriesRange["startColumnIndex"] as Number).toInt())
            assertEquals(3, (chart3SeriesRange["endColumnIndex"] as Number).toInt())
            val chart3Anchor = ((chart3["position"] as Map<*, *>)["overlayPosition"] as Map<*, *>)["anchorCell"] as Map<*, *>
            assertEquals(59, (chart3Anchor["rowIndex"] as Number).toInt()) // Row 60 (J60)
            assertEquals(9, (chart3Anchor["columnIndex"] as Number).toInt())

            // Check scaffold headers on Disember tab (Rows 1..57)
            val disRows = fakeCloud.getTabRows(sheetId2026, "Disember")!!
            assertEquals("Kopi Klasik — Disember 2026", disRows[0][0])
            assertEquals(
                listOf("Tarikh", "Jualan", "Belian", "Kos Jualan", "Overhead", "Tunai", "Untung Bersih", "Nota"),
                disRows[1].take(8)
            )
            assertEquals("TUTUP BUKU", disRows[34][0])
            assertEquals(listOf("Perkara", "", "RM"), disRows[35].take(3))
            assertEquals("Jualan", disRows[36][0])
            assertEquals("Belian", disRows[37][0])
            assertEquals("Modal", disRows[38][0])
            assertEquals("Kos Jualan", disRows[39][0])
            assertEquals("Overhead", disRows[40][0])
            assertEquals("Untung Bersih", disRows[41][0])
            assertEquals("Tunai Awal", disRows[42][0])
            assertEquals("Jumlah Baki Harian", disRows[43][0])
            assertEquals("Wang Dikeluarkan", disRows[44][0])
            assertEquals("Tunai Akhir", disRows[45][0])
            assertEquals("Beza", disRows[46][0])
            assertEquals("Tarikh Tutup", disRows[47][0])
            assertEquals("Dicetak pada -", disRows[48][0])
            assertEquals("RINGKASAN MINGGUAN", disRows[50][0])
            assertEquals(
                listOf("Minggu", "Jualan", "Belian", "Modal", "Kos Jualan", "Overhead", "Untung Bersih", "Tunai Akhir"),
                disRows[51].take(8)
            )
            assertEquals("1 - 7", disRows[52][0])
            assertEquals("8 - 14", disRows[53][0])
            assertEquals("15 - 21", disRows[54][0])
            assertEquals("22 - 28", disRows[55][0])
            assertEquals("29 - 31", disRows[56][0])

            // 2. Setup December 2026 -> reuses the SAME 2026 yearly spreadsheet without recreating charts
            fakeCloud.clearWriteRequestsLog()
            val chartsBeforeSecondSetup = fakeCloud.chartsAdded.size
            val (disSheet, disRes) = repo.createOrGetMonthlySheet(12, 2026, config)
            assertTrue(disRes is SheetSyncResult.Success)
            assertEquals(chartsBeforeSecondSetup, fakeCloud.chartsAdded.size)
            assertEquals(sheetId2026, (disRes as SheetSyncResult.Success).spreadsheetId)
            assertEquals(sheetId2026, disSheet.spreadsheetId)
            assertEquals("Kopi_Klasik_RekodNiaga_2026", disSheet.sheetFileName)
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })

            // 3. Setup January 2027 -> creates a separate 2027 yearly spreadsheet
            val (jan2027Sheet, jan2027Res) = repo.createOrGetMonthlySheet(1, 2027, config)
            assertTrue(jan2027Res is SheetSyncResult.Success)
            val sheetId2027 = (jan2027Res as SheetSyncResult.Success).spreadsheetId
            assertTrue(sheetId2027.isNotBlank())
            assertFalse(sheetId2026 == sheetId2027)
            assertEquals("2027", jan2027Sheet.yearFolderName)
            assertEquals("Kopi_Klasik_RekodNiaga_2027", jan2027Sheet.sheetFileName)
            assertEquals(
                GoogleSheetsSyncService.MONTH_TAB_NAMES + listOf("Butiran", "Kategori"),
                fakeCloud.getTabNames(sheetId2027)
            )

            // 4. Verify no legacy *_Rekod_<Month>_<Year> file was created
            assertFalse(fakeCloud.driveFileNames().any { it.contains("_Rekod_") })
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun dayRowWrites_closingSync_reopenAndReclose_andRestoreMonthWithoutCallingClear() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao1 = InMemoryFullSalesDao()
            val repo1 = SalesRepository(dao1, syncService)

            val initialCats = listOf(
                CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, subGroup = "BAKI TUNAI DI TANGAN", isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1),
                CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, subGroup = "JUALAN QR", isPaidFromCash = false, sortOrder = 2),
                CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, subGroup = "BAHAN MENTAH", isPaidFromCash = true, isOverhead = false, isBelianGoods = false, sortOrder = 3),
                CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, subGroup = "STOK & BELIAN", isPaidFromCash = true, isOverhead = false, isBelianGoods = true, sortOrder = 4),
                CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, subGroup = "STOK & BELIAN", isPaidFromCash = false, isOverhead = false, isBelianGoods = false, sortOrder = 5),
                CategoryEntity(id = 15, name = "KOMISYEN AGEN", categoryType = CategoryType.EXPENSE.name, subGroup = "OVERHEAD", isPaidFromCash = false, isOverhead = true, defaultAmount = 12.0, sortOrder = 6)
            )
            dao1.insertCategories(initialCats)

            val baseConfig = UserAppConfig(
                businessName = "Kopi Klasik",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )

            val (createdSheet, createRes) = repo1.createOrGetMonthlySheet(12, 2026, baseConfig)
            assertTrue(createRes is SheetSyncResult.Success)
            val remoteSpreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val syncedConfig = baseConfig.copy(spreadsheetId = remoteSpreadsheetId)
            val activeSheet = dao1.getSheetById(createdSheet.sheetId)!!

            fakeCloud.clearWriteRequestsLog()

            // Save Day 1, Day 2, Day 5
            assertTrue(
                repo1.submitDailyRecord(
                    sheet = activeSheet,
                    dayOfMonth = 1,
                    editedValues = mapOf(1 to (0.0 to 200.0), 2 to (0.0 to 100.0), 3 to (0.0 to 20.0), 7 to (0.0 to 30.0), 8 to (0.0 to 50.0), 15 to (0.0 to 15.0)),
                    paidFromCashMap = mapOf(3 to true, 7 to true, 8 to false, 15 to false),
                    applyUpdateAsCurrent = true,
                    notes = "Hari pembukaan",
                    config = syncedConfig
                ) is SheetSyncResult.Success
            )
            assertTrue(
                repo1.submitDailyRecord(
                    sheet = activeSheet,
                    dayOfMonth = 2,
                    editedValues = mapOf(1 to (0.0 to 150.0), 2 to (0.0 to 80.0), 3 to (0.0 to 30.0), 7 to (0.0 to 10.0), 8 to (0.0 to 0.0), 15 to (0.0 to 25.0)),
                    paidFromCashMap = mapOf(3 to false, 7 to false, 8 to false, 15 to true),
                    applyUpdateAsCurrent = true,
                    notes = "Hari kedua",
                    config = syncedConfig
                ) is SheetSyncResult.Success
            )
            assertTrue(
                repo1.submitDailyRecord(
                    sheet = activeSheet,
                    dayOfMonth = 5,
                    editedValues = mapOf(1 to (0.0 to 300.0), 2 to (0.0 to 50.0), 3 to (0.0 to 10.0), 7 to (0.0 to 20.0), 8 to (0.0 to 40.0), 15 to (0.0 to 12.0)),
                    paidFromCashMap = mapOf(3 to true, 7 to true, 8 to false, 15 to false),
                    applyUpdateAsCurrent = true,
                    notes = "",
                    config = syncedConfig
                ) is SheetSyncResult.Success
            )

            // Assert NO :clear calls, NO duplicate chart creation, targeted month-tab writes + Butiran/Kategori updates
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })
            assertEquals(
                listOf(
                    "put:Disember!A3:H3", "put:Disember!A53:H57",
                    "put:Disember!A4:H4", "put:Disember!A53:H57",
                    "put:Disember!A7:H7", "put:Disember!A53:H57"
                ),
                fakeCloud.writeLog.filter { it.startsWith("put:Disember!") }
            )
            assertTrue(fakeCloud.writeLog.any { it.startsWith("batchValuesUpdate:Butiran!") })
            assertTrue(fakeCloud.writeLog.any { it.startsWith("put:Kategori!A1:I") })

            // Verify row contents on Disember tab
            val disRows = fakeCloud.getTabRows(remoteSpreadsheetId, "Disember")!!
            // Row 3 (index 2) = Day 1: Jualan = 200 + 20 + 30 + 100 = 350, Belian (isBelianGoods) = 30 (NOT CAPITAL 50), Kos Jualan = 20, Overhead = 15, Tunai = 200, Untung Bersih = 285
            assertEquals("1 Dis 2026", disRows[2][0])
            assertEquals("350", disRows[2][1])
            assertEquals("30", disRows[2][2])
            assertEquals("20", disRows[2][3])
            assertEquals("15", disRows[2][4])
            assertEquals("200", disRows[2][5])
            assertEquals("285", disRows[2][6])
            assertEquals("Hari pembukaan", disRows[2][7])

            // Untouched day (Day 3 -> Row 5 / index 4) has Tarikh scaffold only; amounts B..H remain blank
            assertEquals("3 Dis 2026", disRows[4][0])
            assertTrue(disRows[4].drop(1).all { it.isBlank() })

            // Verify Week 1 ("1 - 7") row 53 sums Days 1, 2, 5 including Modal = 90
            assertEquals("1 - 7", disRows[52][0])
            assertEquals(985.0, disRows[52][1].toDouble(), 0.001)
            assertEquals(60.0, disRows[52][2].toDouble(), 0.001)
            assertEquals(90.0, disRows[52][3].toDouble(), 0.001)
            assertEquals(60.0, disRows[52][4].toDouble(), 0.001)
            assertEquals(52.0, disRows[52][5].toDouble(), 0.001)
            assertEquals(723.0, disRows[52][6].toDouble(), 0.001)
            assertEquals(650.0, disRows[52][7].toDouble(), 0.001)

            // Close December -> writes ONLY A37:C48 + A53:H57, never touches rows 3..33 or row 49
            fakeCloud.clearWriteRequestsLog()
            val monthStart = LocalDate.of(2026, 12, 1)
            val monthEnd = LocalDate.of(2026, 12, 31)
            val closed = repo1.closePeriod(
                sheetId = "Dis_2026",
                periodType = SalesRepository.PERIOD_TYPE_MONTH,
                periodKey = "2026-12",
                periodStart = monthStart,
                periodEnd = monthEnd,
                cashOpening = 100.0,
                cashWithdrawn = 50.0,
                cashCounted = 700.0,
                notes = "Tutup Disember",
                config = syncedConfig
            )
            assertEquals(listOf("put:Disember!A37:C48", "put:Disember!A53:H57"), fakeCloud.writeLog)
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })
            // Day 1 row still intact
            assertEquals("1 Dis 2026", fakeCloud.getTabRows(remoteSpreadsheetId, "Disember")!![2][0])

            val closedTabRows = fakeCloud.getTabRows(remoteSpreadsheetId, "Disember")!!
            assertEquals("Jualan", closedTabRows[36][0])
            assertEquals(closed.grossSales, closedTabRows[36][2].toDouble(), 0.001)
            assertEquals("Belian", closedTabRows[37][0])
            assertEquals(closed.belianGoods, closedTabRows[37][2].toDouble(), 0.001)
            assertEquals(60.0, closed.belianGoods, 0.001)
            assertEquals("Modal", closedTabRows[38][0])
            assertEquals(closed.bulkStock, closedTabRows[38][2].toDouble(), 0.001)
            assertEquals(90.0, closed.bulkStock, 0.001)
            assertEquals("Kos Jualan", closedTabRows[39][0])
            assertEquals(closed.costOfSales, closedTabRows[39][2].toDouble(), 0.001)
            assertEquals("Overhead", closedTabRows[40][0])
            assertEquals(closed.overhead, closedTabRows[40][2].toDouble(), 0.001)
            assertEquals("Untung Bersih", closedTabRows[41][0])
            assertEquals(closed.netProfit, closedTabRows[41][2].toDouble(), 0.001)
            assertEquals("Tunai Akhir", closedTabRows[45][0])
            assertEquals(closed.cashCounted, closedTabRows[45][2].toDouble(), 0.001)
            assertEquals("Tarikh Tutup", closedTabRows[47][0])
            assertEquals(closed.closedAt, closedTabRows[47][2])

            // Reopen, edit Day 5, and re-close -> overwrites rows 37..48 cleanly
            repo1.reopenPeriod("Dis_2026", SalesRepository.PERIOD_TYPE_MONTH, "2026-12")
            repo1.submitDailyRecord(
                sheet = activeSheet,
                dayOfMonth = 5,
                editedValues = mapOf(1 to (0.0 to 400.0), 2 to (0.0 to 50.0), 3 to (0.0 to 10.0), 7 to (0.0 to 20.0), 8 to (0.0 to 40.0), 15 to (0.0 to 12.0)),
                paidFromCashMap = mapOf(3 to true, 7 to true, 8 to false, 15 to false),
                applyUpdateAsCurrent = true,
                notes = "Dikemaskini",
                config = syncedConfig
            )
            val reclosed = repo1.closePeriod(
                sheetId = "Dis_2026",
                periodType = SalesRepository.PERIOD_TYPE_MONTH,
                periodKey = "2026-12",
                periodStart = monthStart,
                periodEnd = monthEnd,
                cashOpening = 100.0,
                cashWithdrawn = 50.0,
                cashCounted = 800.0,
                notes = "Tutup semula",
                config = syncedConfig
            )
            val reclosedTabRows = fakeCloud.getTabRows(remoteSpreadsheetId, "Disember")!!
            assertEquals(reclosed.grossSales, reclosedTabRows[36][2].toDouble(), 0.001)
            assertEquals(reclosed.belianGoods, reclosedTabRows[37][2].toDouble(), 0.001)
            assertEquals(reclosed.bulkStock, reclosedTabRows[38][2].toDouble(), 0.001)
            assertEquals(reclosed.netProfit, reclosedTabRows[41][2].toDouble(), 0.001)
            assertEquals(800.0, reclosedTabRows[45][2].toDouble(), 0.001)

            // Snapshot original summaries before wiping DB
            val origDay1 = dao1.getSummaryForDayOnce("Dis_2026", 1)!!
            val origDay2 = dao1.getSummaryForDayOnce("Dis_2026", 2)!!
            val origDay5 = dao1.getSummaryForDayOnce("Dis_2026", 5)!!

            // Fresh DB reinstall + setup same business & month -> must NOT overwrite Disember tab
            val dao2 = InMemoryFullSalesDao()
            dao2.insertCategories(initialCats)
            val repo2 = SalesRepository(dao2, syncService)
            fakeCloud.clearWriteRequestsLog()
            val (reinstalledSheet, reinstallRes) = repo2.createOrGetMonthlySheet(12, 2026, baseConfig)
            assertTrue(reinstallRes is SheetSyncResult.Success)
            assertEquals(remoteSpreadsheetId, (reinstallRes as SheetSyncResult.Success).spreadsheetId)
            assertFalse(fakeCloud.writeLog.any { it.contains("Disember") })

            // Restore month from single values:batchGet(Kategori!A1:I, Butiran!A1:H, Disember!A1:H57)
            fakeCloud.batchGetCalls = 0
            val progressMessages = mutableListOf<String>()
            val restoreRes = repo2.restoreMonthFromSheet(
                sheet = dao2.getSheetById(reinstalledSheet.sheetId)!!,
                spreadsheetId = remoteSpreadsheetId,
                oauthAccessToken = "test-oauth-token",
                onProgress = { progressMessages.add(it) }
            )
            assertTrue("Restore failed: ${restoreRes.exceptionOrNull()}", restoreRes.isSuccess)
            val restoreOutcome = restoreRes.getOrThrow()
            assertEquals(3, restoreOutcome.restoredDaysCount)
            assertTrue(restoreOutcome.mismatches.isEmpty())
            assertEquals(1, fakeCloud.batchGetCalls)
            assertEquals(
                listOf(
                    "Memulihkan hari 1 daripada 3",
                    "Memulihkan hari 2 daripada 3",
                    "Memulihkan hari 3 daripada 3"
                ),
                progressMessages
            )

            // Verify restored summaries & notes (Butiran preserves per-category rows including CAPITAL!)
            val restDay1 = dao2.getSummaryForDayOnce("Dis_2026", 1)!!
            val restDay2 = dao2.getSummaryForDayOnce("Dis_2026", 2)!!
            val restDay5 = dao2.getSummaryForDayOnce("Dis_2026", 5)!!
            assertEquals(origDay1.grossSales, restDay1.grossSales, 0.001)
            assertEquals(origDay1.cashInHand, restDay1.cashInHand, 0.001)
            assertEquals(origDay1.totalExpenses, restDay1.totalExpenses, 0.001)
            assertEquals(origDay1.totalCapital, restDay1.totalCapital, 0.001)
            assertEquals("Hari pembukaan", restDay1.notes)
            assertEquals(origDay2.grossSales, restDay2.grossSales, 0.001)
            assertEquals(origDay5.grossSales, restDay5.grossSales, 0.001)
            assertEquals("Dikemaskini", restDay5.notes)

            // Verify restored frozen closing snapshot from rows 37..48
            val restoredClosing = dao2.getClosing("Dis_2026", SalesRepository.PERIOD_TYPE_MONTH, "2026-12")
            assertNotNull(restoredClosing)
            assertNull(restoredClosing!!.reopenedAt)
            assertEquals(reclosed.grossSales, restoredClosing.grossSales, 0.001)
            assertEquals(reclosed.belianGoods, restoredClosing.belianGoods, 0.001)
            assertEquals(reclosed.bulkStock, restoredClosing.bulkStock, 0.001)
            assertEquals(reclosed.costOfSales, restoredClosing.costOfSales, 0.001)
            assertEquals(reclosed.overhead, restoredClosing.overhead, 0.001)
            assertEquals(reclosed.netProfit, restoredClosing.netProfit, 0.001)
            assertEquals(reclosed.cashOpening, restoredClosing.cashOpening, 0.001)
            assertEquals(reclosed.cashWithdrawn, restoredClosing.cashWithdrawn, 0.001)
            assertEquals(reclosed.cashCounted, restoredClosing.cashCounted, 0.001)
            assertEquals(reclosed.cashVariance, restoredClosing.cashVariance, 0.001)
            assertEquals(reclosed.closedAt, restoredClosing.closedAt)

            // Verify closed month still shows the EXACT same weekly numbers on Google Sheet (rows 53..57) after reinstall
            val restoredPayload = syncService.fetchMonthRestorePayload(
                spreadsheetId = remoteSpreadsheetId,
                monthNumber = 12,
                year = 2026,
                oauthAccessToken = "test-oauth-token"
            ).getOrThrow()
            assertEquals(5, restoredPayload.weeklyRows.size)
            val week1 = restoredPayload.weeklyRows[0]
            assertEquals("1 - 7", week1.weekLabel)
            assertEquals(reclosed.grossSales, week1.grossSales, 0.001)
            assertEquals(reclosed.belianGoods, week1.belianGoods, 0.001)
            assertEquals(reclosed.bulkStock, week1.bulkStock, 0.001)
            assertEquals(reclosed.costOfSales, week1.costOfSales, 0.001)
            assertEquals(reclosed.overhead, week1.overhead, 0.001)
            assertEquals(reclosed.netProfit, week1.netProfit, 0.001)
            assertEquals(750.0, week1.cashEnding, 0.001)
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun february2026_nonExistentWeek5StaysZero_andClosingPieSlicesEqualJualan() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)
            repo.ensureInitialized("")

            val config = UserAppConfig(
                businessName = "Warung Indah",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )
            val (febSheet, createRes) = repo.createOrGetMonthlySheet(2, 2026, config)
            assertTrue(createRes is SheetSyncResult.Success)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val syncedConfig = config.copy(spreadsheetId = spreadsheetId)
            val activeFeb = dao.getSheetById(febSheet.sheetId)!!

            // Save Day 10 (Week 2) and Day 28 (Week 4) in Feb 2026 (28 days -> Week 5 "29 - 31" has 0 days)
            repo.submitDailyRecord(
                sheet = activeFeb,
                dayOfMonth = 10,
                editedValues = mapOf(1 to (0.0 to 300.0), 2 to (0.0 to 100.0), 3 to (0.0 to 25.0), 7 to (0.0 to 50.0), 8 to (0.0 to 120.0), 11 to (0.0 to 60.0)),
                paidFromCashMap = mapOf(3 to true, 7 to true, 8 to false, 11 to false),
                applyUpdateAsCurrent = true,
                notes = "",
                config = syncedConfig
            )
            repo.submitDailyRecord(
                sheet = activeFeb,
                dayOfMonth = 28,
                editedValues = mapOf(1 to (0.0 to 200.0), 2 to (0.0 to 50.0)),
                paidFromCashMap = emptyMap(),
                applyUpdateAsCurrent = true,
                notes = "",
                config = syncedConfig
            )
            val closed = repo.closePeriod(
                sheetId = activeFeb.sheetId,
                periodType = SalesRepository.PERIOD_TYPE_MONTH,
                periodKey = "2026-02",
                periodStart = LocalDate.of(2026, 2, 1),
                periodEnd = LocalDate.of(2026, 2, 28),
                cashOpening = 0.0,
                cashWithdrawn = 0.0,
                cashCounted = 500.0,
                config = syncedConfig
            )

            val febRows = fakeCloud.getTabRows(spreadsheetId, "Februari")!!
            // Feb Day 29..31 scaffold dates stay blank
            assertTrue(febRows[30][0].isBlank())
            // Week 2 ("8 - 14", row 54) has Day 10 sums
            assertEquals("8 - 14", febRows[53][0])
            assertEquals(475.0, febRows[53][1].toDouble(), 0.001)
            assertEquals(50.0, febRows[53][2].toDouble(), 0.001)
            assertEquals(120.0, febRows[53][3].toDouble(), 0.001)
            assertEquals(25.0, febRows[53][4].toDouble(), 0.001)
            assertEquals(60.0, febRows[53][5].toDouble(), 0.001)
            assertEquals(220.0, febRows[53][6].toDouble(), 0.001)
            assertEquals(300.0, febRows[53][7].toDouble(), 0.001)

            // Week 5 ("29 - 31", row 57) stays at 0.0 across all columns in a 28-day month
            assertEquals("29 - 31", febRows[56][0])
            for (c in 1..7) {
                assertEquals(0.0, febRows[56][c].toDouble(), 0.001)
            }

            // Pie chart C38:C42 (Belian + Modal + Kos Jualan + Overhead + Untung Bersih) == Jualan (C37)
            val jualan = febRows[36][2].toDouble()
            val pieSum = (37..41).sumOf { febRows[it][2].toDouble() }
            assertEquals(closed.grossSales, jualan, 0.001)
            assertEquals(jualan, pieSum, 0.001)
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun cetakPdfExport_buildsExactUrlWithGid_sendsBearerAuth_andHandlesFailures() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )

            // 1. Exact URL contract test
            val exactUrl = GoogleSheetsSyncService().buildMonthPdfExportUrl("1AbC_RealId", 42)
            assertEquals(
                "https://docs.google.com/spreadsheets/d/1AbC_RealId/export?format=pdf&gid=42&size=A4&portrait=false&fitw=true&gridlines=false&printtitle=false&sheetnames=false&pagenumbers=false&fzr=false&range=A1:H57",
                exactUrl
            )

            // 2. Real fetch via OkHttp using numeric gid from fields=sheets.properties + Bearer token
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)
            val config = UserAppConfig(
                businessName = "Kedai Maju",
                googleAccessToken = "secret-bearer-token",
                autoSyncOnSubmit = true
            )
            val (disSheet, createRes) = repo.createOrGetMonthlySheet(12, 2026, config)
            assertTrue(createRes is SheetSyncResult.Success)

            val pdfRes = repo.exportMonthSheetToPdfBytes(
                sheet = disSheet,
                fallbackSpreadsheetId = "",
                oauthAccessToken = "secret-bearer-token"
            )
            assertTrue("Expected PDF export to succeed: ${pdfRes.exceptionOrNull()}", pdfRes.isSuccess)
            val pdfBytes = pdfRes.getOrThrow()
            assertTrue(pdfBytes.decodeToString().startsWith("%PDF-1.4"))

            // Disember is index 11 (12th tab, 0-based gid 11 in FakeGoogleCloudServer)
            assertEquals(1, fakeCloud.exportUrlsLog.size)
            val capturedExportUrl = fakeCloud.exportUrlsLog.first()
            assertTrue(capturedExportUrl.contains("/export?format=pdf&gid=11&size=A4&portrait=false&fitw=true&gridlines=false&printtitle=false&sheetnames=false&pagenumbers=false&fzr=false&range=A1:H57"))
            assertEquals("Bearer secret-bearer-token", fakeCloud.exportAuthHeadersLog.first())

            // Row 49 (index 48) got updated with "Dicetak pada ..."
            val disRows = fakeCloud.getTabRows(disSheet.spreadsheetId, "Disember")!!
            assertTrue(disRows[48][0].startsWith("Dicetak pada "))

            // 3. Failure when token is missing or unauthorized
            val missingTokenRes = repo.exportMonthSheetToPdfBytes(
                sheet = disSheet,
                fallbackSpreadsheetId = "",
                oauthAccessToken = ""
            )
            assertTrue(missingTokenRes.isFailure)

            fakeCloud.rejectExportWith401 = true
            val unauthorizedRes = repo.exportMonthSheetToPdfBytes(
                sheet = disSheet,
                fallbackSpreadsheetId = "",
                oauthAccessToken = "expired-token"
            )
            assertTrue(unauthorizedRes.isFailure)
            assertTrue(unauthorizedRes.exceptionOrNull()!!.message!!.contains("OAuth"))
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun periodPnl_untungBersihInvariance_splittingBelianGoodsDoesNotChangeNetProfit() {
        val categories = listOf(
            CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true),
            CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false),
            CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = false, isBelianGoods = false),
            CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isOverhead = false, isBelianGoods = true),
            CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, isOverhead = false, isBelianGoods = false),
            CategoryEntity(id = 11, name = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, isOverhead = true, isBelianGoods = false)
        )
        val entries = listOf(
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 420.0, updateData = 420.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 2, categoryName = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 180.0, updateData = 180.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 35.0, updateData = 35.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 7, categoryName = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 95.0, updateData = 95.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 8, categoryName = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, isPaidFromCash = false, currentData = 150.0, updateData = 150.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 11, categoryName = "SEWA", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 110.0, updateData = 110.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 310.0, updateData = 310.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 2, categoryName = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 90.0, updateData = 90.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 3, categoryName = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 20.0, updateData = 20.0),
            DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 2, categoryId = 7, categoryName = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, currentData = 65.0, updateData = 65.0)
        )

        // Old model: isBelianGoods did not exist, so BELIAN (95 + 65 = 160) was inside oldCostOfSales (55 + 160 = 215)
        val oldPnl = SalesRepository.calculatePeriodPnl(
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            entries = entries,
            categories = categories.map { it.copy(isBelianGoods = false) }
        )
        // New model: BELIAN is split out via isBelianGoods = true
        val newPnl = SalesRepository.calculatePeriodPnl(
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            entries = entries,
            categories = categories
        )

        assertEquals(0.0, oldPnl.belianGoods, 0.001)
        assertEquals(215.0, oldPnl.costOfSales, 0.001)
        assertEquals(160.0, newPnl.belianGoods, 0.001)
        assertEquals(55.0, newPnl.costOfSales, 0.001)
        assertEquals(150.0, newPnl.bulkStock, 0.001)
        assertEquals(110.0, newPnl.overhead, 0.001)
        assertEquals(oldPnl.grossSales, newPnl.grossSales, 0.001)
        assertEquals(oldPnl.grossProfit, newPnl.grossProfit, 0.001)
        assertEquals(oldPnl.operatingProfit, newPnl.operatingProfit, 0.001)
        // Guardrail: splitting Belian out of Kos Jualan MUST NOT alter Untung Bersih
        assertEquals(oldPnl.netProfit, newPnl.netProfit, 0.001)
        assertEquals(
            newPnl.grossSales - newPnl.belianGoods - newPnl.bulkStock - newPnl.costOfSales - newPnl.overhead,
            newPnl.netProfit,
            0.001
        )
    }

    @Test
    fun belianGoodsFlag_enforcesSingleExpenseCategoryExclusivityAndNameIndependence() = runBlocking {
        val dao = InMemoryFullSalesDao()
        val repo = SalesRepository(dao, GoogleSheetsSyncService())
        repo.ensureInitialized("")

        val initialCats = dao.getAllCategoriesOnce()
        val originalBelian = initialCats.first { it.name == "BELIAN" }
        assertTrue(originalBelian.isBelianGoods)

        // Adding a 2nd EXPENSE with isBelianGoods = true automatically clears the previous one
        val clearedNames = repo.addCustomCategory(
            name = "BARANG BASAH",
            categoryType = CategoryType.EXPENSE,
            subGroup = "STOK & BELIAN",
            defaultAmount = 0.0,
            isPaidFromCash = true,
            isOverhead = false,
            isBelianGoods = true
        )
        assertEquals(listOf("BELIAN"), clearedNames)

        val updatedCats = dao.getAllCategoriesOnce()
        val belianAfter = updatedCats.first { it.id == originalBelian.id }
        val barangBasah = updatedCats.first { it.name == "BARANG BASAH" }
        assertFalse(belianAfter.isBelianGoods)
        assertTrue(barangBasah.isBelianGoods)
        assertEquals(1, updatedCats.count { it.isBelianGoods })

        // Rename BARANG BASAH -> STOK HARIAN (keep isBelianGoods = true); name is irrelevant!
        repo.updateCategory(barangBasah.copy(name = "STOK HARIAN", isBelianGoods = true))
        val catsForPnl = dao.getAllCategoriesOnce()
        val pnl = SalesRepository.calculatePeriodPnl(
            periodStart = LocalDate.of(2026, 12, 1),
            periodEnd = LocalDate.of(2026, 12, 31),
            entries = listOf(
                DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = 1, categoryName = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, currentData = 300.0, updateData = 300.0),
                DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = belianAfter.id, categoryName = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 45.0, updateData = 45.0),
                DailyEntryEntity(sheetId = "Dis_2026", dayOfMonth = 1, categoryId = barangBasah.id, categoryName = "STOK HARIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = false, currentData = 70.0, updateData = 70.0)
            ),
            categories = catsForPnl
        )
        assertEquals(70.0, pnl.belianGoods, 0.001)
        assertEquals(45.0, pnl.costOfSales, 0.001)
    }

    @Test
    fun butiranAndKategoriTabs_exactSchemaHeadersAndUpsertByTarikhAndKategori() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)
            val cats = listOf(
                CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, subGroup = "TUNAI", isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1),
                CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, subGroup = "JUALAN", isPaidFromCash = false, sortOrder = 2),
                CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, subGroup = "BAHAN", isPaidFromCash = true, sortOrder = 3),
                CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, subGroup = "BELIAN", isPaidFromCash = true, isBelianGoods = true, sortOrder = 4)
            )
            dao.insertCategories(cats)
            val baseConfig = UserAppConfig(
                businessName = "Kedai Harmoni",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )
            val (sheet, createRes) = repo.createOrGetMonthlySheet(12, 2026, baseConfig)
            assertTrue(createRes is SheetSyncResult.Success)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val syncedConfig = baseConfig.copy(spreadsheetId = spreadsheetId)
            val activeSheet = dao.getSheetById(sheet.sheetId)!!

            // Verify Butiran formatting batchUpdate has frozenRowCount=1 and #,##0.00 numberFormat on G2:H
            assertTrue(fakeCloud.repeatCellFormats.any { rc ->
                val range = rc["range"] as? Map<*, *>
                val cell = rc["cell"] as? Map<*, *>
                val fmt = cell?.get("userEnteredFormat") as? Map<*, *>
                val numFmt = fmt?.get("numberFormat") as? Map<*, *>
                numFmt?.get("pattern") == "#,##0.00" &&
                    (range?.get("startRowIndex") as? Number)?.toInt() == 1 &&
                    (range?.get("startColumnIndex") as? Number)?.toInt() == 6 &&
                    (range?.get("endColumnIndex") as? Number)?.toInt() == 8
            })

            // Save Day 1
            repo.submitDailyRecord(
                sheet = activeSheet,
                dayOfMonth = 1,
                editedValues = mapOf(1 to (100.0 to 120.0), 2 to (50.0 to 60.0), 3 to (10.0 to 15.0), 7 to (30.0 to 40.0)),
                paidFromCashMap = mapOf(3 to true, 7 to true),
                applyUpdateAsCurrent = false,
                notes = "Hari 1",
                config = syncedConfig
            )
            val butiranAfterDay1 = fakeCloud.getNonBlankTabRows(spreadsheetId, "Butiran")
            assertEquals(
                listOf("Tarikh", "Hari", "Bulan", "Kategori", "Jenis", "Guna Cash", "Data Semasa", "Kemaskini Data"),
                butiranAfterDay1[0].take(8)
            )
            assertEquals(5, butiranAfterDay1.size) // 1 header + 4 category rows
            assertEquals(listOf("01/12/2026", "1", "12", "CASH", "SALES", "Tidak", "100", "120"), butiranAfterDay1[1].take(8))

            // Update Day 1 again -> MUST update in place by (Tarikh, Kategori), NOT duplicate rows!
            repo.submitDailyRecord(
                sheet = activeSheet,
                dayOfMonth = 1,
                editedValues = mapOf(1 to (150.0 to 150.0), 2 to (70.0 to 70.0), 3 to (12.0 to 12.0), 7 to (45.0 to 45.0)),
                paidFromCashMap = mapOf(3 to false, 7 to true),
                applyUpdateAsCurrent = true,
                notes = "Hari 1 dikemaskini",
                config = syncedConfig
            )
            val butiranAfterUpdate = fakeCloud.getNonBlankTabRows(spreadsheetId, "Butiran")
            assertEquals(5, butiranAfterUpdate.size)
            val aisUpdatedRow = butiranAfterUpdate.first { it[0] == "01/12/2026" && it[3] == "AIS" }
            assertEquals("Tidak", aisUpdatedRow[5])
            assertEquals("12", aisUpdatedRow[6])
            assertEquals("12", aisUpdatedRow[7])

            // Save Day 2 -> appends 4 new rows below Day 1
            repo.submitDailyRecord(
                sheet = activeSheet,
                dayOfMonth = 2,
                editedValues = mapOf(1 to (200.0 to 200.0), 2 to (80.0 to 80.0), 3 to (20.0 to 20.0), 7 to (50.0 to 50.0)),
                paidFromCashMap = mapOf(3 to true, 7 to true),
                applyUpdateAsCurrent = true,
                notes = "Hari 2",
                config = syncedConfig
            )
            val butiranAfterDay2 = fakeCloud.getNonBlankTabRows(spreadsheetId, "Butiran")
            assertEquals(9, butiranAfterDay2.size) // 1 header + 4 (Day 1) + 4 (Day 2)

            // Verify Kategori schema & sync on category mutation (addCategory)
            repo.addCustomCategory(
                name = "SEWA",
                categoryType = CategoryType.EXPENSE,
                subGroup = "OVERHEAD",
                defaultAmount = 25.0,
                isPaidFromCash = false,
                isOverhead = true,
                isBelianGoods = false,
                config = syncedConfig
            )
            val kategoriRows = fakeCloud.getNonBlankTabRows(spreadsheetId, "Kategori")
            assertEquals(
                listOf("name", "categoryType", "subGroup", "isOverhead", "isPaidFromCash", "defaultAmount", "sortOrder", "isActive", "isBelianGoods"),
                kategoriRows[0].take(9)
            )
            assertEquals(6, kategoriRows.size) // header + 5 categories
            val belianKat = kategoriRows.first { it[0] == "BELIAN" }
            assertEquals("true", belianKat[8])
            val sewaKat = kategoriRows.first { it[0] == "SEWA" }
            assertEquals("true", sewaKat[3])
            assertEquals("false", sewaKat[8])
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun restoreMonthFromButiran_preservesPerRowGunaCashAndBelian_andFallsBackWhenKategoriMissing() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao1 = InMemoryFullSalesDao()
            val repo1 = SalesRepository(dao1, syncService)

            // Seed 6 categories including BELIAN (isBelianGoods=true) and BELIAN STOK PUKAL (CAPITAL)
            val cats = listOf(
                CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, subGroup = "BAKI TUNAI", isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1),
                CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, subGroup = "JUALAN QR", isPaidFromCash = false, sortOrder = 2),
                CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, subGroup = "BAHAN MENTAH", isPaidFromCash = true, isOverhead = false, isBelianGoods = false, sortOrder = 3),
                CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, subGroup = "STOK & BELIAN", isPaidFromCash = true, isOverhead = false, isBelianGoods = true, sortOrder = 4),
                CategoryEntity(id = 8, name = "BELIAN STOK PUKAL", categoryType = CategoryType.CAPITAL.name, subGroup = "STOK & BELIAN", isPaidFromCash = false, isOverhead = false, isBelianGoods = false, sortOrder = 5),
                CategoryEntity(id = 11, name = "SEWA", categoryType = CategoryType.EXPENSE.name, subGroup = "OVERHEAD", isPaidFromCash = false, isOverhead = true, isBelianGoods = false, sortOrder = 6)
            )
            dao1.insertCategories(cats)

            val config = UserAppConfig(
                businessName = "Warung Damai",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )
            val (sheet1, createRes) = repo1.createOrGetMonthlySheet(12, 2026, config)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val syncedConfig = config.copy(spreadsheetId = spreadsheetId)
            val activeSheet1 = dao1.getSheetById(sheet1.sheetId)!!

            // Day 1: category defaults used (AIS=true, BELIAN=true, SEWA=false)
            repo1.submitDailyRecord(
                sheet = activeSheet1,
                dayOfMonth = 1,
                editedValues = mapOf(1 to (0.0 to 300.0), 2 to (0.0 to 120.0), 3 to (0.0 to 25.0), 7 to (0.0 to 80.0), 8 to (0.0 to 150.0), 11 to (0.0 to 50.0)),
                paidFromCashMap = mapOf(3 to true, 7 to true, 8 to false, 11 to false),
                applyUpdateAsCurrent = true,
                notes = "Hari 1",
                config = syncedConfig
            )
            // Day 2: Guna Cash differs from category default on AIS (default true -> false) and SEWA (default false -> true)!
            repo1.submitDailyRecord(
                sheet = activeSheet1,
                dayOfMonth = 2,
                editedValues = mapOf(1 to (0.0 to 250.0), 2 to (0.0 to 90.0), 3 to (0.0 to 40.0), 7 to (0.0 to 60.0), 8 to (0.0 to 0.0), 11 to (0.0 to 35.0)),
                paidFromCashMap = mapOf(3 to false, 7 to true, 8 to false, 11 to true),
                applyUpdateAsCurrent = true,
                notes = "Hari 2 override cash",
                config = syncedConfig
            )
            // Day 3: Another Belian + Capital day with BELIAN Guna Cash overridden to false
            repo1.submitDailyRecord(
                sheet = activeSheet1,
                dayOfMonth = 3,
                editedValues = mapOf(1 to (0.0 to 400.0), 2 to (0.0 to 150.0), 3 to (0.0 to 30.0), 7 to (0.0 to 100.0), 8 to (0.0 to 200.0), 11 to (0.0 to 45.0)),
                paidFromCashMap = mapOf(3 to true, 7 to false, 8 to false, 11 to false),
                applyUpdateAsCurrent = true,
                notes = "Hari 3",
                config = syncedConfig
            )

            // Restore into a completely empty fresh DB (no categories seeded beforehand)
            val dao2 = InMemoryFullSalesDao()
            val repo2 = SalesRepository(dao2, syncService)
            val (reinstalledSheet, _) = repo2.createOrGetMonthlySheet(12, 2026, config)
            val restoreRes = repo2.restoreMonthFromSheet(
                sheet = dao2.getSheetById(reinstalledSheet.sheetId)!!,
                spreadsheetId = spreadsheetId,
                oauthAccessToken = "test-oauth-token"
            )
            assertTrue("Restore failed: ${restoreRes.exceptionOrNull()}", restoreRes.isSuccess)
            val outcome = restoreRes.getOrThrow()
            assertEquals(3, outcome.restoredDaysCount)
            assertTrue(outcome.mismatches.isEmpty())

            // Verify Day 2 per-row Guna Cash overrides survived (not overwritten by category defaults)
            val day2Entries = dao2.getEntriesForDayOnce("Dis_2026", 2)
            val aisDay2 = day2Entries.first { it.categoryName == "AIS" }
            val sewaDay2 = day2Entries.first { it.categoryName == "SEWA" }
            assertFalse("AIS on Day 2 must stay false despite category default true", aisDay2.isPaidFromCash)
            assertTrue("SEWA on Day 2 must stay true despite category default false", sewaDay2.isPaidFromCash)

            val day3Entries = dao2.getEntriesForDayOnce("Dis_2026", 3)
            val belianDay3 = day3Entries.first { it.categoryName == "BELIAN" }
            assertFalse("BELIAN on Day 3 must stay false despite category default true", belianDay3.isPaidFromCash)

            // Verify BELIAN landed in belianGoods and NOT costOfSales across all 3 days
            val restoredCats = dao2.getAllCategoriesOnce()
            assertTrue(restoredCats.first { it.name == "BELIAN" }.isBelianGoods)
            assertFalse(restoredCats.first { it.name == "AIS" }.isBelianGoods)
            val pnl = SalesRepository.calculatePeriodPnl(
                periodStart = LocalDate.of(2026, 12, 1),
                periodEnd = LocalDate.of(2026, 12, 31),
                entries = dao2.getAllEntriesForSheetOnce("Dis_2026"),
                categories = restoredCats
            )
            // Belian = 80 + 60 + 100 = 240; Kos Jualan (AIS) = 25 + 40 + 30 = 95; Overhead (SEWA) = 50 + 35 + 45 = 130; Modal = 150 + 200 = 350
            assertEquals(240.0, pnl.belianGoods, 0.001)
            assertEquals(95.0, pnl.costOfSales, 0.001)
            assertEquals(130.0, pnl.overhead, 0.001)
            assertEquals(350.0, pnl.bulkStock, 0.001)
            // Gross Sales = Day1(300+120+25+80=525) + Day2(250+90+60+35=435) + Day3(400+150+30=580) = 1540
            assertEquals(1540.0, pnl.grossSales, 0.001)

            // Test fallback when Kategori tab is missing on sheet: name guessing still classifies BELIAN & SEWA
            fakeCloud.deleteTabForTest(spreadsheetId, "Kategori")
            val dao3 = InMemoryFullSalesDao()
            val repo3 = SalesRepository(dao3, syncService)
            val (reinstalled3, _) = repo3.createOrGetMonthlySheet(12, 2026, config)
            val fallbackRestore = repo3.restoreMonthFromSheet(
                sheet = dao3.getSheetById(reinstalled3.sheetId)!!,
                spreadsheetId = spreadsheetId,
                oauthAccessToken = "test-oauth-token"
            )
            assertTrue(fallbackRestore.isSuccess)
            val fallbackCats = dao3.getAllCategoriesOnce()
            assertTrue(fallbackCats.first { it.name == "BELIAN" }.isBelianGoods)
            assertTrue(fallbackCats.first { it.name == "SEWA" }.isOverhead)
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun restoreMonth_jobE_detectsAndReportsMismatchesWithoutModifyingMonthTab() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao1 = InMemoryFullSalesDao()
            val repo1 = SalesRepository(dao1, syncService)
            dao1.insertCategories(
                listOf(
                    CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1),
                    CategoryEntity(id = 2, name = "QR", categoryType = CategoryType.SALES.name, isPaidFromCash = false, sortOrder = 2),
                    CategoryEntity(id = 3, name = "AIS", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, sortOrder = 3),
                    CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isBelianGoods = true, sortOrder = 4)
                )
            )
            val config = UserAppConfig(
                businessName = "Kiosk Maju",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = true
            )
            val (sheet1, createRes) = repo1.createOrGetMonthlySheet(12, 2026, config)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val syncedConfig = config.copy(spreadsheetId = spreadsheetId)
            val activeSheet1 = dao1.getSheetById(sheet1.sheetId)!!

            repo1.submitDailyRecord(activeSheet1, 1, mapOf(1 to (0.0 to 300.0), 2 to (0.0 to 100.0), 3 to (0.0 to 20.0), 7 to (0.0 to 50.0)), mapOf(3 to true, 7 to true), true, "", syncedConfig)
            repo1.submitDailyRecord(activeSheet1, 2, mapOf(1 to (0.0 to 220.0), 2 to (0.0 to 80.0), 3 to (0.0 to 15.0), 7 to (0.0 to 40.0)), mapOf(3 to true, 7 to true), true, "", syncedConfig)
            repo1.submitDailyRecord(activeSheet1, 3, mapOf(1 to (0.0 to 350.0), 2 to (0.0 to 90.0), 3 to (0.0 to 25.0), 7 to (0.0 to 60.0)), mapOf(3 to true, 7 to true), true, "", syncedConfig)

            // Intentionally tamper with Day 2 on the Disember month tab (Row 4 = index 3): Jualan 355 -> 999, Belian 40 -> 75
            fakeCloud.putMonthCellForTest(spreadsheetId, "Disember", rowIndex0 = 3, colIndex0 = 1, value = "999")
            fakeCloud.putMonthCellForTest(spreadsheetId, "Disember", rowIndex0 = 3, colIndex0 = 2, value = "75")
            val disemberSnapshotBeforeRestore = fakeCloud.getTabRows(spreadsheetId, "Disember")!!.map { it.toList() }

            val dao2 = InMemoryFullSalesDao()
            val repo2 = SalesRepository(dao2, syncService)
            val (sheet2, _) = repo2.createOrGetMonthlySheet(12, 2026, config)
            fakeCloud.clearWriteRequestsLog()

            val restoreRes = repo2.restoreMonthFromSheet(
                sheet = dao2.getSheetById(sheet2.sheetId)!!,
                spreadsheetId = spreadsheetId,
                oauthAccessToken = "test-oauth-token"
            )
            assertTrue(restoreRes.isSuccess)
            val outcome = restoreRes.getOrThrow()
            assertEquals(3, outcome.restoredDaysCount)
            assertEquals(1, outcome.mismatches.size)
            val day2Mismatch = outcome.mismatches.first()
            assertEquals(2, day2Mismatch.dayOfMonth)
            assertEquals("02/12/2026", day2Mismatch.dateText)

            val jualanDiff = day2Mismatch.fieldMismatches.first { it.fieldLabel == "Jualan" }
            assertEquals(355.0, jualanDiff.restoredValue, 0.001)
            assertEquals(999.0, jualanDiff.monthTabValue, 0.001)

            val belianDiff = day2Mismatch.fieldMismatches.first { it.fieldLabel == "Belian" }
            assertEquals(40.0, belianDiff.restoredValue, 0.001)
            assertEquals(75.0, belianDiff.monthTabValue, 0.001)

            // Ensure Disember tab was NEVER overwritten during restore
            assertFalse(fakeCloud.writeLog.any { it.contains("Disember") })
            assertEquals(disemberSnapshotBeforeRestore, fakeCloud.getTabRows(spreadsheetId, "Disember"))
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun backfillButiranForYear_writesAllMonthsWithoutTouchingMonthTabs() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)
            dao.insertCategories(
                listOf(
                    CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1),
                    CategoryEntity(id = 7, name = "BELIAN", categoryType = CategoryType.EXPENSE.name, isPaidFromCash = true, isBelianGoods = true, sortOrder = 2)
                )
            )
            val config = UserAppConfig(
                businessName = "Kafe Jaya",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = false
            )
            val (novSheet, createRes) = repo.createOrGetMonthlySheet(11, 2026, config)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val (disSheet, _) = repo.createOrGetMonthlySheet(12, 2026, config)
            val offlineOnlyConfig = config.copy(spreadsheetId = spreadsheetId, autoSyncOnSubmit = false)

            // Save 1 day in November and 2 days in December locally (offline)
            repo.submitDailyRecord(dao.getSheetById(novSheet.sheetId)!!, 15, mapOf(1 to (0.0 to 180.0), 7 to (0.0 to 35.0)), mapOf(7 to true), true, "", offlineOnlyConfig)
            repo.submitDailyRecord(dao.getSheetById(disSheet.sheetId)!!, 1, mapOf(1 to (0.0 to 210.0), 7 to (0.0 to 45.0)), mapOf(7 to true), true, "", offlineOnlyConfig)
            repo.submitDailyRecord(dao.getSheetById(disSheet.sheetId)!!, 2, mapOf(1 to (0.0 to 260.0), 7 to (0.0 to 55.0)), mapOf(7 to false), true, "", offlineOnlyConfig)

            fakeCloud.clearWriteRequestsLog()
            val progressList = mutableListOf<String>()
            val backfillRes = repo.backfillButiranForYear(
                year = 2026,
                fallbackSpreadsheetId = spreadsheetId,
                oauthAccessToken = "test-oauth-token",
                onProgress = { progressList.add(it) }
            )
            assertTrue("Backfill failed: ${backfillRes.exceptionOrNull()}", backfillRes.isSuccess)
            assertEquals(3, backfillRes.getOrThrow())
            assertEquals(
                listOf(
                    "Menulis semula hari 1 daripada 3",
                    "Menulis semula hari 2 daripada 3",
                    "Menulis semula hari 3 daripada 3"
                ),
                progressList
            )

            val butiranRows = fakeCloud.getNonBlankTabRows(spreadsheetId, "Butiran")
            assertEquals(7, butiranRows.size) // header + 2 cats * 3 days
            assertTrue(butiranRows.any { it[0] == "15/11/2026" && it[3] == "CASH" && it[6] == "180" })
            assertTrue(butiranRows.any { it[0] == "02/12/2026" && it[3] == "BELIAN" && it[5] == "Tidak" && it[6] == "55" })

            // CRITICAL: Backfill MUST NEVER touch any of the 12 month tabs
            assertFalse(fakeCloud.writeLog.any { entry ->
                GoogleSheetsSyncService.MONTH_TAB_NAMES.any { tab -> entry.contains(tab) }
            })
            assertFalse(fakeCloud.writeLog.any { it.startsWith("clear:") })
        } finally {
            fakeCloud.stop()
        }
    }

    @Test
    fun restoreMonth_failsSafelyWithoutWipingLocalData_whenButiranMissingOrEmpty() = runBlocking {
        val fakeCloud = FakeGoogleCloudServer()
        fakeCloud.start()
        try {
            val syncService = GoogleSheetsSyncService(
                sheetsApiBaseUrl = "${fakeCloud.baseUrl}/v4/spreadsheets",
                driveApiBaseUrl = "${fakeCloud.baseUrl}/drive/v3/files",
                docsBaseUrl = "${fakeCloud.baseUrl}/spreadsheets/d"
            )
            val dao = InMemoryFullSalesDao()
            val repo = SalesRepository(dao, syncService)
            dao.insertCategories(
                listOf(
                    CategoryEntity(id = 1, name = "CASH", categoryType = CategoryType.SALES.name, isPaidFromCash = false, isCashBalanceCategory = true, sortOrder = 1)
                )
            )
            val config = UserAppConfig(
                businessName = "Kedai Selamat",
                googleAccessToken = "test-oauth-token",
                autoSyncOnSubmit = false
            )
            val (sheet, createRes) = repo.createOrGetMonthlySheet(12, 2026, config)
            val spreadsheetId = (createRes as SheetSyncResult.Success).spreadsheetId
            val activeSheet = dao.getSheetById(sheet.sheetId)!!

            // Local device already has Day 10 recorded!
            repo.submitDailyRecord(activeSheet, 10, mapOf(1 to (0.0 to 500.0)), emptyMap(), true, "Data tempatan", config.copy(spreadsheetId = spreadsheetId))

            // Case 1: Butiran tab is completely empty (no rows for Dec 2026) -> fails & preserves local Day 10
            val emptyRes = repo.restoreMonthFromSheet(activeSheet, spreadsheetId, "test-oauth-token")
            assertTrue(emptyRes.isFailure)
            assertTrue(emptyRes.exceptionOrNull()?.message?.contains("Tiada rekod") == true)
            assertEquals(500.0, dao.getSummaryForDayOnce("Dis_2026", 10)?.grossSales ?: 0.0, 0.001)

            // Case 2: Butiran tab is missing -> fails & preserves local Day 10
            fakeCloud.deleteTabForTest(spreadsheetId, "Butiran")
            val missingRes = repo.restoreMonthFromSheet(activeSheet, spreadsheetId, "test-oauth-token")
            assertTrue(missingRes.isFailure)
            assertTrue(missingRes.exceptionOrNull()?.message?.contains("Tab 'Butiran' tidak ditemui") == true)
            assertEquals(500.0, dao.getSummaryForDayOnce("Dis_2026", 10)?.grossSales ?: 0.0, 0.001)
            assertEquals("Data tempatan", dao.getSummaryForDayOnce("Dis_2026", 10)?.notes)
        } finally {
            fakeCloud.stop()
        }
    }

    /**
     * Minimal in-memory Google Drive v3 + Google Sheets v4 + Export PDF HTTP server for unit/integration testing.
     */
    private class FakeGoogleCloudServer {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val anyAdapter = Moshi.Builder().build().adapter(Any::class.java)
        val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

        private data class DriveNode(val id: String, val name: String, val mimeType: String, val parentId: String)
        private val driveNodes = mutableListOf<DriveNode>()
        private val sheetsTabs = mutableMapOf<String, LinkedHashMap<String, MutableList<MutableList<String>>>>()
        private var idSeq = 1
        val writeLog = mutableListOf<String>()
        val batchUpdateRequestTypes = mutableListOf<String>()
        val chartsAdded = mutableListOf<Map<*, *>>()
        val conditionalFormatRulesAdded = mutableListOf<Map<*, *>>()
        val repeatCellFormats = mutableListOf<Map<*, *>>()
        val exportUrlsLog = mutableListOf<String>()
        val exportAuthHeadersLog = mutableListOf<String>()
        var rejectExportWith401 = false
        var batchGetCalls = 0

        fun start() {
            server.createContext("/") { ex -> handle(ex) }
            server.start()
        }

        fun stop() {
            server.stop(0)
        }

        fun clearWriteRequestsLog() {
            writeLog.clear()
        }

        fun getTabNames(spreadsheetId: String): List<String> =
            sheetsTabs[spreadsheetId]?.keys?.toList().orEmpty()

        fun driveFileNames(): List<String> = driveNodes.map { it.name }

        fun getTabRows(spreadsheetId: String, tabName: String): List<List<String>>? =
            sheetsTabs[spreadsheetId]?.get(tabName)?.map { it.toList() }

        fun getNonBlankTabRows(spreadsheetId: String, tabName: String): List<List<String>> =
            sheetsTabs[spreadsheetId]?.get(tabName)
                ?.filter { row -> row.any { it.isNotBlank() } }
                ?.map { it.toList() }
                .orEmpty()

        fun deleteTabForTest(spreadsheetId: String, tabName: String) {
            sheetsTabs[spreadsheetId]?.remove(tabName)
        }

        fun putMonthCellForTest(spreadsheetId: String, tabName: String, rowIndex0: Int, colIndex0: Int, value: String) {
            val grid = ensureGrid(spreadsheetId, tabName)
            while (grid.size <= rowIndex0) grid.add(MutableList(8) { "" })
            while (grid[rowIndex0].size <= colIndex0) grid[rowIndex0].add("")
            grid[rowIndex0][colIndex0] = value
        }

        private fun ensureGrid(spreadsheetId: String, tabName: String): MutableList<MutableList<String>> {
            val tabs = sheetsTabs.getOrPut(spreadsheetId) { linkedMapOf() }
            return tabs.getOrPut(tabName) {
                MutableList(60) { MutableList(8) { "" } }
            }
        }

        private fun parseRangeBounds(rangePart: String): List<Int> {
            // Returns [startRow0, endRow0Inclusive, startCol0, endCol0Inclusive]
            val clean = rangePart.substringAfter('!').trim()
            val parts = clean.split(':')
            fun parseCell(ref: String, defaultRowIfEmpty: Int): Pair<Int, Int> {
                val trimmed = ref.trim()
                val colStr = trimmed.takeWhile { it.isLetter() }.uppercase()
                val rowStr = trimmed.dropWhile { it.isLetter() }
                var col = 0
                for (ch in colStr) {
                    col = col * 26 + (ch - 'A' + 1)
                }
                val row = if (rowStr.isEmpty()) defaultRowIfEmpty else ((rowStr.toIntOrNull() ?: 1) - 1)
                return row.coerceAtLeast(0) to (col - 1).coerceAtLeast(0)
            }
            val (r0, c0) = parseCell(parts[0], 0)
            val (r1, c1) = if (parts.size > 1) parseCell(parts[1], Int.MAX_VALUE) else (r0 to c0)
            return listOf(r0, r1, c0, c1)
        }

        private fun sliceGrid(grid: List<List<String>>, range: String): List<List<String>> {
            val bounds = parseRangeBounds(range)
            val r0 = bounds[0]
            val r1 = bounds[1].coerceAtMost(grid.lastIndex)
            val c0 = bounds[2]
            val c1 = bounds[3]
            if (r0 > r1) return emptyList()
            return (r0..r1).map { rIdx ->
                val row = grid[rIdx]
                if (c0 > c1 || c0 >= row.size) emptyList()
                else (c0..c1.coerceAtMost(row.lastIndex)).map { cIdx -> row[cIdx] }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun handle(ex: HttpExchange) {
            val path = ex.requestURI.path
            val rawQuery = ex.requestURI.rawQuery.orEmpty()
            val method = ex.requestMethod
            val reqBody = ex.requestBody.bufferedReader().readText()

            if (path.startsWith("/spreadsheets/d/") && path.endsWith("/export") && method == "GET") {
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                exportAuthHeadersLog.add(auth)
                exportUrlsLog.add("$path?$rawQuery")
                if (rejectExportWith401 || !auth.startsWith("Bearer ")) {
                    val body = "<html><body>Login required</body></html>".toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/html")
                    ex.sendResponseHeaders(401, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                } else {
                    val pdfBytes = "%PDF-1.4\n%RekodNiagaTestPDF\n".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/pdf")
                    ex.sendResponseHeaders(200, pdfBytes.size.toLong())
                    ex.responseBody.use { it.write(pdfBytes) }
                }
                return
            }

            val (status, json) = when {
                path.startsWith("/drive/v3/files") && method == "GET" -> {
                    val qParam = parseQueryParams(rawQuery)["q"]?.firstOrNull().orEmpty()
                    val matched = driveNodes.filter { node ->
                        qParam.contains("name = '${node.name}'") &&
                            qParam.contains("mimeType = '${node.mimeType}'") &&
                            qParam.contains("'${node.parentId}' in parents")
                    }
                    val filesList = matched.map { mapOf("id" to it.id, "name" to it.name) }
                    200 to anyAdapter.toJson(mapOf("files" to filesList))
                }
                path.startsWith("/drive/v3/files") && method == "POST" -> {
                    val reqMap = anyAdapter.fromJson(reqBody) as Map<String, Any?>
                    val name = reqMap["name"].toString()
                    val mime = reqMap["mimeType"].toString()
                    val parent = (reqMap["parents"] as List<*>).first().toString()
                    val newId = "node_${idSeq++}"
                    driveNodes.add(DriveNode(newId, name, mime, parent))
                    if (mime == "application/vnd.google-apps.spreadsheet") {
                        sheetsTabs[newId] = linkedMapOf(
                            "Sheet1" to MutableList(60) { MutableList(8) { "" } }
                        )
                    }
                    200 to anyAdapter.toJson(mapOf("id" to newId))
                }
                path.startsWith("/v4/spreadsheets/") && path.endsWith("/values:batchUpdate") && method == "POST" -> {
                    val sheetId = path.removePrefix("/v4/spreadsheets/").removeSuffix("/values:batchUpdate")
                    val reqMap = anyAdapter.fromJson(reqBody) as Map<String, Any?>
                    val dataList = reqMap["data"] as? List<*> ?: emptyList<Any?>()
                    for (entryObj in dataList) {
                        val entry = entryObj as? Map<*, *> ?: continue
                        val range = entry["range"]?.toString().orEmpty()
                        val valuesList = entry["values"] as? List<*> ?: emptyList<Any?>()
                        val tabName = range.substringBefore('!').removeSurrounding("'")
                        val grid = ensureGrid(sheetId, tabName)
                        val bounds = if (range.contains('!')) parseRangeBounds(range) else listOf(0, 0, 0, 0)
                        val startRow = bounds[0]
                        val startCol = bounds[2]
                        valuesList.forEachIndexed { rOff, rowObj ->
                            val rowList = rowObj as? List<*> ?: return@forEachIndexed
                            val targetR = startRow + rOff
                            while (grid.size <= targetR) grid.add(MutableList(8) { "" })
                            rowList.forEachIndexed { cOff, cell ->
                                val targetC = startCol + cOff
                                while (grid[targetR].size <= targetC) grid[targetR].add("")
                                grid[targetR][targetC] = when (cell) {
                                    null -> ""
                                    is Double -> if (cell % 1.0 == 0.0) cell.toLong().toString() else cell.toString()
                                    else -> cell.toString()
                                }
                            }
                        }
                        writeLog.add("batchValuesUpdate:$range")
                    }
                    200 to "{}"
                }
                path.startsWith("/v4/spreadsheets/") && path.endsWith(":batchUpdate") && method == "POST" -> {
                    val sheetId = path.removePrefix("/v4/spreadsheets/").removeSuffix(":batchUpdate")
                    val tabs = sheetsTabs.getOrPut(sheetId) { linkedMapOf() }
                    val reqMap = anyAdapter.fromJson(reqBody) as Map<String, Any?>
                    val reqs = reqMap["requests"] as? List<*> ?: emptyList<Any?>()
                    for (rObj in reqs) {
                        val r = rObj as? Map<*, *> ?: continue
                        r.keys.forEach { batchUpdateRequestTypes.add(it.toString()) }
                        if (r.containsKey("updateSheetProperties")) {
                            val props = (r["updateSheetProperties"] as Map<*, *>)["properties"] as Map<*, *>
                            val title = props["title"]?.toString()
                            if (!title.isNullOrBlank()) {
                                val firstKey = tabs.keys.firstOrNull()
                                val existing = if (firstKey != null) tabs.remove(firstKey) ?: MutableList(60) { MutableList(8) { "" } } else MutableList(60) { MutableList(8) { "" } }
                                tabs[title] = existing
                                writeLog.add("rename:$title")
                            }
                        } else if (r.containsKey("addSheet")) {
                            val props = (r["addSheet"] as Map<*, *>)["properties"] as Map<*, *>
                            val title = props["title"].toString()
                            tabs.putIfAbsent(title, MutableList(60) { MutableList(8) { "" } })
                            writeLog.add("addSheet:$title")
                        } else if (r.containsKey("addChart")) {
                            chartsAdded.add(r["addChart"] as Map<*, *>)
                        } else if (r.containsKey("addConditionalFormatRule")) {
                            conditionalFormatRulesAdded.add(r["addConditionalFormatRule"] as Map<*, *>)
                        } else if (r.containsKey("repeatCell")) {
                            repeatCellFormats.add(r["repeatCell"] as Map<*, *>)
                        } else if (r.containsKey("updateCells")) {
                            val uc = r["updateCells"] as Map<*, *>
                            val start = uc["start"] as? Map<*, *>
                            val gid = (start?.get("sheetId") as? Number)?.toInt() ?: -1
                            val startRow = (start?.get("rowIndex") as? Number)?.toInt() ?: 0
                            val startCol = (start?.get("columnIndex") as? Number)?.toInt() ?: 0
                            val tabName = tabs.keys.elementAtOrNull(gid)
                            if (tabName != null) {
                                val grid = ensureGrid(sheetId, tabName)
                                val rows = uc["rows"] as? List<*> ?: emptyList<Any?>()
                                rows.forEachIndexed { rOff, rowObj ->
                                    val rowMap = rowObj as? Map<*, *> ?: return@forEachIndexed
                                    val values = rowMap["values"] as? List<*> ?: return@forEachIndexed
                                    val targetR = startRow + rOff
                                    while (grid.size <= targetR) grid.add(MutableList(8) { "" })
                                    values.forEachIndexed { cOff, cellObj ->
                                        val cellMap = cellObj as? Map<*, *> ?: return@forEachIndexed
                                        val uev = cellMap["userEnteredValue"] as? Map<*, *> ?: return@forEachIndexed
                                        val strVal = uev["stringValue"]?.toString() ?: uev["numberValue"]?.toString() ?: ""
                                        val targetC = startCol + cOff
                                        while (grid[targetR].size <= targetC) grid[targetR].add("")
                                        grid[targetR][targetC] = strVal
                                    }
                                }
                            }
                        }
                    }
                    200 to "{}"
                }
                path.startsWith("/v4/spreadsheets/") && path.endsWith("/values:batchGet") && method == "GET" -> {
                    batchGetCalls++
                    val sheetId = path.removePrefix("/v4/spreadsheets/").removeSuffix("/values:batchGet")
                    val tabs = sheetsTabs[sheetId] ?: emptyMap()
                    val ranges = parseQueryParams(rawQuery)["ranges"].orEmpty()
                    val vrList = ranges.map { range ->
                        val tabName = range.substringBefore('!').removeSurrounding("'")
                        val grid = tabs[tabName].orEmpty()
                        val sliced = if (range.contains('!')) sliceGrid(grid, range) else grid
                        mapOf("range" to range, "values" to sliced)
                    }
                    200 to anyAdapter.toJson(mapOf("spreadsheetId" to sheetId, "valueRanges" to vrList))
                }
                path.startsWith("/v4/spreadsheets/") && path.contains("/values/") && path.endsWith(":clear") && method == "POST" -> {
                    val afterValues = path.substringAfter("/values/").removeSuffix(":clear")
                    val decodedRange = URLDecoder.decode(afterValues, "UTF-8")
                    val tabName = decodedRange.substringBefore('!')
                    val sheetId = path.removePrefix("/v4/spreadsheets/").substringBefore("/values/")
                    sheetsTabs[sheetId]?.put(tabName, MutableList(60) { MutableList(8) { "" } })
                    writeLog.add("clear:$tabName")
                    200 to "{}"
                }
                path.startsWith("/v4/spreadsheets/") && path.contains("/values/") && method == "GET" -> {
                    val afterValues = path.substringAfter("/values/")
                    val decodedRange = URLDecoder.decode(afterValues, "UTF-8")
                    val tabName = decodedRange.substringBefore('!').removeSurrounding("'")
                    val sheetId = path.removePrefix("/v4/spreadsheets/").substringBefore("/values/")
                    val grid = sheetsTabs[sheetId]?.get(tabName).orEmpty()
                    val sliced = if (decodedRange.contains('!')) sliceGrid(grid, decodedRange) else grid
                    200 to anyAdapter.toJson(mapOf("range" to decodedRange, "values" to sliced))
                }
                path.startsWith("/v4/spreadsheets/") && path.contains("/values/") && method == "PUT" -> {
                    val afterValues = path.substringAfter("/values/")
                    val decodedRange = URLDecoder.decode(afterValues, "UTF-8")
                    val tabName = decodedRange.substringBefore('!').removeSurrounding("'")
                    val sheetId = path.removePrefix("/v4/spreadsheets/").substringBefore("/values/")
                    val reqMap = anyAdapter.fromJson(reqBody) as Map<String, Any?>
                    val valuesList = reqMap["values"] as? List<*> ?: emptyList<Any?>()
                    val grid = ensureGrid(sheetId, tabName)
                    val bounds = if (decodedRange.contains('!')) parseRangeBounds(decodedRange) else listOf(0, 0, 0, 0)
                    val startRow = bounds[0]
                    val startCol = bounds[2]
                    valuesList.forEachIndexed { rOff, rowObj ->
                        val rowList = rowObj as? List<*> ?: return@forEachIndexed
                        val targetR = startRow + rOff
                        while (grid.size <= targetR) grid.add(MutableList(8) { "" })
                        rowList.forEachIndexed { cOff, cell ->
                            val targetC = startCol + cOff
                            while (grid[targetR].size <= targetC) grid[targetR].add("")
                            grid[targetR][targetC] = when (cell) {
                                null -> ""
                                is Double -> if (cell % 1.0 == 0.0) cell.toLong().toString() else cell.toString()
                                else -> cell.toString()
                            }
                        }
                    }
                    writeLog.add("put:$decodedRange")
                    200 to "{}"
                }
                path.startsWith("/v4/spreadsheets/") && method == "GET" -> {
                    val sheetId = path.removePrefix("/v4/spreadsheets/")
                    val tabs = sheetsTabs[sheetId] ?: linkedMapOf()
                    val sheetsList = tabs.keys.mapIndexed { idx, title ->
                        mapOf("properties" to mapOf("sheetId" to idx, "title" to title))
                    }
                    200 to anyAdapter.toJson(mapOf("sheets" to sheetsList))
                }
                else -> 404 to "{}"
            }

            val bytes = json.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        private fun parseQueryParams(rawQuery: String): Map<String, List<String>> {
            val map = linkedMapOf<String, MutableList<String>>()
            if (rawQuery.isBlank()) return map
            rawQuery.split('&').forEach { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val k = URLDecoder.decode(part.substring(0, eq), "UTF-8")
                    val v = URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                    map.getOrPut(k) { mutableListOf() }.add(v)
                }
            }
            return map
        }
    }

    private class InMemoryFullSalesDao : SalesDao {
        private val sheets = mutableListOf<MonthlySheetEntity>()
        private val categories = mutableListOf<CategoryEntity>()
        private val entries = mutableListOf<DailyEntryEntity>()
        private val summaries = mutableListOf<DailySummaryEntity>()
        private val closings = mutableListOf<PeriodClosingEntity>()
        private var nextCatId = 1
        private var nextEntryId = 1L
        private var nextClosingId = 1L

        override fun observeAllSheets(): Flow<List<MonthlySheetEntity>> = MutableStateFlow(sheets.toList())
        override suspend fun getAllSheetsOnce(): List<MonthlySheetEntity> = sheets.toList()
        override suspend fun getSheetById(sheetId: String): MonthlySheetEntity? = sheets.find { it.sheetId == sheetId }
        override suspend fun insertSheet(sheet: MonthlySheetEntity) {
            sheets.removeAll { it.sheetId == sheet.sheetId }
            sheets.add(sheet)
        }
        override suspend fun updateSheetRemoteMetadata(sheetId: String, isCreated: Boolean, syncedAt: Long, folderId: String, spreadsheetId: String) {
            val idx = sheets.indexOfFirst { it.sheetId == sheetId }
            if (idx >= 0) {
                sheets[idx] = sheets[idx].copy(isCreatedOnRemote = isCreated, lastSyncedAt = syncedAt, driveFolderId = folderId, spreadsheetId = spreadsheetId)
            }
        }
        override suspend fun updateSheetBusinessLink(sheetId: String, rootFolderName: String, sheetFileName: String, spreadsheetId: String, folderId: String, isCreated: Boolean, syncedAt: Long) {
            val idx = sheets.indexOfFirst { it.sheetId == sheetId }
            if (idx >= 0) {
                sheets[idx] = sheets[idx].copy(rootFolderName = rootFolderName, sheetFileName = sheetFileName, spreadsheetId = spreadsheetId, driveFolderId = folderId, isCreatedOnRemote = isCreated, lastSyncedAt = syncedAt)
            }
        }
        override suspend fun updateSheetDailyTarget(sheetId: String, target: Double) {}

        override fun observeActiveCategories(): Flow<List<CategoryEntity>> = MutableStateFlow(categories.filter { it.isActive })
        override fun observeAllCategories(): Flow<List<CategoryEntity>> = MutableStateFlow(categories.toList())
        override suspend fun getActiveCategoriesOnce(): List<CategoryEntity> = categories.filter { it.isActive }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        override suspend fun getAllCategoriesOnce(): List<CategoryEntity> = categories.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        override suspend fun getBelianGoodsCategoriesOnce(): List<CategoryEntity> = categories.filter { it.isBelianGoods }
        override suspend fun clearBelianGoodsExcept(keepCategoryId: Int) {
            categories.forEachIndexed { idx, cat ->
                if (cat.id != keepCategoryId && cat.isBelianGoods) {
                    categories[idx] = cat.copy(isBelianGoods = false)
                }
            }
        }
        override suspend fun getCategoryCount(): Int = categories.size
        override suspend fun insertCategory(category: CategoryEntity): Long {
            val assignedId = if (category.id > 0) category.id else nextCatId++
            nextCatId = maxOf(nextCatId, assignedId + 1)
            categories.removeAll { it.id == assignedId }
            categories.add(category.copy(id = assignedId))
            return assignedId.toLong()
        }
        override suspend fun insertCategories(categories: List<CategoryEntity>) {
            categories.forEach { insertCategory(it) }
        }
        override suspend fun updateCategory(category: CategoryEntity) {
            val idx = categories.indexOfFirst { it.id == category.id }
            if (idx >= 0) categories[idx] = category
        }
        override suspend fun updateCategoryPaidFromCash(categoryId: Int, paidFromCash: Boolean) {
            val idx = categories.indexOfFirst { it.id == categoryId }
            if (idx >= 0) categories[idx] = categories[idx].copy(isPaidFromCash = paidFromCash)
        }
        override suspend fun deleteCategory(categoryId: Int) { categories.removeAll { it.id == categoryId } }

        override fun observeEntriesForDay(sheetId: String, day: Int): Flow<List<DailyEntryEntity>> = MutableStateFlow(entries.filter { it.sheetId == sheetId && it.dayOfMonth == day })
        override suspend fun getEntriesForDayOnce(sheetId: String, day: Int): List<DailyEntryEntity> = entries.filter { it.sheetId == sheetId && it.dayOfMonth == day }
        override fun observeAllEntriesForSheet(sheetId: String): Flow<List<DailyEntryEntity>> = MutableStateFlow(entries.filter { it.sheetId == sheetId })
        override suspend fun getAllEntriesForSheetOnce(sheetId: String): List<DailyEntryEntity> = entries.filter { it.sheetId == sheetId }
        override suspend fun getEntriesForDayRangeOnce(sheetId: String, startDay: Int, endDay: Int): List<DailyEntryEntity> = entries.filter { it.sheetId == sheetId && it.dayOfMonth in startDay..endDay }
        override suspend fun insertDailyEntries(entries: List<DailyEntryEntity>) { entries.forEach { insertDailyEntry(it) } }
        override suspend fun insertDailyEntry(entry: DailyEntryEntity) {
            val id = if (entry.id > 0) entry.id else nextEntryId++
            entries.removeAll { it.sheetId == entry.sheetId && it.dayOfMonth == entry.dayOfMonth && it.categoryId == entry.categoryId }
            entries.add(entry.copy(id = id))
        }
        override suspend fun updateEntryPaidFromCash(sheetId: String, day: Int, categoryId: Int, paidFromCash: Boolean) {}

        override fun observeSummaryForDay(sheetId: String, day: Int): Flow<DailySummaryEntity?> = MutableStateFlow(summaries.find { it.sheetId == sheetId && it.dayOfMonth == day })
        override suspend fun getSummaryForDayOnce(sheetId: String, day: Int): DailySummaryEntity? = summaries.find { it.sheetId == sheetId && it.dayOfMonth == day }
        override fun observeSummariesForSheet(sheetId: String): Flow<List<DailySummaryEntity>> = MutableStateFlow(summaries.filter { it.sheetId == sheetId })
        override suspend fun getSummariesForSheetOnce(sheetId: String): List<DailySummaryEntity> = summaries.filter { it.sheetId == sheetId }
        override suspend fun getUnsyncedSummaries(): List<DailySummaryEntity> = summaries.filter { !it.isSyncedToSheet }
        override suspend fun insertDailySummary(summary: DailySummaryEntity) {
            summaries.removeAll { it.sheetId == summary.sheetId && it.dayOfMonth == summary.dayOfMonth }
            summaries.add(summary)
        }
        override suspend fun markDaySynced(sheetId: String, day: Int, isSynced: Boolean) {
            val idx = summaries.indexOfFirst { it.sheetId == sheetId && it.dayOfMonth == day }
            if (idx >= 0) summaries[idx] = summaries[idx].copy(isSyncedToSheet = isSynced)
        }

        override suspend fun getClosing(sheetId: String, periodType: String, periodKey: String): PeriodClosingEntity? =
            closings.find { it.sheetId == sheetId && it.periodType == periodType && it.periodKey == periodKey }
        override suspend fun upsertClosing(entity: PeriodClosingEntity): Long {
            val idx = closings.indexOfFirst { it.sheetId == entity.sheetId && it.periodType == entity.periodType && it.periodKey == entity.periodKey }
            return if (idx >= 0) {
                val id = if (entity.id != 0L) entity.id else closings[idx].id
                closings[idx] = entity.copy(id = id)
                id
            } else {
                val id = if (entity.id != 0L) entity.id else nextClosingId++
                closings.add(entity.copy(id = id))
                id
            }
        }
        override suspend fun listClosingsByMonth(sheetId: String, monthPrefix: String): List<PeriodClosingEntity> = emptyList()
        override fun observeClosingsByMonth(sheetId: String, monthPrefix: String): Flow<List<PeriodClosingEntity>> = MutableStateFlow(emptyList())
        override fun observeAllActiveClosings(): Flow<List<PeriodClosingEntity>> = MutableStateFlow(emptyList())
        override suspend fun getPreviousClosedClosing(periodType: String, periodStart: String): PeriodClosingEntity? = null

        override suspend fun clearAllPeriodClosings() { closings.clear() }
        override suspend fun deleteEntriesForSheet(sheetId: String) { entries.removeAll { it.sheetId == sheetId } }
        override suspend fun deleteSummariesForSheet(sheetId: String) { summaries.removeAll { it.sheetId == sheetId } }
        override suspend fun clearAllDailyEntries() { entries.clear() }
        override suspend fun clearAllDailySummaries() { summaries.clear() }
        override suspend fun clearAllSheets() { sheets.clear() }
        override suspend fun clearAllCategories() { categories.clear() }
    }
}



