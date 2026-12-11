package com.example.data.repository

import android.annotation.SuppressLint
import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryType
import com.example.data.local.DailyEntryEntity
import com.example.data.local.DailySummaryEntity
import com.example.data.local.MonthlySheetEntity
import com.example.data.local.PeriodClosingEntity
import com.example.data.local.SalesDao
import com.example.data.preferences.UserAppConfig
import com.example.data.remote.AutoGenerateSheetResult
import com.example.data.remote.ButiranRow
import com.example.data.remote.GoogleSheetsSyncService
import com.example.data.remote.ParsedMonthDayRow
import com.example.data.remote.SheetCategoryRow
import com.example.data.remote.SheetSyncResult
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class RestoreFieldMismatch(
    val fieldLabel: String,
    val restoredValue: Double,
    val monthTabValue: Double
)

data class RestoreDayMismatch(
    val dayOfMonth: Int,
    val dateText: String,
    val fieldMismatches: List<RestoreFieldMismatch>
)

data class MonthRestoreResult(
    val restoredDaysCount: Int,
    val mismatches: List<RestoreDayMismatch> = emptyList()
)

data class CashReconciliationMetrics(
    val cashInHand: Double,          // Baki Cash Di Tangan (Input baris CASH)
    val cashLinkedExpenses: Double,  // Jumlah EXPENSE & CAPITAL yang ditandakan Guna Cash
    val totalCashCollection: Double, // Baki Cash Di Tangan + cashLinkedExpenses = Jumlah Kutipan Cash Sebenar
    val nonCashSales: Double,        // Jualan QR / Lain-lain
    val grossSales: Double,          // totalCashCollection + nonCashSales = Jumlah Jualan Kasar Sebenar (TANPA Modal)
    val totalExpenses: Double,       // Jumlah Semua Kos Operasi = costOfSales + overhead (TANPA Modal)
    val netProfit: Double,           // Untung Operasi Harian = grossSales - totalExpenses (TANPA Modal)
    val totalCapital: Double = 0.0,  // Modal / Belian Stok Pukal (HANYA ditolak semasa Closing Mingguan/Bulanan)
    val belianGoods: Double = 0.0,   // Belian barang runcit = jumlah baris EXPENSE dengan isOverhead = false AND isBelianGoods = true
    val costOfSales: Double = 0.0,   // Kos Jualan = jumlah baris EXPENSE dengan isOverhead = false AND isBelianGoods = false
    val overhead: Double = 0.0       // Overhead = jumlah baris EXPENSE dengan isOverhead = true
)

data class PeriodPnl(
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val grossSales: Double,
    val costOfSales: Double,
    val grossProfit: Double,
    val bulkStock: Double,
    val operatingProfit: Double,
    val overhead: Double,
    val netProfit: Double,
    val belianGoods: Double = 0.0
)

data class PostCloseVariance(
    val netProfitDiff: Double,
    val grossSalesDiff: Double,
    val displayDiffAmount: Double
)

@SuppressLint("NewApi")
fun PeriodClosingEntity.toPeriodPnl(): PeriodPnl = PeriodPnl(
    periodStart = LocalDate.parse(periodStart),
    periodEnd = LocalDate.parse(periodEnd),
    grossSales = grossSales,
    costOfSales = costOfSales,
    grossProfit = grossProfit,
    bulkStock = bulkStock,
    operatingProfit = operatingProfit,
    overhead = overhead,
    netProfit = netProfit,
    belianGoods = belianGoods
)

val PeriodClosingEntity.isCurrentlyClosed: Boolean
    get() = reopenedAt == null

class SalesRepository(
    private val salesDao: SalesDao,
    private val syncService: GoogleSheetsSyncService
) {

    val allSheetsFlow: Flow<List<MonthlySheetEntity>> = salesDao.observeAllSheets()
    val activeCategoriesFlow: Flow<List<CategoryEntity>> = salesDao.observeActiveCategories()
    val allCategoriesFlow: Flow<List<CategoryEntity>> = salesDao.observeAllCategories()

    fun observeEntriesForDay(sheetId: String, day: Int): Flow<List<DailyEntryEntity>> =
        salesDao.observeEntriesForDay(sheetId, day)

    fun observeSummaryForDay(sheetId: String, day: Int): Flow<DailySummaryEntity?> =
        salesDao.observeSummaryForDay(sheetId, day)

    fun observeSummariesForSheet(sheetId: String): Flow<List<DailySummaryEntity>> =
        salesDao.observeSummariesForSheet(sheetId)

    fun observeAllEntriesForSheet(sheetId: String): Flow<List<DailyEntryEntity>> =
        salesDao.observeAllEntriesForSheet(sheetId)

    fun observeClosingsByMonth(sheetId: String, monthPrefix: String): Flow<List<PeriodClosingEntity>> =
        salesDao.observeClosingsByMonth(sheetId, monthPrefix)

    val allActiveClosingsFlow: Flow<List<PeriodClosingEntity>> =
        salesDao.observeAllActiveClosings()

    suspend fun getClosing(sheetId: String, periodType: String, periodKey: String): PeriodClosingEntity? =
        salesDao.getClosing(sheetId, periodType, periodKey)

    suspend fun listClosingsByMonth(sheetId: String, monthPrefix: String): List<PeriodClosingEntity> =
        salesDao.listClosingsByMonth(sheetId, monthPrefix)

    @SuppressLint("NewApi")
    suspend fun getPreviousClosedCashCounted(
        periodType: String,
        periodStart: LocalDate
    ): Double = salesDao.getPreviousClosedClosing(periodType, periodStart.toString())?.cashCounted ?: 0.0

    /**
     * Initializes the database on a fresh install with a clean, blank template (all values 0.0,
     * no pre-filled sample records) including the MODAL (CAPITAL) category.
     */
    suspend fun ensureInitialized(defaultSpreadsheetId: String): MonthlySheetEntity {
        val count = salesDao.getCategoryCount()
        if (count == 0) {
            seedDefaultBlankCategories()
        }

        val cal = Calendar.getInstance()
        val currentMonth = cal.get(Calendar.MONTH) + 1 // 1..12
        val currentYear = cal.get(Calendar.YEAR)
        val sheetId = formatSheetId(currentMonth, currentYear)
        val existingSheet = salesDao.getSheetById(sheetId)

        if (existingSheet != null) {
            return existingSheet
        }

        val (_, defaultYearlyFile) = GoogleSheetsSyncService.buildYearlyDriveNames("Bisnes Saya", currentYear)
        val newSheet = MonthlySheetEntity(
            sheetId = sheetId,
            monthNumber = currentMonth,
            year = currentYear,
            displayName = "${getMalayMonthName(currentMonth)} $currentYear",
            rootFolderName = "Bisnes Saya - RekodNiaga",
            yearFolderName = currentYear.toString(),
            sheetFileName = defaultYearlyFile,
            spreadsheetId = defaultSpreadsheetId,
            dailySalesTarget = 350.0,
            isCreatedOnRemote = false,
            lastSyncedAt = null
        )
        salesDao.insertSheet(newSheet)
        return newSheet
    }

    private suspend fun seedDefaultBlankCategories() {
        val defaultCategories = listOf(
            CategoryEntity(
                id = 1,
                name = "CASH",
                categoryType = CategoryType.SALES.name,
                subGroup = "BAKI TUNAI DI TANGAN",
                isPaidFromCash = false,
                isCashBalanceCategory = true,
                sortOrder = 1,
                isActive = true,
                defaultAmount = 0.0
            ),
            CategoryEntity(
                id = 2,
                name = "QR",
                categoryType = CategoryType.SALES.name,
                subGroup = "JUALAN QR / DUITNOW",
                isPaidFromCash = false,
                isCashBalanceCategory = false,
                sortOrder = 2,
                isActive = true,
                defaultAmount = 0.0
            ),
            CategoryEntity(
                id = 3,
                name = "AIS",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "BAHAN MENTAH",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 3,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = false
            ),
            CategoryEntity(
                id = 4,
                name = "GAS",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "UTILITI & BAHAN",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 4,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = false
            ),
            CategoryEntity(
                id = 5,
                name = "GAJI PEKERJA 1",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "GAJI",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 5,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 6,
                name = "GAJI PEKERJA 2",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "GAJI",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 6,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 7,
                name = "BELIAN",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "STOK & BELIAN",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 7,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = false,
                isBelianGoods = true
            ),
            CategoryEntity(
                id = 8,
                name = "BELIAN STOK PUKAL",
                categoryType = CategoryType.CAPITAL.name,
                subGroup = "STOK & BELIAN",
                isPaidFromCash = false,
                isCashBalanceCategory = false,
                sortOrder = 8,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = false
            ),
            CategoryEntity(
                id = 9,
                name = "GAJI HARIAN",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "GAJI",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 9,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = false
            ),
            CategoryEntity(
                id = 10,
                name = "GAJI MINGGUAN",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "GAJI",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 10,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 11,
                name = "SEWA",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "OVERHEAD",
                isPaidFromCash = false,
                isCashBalanceCategory = false,
                sortOrder = 11,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 12,
                name = "ELEKTRIK & AIR",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "OVERHEAD",
                isPaidFromCash = false,
                isCashBalanceCategory = false,
                sortOrder = 12,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 13,
                name = "INTERNET",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "OVERHEAD",
                isPaidFromCash = false,
                isCashBalanceCategory = false,
                sortOrder = 13,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            ),
            CategoryEntity(
                id = 14,
                name = "PEMBUNGKUSAN",
                categoryType = CategoryType.EXPENSE.name,
                subGroup = "OVERHEAD",
                isPaidFromCash = true,
                isCashBalanceCategory = false,
                sortOrder = 14,
                isActive = true,
                defaultAmount = 0.0,
                isOverhead = true
            )
        )
        salesDao.insertCategories(defaultCategories)
    }

    /**
     * Erases all recorded data (daily entries, daily summaries, and monthly sheets)
     * and starts fresh from zero.
     */
    suspend fun resetAllDataToZero(
        defaultSpreadsheetId: String,
        resetCategoriesToDefault: Boolean
    ): MonthlySheetEntity {
        salesDao.eraseAllDataTransaction(includeCategories = resetCategoriesToDefault)
        if (resetCategoriesToDefault) {
            seedDefaultBlankCategories()
        }
        return ensureInitialized(defaultSpreadsheetId)
    }

    suspend fun ensureDayEntriesInitialized(sheetId: String, day: Int): List<DailyEntryEntity> {
        val existing = salesDao.getEntriesForDayOnce(sheetId, day)
        val activeCategories = salesDao.getActiveCategoriesOnce()

        if (existing.size >= activeCategories.size && existing.isNotEmpty()) {
            return existing
        }

        val existingByCatId = existing.associateBy { it.categoryId }
        val merged = activeCategories.map { cat ->
            existingByCatId[cat.id] ?: DailyEntryEntity(
                sheetId = sheetId,
                dayOfMonth = day,
                categoryId = cat.id,
                categoryName = cat.name,
                categoryType = cat.categoryType,
                isPaidFromCash = cat.isPaidFromCash,
                currentData = cat.defaultAmount,
                updateData = cat.defaultAmount
            )
        }
        salesDao.insertDailyEntries(merged)
        return salesDao.getEntriesForDayOnce(sheetId, day)
    }

    /**
     * Creates a new Monthly Sheet locally and ensures the ONE yearly Google Sheet
     * (`<Biz>_RekodNiaga_<Year>`) with 12 month tabs exists on Google Drive.
     */
    suspend fun createOrGetMonthlySheet(
        monthNumber: Int,
        year: Int,
        config: UserAppConfig
    ): Pair<MonthlySheetEntity, SheetSyncResult> {
        val sheetId = formatSheetId(monthNumber, year)
        val existing = salesDao.getSheetById(sheetId)
        val displayName = "${getMalayMonthName(monthNumber)} $year"

        val (rootFolderName, sheetFileName) = GoogleSheetsSyncService.buildYearlyDriveNames(
            config.businessName,
            year
        )
        val allSheets = salesDao.getAllSheetsOnce()
        val sameYearLinked = allSheets.firstOrNull {
            it.year == year && it.spreadsheetId.isNotBlank() && !it.spreadsheetId.startsWith("rn_")
        }
        val configBelongsToOtherYear = config.spreadsheetId.isNotBlank() &&
            allSheets.any { it.year != year && it.spreadsheetId == config.spreadsheetId }
        val resolvedExistingSpreadsheetId = existing?.spreadsheetId?.takeIf { it.isNotBlank() && !it.startsWith("rn_") }
            ?: sameYearLinked?.spreadsheetId
            ?: if (!configBelongsToOtherYear) config.spreadsheetId else ""

        val sheet = existing?.copy(
            rootFolderName = rootFolderName,
            sheetFileName = sheetFileName,
            spreadsheetId = resolvedExistingSpreadsheetId
        ) ?: MonthlySheetEntity(
            sheetId = sheetId,
            monthNumber = monthNumber,
            year = year,
            displayName = displayName,
            rootFolderName = rootFolderName,
            yearFolderName = year.toString(),
            driveFolderId = sameYearLinked?.driveFolderId.orEmpty(),
            sheetFileName = sheetFileName,
            spreadsheetId = resolvedExistingSpreadsheetId,
            dailySalesTarget = 350.0,
            isCreatedOnRemote = false
        )
        salesDao.insertSheet(sheet)

        ensureDayEntriesInitialized(sheetId, 1)
        val syncResult = syncService.createNewMonthlySheetFileOnRemote(
            sheet = sheet,
            oauthAccessToken = config.googleAccessToken,
            appsScriptWebAppUrl = config.appsScriptWebAppUrl,
            businessName = config.businessName
        )

        val finalSheet = if (syncResult is SheetSyncResult.Success) {
            val syncedSpreadsheetId = syncResult.spreadsheetId.ifBlank { sheet.spreadsheetId }
            val syncedFolderId = syncResult.folderId.ifBlank { sheet.driveFolderId }
            val syncedAt = System.currentTimeMillis()
            linkYearlySpreadsheetToYearSheets(
                year = year,
                rootFolderName = rootFolderName,
                sheetFileName = sheetFileName,
                spreadsheetId = syncedSpreadsheetId,
                folderId = syncedFolderId,
                syncedAt = syncedAt
            )
            if (config.googleAccessToken.isNotBlank() && syncedSpreadsheetId.isNotBlank()) {
                syncService.syncCategoriesToGoogleSheet(
                    spreadsheetId = syncedSpreadsheetId,
                    categories = salesDao.getAllCategoriesOnce(),
                    oauthAccessToken = config.googleAccessToken
                )
            }
            salesDao.getSheetById(sheetId) ?: sheet.copy(
                spreadsheetId = syncedSpreadsheetId,
                driveFolderId = syncedFolderId,
                isCreatedOnRemote = true,
                lastSyncedAt = syncedAt
            )
        } else {
            sheet
        }

        return Pair(finalSheet, syncResult)
    }

    /**
     * Generates a real Google Drive Business Folder & Yearly Google Sheet (`<Biz>_RekodNiaga_<Year>`)
     * with 12 month tabs via OAuth (Drive + Sheets API) or Apps Script Web App. Never fabricates fake IDs.
     */
    suspend fun autoGenerateAndLinkBusinessSheet(
        sheet: MonthlySheetEntity,
        businessName: String,
        oauthAccessToken: String,
        appsScriptWebAppUrl: String
    ): AutoGenerateSheetResult {
        val cleanBiz = businessName.trim().ifBlank { "Bisnes Saya" }
        val (rootFolderName, sheetFileName) = GoogleSheetsSyncService.buildYearlyDriveNames(
            cleanBiz,
            sheet.year
        )

        ensureDayEntriesInitialized(sheet.sheetId, 1)
        val result = syncService.autoGenerateBusinessFolderAndSheetTemplate(
            businessName = cleanBiz,
            sheet = sheet,
            oauthAccessToken = oauthAccessToken,
            appsScriptWebAppUrl = appsScriptWebAppUrl
        )

        if (result is AutoGenerateSheetResult.Created) {
            linkYearlySpreadsheetToYearSheets(
                year = sheet.year,
                rootFolderName = rootFolderName,
                sheetFileName = sheetFileName,
                spreadsheetId = result.spreadsheetId,
                folderId = result.folderId,
                syncedAt = System.currentTimeMillis()
            )
            if (oauthAccessToken.isNotBlank() && result.spreadsheetId.isNotBlank()) {
                syncService.syncCategoriesToGoogleSheet(
                    spreadsheetId = result.spreadsheetId,
                    categories = salesDao.getAllCategoriesOnce(),
                    oauthAccessToken = oauthAccessToken
                )
            }
        } else {
            // Update local folder & file naming even in Offline mode without linking any fake spreadsheetId
            salesDao.updateSheetBusinessLink(
                sheetId = sheet.sheetId,
                rootFolderName = rootFolderName,
                sheetFileName = sheetFileName,
                spreadsheetId = sheet.spreadsheetId.takeUnless { it.startsWith("rn_") } ?: "",
                folderId = "",
                isCreated = false,
                syncedAt = System.currentTimeMillis()
            )
        }

        return result
    }

    private suspend fun linkYearlySpreadsheetToYearSheets(
        year: Int,
        rootFolderName: String,
        sheetFileName: String,
        spreadsheetId: String,
        folderId: String,
        syncedAt: Long
    ) {
        val yearSheets = salesDao.getAllSheetsOnce().filter { it.year == year }
        for (item in yearSheets) {
            salesDao.updateSheetBusinessLink(
                sheetId = item.sheetId,
                rootFolderName = rootFolderName,
                sheetFileName = sheetFileName,
                spreadsheetId = spreadsheetId,
                folderId = folderId,
                isCreated = true,
                syncedAt = syncedAt
            )
        }
    }

    suspend fun toggleCategoryPaidFromCash(
        sheetId: String,
        dayOfMonth: Int,
        categoryId: Int,
        paidFromCash: Boolean
    ) {
        ensureDayEntriesInitialized(sheetId, dayOfMonth)
        salesDao.updateEntryPaidFromCash(sheetId, dayOfMonth, categoryId, paidFromCash)
    }

    suspend fun setCategoryPaidFromCashDefault(categoryId: Int, paidFromCash: Boolean) {
        salesDao.updateCategoryPaidFromCash(categoryId, paidFromCash)
    }

    suspend fun updateDailySalesTarget(sheetId: String, newTarget: Double) {
        salesDao.updateSheetDailyTarget(sheetId, newTarget.coerceAtLeast(10.0))
    }

    /**
     * Submits the daily record. Note:
     * - CategoryType.CAPITAL (MODAL) is recorded into `totalCapital` on DailySummaryEntity,
     *   but is EXCLUDED from daily grossSales, daily totalExpenses, and daily netProfit!
     */
    suspend fun submitDailyRecord(
        sheet: MonthlySheetEntity,
        dayOfMonth: Int,
        editedValues: Map<Int, Pair<Double, Double>>,
        paidFromCashMap: Map<Int, Boolean>,
        applyUpdateAsCurrent: Boolean,
        notes: String,
        config: UserAppConfig
    ): SheetSyncResult {
        val activeCategories = salesDao.getActiveCategoriesOnce()
        val existingEntries = salesDao.getEntriesForDayOnce(sheet.sheetId, dayOfMonth)
            .associateBy { it.categoryId }

        val updatedEntries = activeCategories.map { cat ->
            val pair = editedValues[cat.id]
            val prev = existingEntries[cat.id]
            val rawCurrent = pair?.first ?: prev?.currentData ?: cat.defaultAmount
            val rawUpdate = pair?.second ?: prev?.updateData ?: rawCurrent
            val isPaidCash = if (
                cat.categoryType == CategoryType.EXPENSE.name ||
                cat.categoryType == CategoryType.CAPITAL.name
            ) {
                paidFromCashMap[cat.id] ?: prev?.isPaidFromCash ?: cat.isPaidFromCash
            } else {
                false
            }

            val committedCurrent = if (applyUpdateAsCurrent) rawUpdate else rawCurrent
            DailyEntryEntity(
                id = prev?.id ?: 0L,
                sheetId = sheet.sheetId,
                dayOfMonth = dayOfMonth,
                categoryId = cat.id,
                categoryName = cat.name,
                categoryType = cat.categoryType,
                isPaidFromCash = isPaidCash,
                currentData = committedCurrent,
                updateData = rawUpdate,
                updatedAt = System.currentTimeMillis()
            )
        }

        val overheadCategoryIds = activeCategories
            .filter { it.isOverhead }
            .map { it.id }
            .toSet()
        val belianGoodsCategoryIds = activeCategories
            .filter { !it.isOverhead && it.isBelianGoods }
            .map { it.id }
            .toSet()
        val metrics = calculateLinkedMetricsFromEntries(
            entries = updatedEntries,
            useUpdateColumn = false,
            overheadCategoryIds = overheadCategoryIds,
            belianGoodsCategoryIds = belianGoodsCategoryIds
        )

        val summary = DailySummaryEntity(
            sheetId = sheet.sheetId,
            dayOfMonth = dayOfMonth,
            cashInHand = metrics.cashInHand,
            cashLinkedExpenses = metrics.cashLinkedExpenses,
            totalCashCollection = metrics.totalCashCollection,
            nonCashSales = metrics.nonCashSales,
            grossSales = metrics.grossSales,
            totalExpenses = metrics.totalExpenses,
            netProfit = metrics.netProfit,
            totalCapital = metrics.totalCapital,
            statusText = "STATUS: BERJAYA",
            notes = notes.trim(),
            isSyncedToSheet = false,
            lastSubmittedAt = System.currentTimeMillis()
        )

        salesDao.saveDaySubmission(updatedEntries, summary)

        if (!config.autoSyncOnSubmit) {
            return SheetSyncResult.OfflineSaved(
                "STATUS: BERJAYA — Disimpan Offline (${sheet.drivePathDisplay} • Hari $dayOfMonth)"
            )
        }

        val allCategories = salesDao.getAllCategoriesOnce()
        val monthEntries = salesDao.getAllEntriesForSheetOnce(sheet.sheetId)
        val monthSummaries = salesDao.getSummariesForSheetOnce(sheet.sheetId)
        val weeklyRows = buildWeeklySheetRows(
            sheet = sheet,
            entries = monthEntries,
            categories = allCategories,
            summaries = monthSummaries
        )
        val syncRes = syncService.syncDailyRecordToGoogleSheet(
            sheet = sheet,
            fallbackSpreadsheetId = config.spreadsheetId,
            summary = summary,
            entries = updatedEntries,
            oauthAccessToken = config.googleAccessToken,
            appsScriptWebAppUrl = config.appsScriptWebAppUrl,
            businessName = config.businessName,
            categories = allCategories,
            weeklyRows = weeklyRows
        )

        if (syncRes is SheetSyncResult.Success) {
            salesDao.markDaySynced(sheet.sheetId, dayOfMonth, true)
            val (rootFolderName, yearlyFileName) = GoogleSheetsSyncService.buildYearlyDriveNames(
                config.businessName,
                sheet.year
            )
            linkYearlySpreadsheetToYearSheets(
                year = sheet.year,
                rootFolderName = rootFolderName,
                sheetFileName = yearlyFileName,
                spreadsheetId = syncRes.spreadsheetId.ifBlank { sheet.spreadsheetId },
                folderId = syncRes.folderId.ifBlank { sheet.driveFolderId },
                syncedAt = System.currentTimeMillis()
            )
        }

        return syncRes
    }

    suspend fun pullFromGoogleSheet(
        sheet: MonthlySheetEntity,
        spreadsheetId: String,
        oauthAccessToken: String = "",
        dayOfMonth: Int = 1
    ): Result<ParsedMonthDayRow> {
        val targetId = sheet.spreadsheetId.ifBlank { spreadsheetId }
        val dayResult = syncService.fetchLiveMonthDayRow(
            spreadsheetId = targetId,
            monthNumber = sheet.monthNumber,
            year = sheet.year,
            dayOfMonth = dayOfMonth,
            oauthAccessToken = oauthAccessToken
        )

        dayResult.onSuccess { parsedDay ->
            if (salesDao.getCategoryCount() == 0) {
                seedDefaultBlankCategories()
            }
            val allCats = salesDao.getAllCategoriesOnce()
            val (entriesToSave, summary) = buildRestoredDayFromMonthRow(
                sheet = sheet,
                row = parsedDay,
                categories = allCats,
                timestampMs = System.currentTimeMillis()
            )
            salesDao.saveDaySubmission(entriesToSave, summary)
        }

        return dayResult
    }

    /**
     * Job C & Job E:
     * 1. Reads `"Kategori"` and `"Butiran"` (plus `<Bulan>!A1:H57` for closing snapshot & Job E check).
     * 2. Validates `"Butiran"` exists & has rows for this month BEFORE touching local data.
     * 3. Upserts `"Kategori"` rows first (`isBelianGoods`, `isOverhead`, `isPaidFromCash`); only
     *    falls back to name-based guessing when `"Kategori"` is missing or empty.
     * 4. Rebuilds every day's `DailyEntryEntity` rows preserving each row's `Guna Cash` (`isPaidFromCash`)
     *    and recomputes `DailySummaryEntity` through `calculateLinkedMetricsFromEntries`.
     * 5. Compares each day's recomputed aggregates (`Jualan`, `Belian`, `Kos Jualan`, `Overhead`, `Tunai`)
     *    against `<Bulan>!A3:H33` and returns any mismatches without modifying the month tab.
     */
    @SuppressLint("NewApi")
    suspend fun restoreMonthFromSheet(
        sheet: MonthlySheetEntity,
        spreadsheetId: String,
        oauthAccessToken: String = "",
        onProgress: (String) -> Unit = {}
    ): Result<MonthRestoreResult> {
        val targetId = sheet.spreadsheetId.ifBlank { spreadsheetId }
        val payload = syncService.fetchDetailedMonthRestorePayload(
            spreadsheetId = targetId,
            monthNumber = sheet.monthNumber,
            year = sheet.year,
            oauthAccessToken = oauthAccessToken
        ).getOrElse { return Result.failure(it) }

        if (!payload.butiranTabFound) {
            return Result.failure(
                IllegalStateException(
                    "Tab 'Butiran' tidak ditemui dalam Google Sheet. Sila jalankan 'Tulis Semula Butiran' dari peranti asal dahulu. Data tempatan tidak diubah."
                )
            )
        }
        if (payload.butiranTotalRowsInTab == 0 || payload.butiranRowsForMonth.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Tiada rekod ditemui dalam tab 'Butiran' untuk bulan ${payload.monthTabName} ${sheet.year}. Data tempatan tidak diubah."
                )
            )
        }

        val hasKategoriFromSheet = payload.kategoriTabFound && payload.categories.isNotEmpty()
        if (hasKategoriFromSheet) {
            upsertCategoriesFromSheet(payload.categories)
        } else if (salesDao.getCategoryCount() == 0) {
            seedDefaultBlankCategories()
        }

        var allCats = salesDao.getAllCategoriesOnce()
        val catsByUpperName = allCats.associateBy { it.name.trim().uppercase(Locale.ROOT) }.toMutableMap()

        // Ensure any category appearing in Butiran has a local CategoryEntity
        for (bRow in payload.butiranRowsForMonth) {
            val upper = bRow.categoryName.trim().uppercase(Locale.ROOT)
            if (upper.isNotBlank() && !catsByUpperName.containsKey(upper)) {
                val catType = when (bRow.categoryType) {
                    CategoryType.SALES.name, CategoryType.EXPENSE.name, CategoryType.CAPITAL.name -> bRow.categoryType
                    else -> CategoryType.EXPENSE.name
                }
                val guessedOverhead = if (!hasKategoriFromSheet) {
                    guessOverheadFromName(upper, catType)
                } else {
                    false
                }
                val guessedBelian = if (!hasKategoriFromSheet && !guessedOverhead) {
                    guessBelianFromName(upper, catType)
                } else {
                    false
                }
                val newCat = CategoryEntity(
                    name = upper,
                    categoryType = catType,
                    subGroup = when (catType) {
                        CategoryType.SALES.name -> "JUALAN"
                        CategoryType.CAPITAL.name -> "STOK & BELIAN"
                        else -> if (guessedOverhead) "OVERHEAD" else "KOS OPERASI"
                    },
                    isPaidFromCash = bRow.isPaidFromCash,
                    isCashBalanceCategory = catType == CategoryType.SALES.name &&
                        (upper == "CASH" || upper.contains("BAKI CASH")),
                    sortOrder = catsByUpperName.size + 1,
                    isActive = true,
                    defaultAmount = 0.0,
                    isOverhead = guessedOverhead,
                    isBelianGoods = guessedBelian
                )
                val insertedId = salesDao.insertCategory(newCat).toInt()
                val savedCat = newCat.copy(id = insertedId)
                catsByUpperName[upper] = savedCat
            }
        }
        allCats = salesDao.getAllCategoriesOnce()

        val overheadCategoryIds = allCats.filter { it.isOverhead }.map { it.id }.toSet()
        val belianGoodsCategoryIds = allCats.filter { !it.isOverhead && it.isBelianGoods }.map { it.id }.toSet()
        val monthRowsByDay = payload.monthDayRows.associateBy { it.dayOfMonth }

        // Group Butiran rows by day of month ascending
        val groupedByDay = payload.butiranRowsForMonth
            .groupBy { it.dayOfMonth }
            .toSortedMap()

        // Replace month records cleanly ONLY after Butiran payload has been validated
        salesDao.deleteEntriesForSheet(sheet.sheetId)
        salesDao.deleteSummariesForSheet(sheet.sheetId)

        val totalDays = groupedByDay.size
        var restoredCount = 0
        val restoredAt = System.currentTimeMillis()
        val mismatches = mutableListOf<RestoreDayMismatch>()

        for ((index, entryPair) in groupedByDay.entries.withIndex()) {
            val dayOfMonth = entryPair.key
            val rawRowsForDay = entryPair.value
            onProgress("Memulihkan hari ${index + 1} daripada $totalDays")

            val dedupedByCatName = linkedMapOf<String, ButiranRow>()
            rawRowsForDay.forEach { row ->
                dedupedByCatName[row.categoryName.trim().uppercase(Locale.ROOT)] = row
            }

            val entriesForDay = mutableListOf<DailyEntryEntity>()
            val seenCategoryIds = mutableSetOf<Int>()

            dedupedByCatName.forEach { (upperName, bRow) ->
                val cat = catsByUpperName[upperName] ?: return@forEach
                seenCategoryIds.add(cat.id)
                entriesForDay.add(
                    DailyEntryEntity(
                        sheetId = sheet.sheetId,
                        dayOfMonth = dayOfMonth,
                        categoryId = cat.id,
                        categoryName = cat.name,
                        categoryType = cat.categoryType,
                        // CRITICAL: always preserve Guna Cash from the Butiran row itself, never category default
                        isPaidFromCash = bRow.isPaidFromCash,
                        currentData = bRow.currentData,
                        updateData = bRow.updateData,
                        updatedAt = restoredAt
                    )
                )
            }

            // Fill remaining active categories with 0.0 so the day editor stays complete
            allCats.filter { it.isActive && !seenCategoryIds.contains(it.id) }.forEach { cat ->
                entriesForDay.add(
                    DailyEntryEntity(
                        sheetId = sheet.sheetId,
                        dayOfMonth = dayOfMonth,
                        categoryId = cat.id,
                        categoryName = cat.name,
                        categoryType = cat.categoryType,
                        isPaidFromCash = cat.isPaidFromCash,
                        currentData = 0.0,
                        updateData = 0.0,
                        updatedAt = restoredAt
                    )
                )
            }

            val metrics = calculateLinkedMetricsFromEntries(
                entries = entriesForDay,
                useUpdateColumn = false,
                overheadCategoryIds = overheadCategoryIds,
                belianGoodsCategoryIds = belianGoodsCategoryIds
            )
            val monthRow = monthRowsByDay[dayOfMonth]
            val summary = DailySummaryEntity(
                sheetId = sheet.sheetId,
                dayOfMonth = dayOfMonth,
                cashInHand = metrics.cashInHand,
                cashLinkedExpenses = metrics.cashLinkedExpenses,
                totalCashCollection = metrics.totalCashCollection,
                nonCashSales = metrics.nonCashSales,
                grossSales = metrics.grossSales,
                totalExpenses = metrics.totalExpenses,
                netProfit = metrics.netProfit,
                totalCapital = metrics.totalCapital,
                statusText = "STATUS: BERJAYA",
                notes = monthRow?.notes.orEmpty(),
                isSyncedToSheet = true,
                lastSubmittedAt = restoredAt
            )
            salesDao.saveDaySubmission(entriesForDay, summary)
            restoredCount++

            // Job E: Compare recomputed aggregates against month tab row (<Bulan>!A3:H33)
            val dateText = rawRowsForDay.firstOrNull()?.dateText
                ?: GoogleSheetsSyncService.formatButiranDate(sheet.year, sheet.monthNumber, dayOfMonth)
            val fieldDiffs = compareAggregatesAgainstMonthRow(
                grossSales = metrics.grossSales,
                belianGoods = metrics.belianGoods,
                costOfSales = metrics.costOfSales,
                overhead = metrics.overhead,
                cashInHand = metrics.cashInHand,
                monthRow = monthRow
            )
            if (fieldDiffs.isNotEmpty()) {
                mismatches.add(
                    RestoreDayMismatch(
                        dayOfMonth = dayOfMonth,
                        dateText = dateText,
                        fieldMismatches = fieldDiffs
                    )
                )
            }
        }

        // Also flag any non-zero day row on the month tab that was missing from Butiran
        val extraMonthDays = (monthRowsByDay.keys - groupedByDay.keys).sorted()
        for (extraDay in extraMonthDays) {
            val monthRow = monthRowsByDay[extraDay] ?: continue
            val fieldDiffs = compareAggregatesAgainstMonthRow(
                grossSales = 0.0,
                belianGoods = 0.0,
                costOfSales = 0.0,
                overhead = 0.0,
                cashInHand = 0.0,
                monthRow = monthRow
            )
            if (fieldDiffs.isNotEmpty()) {
                mismatches.add(
                    RestoreDayMismatch(
                        dayOfMonth = extraDay,
                        dateText = GoogleSheetsSyncService.formatButiranDate(sheet.year, sheet.monthNumber, extraDay),
                        fieldMismatches = fieldDiffs
                    )
                )
            }
        }

        // Restore frozen monthly closing snapshot from rows 37..48 if present
        payload.closingBlock?.let { cb ->
            val monthStart = LocalDate.of(sheet.year, sheet.monthNumber.coerceIn(1, 12), 1)
            val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())
            val monthKey = formatMonthKey(sheet.year, sheet.monthNumber)
            val existingClosing = salesDao.getClosing(sheet.sheetId, PERIOD_TYPE_MONTH, monthKey)
            val cashExpected = cb.cashOpening + cb.dailyCashBalance - cb.cashWithdrawn
            val closingEntity = PeriodClosingEntity(
                id = existingClosing?.id ?: 0L,
                sheetId = sheet.sheetId,
                periodType = PERIOD_TYPE_MONTH,
                periodKey = monthKey,
                periodStart = monthStart.toString(),
                periodEnd = monthEnd.toString(),
                grossSales = cb.grossSales,
                belianGoods = cb.belianGoods,
                costOfSales = cb.costOfSales,
                grossProfit = cb.grossSales - cb.belianGoods - cb.costOfSales,
                bulkStock = cb.bulkStock,
                operatingProfit = cb.grossSales - cb.belianGoods - cb.costOfSales - cb.bulkStock,
                overhead = cb.overhead,
                netProfit = cb.netProfit,
                cashOpening = cb.cashOpening,
                cashWithdrawn = cb.cashWithdrawn,
                cashExpected = cashExpected,
                cashCounted = cb.cashCounted,
                cashVariance = cb.cashVariance,
                notes = existingClosing?.notes.orEmpty(),
                closedAt = cb.closedAt,
                reopenedAt = null
            )
            salesDao.upsertClosing(closingEntity)
        }

        salesDao.updateSheetRemoteMetadata(
            sheetId = sheet.sheetId,
            isCreated = true,
            syncedAt = restoredAt,
            folderId = sheet.driveFolderId,
            spreadsheetId = targetId
        )

        return Result.success(
            MonthRestoreResult(
                restoredDaysCount = restoredCount,
                mismatches = mismatches.sortedBy { it.dayOfMonth }
            )
        )
    }

    /**
     * Job D: Reads every local daily entry for [year] and upserts them into `"Butiran"`
     * using `(Tarikh, Kategori)` without touching any of the 12 month tabs.
     */
    suspend fun backfillButiranForYear(
        year: Int,
        fallbackSpreadsheetId: String,
        oauthAccessToken: String,
        onProgress: (String) -> Unit = {}
    ): Result<Int> {
        val yearSheets = salesDao.getAllSheetsOnce()
            .filter { it.year == year }
            .sortedBy { it.monthNumber }
        val targetSpreadsheetId = yearSheets
            .map { it.spreadsheetId }
            .firstOrNull { it.isNotBlank() && !it.startsWith("rn_") }
            ?: fallbackSpreadsheetId

        val dayBatches = mutableListOf<List<ButiranRow>>()
        for (sheet in yearSheets) {
            val entries = salesDao.getAllEntriesForSheetOnce(sheet.sheetId)
            val summaries = salesDao.getSummariesForSheetOnce(sheet.sheetId)
            val recordedDays = (
                summaries.map { it.dayOfMonth } +
                    entries.filter { it.currentData != 0.0 || it.updateData != 0.0 }.map { it.dayOfMonth }
                ).toSortedSet()

            val entriesByDay = entries.groupBy { it.dayOfMonth }
            for (day in recordedDays) {
                val dayEntries = entriesByDay[day].orEmpty()
                if (dayEntries.isNotEmpty()) {
                    dayBatches.add(
                        GoogleSheetsSyncService.buildButiranRowsForDay(
                            year = sheet.year,
                            monthNumber = sheet.monthNumber,
                            dayOfMonth = day,
                            entries = dayEntries
                        )
                    )
                }
            }
        }

        if (dayBatches.isEmpty()) {
            return Result.failure(
                IllegalStateException("Tiada rekod harian tempatan ditemui untuk tahun $year.")
            )
        }

        val allCats = salesDao.getAllCategoriesOnce()
        return syncService.backfillButiranToGoogleSheet(
            spreadsheetId = targetSpreadsheetId,
            year = year,
            dayBatches = dayBatches,
            categories = allCats,
            oauthAccessToken = oauthAccessToken,
            onProgress = onProgress
        )
    }

    private suspend fun upsertCategoriesFromSheet(sheetCategories: List<SheetCategoryRow>) {
        val existingCats = salesDao.getAllCategoriesOnce()
        val existingByUpper = existingCats.associateBy { it.name.trim().uppercase(Locale.ROOT) }
        val belianNameInSheet = sheetCategories.firstOrNull {
            it.categoryType == CategoryType.EXPENSE.name && !it.isOverhead && it.isBelianGoods
        }?.name?.trim()?.uppercase(Locale.ROOT)

        // Ensure Belian flag from Kategori tab is the sole source of truth
        if (belianNameInSheet != null) {
            existingCats.filter { it.isBelianGoods && !it.name.trim().equals(belianNameInSheet, ignoreCase = true) }
                .forEach { oldBelian ->
                    salesDao.updateCategory(oldBelian.copy(isBelianGoods = false))
                }
        } else {
            existingCats.filter { it.isBelianGoods }.forEach { oldBelian ->
                salesDao.updateCategory(oldBelian.copy(isBelianGoods = false))
            }
        }

        for (sheetCat in sheetCategories) {
            val cleanName = sheetCat.name.trim()
            val upper = cleanName.uppercase(Locale.ROOT)
            val isExpense = sheetCat.categoryType == CategoryType.EXPENSE.name
            val effectiveOverhead = isExpense && sheetCat.isOverhead
            val effectiveBelian = isExpense && !effectiveOverhead && (upper == belianNameInSheet)
            val isCashBalance = sheetCat.categoryType == CategoryType.SALES.name &&
                (upper == "CASH" || upper.contains("BAKI CASH"))
            val existing = existingByUpper[upper]

            if (existing != null) {
                salesDao.updateCategory(
                    existing.copy(
                        name = cleanName,
                        categoryType = sheetCat.categoryType,
                        subGroup = sheetCat.subGroup,
                        isPaidFromCash = sheetCat.isPaidFromCash,
                        isCashBalanceCategory = isCashBalance,
                        sortOrder = sheetCat.sortOrder,
                        isActive = sheetCat.isActive,
                        defaultAmount = sheetCat.defaultAmount,
                        isOverhead = effectiveOverhead,
                        isBelianGoods = effectiveBelian
                    )
                )
            } else {
                salesDao.insertCategory(
                    CategoryEntity(
                        name = cleanName,
                        categoryType = sheetCat.categoryType,
                        subGroup = sheetCat.subGroup,
                        isPaidFromCash = sheetCat.isPaidFromCash,
                        isCashBalanceCategory = isCashBalance,
                        sortOrder = sheetCat.sortOrder,
                        isActive = sheetCat.isActive,
                        defaultAmount = sheetCat.defaultAmount,
                        isOverhead = effectiveOverhead,
                        isBelianGoods = effectiveBelian
                    )
                )
            }
        }
    }

    private fun compareAggregatesAgainstMonthRow(
        grossSales: Double,
        belianGoods: Double,
        costOfSales: Double,
        overhead: Double,
        cashInHand: Double,
        monthRow: ParsedMonthDayRow?
    ): List<RestoreFieldMismatch> {
        val tabSales = monthRow?.grossSales ?: 0.0
        val tabBelian = monthRow?.belianGoods ?: 0.0
        val tabCost = monthRow?.costOfSales ?: 0.0
        val tabOverhead = monthRow?.overhead ?: 0.0
        val tabCash = monthRow?.cashInHand ?: 0.0

        val diffs = mutableListOf<RestoreFieldMismatch>()
        if (abs(grossSales - tabSales) > 0.009) {
            diffs.add(RestoreFieldMismatch("Jualan", grossSales, tabSales))
        }
        if (abs(belianGoods - tabBelian) > 0.009) {
            diffs.add(RestoreFieldMismatch("Belian", belianGoods, tabBelian))
        }
        if (abs(costOfSales - tabCost) > 0.009) {
            diffs.add(RestoreFieldMismatch("Kos Jualan", costOfSales, tabCost))
        }
        if (abs(overhead - tabOverhead) > 0.009) {
            diffs.add(RestoreFieldMismatch("Overhead", overhead, tabOverhead))
        }
        if (abs(cashInHand - tabCash) > 0.009) {
            diffs.add(RestoreFieldMismatch("Tunai", cashInHand, tabCash))
        }
        return diffs
    }

    private fun guessOverheadFromName(upperName: String, categoryType: String): Boolean {
        if (categoryType != CategoryType.EXPENSE.name) return false
        if (upperName.contains("GAJI HARIAN")) return false
        return upperName.contains("GAJI") ||
            upperName.contains("SEWA") ||
            upperName.contains("ELEKTRIK") ||
            upperName.contains("AIR") ||
            upperName.contains("INTERNET") ||
            upperName.contains("PEMBUNGKUSAN") ||
            upperName.contains("KOMISYEN") ||
            upperName.contains("OVERHEAD")
    }

    private fun guessBelianFromName(upperName: String, categoryType: String): Boolean {
        return categoryType == CategoryType.EXPENSE.name && upperName == "BELIAN"
    }

    private fun buildRestoredDayFromMonthRow(
        sheet: MonthlySheetEntity,
        row: ParsedMonthDayRow,
        categories: List<CategoryEntity>,
        timestampMs: Long
    ): Pair<List<DailyEntryEntity>, DailySummaryEntity> {
        val cashCat = categories.find {
            it.categoryType == CategoryType.SALES.name &&
                (it.isCashBalanceCategory || it.name.equals("CASH", ignoreCase = true))
        }
        val nonCashCat = categories.find {
            it.categoryType == CategoryType.SALES.name && it.id != cashCat?.id
        }
        val belianExpenseCat = categories.find {
            it.categoryType == CategoryType.EXPENSE.name && !it.isOverhead && it.isBelianGoods
        }
        val costExpenseCat = categories.find {
            it.categoryType == CategoryType.EXPENSE.name && !it.isOverhead && !it.isBelianGoods
        }
        val overheadExpenseCat = categories.find {
            it.categoryType == CategoryType.EXPENSE.name && it.isOverhead
        }

        val nonCashAmount = (row.grossSales - row.cashInHand).coerceAtLeast(0.0)
        val entries = mutableListOf<DailyEntryEntity>()

        categories.filter { it.isActive }.forEach { cat ->
            val value = when (cat.id) {
                cashCat?.id -> row.cashInHand
                nonCashCat?.id -> nonCashAmount
                belianExpenseCat?.id -> row.belianGoods
                costExpenseCat?.id -> row.costOfSales
                overheadExpenseCat?.id -> row.overhead
                else -> 0.0
            }
            entries.add(
                DailyEntryEntity(
                    sheetId = sheet.sheetId,
                    dayOfMonth = row.dayOfMonth,
                    categoryId = cat.id,
                    categoryName = cat.name,
                    categoryType = cat.categoryType,
                    isPaidFromCash = false,
                    currentData = value,
                    updateData = value,
                    updatedAt = timestampMs
                )
            )
        }

        val overheadCategoryIds = categories.filter { it.isOverhead }.map { it.id }.toSet()
        val belianGoodsCategoryIds = categories.filter { !it.isOverhead && it.isBelianGoods }.map { it.id }.toSet()
        val metrics = calculateLinkedMetricsFromEntries(
            entries = entries,
            useUpdateColumn = false,
            overheadCategoryIds = overheadCategoryIds,
            belianGoodsCategoryIds = belianGoodsCategoryIds
        )
        val summary = DailySummaryEntity(
            sheetId = sheet.sheetId,
            dayOfMonth = row.dayOfMonth,
            cashInHand = metrics.cashInHand,
            cashLinkedExpenses = metrics.cashLinkedExpenses,
            totalCashCollection = metrics.totalCashCollection,
            nonCashSales = metrics.nonCashSales,
            grossSales = row.grossSales,
            totalExpenses = row.belianGoods + row.costOfSales + row.overhead,
            netProfit = row.grossSales - (row.belianGoods + row.costOfSales + row.overhead),
            totalCapital = 0.0,
            statusText = "STATUS: BERJAYA",
            notes = row.notes,
            isSyncedToSheet = true,
            lastSubmittedAt = timestampMs
        )
        return entries to summary
    }

    suspend fun exportMonthSheetToPdfBytes(
        sheet: MonthlySheetEntity,
        fallbackSpreadsheetId: String,
        oauthAccessToken: String
    ): Result<ByteArray> {
        val targetId = sheet.spreadsheetId.ifBlank { fallbackSpreadsheetId }
        return syncService.exportMonthSheetToPdfBytes(
            spreadsheetId = targetId,
            monthNumber = sheet.monthNumber,
            oauthAccessToken = oauthAccessToken
        )
    }

    suspend fun addCustomCategory(
        name: String,
        categoryType: CategoryType,
        subGroup: String,
        defaultAmount: Double,
        isPaidFromCash: Boolean,
        isOverhead: Boolean = false,
        isBelianGoods: Boolean = false,
        config: UserAppConfig? = null
    ): List<String> {
        val currentCats = salesDao.getActiveCategoriesOnce()
        val cleanName = name.trim().uppercase(Locale.getDefault())
        val effectiveOverhead = categoryType == CategoryType.EXPENSE && isOverhead
        val effectiveBelianGoods = categoryType == CategoryType.EXPENSE && !effectiveOverhead && isBelianGoods
        val previousBelianNames = if (effectiveBelianGoods) {
            salesDao.getBelianGoodsCategoriesOnce().map { it.name }
        } else {
            emptyList()
        }
        val newCat = CategoryEntity(
            name = cleanName,
            categoryType = categoryType.name,
            subGroup = subGroup.trim().uppercase(Locale.getDefault()).ifBlank {
                when (categoryType) {
                    CategoryType.SALES -> "JUALAN"
                    CategoryType.EXPENSE -> "KOS OPERASI"
                    CategoryType.CAPITAL -> "STOK & BELIAN"
                }
            },
            isPaidFromCash = if (categoryType == CategoryType.EXPENSE || categoryType == CategoryType.CAPITAL) {
                isPaidFromCash
            } else {
                false
            },
            isCashBalanceCategory = categoryType == CategoryType.SALES &&
                (cleanName == "CASH" || cleanName.contains("BAKI CASH")),
            sortOrder = currentCats.size + 1,
            isActive = true,
            defaultAmount = defaultAmount,
            isOverhead = effectiveOverhead,
            isBelianGoods = effectiveBelianGoods
        )
        val insertedId = salesDao.insertCategory(newCat).toInt()
        if (effectiveBelianGoods) {
            salesDao.clearBelianGoodsExcept(insertedId)
        }
        syncCategoriesBestEffort(config)
        return previousBelianNames
    }

    suspend fun updateCategory(
        category: CategoryEntity,
        config: UserAppConfig? = null
    ): List<String> {
        val isExpense = category.categoryType == CategoryType.EXPENSE.name
        val effectiveOverhead = isExpense && category.isOverhead
        val effectiveBelianGoods = isExpense && !effectiveOverhead && category.isBelianGoods
        val sanitized = category.copy(
            isOverhead = effectiveOverhead,
            isBelianGoods = effectiveBelianGoods
        )
        val previousBelianNames = if (effectiveBelianGoods) {
            salesDao.getBelianGoodsCategoriesOnce()
                .filter { it.id != sanitized.id }
                .map { it.name }
        } else {
            emptyList()
        }
        if (effectiveBelianGoods) {
            salesDao.clearBelianGoodsExcept(sanitized.id)
        }
        salesDao.updateCategory(sanitized)
        syncCategoriesBestEffort(config)
        return previousBelianNames
    }

    suspend fun deleteCategory(
        categoryId: Int,
        config: UserAppConfig? = null
    ) {
        salesDao.deleteCategory(categoryId)
        syncCategoriesBestEffort(config)
    }

    private suspend fun syncCategoriesBestEffort(config: UserAppConfig?) {
        if (config == null || config.googleAccessToken.isBlank()) return
        val spreadsheetId = config.spreadsheetId.takeIf { it.isNotBlank() && !it.startsWith("rn_") }
            ?: salesDao.getAllSheetsOnce()
                .map { it.spreadsheetId }
                .firstOrNull { it.isNotBlank() && !it.startsWith("rn_") }
            ?: return
        syncService.syncCategoriesToGoogleSheet(
            spreadsheetId = spreadsheetId,
            categories = salesDao.getAllCategoriesOnce(),
            oauthAccessToken = config.googleAccessToken
        )
    }

    @SuppressLint("NewApi")
    suspend fun calculatePeriodPnl(
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): PeriodPnl {
        if (periodEnd.isBefore(periodStart)) {
            return PeriodPnl(
                periodStart = periodStart,
                periodEnd = periodEnd,
                grossSales = 0.0,
                costOfSales = 0.0,
                grossProfit = 0.0,
                bulkStock = 0.0,
                operatingProfit = 0.0,
                overhead = 0.0,
                netProfit = 0.0
            )
        }

        val allSheets = salesDao.getAllSheetsOnce()
        val sheetsById = allSheets.associateBy { it.sheetId }
        val allCategories = salesDao.getAllCategoriesOnce()

        val startMonth = periodStart.withDayOfMonth(1)
        val endMonth = periodEnd.withDayOfMonth(1)
        val candidateSheetIds = linkedSetOf<String>()
        var cursor = startMonth
        while (!cursor.isAfter(endMonth)) {
            val matching = allSheets.filter { it.year == cursor.year && it.monthNumber == cursor.monthValue }
            if (matching.isNotEmpty()) {
                matching.forEach { candidateSheetIds.add(it.sheetId) }
            } else {
                candidateSheetIds.add(formatSheetId(cursor.monthValue, cursor.year))
            }
            cursor = cursor.plusMonths(1)
        }

        val entries = mutableListOf<DailyEntryEntity>()
        val recordedDaysBySheet = mutableMapOf<String, Set<Int>>()
        for (sheetId in candidateSheetIds) {
            val sheet = sheetsById[sheetId]
            val monthStart = if (sheet != null) {
                LocalDate.of(sheet.year, sheet.monthNumber, 1)
            } else {
                parseSheetYearMonth(sheetId)
            }
            val startDay = if (monthStart != null && monthStart == startMonth) periodStart.dayOfMonth else 1
            val endDay = if (monthStart != null && monthStart == endMonth) {
                periodEnd.dayOfMonth
            } else {
                monthStart?.lengthOfMonth() ?: 31
            }
            entries.addAll(salesDao.getEntriesForDayRangeOnce(sheetId, startDay, endDay))
            val summaries = salesDao.getSummariesForSheetOnce(sheetId)
            recordedDaysBySheet[sheetId] = summaries
                .filter { it.dayOfMonth in startDay..endDay }
                .map { it.dayOfMonth }
                .toSet()
        }

        return Companion.calculatePeriodPnl(
            periodStart = periodStart,
            periodEnd = periodEnd,
            entries = entries,
            categories = allCategories,
            sheetsById = sheetsById,
            recordedDaysBySheet = recordedDaysBySheet
        )
    }

    @SuppressLint("NewApi")
    suspend fun closePeriod(
        sheetId: String,
        periodType: String,
        periodKey: String,
        periodStart: LocalDate,
        periodEnd: LocalDate,
        cashOpening: Double,
        cashWithdrawn: Double,
        cashCounted: Double,
        notes: String = "",
        config: UserAppConfig? = null
    ): PeriodClosingEntity {
        val pnl = calculatePeriodPnl(periodStart, periodEnd)
        val periodCashInHand = calculatePeriodCashInHandForRange(periodStart, periodEnd)
        val cashExpected = cashOpening + periodCashInHand - cashWithdrawn
        val cashVariance = cashCounted - cashExpected
        val existing = salesDao.getClosing(sheetId, periodType, periodKey)

        val entity = PeriodClosingEntity(
            id = existing?.id ?: 0L,
            sheetId = sheetId,
            periodType = periodType,
            periodKey = periodKey,
            periodStart = periodStart.toString(),
            periodEnd = periodEnd.toString(),
            grossSales = pnl.grossSales,
            belianGoods = pnl.belianGoods,
            costOfSales = pnl.costOfSales,
            grossProfit = pnl.grossProfit,
            bulkStock = pnl.bulkStock,
            operatingProfit = pnl.operatingProfit,
            overhead = pnl.overhead,
            netProfit = pnl.netProfit,
            cashOpening = cashOpening,
            cashWithdrawn = cashWithdrawn,
            cashExpected = cashExpected,
            cashCounted = cashCounted,
            cashVariance = cashVariance,
            notes = notes.trim(),
            closedAt = currentClosingTimestamp(),
            reopenedAt = null
        )
        val insertedId = salesDao.upsertClosing(entity)
        val saved = if (entity.id == 0L) entity.copy(id = insertedId) else entity

        if (periodType == PERIOD_TYPE_MONTH && config != null && config.hasRemoteWriteBridge) {
            val sheet = salesDao.getSheetById(sheetId)
            if (sheet != null) {
                val allCategories = salesDao.getAllCategoriesOnce()
                val monthEntries = salesDao.getAllEntriesForSheetOnce(sheet.sheetId)
                val monthSummaries = salesDao.getSummariesForSheetOnce(sheet.sheetId)
                val weeklyRows = buildWeeklySheetRows(
                    sheet = sheet,
                    entries = monthEntries,
                    categories = allCategories,
                    summaries = monthSummaries
                )
                val syncRes = syncService.syncMonthClosingToGoogleSheet(
                    sheet = sheet,
                    fallbackSpreadsheetId = config.spreadsheetId,
                    closing = saved,
                    businessName = config.businessName,
                    oauthAccessToken = config.googleAccessToken,
                    appsScriptWebAppUrl = config.appsScriptWebAppUrl,
                    weeklyRows = weeklyRows
                )
                if (syncRes is SheetSyncResult.Success) {
                    val (rootFolderName, yearlyFileName) = GoogleSheetsSyncService.buildYearlyDriveNames(
                        config.businessName,
                        sheet.year
                    )
                    linkYearlySpreadsheetToYearSheets(
                        year = sheet.year,
                        rootFolderName = rootFolderName,
                        sheetFileName = yearlyFileName,
                        spreadsheetId = syncRes.spreadsheetId.ifBlank { sheet.spreadsheetId },
                        folderId = syncRes.folderId.ifBlank { sheet.driveFolderId },
                        syncedAt = System.currentTimeMillis()
                    )
                }
            }
        }

        return saved
    }

    suspend fun reopenPeriod(
        sheetId: String,
        periodType: String,
        periodKey: String
    ): PeriodClosingEntity? {
        val existing = salesDao.getClosing(sheetId, periodType, periodKey) ?: return null
        val updated = existing.copy(reopenedAt = currentClosingTimestamp())
        salesDao.upsertClosing(updated)
        return updated
    }

    @SuppressLint("NewApi")
    private suspend fun calculatePeriodCashInHandForRange(
        periodStart: LocalDate,
        periodEnd: LocalDate
    ): Double {
        if (periodEnd.isBefore(periodStart)) return 0.0
        val allSheets = salesDao.getAllSheetsOnce()
        val sheetsById = allSheets.associateBy { it.sheetId }
        val allCategories = salesDao.getAllCategoriesOnce()

        val startMonth = periodStart.withDayOfMonth(1)
        val endMonth = periodEnd.withDayOfMonth(1)
        val candidateSheetIds = linkedSetOf<String>()
        var cursor = startMonth
        while (!cursor.isAfter(endMonth)) {
            val matching = allSheets.filter { it.year == cursor.year && it.monthNumber == cursor.monthValue }
            if (matching.isNotEmpty()) {
                matching.forEach { candidateSheetIds.add(it.sheetId) }
            } else {
                candidateSheetIds.add(formatSheetId(cursor.monthValue, cursor.year))
            }
            cursor = cursor.plusMonths(1)
        }

        val entries = mutableListOf<DailyEntryEntity>()
        val recordedDaysBySheet = mutableMapOf<String, Set<Int>>()
        for (sheetId in candidateSheetIds) {
            val sheet = sheetsById[sheetId]
            val monthStart = if (sheet != null) LocalDate.of(sheet.year, sheet.monthNumber, 1) else parseSheetYearMonth(sheetId)
            val startDay = if (monthStart != null && monthStart == startMonth) periodStart.dayOfMonth else 1
            val endDay = if (monthStart != null && monthStart == endMonth) periodEnd.dayOfMonth else (monthStart?.lengthOfMonth() ?: 31)
            entries.addAll(salesDao.getEntriesForDayRangeOnce(sheetId, startDay, endDay))
            val summaries = salesDao.getSummariesForSheetOnce(sheetId)
            recordedDaysBySheet[sheetId] = summaries.filter { it.dayOfMonth in startDay..endDay }.map { it.dayOfMonth }.toSet()
        }

        return Companion.calculatePeriodCashInHand(
            periodStart = periodStart,
            periodEnd = periodEnd,
            entries = entries,
            categories = allCategories,
            sheetsById = sheetsById,
            recordedDaysBySheet = recordedDaysBySheet
        )
    }

    companion object {
        const val PERIOD_TYPE_WEEK = "WEEK"
        const val PERIOD_TYPE_MONTH = "MONTH"

        private val SHORT_MONTHS = arrayOf(
            "Jan", "Feb", "Mac", "Apr", "Mei", "Jun",
            "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis"
        )

        fun currentClosingTimestamp(): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        @SuppressLint("NewApi")
        fun formatWeekKey(weekStart: LocalDate): String {
            val weekYear = weekStart.get(WeekFields.ISO.weekBasedYear())
            val weekNum = weekStart.get(WeekFields.ISO.weekOfWeekBasedYear())
            return String.format(Locale.US, "%04d-W%02d", weekYear, weekNum)
        }

        fun formatMonthKey(year: Int, monthNumber: Int): String =
            String.format(Locale.US, "%04d-%02d", year, monthNumber.coerceIn(1, 12))

        @SuppressLint("NewApi")
        fun resolveCashOpeningFromClosings(
            periodType: String,
            periodStart: LocalDate,
            activeClosings: List<PeriodClosingEntity>
        ): Double {
            val startStr = periodStart.toString()
            return activeClosings
                .filter {
                    it.reopenedAt == null &&
                        it.periodType == periodType &&
                        it.periodEnd < startStr
                }
                .maxByOrNull { it.periodEnd }
                ?.cashCounted ?: 0.0
        }

        @SuppressLint("NewApi")
        fun calculatePeriodCashInHand(
            periodStart: LocalDate,
            periodEnd: LocalDate,
            entries: List<DailyEntryEntity>,
            categories: List<CategoryEntity>,
            sheetsById: Map<String, MonthlySheetEntity> = emptyMap(),
            recordedDaysBySheet: Map<String, Set<Int>>? = null
        ): Double {
            if (periodEnd.isBefore(periodStart)) return 0.0
            val categoriesById = categories.associateBy { it.id }
            return entries.filter { entry ->
                val date = resolveEntryDate(entry, sheetsById, periodStart, periodEnd) ?: return@filter false
                val inRange = !date.isBefore(periodStart) && !date.isAfter(periodEnd)
                val isRecorded = recordedDaysBySheet == null ||
                    entry.dayOfMonth in (recordedDaysBySheet[entry.sheetId] ?: emptySet())
                val cat = categoriesById[entry.categoryId]
                val isCashRow = entry.categoryType == CategoryType.SALES.name &&
                    (cat?.isCashBalanceCategory == true ||
                        entry.categoryName.equals("CASH", ignoreCase = true) ||
                        entry.categoryName.contains("TUNAI", ignoreCase = true))
                inRange && isRecorded && isCashRow
            }.sumOf { it.currentData }
        }

        fun detectPostCloseChange(
            closing: PeriodClosingEntity?,
            livePnl: PeriodPnl
        ): PostCloseVariance? {
            if (closing == null || closing.reopenedAt != null) return null
            val netDiff = livePnl.netProfit - closing.netProfit
            val grossDiff = livePnl.grossSales - closing.grossSales
            val belianDiff = livePnl.belianGoods - closing.belianGoods
            val costDiff = livePnl.costOfSales - closing.costOfSales
            val bulkDiff = livePnl.bulkStock - closing.bulkStock
            val overheadDiff = livePnl.overhead - closing.overhead
            val hasDiff = abs(netDiff) > 0.009 ||
                abs(grossDiff) > 0.009 ||
                abs(belianDiff) > 0.009 ||
                abs(costDiff) > 0.009 ||
                abs(bulkDiff) > 0.009 ||
                abs(overheadDiff) > 0.009
            if (!hasDiff) return null

            val displayDiff = when {
                abs(netDiff) > 0.009 -> netDiff
                abs(grossDiff) > 0.009 -> grossDiff
                abs(belianDiff) > 0.009 -> belianDiff
                abs(costDiff) > 0.009 -> costDiff
                abs(overheadDiff) > 0.009 -> overheadDiff
                else -> bulkDiff
            }
            return PostCloseVariance(
                netProfitDiff = netDiff,
                grossSalesDiff = grossDiff,
                displayDiffAmount = displayDiff
            )
        }

        @SuppressLint("NewApi")
        private fun parseSheetYearMonth(sheetId: String): LocalDate? {
            val parts = sheetId.split('_')
            if (parts.size != 2) return null
            val monthIndex = SHORT_MONTHS.indexOfFirst { it.equals(parts[0], ignoreCase = true) }
            val year = parts[1].toIntOrNull() ?: return null
            if (monthIndex < 0 || year <= 0) return null
            return LocalDate.of(year, monthIndex + 1, 1)
        }

        @SuppressLint("NewApi")
        private fun resolveEntryDate(
            entry: DailyEntryEntity,
            sheetsById: Map<String, MonthlySheetEntity>,
            periodStart: LocalDate,
            periodEnd: LocalDate
        ): LocalDate? {
            val sheet = sheetsById[entry.sheetId]
            val baseMonth = when {
                sheet != null -> LocalDate.of(sheet.year, sheet.monthNumber.coerceIn(1, 12), 1)
                else -> parseSheetYearMonth(entry.sheetId)
                    ?: if (periodStart.year == periodEnd.year && periodStart.monthValue == periodEnd.monthValue) {
                        periodStart.withDayOfMonth(1)
                    } else {
                        null
                    }
            } ?: return null

            val maxDay = baseMonth.lengthOfMonth()
            if (entry.dayOfMonth !in 1..maxDay) return null
            return baseMonth.withDayOfMonth(entry.dayOfMonth)
        }

        /**
         * Single source of truth for period closing PnL (tutup buku).
         * Reads [DailyEntryEntity] rows within [periodStart]..[periodEnd], groups by category,
         * and computes the PnL breakdown in strict waterfall order.
         */
        @SuppressLint("NewApi")
        fun calculatePeriodPnl(
            periodStart: LocalDate,
            periodEnd: LocalDate,
            entries: List<DailyEntryEntity>,
            categories: List<CategoryEntity>,
            sheetsById: Map<String, MonthlySheetEntity> = emptyMap(),
            recordedDaysBySheet: Map<String, Set<Int>>? = null
        ): PeriodPnl {
            if (periodEnd.isBefore(periodStart)) {
                return PeriodPnl(
                    periodStart = periodStart,
                    periodEnd = periodEnd,
                    grossSales = 0.0,
                    costOfSales = 0.0,
                    grossProfit = 0.0,
                    bulkStock = 0.0,
                    operatingProfit = 0.0,
                    overhead = 0.0,
                    netProfit = 0.0
                )
            }

            val categoriesById = categories.associateBy { it.id }
            val periodEntries = entries.filter { entry ->
                val date = resolveEntryDate(entry, sheetsById, periodStart, periodEnd) ?: return@filter false
                val inRange = !date.isBefore(periodStart) && !date.isAfter(periodEnd)
                val isRecorded = recordedDaysBySheet == null ||
                    entry.dayOfMonth in (recordedDaysBySheet[entry.sheetId] ?: emptySet())
                inRange && isRecorded
            }

            var salesTotal = 0.0
            var cashLinkedTotal = 0.0
            var belianGoods = 0.0
            var costOfSales = 0.0
            var bulkStock = 0.0
            var overhead = 0.0

            val groupedByCategory = periodEntries.groupBy { it.categoryId }
            for ((categoryId, catEntries) in groupedByCategory) {
                val category = categoriesById[categoryId]
                val categoryType = catEntries.first().categoryType
                val totalAmount = catEntries.sumOf { it.currentData }
                val cashLinkedAmount = catEntries.filter { it.isPaidFromCash }.sumOf { it.currentData }

                when (categoryType) {
                    CategoryType.SALES.name -> {
                        salesTotal += totalAmount
                    }
                    CategoryType.EXPENSE.name -> {
                        cashLinkedTotal += cashLinkedAmount
                        when {
                            category?.isOverhead == true -> overhead += totalAmount
                            category?.isBelianGoods == true -> belianGoods += totalAmount
                            else -> costOfSales += totalAmount
                        }
                    }
                    CategoryType.CAPITAL.name -> {
                        cashLinkedTotal += cashLinkedAmount
                        bulkStock += totalAmount
                    }
                }
            }

            val grossSales = salesTotal + cashLinkedTotal
            val grossProfit = grossSales - belianGoods - costOfSales
            val operatingProfit = grossProfit - bulkStock
            val netProfit = grossSales - belianGoods - bulkStock - costOfSales - overhead

            return PeriodPnl(
                periodStart = periodStart,
                periodEnd = periodEnd,
                grossSales = grossSales,
                costOfSales = costOfSales,
                grossProfit = grossProfit,
                bulkStock = bulkStock,
                operatingProfit = operatingProfit,
                overhead = overhead,
                netProfit = netProfit,
                belianGoods = belianGoods
            )
        }

        /**
         * Builds the 5 fixed weekly summary rows (`1 - 7`, `8 - 14`, `15 - 21`, `22 - 28`, `29 - 31`)
         * for rows 53..57 of a month tab using plain numbers and exact closing-block sourcing.
         */
        @SuppressLint("NewApi")
        fun buildWeeklySheetRows(
            sheet: MonthlySheetEntity,
            entries: List<DailyEntryEntity>,
            categories: List<CategoryEntity>,
            summaries: List<DailySummaryEntity>
        ): List<List<Any>> {
            val safeMonth = sheet.monthNumber.coerceIn(1, 12)
            val monthLength = LocalDate.of(sheet.year, safeMonth, 1).lengthOfMonth()
            val sheetsById = mapOf(sheet.sheetId to sheet)
            val buckets = listOf(
                "1 - 7" to (1..7),
                "8 - 14" to (8..14),
                "15 - 21" to (15..21),
                "22 - 28" to (22..28),
                "29 - 31" to (29..31)
            )
            return buckets.map { (label, range) ->
                if (range.first > monthLength) {
                    listOf(label, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
                } else {
                    val startDay = range.first
                    val endDay = range.last.coerceAtMost(monthLength)
                    val weekStart = LocalDate.of(sheet.year, safeMonth, startDay)
                    val weekEnd = LocalDate.of(sheet.year, safeMonth, endDay)
                    val recordedDays = summaries
                        .filter { it.dayOfMonth in startDay..endDay }
                        .map { it.dayOfMonth }
                        .toSet()
                    val recordedDaysBySheet = mapOf(sheet.sheetId to recordedDays)
                    val pnl = calculatePeriodPnl(
                        periodStart = weekStart,
                        periodEnd = weekEnd,
                        entries = entries,
                        categories = categories,
                        sheetsById = sheetsById,
                        recordedDaysBySheet = recordedDaysBySheet
                    )
                    val cashEnding = calculatePeriodCashInHand(
                        periodStart = weekStart,
                        periodEnd = weekEnd,
                        entries = entries,
                        categories = categories,
                        sheetsById = sheetsById,
                        recordedDaysBySheet = recordedDaysBySheet
                    )
                    listOf(
                        label,
                        pnl.grossSales,
                        pnl.belianGoods,
                        pnl.bulkStock,
                        pnl.costOfSales,
                        pnl.overhead,
                        pnl.netProfit,
                        cashEnding
                    )
                }
            }
        }
        /**
         * Core Accounting Formula:
         * - `CASH` = Baki Cash Di Tangan
         * - `EXPENSE` (`isPaidFromCash`) + `CAPITAL` (`isPaidFromCash`) -> added to `totalCashCollection`
         * - `SALES` (non-CASH) -> `nonCashSales`
         * - `grossSales` = `totalCashCollection + nonCashSales` (EXCLUDES CAPITAL/BELIAN STOK PUKAL)
         * - `belianGoods` = sum of EXPENSE rows where `isOverhead = false AND isBelianGoods = true`
         * - `costOfSales` = sum of EXPENSE rows where `isOverhead = false AND isBelianGoods = false`
         * - `overhead` = sum of EXPENSE rows where `isOverhead = true`
         * - `totalExpenses` = `belianGoods + costOfSales + overhead` (EXCLUDES CAPITAL)
         * - `netProfit` (Daily Operating Profit) = `grossSales - totalExpenses` (EXCLUDES CAPITAL)
         * - `totalCapital` = sum of CAPITAL rows (ONLY deducted in Weekly/Monthly Closing PnL)
         */
        fun calculateLinkedMetricsFromEntries(
            entries: List<DailyEntryEntity>,
            useUpdateColumn: Boolean,
            overheadCategoryIds: Set<Int> = emptySet(),
            belianGoodsCategoryIds: Set<Int> = emptySet()
        ): CashReconciliationMetrics {
            val valueOf: (DailyEntryEntity) -> Double = {
                if (useUpdateColumn) it.updateData else it.currentData
            }

            val cashEntry = entries.find {
                it.categoryType == CategoryType.SALES.name &&
                    (it.categoryName.equals("CASH", ignoreCase = true) ||
                        it.categoryName.contains("TUNAI", ignoreCase = true))
            }

            val cashInHand = cashEntry?.let(valueOf) ?: 0.0

            val nonCashSales = entries
                .filter { it.categoryType == CategoryType.SALES.name && it.categoryId != cashEntry?.categoryId }
                .sumOf(valueOf)

            val expenseEntries = entries.filter { it.categoryType == CategoryType.EXPENSE.name }
            val capitalEntries = entries.filter { it.categoryType == CategoryType.CAPITAL.name }
            val cashLinkedExpenses = expenseEntries
                .filter { it.isPaidFromCash }
                .sumOf(valueOf) +
                capitalEntries
                    .filter { it.isPaidFromCash }
                    .sumOf(valueOf)

            val overhead = expenseEntries
                .filter { overheadCategoryIds.contains(it.categoryId) }
                .sumOf(valueOf)
            val belianGoods = expenseEntries
                .filter { !overheadCategoryIds.contains(it.categoryId) && belianGoodsCategoryIds.contains(it.categoryId) }
                .sumOf(valueOf)
            val costOfSales = expenseEntries
                .filter { !overheadCategoryIds.contains(it.categoryId) && !belianGoodsCategoryIds.contains(it.categoryId) }
                .sumOf(valueOf)
            val totalExpenses = belianGoods + costOfSales + overhead
            val totalCapital = capitalEntries.sumOf(valueOf)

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

        fun formatSheetId(monthNumber: Int, year: Int): String {
            val shortMonths = arrayOf(
                "Jan", "Feb", "Mac", "Apr", "Mei", "Jun",
                "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis"
            )
            val mName = shortMonths.getOrElse((monthNumber - 1).coerceIn(0, 11)) { "Bulan" }
            return "${mName}_$year"
        }

        fun getMalayMonthName(monthNumber: Int): String {
            val fullMonths = arrayOf(
                "Januari", "Februari", "Mac", "April", "Mei", "Jun",
                "Julai", "Ogos", "September", "Oktober", "November", "Disember"
            )
            return fullMonths.getOrElse((monthNumber - 1).coerceIn(0, 11)) { "Bulan $monthNumber" }
        }
    }
}
