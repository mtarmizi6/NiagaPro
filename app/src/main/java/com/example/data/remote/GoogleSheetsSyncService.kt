package com.example.data.remote

import com.example.data.local.CategoryEntity
import com.example.data.local.CategoryType
import com.example.data.local.DailyEntryEntity
import com.example.data.local.DailySummaryEntity
import com.example.data.local.MonthlySheetEntity
import com.example.data.local.PeriodClosingEntity
import com.example.data.repository.SalesRepository
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ParsedMonthDayRow(
    val dayOfMonth: Int,
    val dateText: String,
    val grossSales: Double,
    val belianGoods: Double,
    val costOfSales: Double,
    val overhead: Double,
    val cashInHand: Double,
    val netProfit: Double,
    val notes: String
)

data class ParsedClosingBlock(
    val grossSales: Double,
    val belianGoods: Double,
    val bulkStock: Double,
    val costOfSales: Double,
    val overhead: Double,
    val netProfit: Double,
    val cashOpening: Double,
    val dailyCashBalance: Double,
    val cashWithdrawn: Double,
    val cashCounted: Double,
    val cashVariance: Double,
    val closedAt: String
)

data class ParsedWeeklySummaryRow(
    val weekLabel: String,
    val grossSales: Double,
    val belianGoods: Double,
    val bulkStock: Double,
    val costOfSales: Double,
    val overhead: Double,
    val netProfit: Double,
    val cashEnding: Double
)

data class ButiranRow(
    val dateText: String,       // dd/MM/yyyy
    val dayOfMonth: Int,        // 1..31
    val monthNumber: Int,       // 1..12
    val year: Int?,             // parsed from dd/MM/yyyy
    val categoryName: String,
    val categoryType: String,   // "SALES", "EXPENSE", "CAPITAL"
    val isPaidFromCash: Boolean,
    val currentData: Double,
    val updateData: Double
)

data class SheetCategoryRow(
    val name: String,
    val categoryType: String,
    val subGroup: String,
    val isOverhead: Boolean,
    val isPaidFromCash: Boolean,
    val defaultAmount: Double,
    val sortOrder: Int,
    val isActive: Boolean,
    val isBelianGoods: Boolean
)

data class MonthSheetRestorePayload(
    val monthTabName: String,
    val dayRows: List<ParsedMonthDayRow>,
    val closingBlock: ParsedClosingBlock?,
    val weeklyRows: List<ParsedWeeklySummaryRow> = emptyList()
)

data class DetailedMonthRestorePayload(
    val monthTabName: String,
    val kategoriTabFound: Boolean,
    val categories: List<SheetCategoryRow>,
    val butiranTabFound: Boolean,
    val butiranTotalRowsInTab: Int,
    val butiranRowsForMonth: List<ButiranRow>,
    val monthDayRows: List<ParsedMonthDayRow>,
    val closingBlock: ParsedClosingBlock?,
    val weeklyRows: List<ParsedWeeklySummaryRow> = emptyList()
)

sealed class SheetSyncResult {
    data class Success(
        val message: String,
        val folderId: String = "",
        val spreadsheetId: String = "",
        val spreadsheetUrl: String = ""
    ) : SheetSyncResult()

    data class OfflineSaved(
        val reason: String,
        val needsOAuthRefresh: Boolean = false
    ) : SheetSyncResult()
}

sealed class AutoGenerateSheetResult {
    data class Created(
        val spreadsheetId: String,
        val spreadsheetUrl: String,
        val folderId: String,
        val message: String
    ) : AutoGenerateSheetResult()

    data class NeedsRemoteSetup(
        val reason: String
    ) : AutoGenerateSheetResult()

    data class Failed(
        val errorMessage: String,
        val needsOAuthRefresh: Boolean = false
    ) : AutoGenerateSheetResult()
}

class GoogleSheetsSyncService(
    private val client: OkHttpClient = defaultOkHttpClient(),
    sheetsApiBaseUrl: String = "https://sheets.googleapis.com/v4/spreadsheets",
    driveApiBaseUrl: String = "https://www.googleapis.com/drive/v3/files",
    docsBaseUrl: String = "https://docs.google.com/spreadsheets/d"
) {
    private val sheetsApiBase = sheetsApiBaseUrl.trimEnd('/')
    private val driveApiBase = driveApiBaseUrl.trimEnd('/')
    private val docsBase = docsBaseUrl.trimEnd('/')

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val anyJsonAdapter = Moshi.Builder().build().adapter(Any::class.java)

    private fun toJsonString(value: Any): String = anyJsonAdapter.toJson(value)

    @Suppress("UNCHECKED_CAST")
    private fun parseJsonObject(body: String): Map<String, Any?>? {
        if (body.isBlank()) return null
        return runCatching { anyJsonAdapter.fromJson(body) as? Map<String, Any?> }.getOrNull()
    }

    /**
     * Reads one day row (plus optional closing block) from the monthly tab `<Bulan>!A1:H57`.
     * Uses OAuth Bearer token via Google Sheets API v4.
     */
    suspend fun fetchLiveMonthDayRow(
        spreadsheetId: String,
        monthNumber: Int,
        year: Int,
        dayOfMonth: Int,
        oauthAccessToken: String
    ): Result<ParsedMonthDayRow> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_")) {
            return@withContext Result.failure(
                IllegalStateException("Tiada ID Google Sheet sah dipautkan")
            )
        }
        if (oauthAccessToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Sila log masuk Google (OAuth) untuk membaca data dari Google Sheet")
            )
        }
        val payloadResult = fetchMonthRestorePayload(
            spreadsheetId = spreadsheetId,
            monthNumber = monthNumber,
            year = year,
            oauthAccessToken = oauthAccessToken
        )
        payloadResult.fold(
            onSuccess = { payload ->
                val matched = payload.dayRows.find { it.dayOfMonth == dayOfMonth }
                    ?: return@withContext Result.failure(
                        IllegalStateException("Tiada rekod Hari $dayOfMonth ditemui dalam tab ${payload.monthTabName}")
                    )
                Result.success(matched)
            },
            onFailure = { Result.failure(it) }
        )
    }

    /**
     * Reads `<Bulan>!A1:H57` in ONE `values:batchGet` request.
     */
    suspend fun fetchMonthRestorePayload(
        spreadsheetId: String,
        monthNumber: Int,
        year: Int,
        oauthAccessToken: String
    ): Result<MonthSheetRestorePayload> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_")) {
            return@withContext Result.failure(
                IllegalStateException("Tiada ID Google Sheet sah dipautkan")
            )
        }
        if (oauthAccessToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Sila log masuk Google (OAuth) untuk memulihkan semua hari dari Google Sheet")
            )
        }

        try {
            val expectedTab = getMonthTabName(monthNumber)
            val tabsMeta = fetchSpreadsheetTabs(spreadsheetId, oauthAccessToken)
                .getOrElse { return@withContext Result.failure(it) }

            val matchedTab = tabsMeta.keys.firstOrNull { it.equals(expectedTab, ignoreCase = true) }
                ?: return@withContext Result.failure(
                    IllegalStateException("Tab bulan '$expectedTab' tidak ditemui dalam Google Sheet tahunan")
                )

            val encodedRange = URLEncoder.encode("$matchedTab!A1:H57", "UTF-8")
            val batchReq = Request.Builder()
                .url("$sheetsApiBase/$spreadsheetId/values:batchGet?ranges=$encodedRange")
                .addHeader("Authorization", "Bearer $oauthAccessToken")
                .get()
                .build()

            val rows: List<List<String>>
            client.newCall(batchReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || body.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: Gagal membaca tab '$matchedTab'")
                    )
                }
                val batchJson = parseJsonObject(body) ?: emptyMap()
                val valueRanges = batchJson["valueRanges"] as? List<*> ?: emptyList<Any?>()
                val firstRange = valueRanges.firstOrNull() as? Map<*, *>
                rows = jsonValuesToRows(firstRange?.get("values"))
            }

            Result.success(
                parseMonthTabRows(
                    monthTabName = matchedTab,
                    monthNumber = monthNumber,
                    year = year,
                    rows = rows
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Reads `"Kategori"`, `"Butiran"`, and `<Bulan>!A1:H57` in ONE `values:batchGet` request
     * for per-category month restoration and Job E month-tab comparison.
     */
    suspend fun fetchDetailedMonthRestorePayload(
        spreadsheetId: String,
        monthNumber: Int,
        year: Int,
        oauthAccessToken: String
    ): Result<DetailedMonthRestorePayload> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_")) {
            return@withContext Result.failure(
                IllegalStateException("Tiada ID Google Sheet sah dipautkan")
            )
        }
        if (oauthAccessToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Sila log masuk Google (OAuth) untuk memulihkan semua hari dari Google Sheet")
            )
        }

        try {
            val expectedTab = getMonthTabName(monthNumber)
            val tabsMeta = fetchSpreadsheetTabs(spreadsheetId, oauthAccessToken)
                .getOrElse { return@withContext Result.failure(it) }

            val matchedMonthTab = tabsMeta.keys.firstOrNull { it.equals(expectedTab, ignoreCase = true) }
                ?: return@withContext Result.failure(
                    IllegalStateException("Tab bulan '$expectedTab' tidak ditemui dalam Google Sheet tahunan")
                )
            val matchedKategoriTab = tabsMeta.keys.firstOrNull { it.equals(KATEGORI_TAB_NAME, ignoreCase = true) }
            val matchedButiranTab = tabsMeta.keys.firstOrNull { it.equals(BUTIRAN_TAB_NAME, ignoreCase = true) }

            val rangesToFetch = mutableListOf<String>()
            if (matchedKategoriTab != null) rangesToFetch.add("$matchedKategoriTab!A1:I")
            if (matchedButiranTab != null) rangesToFetch.add("$matchedButiranTab!A1:H")
            rangesToFetch.add("$matchedMonthTab!A1:H57")

            val queryString = rangesToFetch.joinToString("&") {
                "ranges=${URLEncoder.encode(it, "UTF-8")}"
            }
            val batchReq = Request.Builder()
                .url("$sheetsApiBase/$spreadsheetId/values:batchGet?$queryString")
                .addHeader("Authorization", "Bearer $oauthAccessToken")
                .get()
                .build()

            val rangeRowsByIndex: List<List<List<String>>>
            client.newCall(batchReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || body.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: Gagal membaca data dari Google Sheet")
                    )
                }
                val batchJson = parseJsonObject(body) ?: emptyMap()
                val valueRanges = batchJson["valueRanges"] as? List<*> ?: emptyList<Any?>()
                rangeRowsByIndex = valueRanges.map { vr ->
                    val map = vr as? Map<*, *>
                    jsonValuesToRows(map?.get("values"))
                }
            }

            var cursor = 0
            val kategoriRows = if (matchedKategoriTab != null) {
                rangeRowsByIndex.getOrElse(cursor++) { emptyList() }
            } else {
                emptyList()
            }
            val butiranRawRows = if (matchedButiranTab != null) {
                rangeRowsByIndex.getOrElse(cursor++) { emptyList() }
            } else {
                emptyList()
            }
            val monthRawRows = rangeRowsByIndex.getOrElse(cursor) { emptyList() }

            val parsedCategories = parseKategoriRows(kategoriRows)
            val allButiranParsed = parseButiranRows(butiranRawRows)
            val monthButiran = allButiranParsed.filter { row ->
                row.monthNumber == monthNumber && (row.year == null || row.year == year)
            }
            val monthPayload = parseMonthTabRows(
                monthTabName = matchedMonthTab,
                monthNumber = monthNumber,
                year = year,
                rows = monthRawRows
            )

            Result.success(
                DetailedMonthRestorePayload(
                    monthTabName = matchedMonthTab,
                    kategoriTabFound = matchedKategoriTab != null,
                    categories = parsedCategories,
                    butiranTabFound = matchedButiranTab != null,
                    butiranTotalRowsInTab = allButiranParsed.size,
                    butiranRowsForMonth = monthButiran,
                    monthDayRows = monthPayload.dayRows,
                    closingBlock = monthPayload.closingBlock,
                    weeklyRows = monthPayload.weeklyRows
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Saves ONE day's summary to the month tab (`<Bulan>`) by updating ONLY that single row (`A<row>:H<row>`)
     * plus rows 53..57 of the weekly summary block (`A53:H57`).
     * Never calls `clear()` or `batchClear()` on any month tab.
     */
    suspend fun syncDailyRecordToGoogleSheet(
        sheet: MonthlySheetEntity,
        fallbackSpreadsheetId: String,
        summary: DailySummaryEntity,
        entries: List<DailyEntryEntity>,
        oauthAccessToken: String,
        appsScriptWebAppUrl: String,
        businessName: String = "",
        categories: List<CategoryEntity> = emptyList(),
        weeklyRows: List<List<Any>> = emptyList()
    ): SheetSyncResult = withContext(Dispatchers.IO) {
        val monthTabName = getMonthTabName(sheet.monthNumber)
        val overheadCategoryIds = categories.filter { it.isOverhead }.map { it.id }.toSet()
        val belianGoodsCategoryIds = categories.filter { !it.isOverhead && it.isBelianGoods }.map { it.id }.toSet()
        val metrics = SalesRepository.calculateLinkedMetricsFromEntries(
            entries = entries,
            useUpdateColumn = false,
            overheadCategoryIds = overheadCategoryIds,
            belianGoodsCategoryIds = belianGoodsCategoryIds
        )
        val dateText = formatTarikhCell(sheet.year, sheet.monthNumber, summary.dayOfMonth)
        val netProfitDaily = metrics.grossSales - metrics.belianGoods - metrics.costOfSales - metrics.overhead
        val dayRowValues: List<Any> = listOf(
            dateText,
            metrics.grossSales,
            metrics.belianGoods,
            metrics.costOfSales,
            metrics.overhead,
            metrics.cashInHand,
            netProfitDaily,
            summary.notes
        )

        val resolvedBizName = resolveBusinessName(businessName, sheet.rootFolderName)
        var targetSpreadsheetId = sheet.spreadsheetId.ifBlank { fallbackSpreadsheetId }
        var resolvedFolderId = sheet.driveFolderId
        val butiranRowsForDay = buildButiranRowsForDay(
            year = sheet.year,
            monthNumber = sheet.monthNumber,
            dayOfMonth = summary.dayOfMonth,
            entries = entries
        )

        // Priority 1: Direct Google Sheets API v4 using OAuth
        if (oauthAccessToken.isNotBlank()) {
            if (targetSpreadsheetId.isBlank() || targetSpreadsheetId.startsWith("rn_")) {
                val hierarchy = createHierarchyViaDriveAndSheetsApi(
                    businessName = resolvedBizName,
                    year = sheet.year,
                    accessToken = oauthAccessToken
                ).getOrElse { err ->
                    val msg = err.message.orEmpty()
                    val isAuth = msg.contains("401") || msg.contains("403")
                    return@withContext SheetSyncResult.OfflineSaved(
                        reason = "Disimpan Offline. Ralat Google Drive API: $msg",
                        needsOAuthRefresh = isAuth
                    )
                }
                targetSpreadsheetId = hierarchy.spreadsheetId
                resolvedFolderId = hierarchy.yearFolderId
            }

            val writeRes = writeSingleDayRowViaSheetsApi(
                spreadsheetId = targetSpreadsheetId,
                businessName = resolvedBizName,
                year = sheet.year,
                monthNumber = sheet.monthNumber,
                dayOfMonth = summary.dayOfMonth,
                dayRowValues = dayRowValues,
                weeklyRows = weeklyRows,
                accessToken = oauthAccessToken
            )
            val butiranRes = if (writeRes.isSuccess) {
                upsertButiranRowsViaSheetsApi(
                    spreadsheetId = targetSpreadsheetId,
                    rowsToUpsert = butiranRowsForDay,
                    accessToken = oauthAccessToken
                )
            } else {
                writeRes
            }
            val kategoriRes = if (butiranRes.isSuccess && categories.isNotEmpty()) {
                writeKategoriTabViaSheetsApi(
                    spreadsheetId = targetSpreadsheetId,
                    categories = categories,
                    accessToken = oauthAccessToken
                )
            } else {
                butiranRes
            }
            if (kategoriRes.isSuccess) {
                return@withContext SheetSyncResult.Success(
                    message = "Diselaraskan ke Google Drive '${sheet.yearFolderName}/${sheet.sheetFileName}' (Tab: $monthTabName, Hari ${summary.dayOfMonth})",
                    folderId = resolvedFolderId,
                    spreadsheetId = targetSpreadsheetId,
                    spreadsheetUrl = "$docsBase/$targetSpreadsheetId/edit"
                )
            }
            val errMsg = kategoriRes.exceptionOrNull()?.message.orEmpty()
            val isAuthExpired = errMsg.contains("401") || errMsg.contains("403")
            if (isAuthExpired) {
                return@withContext SheetSyncResult.OfflineSaved(
                    reason = "Sesi OAuth Google tamat tempoh. Disimpan Offline — buka Sheet & Tema untuk segar semula OAuth.",
                    needsOAuthRefresh = true
                )
            }
        }

        // Priority 2: Google Apps Script Web App fallback
        if (appsScriptWebAppUrl.isNotBlank() && appsScriptWebAppUrl.startsWith("https://script.google.com")) {
            try {
                val payload = buildAppsScriptDayPayload(
                    businessName = resolvedBizName,
                    sheet = sheet,
                    dayOfMonth = summary.dayOfMonth,
                    dayRowValues = dayRowValues,
                    weeklyRows = weeklyRows,
                    butiranRows = butiranRowsForDay,
                    categories = categories
                )
                val req = Request.Builder()
                    .url(appsScriptWebAppUrl.trim())
                    .post(toJsonString(payload).toRequestBody(jsonMediaType))
                    .build()

                client.newCall(req).execute().use { resp ->
                    val respText = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val jsonResp = parseJsonObject(respText)
                        val createdFolderId = jsonResp?.get("folderId")?.toString().orEmpty()
                        val createdSpreadsheetId = jsonResp?.get("spreadsheetId")?.toString().orEmpty()
                            .ifBlank { targetSpreadsheetId }
                        val fileUrl = jsonResp?.get("fileUrl")?.toString().orEmpty()
                        if (createdSpreadsheetId.isNotBlank()) {
                            return@withContext SheetSyncResult.Success(
                                message = "Diselaraskan ke Folder '${sheet.yearFolderName}/${sheet.sheetFileName}' (Tab: $monthTabName)",
                                folderId = createdFolderId,
                                spreadsheetId = createdSpreadsheetId,
                                spreadsheetUrl = fileUrl.ifBlank { "$docsBase/$createdSpreadsheetId/edit" }
                            )
                        }
                    }
                    return@withContext SheetSyncResult.OfflineSaved(
                        "Disimpan Offline. Ralat Web App (${resp.code})."
                    )
                }
            } catch (e: Exception) {
                return@withContext SheetSyncResult.OfflineSaved(
                    "Disimpan Offline. Gagal menghubungi Web App: ${e.localizedMessage ?: "Semak internet"}"
                )
            }
        }

        SheetSyncResult.OfflineSaved(
            "Disimpan Offline (${sheet.yearFolderName} / ${sheet.sheetFileName}). Log masuk Google OAuth untuk auto-sync ke Google Drive."
        )
    }

    /**
     * Syncs all categories to the `"Kategori"` tab on the yearly spreadsheet.
     */
    suspend fun syncCategoriesToGoogleSheet(
        spreadsheetId: String,
        categories: List<CategoryEntity>,
        oauthAccessToken: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_") || oauthAccessToken.isBlank()) {
            return@withContext Result.success(Unit)
        }
        writeKategoriTabViaSheetsApi(
            spreadsheetId = spreadsheetId,
            categories = categories,
            accessToken = oauthAccessToken
        )
    }

    /**
     * Job D: Upserts local daily entry batches for the year directly into `"Butiran"`
     * (and updates `"Kategori"`) without touching any of the 12 month tabs.
     */
    suspend fun backfillButiranToGoogleSheet(
        spreadsheetId: String,
        year: Int,
        dayBatches: List<List<ButiranRow>>,
        categories: List<CategoryEntity>,
        oauthAccessToken: String,
        onProgress: (String) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_")) {
            return@withContext Result.failure(
                IllegalStateException("Tiada ID Google Sheet sah dipautkan")
            )
        }
        if (oauthAccessToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Sila log masuk Google (OAuth) untuk menulis semula tab Butiran")
            )
        }

        try {
            ensureButiranAndKategoriTabs(spreadsheetId, oauthAccessToken)
                .getOrElse { return@withContext Result.failure(it) }

            if (categories.isNotEmpty()) {
                writeKategoriTabViaSheetsApi(
                    spreadsheetId = spreadsheetId,
                    categories = categories,
                    accessToken = oauthAccessToken
                ).getOrElse { return@withContext Result.failure(it) }
            }

            if (dayBatches.isEmpty()) {
                return@withContext Result.success(0)
            }

            // Read existing Butiran keys ONCE to upsert all days cleanly without touching month tabs
            val existingRows = readValuesRange(
                spreadsheetId = spreadsheetId,
                range = "$BUTIRAN_TAB_NAME!A1:H",
                accessToken = oauthAccessToken
            ).getOrElse { emptyList() }

            val keyToRowNum = mutableMapOf<String, Int>()
            var lastPopulatedRowNum = 0
            existingRows.forEachIndexed { idx, cols ->
                val hasContent = cols.any { it.isNotBlank() }
                if (hasContent) {
                    lastPopulatedRowNum = idx + 1
                }
                if (idx >= 1) {
                    val key = butiranKeyFromRawRow(cols)
                    if (key != null) {
                        keyToRowNum[key] = idx + 1
                    }
                }
            }

            val headerPresent = existingRows.firstOrNull()?.firstOrNull()?.trim()?.equals("Tarikh", ignoreCase = true) == true
            if (!headerPresent) {
                writeValuesRange(
                    spreadsheetId = spreadsheetId,
                    range = "$BUTIRAN_TAB_NAME!A1:H1",
                    values = listOf(BUTIRAN_HEADERS),
                    accessToken = oauthAccessToken
                ).getOrElse { return@withContext Result.failure(it) }
                if (lastPopulatedRowNum < 1) lastPopulatedRowNum = 1
            }

            var nextAppendRow = (lastPopulatedRowNum + 1).coerceAtLeast(2)
            val totalDays = dayBatches.size

            for ((dayIdx, dayRows) in dayBatches.withIndex()) {
                onProgress("Menulis semula hari ${dayIdx + 1} daripada $totalDays")
                if (dayRows.isEmpty()) continue

                val dataUpdates = mutableListOf<Map<String, Any>>()
                val toAppend = mutableListOf<List<Any>>()

                val deduped = linkedMapOf<String, ButiranRow>()
                dayRows.forEach { row ->
                    deduped[butiranKey(row.dateText, row.categoryName)] = row
                }

                deduped.forEach { (key, row) ->
                    val valuesRow = butiranRowToValues(row)
                    val matchedRowNum = keyToRowNum[key]
                    if (matchedRowNum != null) {
                        dataUpdates.add(
                            mapOf(
                                "range" to "$BUTIRAN_TAB_NAME!A$matchedRowNum:H$matchedRowNum",
                                "majorDimension" to "ROWS",
                                "values" to listOf(valuesRow)
                            )
                        )
                    } else {
                        val assignedRow = nextAppendRow++
                        keyToRowNum[key] = assignedRow
                        toAppend.add(valuesRow)
                    }
                }

                if (toAppend.isNotEmpty()) {
                    val appendStart = nextAppendRow - toAppend.size
                    val appendEnd = nextAppendRow - 1
                    dataUpdates.add(
                        mapOf(
                            "range" to "$BUTIRAN_TAB_NAME!A$appendStart:H$appendEnd",
                            "majorDimension" to "ROWS",
                            "values" to toAppend
                        )
                    )
                }

                if (dataUpdates.isNotEmpty()) {
                    batchUpdateValues(
                        spreadsheetId = spreadsheetId,
                        data = dataUpdates,
                        accessToken = oauthAccessToken
                    ).getOrElse { return@withContext Result.failure(it) }
                }
            }

            Result.success(totalDays)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Writes ONLY the closing block rows `A37:C48` and weekly summary block rows `A53:H57`
     * inside the month tab `<Bulan>`. Never clears the month tab.
     */
    suspend fun syncMonthClosingToGoogleSheet(
        sheet: MonthlySheetEntity,
        fallbackSpreadsheetId: String,
        closing: PeriodClosingEntity,
        businessName: String,
        oauthAccessToken: String,
        appsScriptWebAppUrl: String,
        weeklyRows: List<List<Any>> = emptyList()
    ): SheetSyncResult = withContext(Dispatchers.IO) {
        val monthTabName = getMonthTabName(sheet.monthNumber)
        val closingRows = buildClosingBlockRows(closing)
        val resolvedBizName = resolveBusinessName(businessName, sheet.rootFolderName)
        var targetSpreadsheetId = sheet.spreadsheetId.ifBlank { fallbackSpreadsheetId }
        var resolvedFolderId = sheet.driveFolderId

        if (oauthAccessToken.isNotBlank()) {
            if (targetSpreadsheetId.isBlank() || targetSpreadsheetId.startsWith("rn_")) {
                val hierarchy = createHierarchyViaDriveAndSheetsApi(
                    businessName = resolvedBizName,
                    year = sheet.year,
                    accessToken = oauthAccessToken
                ).getOrElse { err ->
                    val msg = err.message.orEmpty()
                    return@withContext SheetSyncResult.OfflineSaved(
                        reason = "Tutup buku disimpan setempat. Ralat Drive API: $msg",
                        needsOAuthRefresh = msg.contains("401") || msg.contains("403")
                    )
                }
                targetSpreadsheetId = hierarchy.spreadsheetId
                resolvedFolderId = hierarchy.yearFolderId
            }

            val writeRes = writeMonthClosingBlockViaSheetsApi(
                spreadsheetId = targetSpreadsheetId,
                businessName = resolvedBizName,
                year = sheet.year,
                monthNumber = sheet.monthNumber,
                closingRows = closingRows,
                weeklyRows = weeklyRows,
                accessToken = oauthAccessToken
            )
            if (writeRes.isSuccess) {
                return@withContext SheetSyncResult.Success(
                    message = "Blok Tutup Buku '$monthTabName' (A37:C48 & A53:H57) diselaraskan ke Google Sheet",
                    folderId = resolvedFolderId,
                    spreadsheetId = targetSpreadsheetId,
                    spreadsheetUrl = "$docsBase/$targetSpreadsheetId/edit"
                )
            }
            val errMsg = writeRes.exceptionOrNull()?.message.orEmpty()
            return@withContext SheetSyncResult.OfflineSaved(
                reason = "Tutup buku disimpan setempat. Ralat sync Google Sheet: $errMsg",
                needsOAuthRefresh = errMsg.contains("401") || errMsg.contains("403")
            )
        }

        if (appsScriptWebAppUrl.isNotBlank() && appsScriptWebAppUrl.startsWith("https://script.google.com")) {
            try {
                val (rootFolderName, sheetFileName) = buildYearlyDriveNames(resolvedBizName, sheet.year)
                val payload = mapOf(
                    "action" to "SYNC_MONTH_CLOSING",
                    "rootFolderName" to rootFolderName,
                    "yearFolderName" to sheet.year.toString(),
                    "sheetFileName" to sheetFileName,
                    "spreadsheetId" to targetSpreadsheetId,
                    "year" to sheet.year,
                    "monthNumber" to sheet.monthNumber,
                    "monthTabName" to monthTabName,
                    "businessName" to resolvedBizName,
                    "closingRows" to closingRows,
                    "weeklyRows" to weeklyRows
                )
                val req = Request.Builder()
                    .url(appsScriptWebAppUrl.trim())
                    .post(toJsonString(payload).toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val respText = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val jsonResp = parseJsonObject(respText)
                        val sid = jsonResp?.get("spreadsheetId")?.toString().orEmpty().ifBlank { targetSpreadsheetId }
                        val fid = jsonResp?.get("folderId")?.toString().orEmpty()
                        if (sid.isNotBlank()) {
                            return@withContext SheetSyncResult.Success(
                                message = "Blok Tutup Buku '$monthTabName' diselaraskan via Web App",
                                folderId = fid,
                                spreadsheetId = sid,
                                spreadsheetUrl = "$docsBase/$sid/edit"
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // Local Room snapshot is already saved safely
            }
        }

        SheetSyncResult.OfflineSaved("Tutup buku disimpan setempat (Offline).")
    }

    /**
     * Creates or locates the ONE yearly spreadsheet per business (`<Biz>_RekodNiaga_<Year>`)
     * with exactly 12 month tabs (`Januari..Disember`) formatted in a single `spreadsheets.batchUpdate` call.
     * Never overwrites existing tabs or touches legacy `*_Rekod_*` files.
     */
    suspend fun createNewMonthlySheetFileOnRemote(
        sheet: MonthlySheetEntity,
        oauthAccessToken: String,
        appsScriptWebAppUrl: String,
        businessName: String = ""
    ): SheetSyncResult = withContext(Dispatchers.IO) {
        val resolvedBiz = resolveBusinessName(businessName, sheet.rootFolderName)

        if (oauthAccessToken.isNotBlank()) {
            val driveResult = createHierarchyViaDriveAndSheetsApi(
                businessName = resolvedBiz,
                year = sheet.year,
                accessToken = oauthAccessToken
            )
            driveResult.onSuccess { created ->
                return@withContext SheetSyncResult.Success(
                    message = "Folder '${sheet.yearFolderName}' & Fail '${created.fileName}' (12 tab bulan) sedia di Google Drive!",
                    folderId = created.yearFolderId,
                    spreadsheetId = created.spreadsheetId,
                    spreadsheetUrl = created.spreadsheetUrl
                )
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                val isAuth = msg.contains("401") || msg.contains("403")
                return@withContext SheetSyncResult.OfflineSaved(
                    reason = "Dicipta Offline. Ralat Google Drive API: $msg",
                    needsOAuthRefresh = isAuth
                )
            }
        }

        if (appsScriptWebAppUrl.isNotBlank() && appsScriptWebAppUrl.startsWith("https://script.google.com")) {
            try {
                val (rootFolderName, sheetFileName) = buildYearlyDriveNames(resolvedBiz, sheet.year)
                val payload = mapOf(
                    "action" to "CREATE_YEAR_SPREADSHEET",
                    "rootFolderName" to rootFolderName,
                    "yearFolderName" to sheet.year.toString(),
                    "sheetFileName" to sheetFileName,
                    "spreadsheetId" to sheet.spreadsheetId,
                    "year" to sheet.year,
                    "businessName" to resolvedBiz,
                    "monthTabs" to MONTH_TAB_NAMES
                )
                val req = Request.Builder()
                    .url(appsScriptWebAppUrl.trim())
                    .post(toJsonString(payload).toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val respText = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val jsonResp = parseJsonObject(respText)
                        val createdFolderId = jsonResp?.get("folderId")?.toString().orEmpty()
                        val createdSpreadsheetId = jsonResp?.get("spreadsheetId")?.toString().orEmpty()
                        val fileUrl = jsonResp?.get("fileUrl")?.toString().orEmpty()
                        if (createdSpreadsheetId.isNotBlank()) {
                            return@withContext SheetSyncResult.Success(
                                message = "Folder '${sheet.yearFolderName}' & Fail '$sheetFileName' berjaya dicipta di Google Drive!",
                                folderId = createdFolderId,
                                spreadsheetId = createdSpreadsheetId,
                                spreadsheetUrl = fileUrl.ifBlank { "$docsBase/$createdSpreadsheetId/edit" }
                            )
                        }
                    }
                    return@withContext SheetSyncResult.OfflineSaved(
                        "Struktur dicipta Offline. Apps Script memulangkan kod HTTP ${resp.code}."
                    )
                }
            } catch (e: Exception) {
                return@withContext SheetSyncResult.OfflineSaved(
                    "Struktur '${sheet.yearFolderName}/${sheet.sheetFileName}' dicipta Offline (${e.localizedMessage ?: "Tiada sambungan"})."
                )
            }
        }

        SheetSyncResult.OfflineSaved(
            "Fail tahunan '${sheet.sheetFileName}' disediakan Offline (Log masuk Google OAuth untuk menjana fail terus dalam Google Drive)"
        )
    }

    suspend fun autoGenerateBusinessFolderAndSheetTemplate(
        businessName: String,
        sheet: MonthlySheetEntity,
        oauthAccessToken: String,
        appsScriptWebAppUrl: String
    ): AutoGenerateSheetResult = withContext(Dispatchers.IO) {
        val cleanScriptUrl = appsScriptWebAppUrl.trim()
        val hasOAuth = oauthAccessToken.isNotBlank()
        val hasScript = cleanScriptUrl.startsWith("https://script.google.com")

        if (!hasOAuth && !hasScript) {
            return@withContext AutoGenerateSheetResult.NeedsRemoteSetup(
                "Profil bisnes '$businessName' disimpan dalam Mod Offline. Tekan 'Log Masuk Google (OAuth)' untuk auto-jana Folder & Google Sheet tahunan terus dalam Google Drive anda."
            )
        }

        val (rootFolderName, sheetFileName) = buildYearlyDriveNames(businessName, sheet.year)
        val updatedSheet = sheet.copy(
            rootFolderName = rootFolderName,
            sheetFileName = sheetFileName
        )

        return@withContext when (val remoteResult = createNewMonthlySheetFileOnRemote(
            sheet = updatedSheet,
            oauthAccessToken = oauthAccessToken,
            appsScriptWebAppUrl = cleanScriptUrl,
            businessName = businessName
        )) {
            is SheetSyncResult.Success -> {
                if (remoteResult.spreadsheetId.isNotBlank()) {
                    val url = remoteResult.spreadsheetUrl.ifBlank {
                        "$docsBase/${remoteResult.spreadsheetId}/edit"
                    }
                    AutoGenerateSheetResult.Created(
                        spreadsheetId = remoteResult.spreadsheetId,
                        spreadsheetUrl = url,
                        folderId = remoteResult.folderId,
                        message = remoteResult.message
                    )
                } else {
                    AutoGenerateSheetResult.Failed("Google Drive tidak memulangkan ID Spreadsheet.")
                }
            }
            is SheetSyncResult.OfflineSaved -> {
                AutoGenerateSheetResult.Failed(
                    errorMessage = remoteResult.reason,
                    needsOAuthRefresh = remoteResult.needsOAuthRefresh
                )
            }
        }
    }

    /**
     * Builds the exact print-ready A4 landscape PDF export URL for a month tab's numeric `gid`.
     */
    fun buildMonthPdfExportUrl(spreadsheetId: String, gid: Int): String {
        return "$docsBase/$spreadsheetId/export" +
            "?format=pdf" +
            "&gid=$gid" +
            "&size=A4" +
            "&portrait=false" +
            "&fitw=true" +
            "&gridlines=false" +
            "&printtitle=false" +
            "&sheetnames=false" +
            "&pagenumbers=false" +
            "&fzr=false" +
            "&range=A1:H57"
    }

    /**
     * Fetches the numeric `gid` (`sheetId`) for [monthNumber] from `fields=sheets.properties`,
     * updates Row 49 print timestamp on the sheet (best-effort), then downloads the PDF bytes
     * using `Authorization: Bearer <token>`.
     */
    suspend fun exportMonthSheetToPdfBytes(
        spreadsheetId: String,
        monthNumber: Int,
        oauthAccessToken: String
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (spreadsheetId.isBlank() || spreadsheetId.startsWith("rn_")) {
            return@withContext Result.failure(
                IllegalStateException("Tiada Google Sheet tahunan dipautkan untuk dicetak.")
            )
        }
        if (oauthAccessToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Sila log masuk Google (OAuth) terlebih dahulu untuk mencetak PDF dari Google Sheet.")
            )
        }

        try {
            val targetTitle = getMonthTabName(monthNumber)
            val tabsMap = fetchSpreadsheetTabs(spreadsheetId, oauthAccessToken)
                .getOrElse { return@withContext Result.failure(it) }

            val matchedEntry = tabsMap.entries.firstOrNull { it.key.equals(targetTitle, ignoreCase = true) }
                ?: return@withContext Result.failure(
                    IllegalStateException("Tab '$targetTitle' tidak ditemui dalam Google Sheet.")
                )
            val gid = matchedEntry.value

            // Best-effort update print date on Row 49 (A49) before exporting PDF
            runCatching {
                writeValuesRange(
                    spreadsheetId = spreadsheetId,
                    range = "${matchedEntry.key}!A49:A49",
                    values = listOf(listOf("Dicetak pada ${formatPrintTimestamp()}")),
                    accessToken = oauthAccessToken
                )
            }

            val exportUrl = buildMonthPdfExportUrl(spreadsheetId = spreadsheetId, gid = gid)
            val req = Request.Builder()
                .url(exportUrl)
                .addHeader("Authorization", "Bearer $oauthAccessToken")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val contentType = resp.header("Content-Type").orEmpty()
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (!resp.isSuccessful) {
                    val hint = if (resp.code == 401 || resp.code == 403) {
                        "Sesi Google OAuth tamat tempoh. Sila log masuk semula di Sheet & Tema."
                    } else {
                        "Gagal memuat turun PDF (HTTP ${resp.code})."
                    }
                    return@withContext Result.failure(IllegalStateException(hint))
                }
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(
                        IllegalStateException("Fail PDF yang dimuat turun kosong.")
                    )
                }
                val looksLikeHtml = contentType.contains("text/html", ignoreCase = true) ||
                    (bytes.size >= 5 && bytes.copyOfRange(0, 5).decodeToString().lowercase(Locale.ROOT).let {
                        it.startsWith("<html") || it.startsWith("<!doc")
                    })
                if (looksLikeHtml) {
                    return@withContext Result.failure(
                        IllegalStateException("Google memulangkan halaman log masuk dan bukan fail PDF. Sila segar semula OAuth anda.")
                    )
                }
                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Gagal memuat turun PDF: ${e.localizedMessage ?: "Semak sambungan internet"}")
            )
        }
    }

    // -------------------------------------------------------------------------
    // Direct Google Drive API v3 & Google Sheets API v4 Helpers (via OAuth)
    // -------------------------------------------------------------------------

    private data class DriveCreatedSheet(
        val rootFolderId: String,
        val yearFolderId: String,
        val spreadsheetId: String,
        val spreadsheetUrl: String,
        val fileName: String
    )

    private fun createHierarchyViaDriveAndSheetsApi(
        businessName: String,
        year: Int,
        accessToken: String
    ): Result<DriveCreatedSheet> {
        return try {
            val (rootFolderName, sheetFileName) = buildYearlyDriveNames(businessName, year)
            val yearFolderName = year.toString()

            val rootFolderId = findOrCreateDriveFolder(
                folderName = rootFolderName,
                parentId = "root",
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }

            val yearFolderId = findOrCreateDriveFolder(
                folderName = yearFolderName,
                parentId = rootFolderId,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }

            val existingSheetId = findDriveFile(
                name = sheetFileName,
                mimeType = "application/vnd.google-apps.spreadsheet",
                parentId = yearFolderId,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }

            val spreadsheetId = if (!existingSheetId.isNullOrBlank()) {
                existingSheetId
            } else {
                createDriveSpreadsheetInFolder(
                    fileName = sheetFileName,
                    parentFolderId = yearFolderId,
                    accessToken = accessToken
                ).getOrElse { return Result.failure(it) }
            }

            // Ensure all 12 month tabs + Butiran + Kategori tabs exist; format ONLY newly created tab(s).
            // Existing tabs with user data are NEVER cleared or overwritten.
            ensureTwelveMonthTabsAndFormatNew(
                spreadsheetId = spreadsheetId,
                businessName = businessName,
                year = year,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }

            ensureButiranAndKategoriTabs(
                spreadsheetId = spreadsheetId,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }

            Result.success(
                DriveCreatedSheet(
                    rootFolderId = rootFolderId,
                    yearFolderId = yearFolderId,
                    spreadsheetId = spreadsheetId,
                    spreadsheetUrl = "$docsBase/$spreadsheetId/edit",
                    fileName = sheetFileName
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Ensures `"Butiran"` and `"Kategori"` tabs exist on [spreadsheetId] without modifying
     * any existing rows or touching any of the 12 month tabs.
     */
    private fun ensureButiranAndKategoriTabs(
        spreadsheetId: String,
        accessToken: String
    ): Result<Map<String, Int>> {
        val existingTabs = fetchSpreadsheetTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        val targetExtraTabs = listOf(BUTIRAN_TAB_NAME, KATEGORI_TAB_NAME)
        val missingTabs = targetExtraTabs.filter { tabName ->
            existingTabs.keys.none { it.equals(tabName, ignoreCase = true) }
        }
        if (missingTabs.isEmpty()) {
            return Result.success(existingTabs)
        }

        val addRequests = missingTabs.map { tabName ->
            mapOf(
                "addSheet" to mapOf(
                    "properties" to mapOf("title" to tabName)
                )
            )
        }
        postBatchUpdate(spreadsheetId, addRequests, accessToken)
            .getOrElse { return Result.failure(it) }

        val updatedTabs = fetchSpreadsheetTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        val formatRequests = mutableListOf<Map<String, Any>>()
        missingTabs.forEach { tabName ->
            val gid = updatedTabs.entries.firstOrNull { it.key.equals(tabName, ignoreCase = true) }?.value
                ?: return@forEach
            if (tabName == BUTIRAN_TAB_NAME) {
                formatRequests.addAll(buildButiranTabFormatAndHeaderRequests(gid))
            } else if (tabName == KATEGORI_TAB_NAME) {
                formatRequests.addAll(buildKategoriTabFormatAndHeaderRequests(gid))
            }
        }
        if (formatRequests.isNotEmpty()) {
            postBatchUpdate(spreadsheetId, formatRequests, accessToken)
                .getOrElse { return Result.failure(it) }
        }
        return Result.success(updatedTabs)
    }

    private fun buildButiranTabFormatAndHeaderRequests(sheetId: Int): List<Map<String, Any>> {
        val blackColor = mapOf("red" to 0.0, "green" to 0.0, "blue" to 0.0)
        val headerFill = mapOf("red" to 0.92, "green" to 0.92, "blue" to 0.92)
        return listOf(
            mapOf(
                "updateSheetProperties" to mapOf(
                    "properties" to mapOf(
                        "sheetId" to sheetId,
                        "gridProperties" to mapOf("frozenRowCount" to 1)
                    ),
                    "fields" to "gridProperties.frozenRowCount"
                )
            ),
            mapOf(
                "repeatCell" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "startRowIndex" to 0,
                        "endRowIndex" to 1,
                        "startColumnIndex" to 0,
                        "endColumnIndex" to 8
                    ),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "backgroundColor" to headerFill,
                            "textFormat" to mapOf(
                                "bold" to true,
                                "fontSize" to 10,
                                "foregroundColor" to blackColor
                            ),
                            "horizontalAlignment" to "CENTER",
                            "verticalAlignment" to "MIDDLE",
                            "wrapStrategy" to "WRAP"
                        )
                    ),
                    "fields" to "userEnteredFormat(backgroundColor,textFormat,horizontalAlignment,verticalAlignment,wrapStrategy)"
                )
            ),
            mapOf(
                "repeatCell" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "startRowIndex" to 1,
                        "startColumnIndex" to 6,
                        "endColumnIndex" to 8
                    ),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "numberFormat" to mapOf(
                                "type" to "NUMBER",
                                "pattern" to "#,##0.00"
                            ),
                            "horizontalAlignment" to "RIGHT"
                        )
                    ),
                    "fields" to "userEnteredFormat(numberFormat,horizontalAlignment)"
                )
            ),
            mapOf(
                "updateCells" to mapOf(
                    "start" to mapOf("sheetId" to sheetId, "rowIndex" to 0, "columnIndex" to 0),
                    "rows" to listOf(
                        mapOf(
                            "values" to BUTIRAN_HEADERS.map { h ->
                                mapOf("userEnteredValue" to mapOf("stringValue" to h))
                            }
                        )
                    ),
                    "fields" to "userEnteredValue"
                )
            )
        )
    }

    private fun buildKategoriTabFormatAndHeaderRequests(sheetId: Int): List<Map<String, Any>> {
        val blackColor = mapOf("red" to 0.0, "green" to 0.0, "blue" to 0.0)
        val headerFill = mapOf("red" to 0.92, "green" to 0.92, "blue" to 0.92)
        return listOf(
            mapOf(
                "updateSheetProperties" to mapOf(
                    "properties" to mapOf(
                        "sheetId" to sheetId,
                        "gridProperties" to mapOf("frozenRowCount" to 1)
                    ),
                    "fields" to "gridProperties.frozenRowCount"
                )
            ),
            mapOf(
                "repeatCell" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "startRowIndex" to 0,
                        "endRowIndex" to 1,
                        "startColumnIndex" to 0,
                        "endColumnIndex" to 9
                    ),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "backgroundColor" to headerFill,
                            "textFormat" to mapOf(
                                "bold" to true,
                                "fontSize" to 10,
                                "foregroundColor" to blackColor
                            ),
                            "horizontalAlignment" to "CENTER",
                            "verticalAlignment" to "MIDDLE"
                        )
                    ),
                    "fields" to "userEnteredFormat(backgroundColor,textFormat,horizontalAlignment,verticalAlignment)"
                )
            ),
            mapOf(
                "updateCells" to mapOf(
                    "start" to mapOf("sheetId" to sheetId, "rowIndex" to 0, "columnIndex" to 0),
                    "rows" to listOf(
                        mapOf(
                            "values" to KATEGORI_HEADERS.map { h ->
                                mapOf("userEnteredValue" to mapOf("stringValue" to h))
                            }
                        )
                    ),
                    "fields" to "userEnteredValue"
                )
            )
        )
    }

    /**
     * Ensures all 12 month tabs (`Januari..Disember`) exist on [spreadsheetId].
     * For any newly created tab(s) (typically all 12 right after spreadsheet creation),
     * sends ONE single `spreadsheets.batchUpdate` request containing `updateSheetProperties`,
     * `mergeCells`, `updateDimensionProperties`, `repeatCell`, `updateBorders`, and `updateCells`.
     * Existing tabs are NEVER cleared or overwritten.
     */
    private fun ensureTwelveMonthTabsAndFormatNew(
        spreadsheetId: String,
        businessName: String,
        year: Int,
        accessToken: String
    ): Result<Map<String, Int>> {
        val existingTabs = fetchSpreadsheetTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        val defaultSheetEntry = existingTabs.entries.firstOrNull {
            it.key == "Sheet1" || it.key == "Helaian1"
        }

        val missingMonths = MONTH_TAB_NAMES.filter { monthTitle ->
            existingTabs.keys.none { it.equals(monthTitle, ignoreCase = true) }
        }
        if (missingMonths.isEmpty()) {
            return Result.success(existingTabs)
        }

        // Step 1: Create any missing month tabs (renaming default Sheet1 -> first missing month if appropriate)
        val createRequests = mutableListOf<Map<String, Any>>()
        val newlyCreatedTabNames = mutableListOf<String>()
        var defaultConsumed = false

        MONTH_TAB_NAMES.forEachIndexed { monthIdx, monthTitle ->
            if (existingTabs.keys.none { it.equals(monthTitle, ignoreCase = true) }) {
                newlyCreatedTabNames.add(monthTitle)
                if (!defaultConsumed && defaultSheetEntry != null && existingTabs.size == 1 && monthIdx == 0) {
                    defaultConsumed = true
                    createRequests.add(
                        mapOf(
                            "updateSheetProperties" to mapOf(
                                "properties" to mapOf(
                                    "sheetId" to defaultSheetEntry.value,
                                    "title" to monthTitle,
                                    "index" to monthIdx
                                ),
                                "fields" to "title,index"
                            )
                        )
                    )
                } else {
                    createRequests.add(
                        mapOf(
                            "addSheet" to mapOf(
                                "properties" to mapOf(
                                    "title" to monthTitle,
                                    "index" to monthIdx
                                )
                            )
                        )
                    )
                }
            }
        }

        if (createRequests.isNotEmpty()) {
            postBatchUpdate(spreadsheetId, createRequests, accessToken)
                .getOrElse { return Result.failure(it) }
        }

        // Fetch resolved sheetId (gid) map after creating the 12 tabs
        val updatedTabs = fetchSpreadsheetTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        // Step 2: ONE single spreadsheets.batchUpdate call formatting & scaffolding all newly created tabs
        val formatRequests = mutableListOf<Map<String, Any>>()
        for (tabName in newlyCreatedTabNames) {
            val gid = updatedTabs.entries.firstOrNull { it.key.equals(tabName, ignoreCase = true) }?.value
                ?: continue
            val monthNumber = MONTH_TAB_NAMES.indexOfFirst { it.equals(tabName, ignoreCase = true) } + 1
            if (monthNumber in 1..12) {
                formatRequests.addAll(
                    buildMonthTabFormatAndScaffoldRequests(
                        sheetId = gid,
                        businessName = businessName,
                        year = year,
                        monthNumber = monthNumber
                    )
                )
            }
        }

        if (formatRequests.isNotEmpty()) {
            postBatchUpdate(spreadsheetId, formatRequests, accessToken)
                .getOrElse { return Result.failure(it) }
        }

        return Result.success(updatedTabs)
    }

    /**
     * Builds all Sheets API v4 requests for a newly created month tab:
     * `updateSheetProperties`, `mergeCells`, `updateDimensionProperties`, `repeatCell`, `updateBorders`, `updateCells`.
     */
    fun buildMonthTabFormatAndScaffoldRequests(
        sheetId: Int,
        businessName: String,
        year: Int,
        monthNumber: Int
    ): List<Map<String, Any>> {
        val requests = mutableListOf<Map<String, Any>>()
        val monthName = getMonthTabName(monthNumber)
        val cleanBiz = businessName.trim().ifBlank { "Bisnes Saya" }

        val blackColor = mapOf("red" to 0.0, "green" to 0.0, "blue" to 0.0)
        val lightGreyHeaderFill = mapOf("red" to 0.90, "green" to 0.90, "blue" to 0.90)
        val lightGreySubHeaderFill = mapOf("red" to 0.94, "green" to 0.94, "blue" to 0.94)
        val mutedGreyText = mapOf("red" to 0.45, "green" to 0.45, "blue" to 0.45)
        val borderGrey = mapOf("red" to 0.25, "green" to 0.25, "blue" to 0.25)

        val thinBorder = mapOf("style" to "SOLID", "width" to 1, "color" to borderGrey)
        val mediumBottomBorder = mapOf("style" to "SOLID_MEDIUM", "width" to 2, "color" to blackColor)

        fun gridRange(r0: Int, r1: Int, c0: Int, c1: Int): Map<String, Any> = mapOf(
            "sheetId" to sheetId,
            "startRowIndex" to r0,
            "endRowIndex" to r1,
            "startColumnIndex" to c0,
            "endColumnIndex" to c1
        )

        // 1. updateSheetProperties: freeze rows 1 & 2, hide gridlines
        requests.add(
            mapOf(
                "updateSheetProperties" to mapOf(
                    "properties" to mapOf(
                        "sheetId" to sheetId,
                        "gridProperties" to mapOf(
                            "frozenRowCount" to 2,
                            "hideGridlines" to true
                        )
                    ),
                    "fields" to "gridProperties.frozenRowCount,gridProperties.hideGridlines"
                )
            )
        )

        // 2. mergeCells: Row 1 (A1:H1), Row 35 (A35:H35), Closing Labels (A36:B48), and Row 51 (A51:H51)
        requests.add(
            mapOf(
                "mergeCells" to mapOf(
                    "range" to gridRange(0, 1, 0, 8),
                    "mergeType" to "MERGE_ALL"
                )
            )
        )
        requests.add(
            mapOf(
                "mergeCells" to mapOf(
                    "range" to gridRange(34, 35, 0, 8),
                    "mergeType" to "MERGE_ALL"
                )
            )
        )
        for (r in 35..47) {
            requests.add(
                mapOf(
                    "mergeCells" to mapOf(
                        "range" to gridRange(r, r + 1, 0, 2),
                        "mergeType" to "MERGE_ALL"
                    )
                )
            )
        }
        requests.add(
            mapOf(
                "mergeCells" to mapOf(
                    "range" to gridRange(50, 51, 0, 8),
                    "mergeType" to "MERGE_ALL"
                )
            )
        )

        // 3. updateDimensionProperties: Column widths (A..F=95, G=105, H=200) & Row heights (row 1=24, rows 3..33=22)
        requests.add(
            mapOf(
                "updateDimensionProperties" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "dimension" to "COLUMNS",
                        "startIndex" to 0,
                        "endIndex" to 6
                    ),
                    "properties" to mapOf("pixelSize" to 95),
                    "fields" to "pixelSize"
                )
            )
        )
        requests.add(
            mapOf(
                "updateDimensionProperties" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "dimension" to "COLUMNS",
                        "startIndex" to 6,
                        "endIndex" to 7
                    ),
                    "properties" to mapOf("pixelSize" to 105),
                    "fields" to "pixelSize"
                )
            )
        )
        requests.add(
            mapOf(
                "updateDimensionProperties" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "dimension" to "COLUMNS",
                        "startIndex" to 7,
                        "endIndex" to 8
                    ),
                    "properties" to mapOf("pixelSize" to 200),
                    "fields" to "pixelSize"
                )
            )
        )
        requests.add(
            mapOf(
                "updateDimensionProperties" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "dimension" to "ROWS",
                        "startIndex" to 0,
                        "endIndex" to 1
                    ),
                    "properties" to mapOf("pixelSize" to 24),
                    "fields" to "pixelSize"
                )
            )
        )
        requests.add(
            mapOf(
                "updateDimensionProperties" to mapOf(
                    "range" to mapOf(
                        "sheetId" to sheetId,
                        "dimension" to "ROWS",
                        "startIndex" to 2,
                        "endIndex" to 33
                    ),
                    "properties" to mapOf("pixelSize" to 22),
                    "fields" to "pixelSize"
                )
            )
        )

        // 4. repeatCell: typography, fill, alignment, wrapping, money number format
        // Row 1 (A1:H1): bold, size 13, light grey fill, CENTER + MIDDLE, black text
        requests.add(
            mapOf(
                "repeatCell" to mapOf(
                    "range" to gridRange(0, 1, 0, 8),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "backgroundColor" to lightGreyHeaderFill,
                            "textFormat" to mapOf(
                                "bold" to true,
                                "fontSize" to 13,
                                "foregroundColor" to blackColor
                            ),
                            "horizontalAlignment" to "CENTER",
                            "verticalAlignment" to "MIDDLE"
                        )
                    ),
                    "fields" to "userEnteredFormat(backgroundColor,textFormat,horizontalAlignment,verticalAlignment)"
                )
            )
        )
        // Row 2 (A2:H2): bold, size 10, light grey fill, CENTER + MIDDLE, WRAP
        requests.add(
            mapOf(
                "repeatCell" to mapOf(
                    "range" to gridRange(1, 2, 0, 8),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "backgroundColor" to lightGreySubHeaderFill,
                            "textFormat" to mapOf(
                                "bold" to true,
                                "fontSize" to 10,
                                "foregroundColor" to blackColor
                            ),
                            "horizontalAlignment" to "CENTER",
                            "verticalAlignment" to "MIDDLE",
                            "wrapStrategy" to "WRAP"
                        )
                    ),
                    "fields" to "userEnteredFormat(backgroundColor,textFormat,horizontalAlignment,verticalAlignment,wrapStrategy)"
                )
            )
        )
        // Row 35 (A35:H35) & Row 51 (A51:H51): "TUTUP BUKU" / "RINGKASAN MINGGUAN", bold
        listOf(
            gridRange(34, 35, 0, 8),
            gridRange(50, 51, 0, 8)
        ).forEach { titleRange ->
            requests.add(
                mapOf(
                    "repeatCell" to mapOf(
                        "range" to titleRange,
                        "cell" to mapOf(
                            "userEnteredFormat" to mapOf(
                                "textFormat" to mapOf(
                                    "bold" to true,
                                    "fontSize" to 11,
                                    "foregroundColor" to blackColor
                                ),
                                "horizontalAlignment" to "LEFT",
                                "verticalAlignment" to "MIDDLE"
                            )
                        ),
                        "fields" to "userEnteredFormat(textFormat,horizontalAlignment,verticalAlignment)"
                    )
                )
            )
        }
        // Row 36 (A36:C36) & Row 52 (A52:H52): bold, size 10, light grey fill, CENTER + MIDDLE, WRAP
        listOf(
            gridRange(35, 36, 0, 3),
            gridRange(51, 52, 0, 8)
        ).forEach { subHeaderRange ->
            requests.add(
                mapOf(
                    "repeatCell" to mapOf(
                        "range" to subHeaderRange,
                        "cell" to mapOf(
                            "userEnteredFormat" to mapOf(
                                "backgroundColor" to lightGreySubHeaderFill,
                                "textFormat" to mapOf(
                                    "bold" to true,
                                    "fontSize" to 10,
                                    "foregroundColor" to blackColor
                                ),
                                "horizontalAlignment" to "CENTER",
                                "verticalAlignment" to "MIDDLE",
                                "wrapStrategy" to "WRAP"
                            )
                        ),
                        "fields" to "userEnteredFormat(backgroundColor,textFormat,horizontalAlignment,verticalAlignment,wrapStrategy)"
                    )
                )
            )
        }
        // Tarikh (A3:A33), Nota (H3:H33), Closing labels (A37:B48), Weekly Minggu (A53:A57): LEFT aligned
        listOf(
            gridRange(2, 33, 0, 1),
            gridRange(2, 33, 7, 8),
            gridRange(36, 48, 0, 2),
            gridRange(52, 57, 0, 1)
        ).forEach { leftRange ->
            requests.add(
                mapOf(
                    "repeatCell" to mapOf(
                        "range" to leftRange,
                        "cell" to mapOf(
                            "userEnteredFormat" to mapOf(
                                "textFormat" to mapOf(
                                    "fontSize" to 10,
                                    "foregroundColor" to blackColor
                                ),
                                "horizontalAlignment" to "LEFT",
                                "verticalAlignment" to "MIDDLE"
                            )
                        ),
                        "fields" to "userEnteredFormat(textFormat,horizontalAlignment,verticalAlignment)"
                    )
                )
            )
        }
        // Money cells (B3:G33, C37:C47, and B53:H57): "#,##0.00", RIGHT aligned
        listOf(
            gridRange(2, 33, 1, 7),
            gridRange(36, 47, 2, 3),
            gridRange(52, 57, 1, 8)
        ).forEach { moneyRange ->
            requests.add(
                mapOf(
                    "repeatCell" to mapOf(
                        "range" to moneyRange,
                        "cell" to mapOf(
                            "userEnteredFormat" to mapOf(
                                "numberFormat" to mapOf(
                                    "type" to "NUMBER",
                                    "pattern" to "#,##0.00"
                                ),
                                "textFormat" to mapOf(
                                    "fontSize" to 10,
                                    "foregroundColor" to blackColor
                                ),
                                "horizontalAlignment" to "RIGHT",
                                "verticalAlignment" to "MIDDLE"
                            )
                        ),
                        "fields" to "userEnteredFormat(numberFormat,textFormat,horizontalAlignment,verticalAlignment)"
                    )
                )
            )
        }
        // C48 (Tarikh Tutup value): RIGHT aligned
        requests.add(
            mapOf(
                "repeatCell" to mapOf(
                    "range" to gridRange(47, 48, 2, 3),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "textFormat" to mapOf(
                                "fontSize" to 10,
                                "foregroundColor" to blackColor
                            ),
                            "horizontalAlignment" to "RIGHT",
                            "verticalAlignment" to "MIDDLE"
                        )
                    ),
                    "fields" to "userEnteredFormat(textFormat,horizontalAlignment,verticalAlignment)"
                )
            )
        )
        // Row 42 (Untung Bersih in closing block A42:C42): bold
        requests.add(
            mapOf(
                "repeatCell" to mapOf(
                    "range" to gridRange(41, 42, 0, 3),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "textFormat" to mapOf(
                                "bold" to true,
                                "fontSize" to 10,
                                "foregroundColor" to blackColor
                            )
                        )
                    ),
                    "fields" to "userEnteredFormat.textFormat"
                )
            )
        )
        // Row 49 (A49:H49): small, grey
        requests.add(
            mapOf(
                "repeatCell" to mapOf(
                    "range" to gridRange(48, 49, 0, 8),
                    "cell" to mapOf(
                        "userEnteredFormat" to mapOf(
                            "textFormat" to mapOf(
                                "fontSize" to 8,
                                "foregroundColor" to mutedGreyText
                            ),
                            "horizontalAlignment" to "LEFT",
                            "verticalAlignment" to "MIDDLE"
                        )
                    ),
                    "fields" to "userEnteredFormat(textFormat,horizontalAlignment,verticalAlignment)"
                )
            )
        )

        // 5. updateBorders: thin borders around A2:H33, A36:C48, A52:H57; medium bottom under Row 2, Row 36, Row 52
        listOf(
            gridRange(1, 33, 0, 8),
            gridRange(35, 48, 0, 3),
            gridRange(51, 57, 0, 8)
        ).forEach { borderRange ->
            requests.add(
                mapOf(
                    "updateBorders" to mapOf(
                        "range" to borderRange,
                        "top" to thinBorder,
                        "bottom" to thinBorder,
                        "left" to thinBorder,
                        "right" to thinBorder,
                        "innerHorizontal" to thinBorder,
                        "innerVertical" to thinBorder
                    )
                )
            )
        }
        listOf(
            gridRange(1, 2, 0, 8),
            gridRange(35, 36, 0, 3),
            gridRange(51, 52, 0, 8)
        ).forEach { headerBorderRange ->
            requests.add(
                mapOf(
                    "updateBorders" to mapOf(
                        "range" to headerBorderRange,
                        "bottom" to mediumBottomBorder
                    )
                )
            )
        }

        // 6. updateCells: static 57-row scaffold labels, valid day dates, and zero-initialized weekly table
        val scaffoldRows = buildInitialMonthScaffoldRows(
            businessName = cleanBiz,
            year = year,
            monthNumber = monthNumber,
            monthName = monthName
        )
        val rowDataList = scaffoldRows.map { rowCells ->
            val valuesList = rowCells.map { cellVal ->
                when (cellVal) {
                    is Number -> mapOf("userEnteredValue" to mapOf("numberValue" to cellVal.toDouble()))
                    is String -> if (cellVal.isEmpty()) {
                        emptyMap<String, Any>()
                    } else {
                        mapOf("userEnteredValue" to mapOf("stringValue" to cellVal))
                    }
                    else -> emptyMap<String, Any>()
                }
            }
            mapOf("values" to valuesList)
        }
        requests.add(
            mapOf(
                "updateCells" to mapOf(
                    "start" to mapOf(
                        "sheetId" to sheetId,
                        "rowIndex" to 0,
                        "columnIndex" to 0
                    ),
                    "rows" to rowDataList,
                    "fields" to "userEnteredValue"
                )
            )
        )

        // 7. AddConditionalFormatRuleRequest at index 0: neutral pastel colour scale on B3:B33 (Jualan)
        requests.add(
            mapOf(
                "addConditionalFormatRule" to mapOf(
                    "index" to 0,
                    "rule" to mapOf(
                        "ranges" to listOf(gridRange(2, 33, 1, 2)),
                        "gradientRule" to mapOf(
                            "minpoint" to mapOf(
                                "type" to "MIN",
                                "color" to mapOf("red" to 0.96, "green" to 0.80, "blue" to 0.80)
                            ),
                            "midpoint" to mapOf(
                                "type" to "PERCENTILE",
                                "value" to "50",
                                "color" to mapOf("red" to 0.99, "green" to 0.96, "blue" to 0.82)
                            ),
                            "maxpoint" to mapOf(
                                "type" to "MAX",
                                "color" to mapOf("red" to 0.82, "green" to 0.92, "blue" to 0.82)
                            )
                        )
                    )
                )
            )
        )

        // 8. Three embedded charts anchored strictly below row 58 (A60, A79, J60)
        fun chartSourceRange(range: Map<String, Any>): Map<String, Any> = mapOf(
            "sourceRange" to mapOf("sources" to listOf(range))
        )

        fun overlayPosition(rowIndex: Int, columnIndex: Int, widthPx: Int, heightPx: Int): Map<String, Any> = mapOf(
            "overlayPosition" to mapOf(
                "anchorCell" to mapOf(
                    "sheetId" to sheetId,
                    "rowIndex" to rowIndex,
                    "columnIndex" to columnIndex
                ),
                "widthPixels" to widthPx,
                "heightPixels" to heightPx
            )
        )

        // Chart 1: "Jualan Harian" — COLUMN, Domain A3:A33, Series B3:B33, Anchor A60 (600x320), Legend bottom
        requests.add(
            mapOf(
                "addChart" to mapOf(
                    "chart" to mapOf(
                        "spec" to mapOf(
                            "title" to "Jualan Harian",
                            "basicChart" to mapOf(
                                "chartType" to "COLUMN",
                                "legendPosition" to "BOTTOM_LEGEND",
                                "headerCount" to 0,
                                "axis" to listOf(
                                    mapOf("position" to "BOTTOM_AXIS"),
                                    mapOf("position" to "LEFT_AXIS")
                                ),
                                "domains" to listOf(
                                    mapOf("domain" to chartSourceRange(gridRange(2, 33, 0, 1)))
                                ),
                                "series" to listOf(
                                    mapOf(
                                        "series" to chartSourceRange(gridRange(2, 33, 1, 2)),
                                        "targetAxis" to "LEFT_AXIS"
                                    )
                                )
                            )
                        ),
                        "position" to overlayPosition(rowIndex = 59, columnIndex = 0, widthPx = 600, heightPx = 320)
                    )
                )
            )
        )

        // Chart 2: "Jualan dan Untung Mingguan" — COLUMN, Domain A53:A57, Series B53:B57 & G53:G57, Anchor A79 (600x320), Legend bottom
        requests.add(
            mapOf(
                "addChart" to mapOf(
                    "chart" to mapOf(
                        "spec" to mapOf(
                            "title" to "Jualan dan Untung Mingguan",
                            "basicChart" to mapOf(
                                "chartType" to "COLUMN",
                                "legendPosition" to "BOTTOM_LEGEND",
                                "headerCount" to 0,
                                "axis" to listOf(
                                    mapOf("position" to "BOTTOM_AXIS"),
                                    mapOf("position" to "LEFT_AXIS")
                                ),
                                "domains" to listOf(
                                    mapOf("domain" to chartSourceRange(gridRange(52, 57, 0, 1)))
                                ),
                                "series" to listOf(
                                    mapOf(
                                        "series" to chartSourceRange(gridRange(52, 57, 1, 2)),
                                        "targetAxis" to "LEFT_AXIS"
                                    ),
                                    mapOf(
                                        "series" to chartSourceRange(gridRange(52, 57, 6, 7)),
                                        "targetAxis" to "LEFT_AXIS"
                                    )
                                )
                            )
                        ),
                        "position" to overlayPosition(rowIndex = 78, columnIndex = 0, widthPx = 600, heightPx = 320)
                    )
                )
            )
        )

        // Chart 3: "Pecahan Bulan Ini" — PIE, Domain A38:A42, Series C38:C42, Anchor J60 (380x320), Legend right
        requests.add(
            mapOf(
                "addChart" to mapOf(
                    "chart" to mapOf(
                        "spec" to mapOf(
                            "title" to "Pecahan Bulan Ini",
                            "pieChart" to mapOf(
                                "legendPosition" to "RIGHT_LEGEND",
                                "domain" to chartSourceRange(gridRange(37, 42, 0, 1)),
                                "series" to chartSourceRange(gridRange(37, 42, 2, 3))
                            )
                        ),
                        "position" to overlayPosition(rowIndex = 59, columnIndex = 9, widthPx = 380, heightPx = 320)
                    )
                )
            )
        )

        return requests
    }

    private fun buildInitialMonthScaffoldRows(
        businessName: String,
        year: Int,
        monthNumber: Int,
        monthName: String
    ): List<List<Any>> {
        val rows = MutableList<List<Any>>(57) { List(8) { "" } }
        // Row 1: Title
        rows[0] = listOf("$businessName — $monthName $year", "", "", "", "", "", "", "")
        // Row 2: Daily table headers
        rows[1] = DAILY_TABLE_HEADERS

        // Rows 3..33: Dates for valid days in this month; non-existent days stay empty
        val maxDay = daysInMonth(year, monthNumber)
        for (day in 1..maxDay) {
            rows[1 + day] = listOf(formatTarikhCell(year, monthNumber, day), "", "", "", "", "", "", "")
        }

        // Row 34: blank spacer (index 33)
        // Row 35: "TUTUP BUKU" (index 34)
        rows[34] = listOf("TUTUP BUKU", "", "", "", "", "", "", "")
        // Row 36: "Perkara" (merged A36:B36) | "RM" in C36 (index 35)
        rows[35] = listOf("Perkara", "", "RM", "", "", "", "", "")
        // Rows 37..48: Closing block labels (indices 36..47)
        CLOSING_LABELS.forEachIndexed { idx, label ->
            rows[36 + idx] = listOf(label, "", "", "", "", "", "", "")
        }
        // Row 49: Print footer (index 48)
        rows[48] = listOf("Dicetak pada -", "", "", "", "", "", "", "")
        // Row 50: blank spacer (index 49)
        // Row 51: "RINGKASAN MINGGUAN" (index 50)
        rows[50] = listOf("RINGKASAN MINGGUAN", "", "", "", "", "", "", "")
        // Row 52: Weekly table headers (index 51)
        rows[51] = WEEKLY_TABLE_HEADERS
        // Rows 53..57: Weekly buckets (indices 52..56), plain numeric zeros
        WEEKLY_BUCKET_LABELS.forEachIndexed { idx, bucketLabel ->
            rows[52 + idx] = listOf(bucketLabel, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }
        return rows
    }

    private fun writeSingleDayRowViaSheetsApi(
        spreadsheetId: String,
        businessName: String,
        year: Int,
        monthNumber: Int,
        dayOfMonth: Int,
        dayRowValues: List<Any>,
        weeklyRows: List<List<Any>>,
        accessToken: String
    ): Result<Unit> {
        ensureTwelveMonthTabsAndFormatNew(
            spreadsheetId = spreadsheetId,
            businessName = businessName,
            year = year,
            accessToken = accessToken
        ).getOrElse { return Result.failure(it) }

        val tabName = getMonthTabName(monthNumber)
        // Read ONLY Tarikh column A3:A33 to locate matching date row without touching other cells
        val dateColValues = readValuesRange(
            spreadsheetId = spreadsheetId,
            range = "$tabName!A3:A33",
            accessToken = accessToken
        ).getOrElse { emptyList() }

        val targetRowNumber = resolveDayRowNumber(
            dateColumnRows = dateColValues,
            year = year,
            monthNumber = monthNumber,
            dayOfMonth = dayOfMonth
        )
        val exactRange = "$tabName!A$targetRowNumber:H$targetRowNumber"
        writeValuesRange(
            spreadsheetId = spreadsheetId,
            range = exactRange,
            values = listOf(dayRowValues),
            accessToken = accessToken
        ).getOrElse { return Result.failure(it) }

        if (weeklyRows.isNotEmpty()) {
            writeValuesRange(
                spreadsheetId = spreadsheetId,
                range = "$tabName!A53:H57",
                values = weeklyRows,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }
        }
        return Result.success(Unit)
    }

    private fun writeMonthClosingBlockViaSheetsApi(
        spreadsheetId: String,
        businessName: String,
        year: Int,
        monthNumber: Int,
        closingRows: List<List<Any>>,
        weeklyRows: List<List<Any>>,
        accessToken: String
    ): Result<Unit> {
        ensureTwelveMonthTabsAndFormatNew(
            spreadsheetId = spreadsheetId,
            businessName = businessName,
            year = year,
            accessToken = accessToken
        ).getOrElse { return Result.failure(it) }

        val tabName = getMonthTabName(monthNumber)
        writeValuesRange(
            spreadsheetId = spreadsheetId,
            range = "$tabName!A37:C48",
            values = closingRows,
            accessToken = accessToken
        ).getOrElse { return Result.failure(it) }

        if (weeklyRows.isNotEmpty()) {
            writeValuesRange(
                spreadsheetId = spreadsheetId,
                range = "$tabName!A53:H57",
                values = weeklyRows,
                accessToken = accessToken
            ).getOrElse { return Result.failure(it) }
        }
        return Result.success(Unit)
    }

    private fun upsertButiranRowsViaSheetsApi(
        spreadsheetId: String,
        rowsToUpsert: List<ButiranRow>,
        accessToken: String
    ): Result<Unit> {
        if (rowsToUpsert.isEmpty()) return Result.success(Unit)
        ensureButiranAndKategoriTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        val existingRows = readValuesRange(
            spreadsheetId = spreadsheetId,
            range = "$BUTIRAN_TAB_NAME!A1:H",
            accessToken = accessToken
        ).getOrElse { emptyList() }

        val keyToRowNum = mutableMapOf<String, Int>()
        var lastPopulatedRowNum = 0
        existingRows.forEachIndexed { idx, cols ->
            if (cols.any { it.isNotBlank() }) {
                lastPopulatedRowNum = idx + 1
            }
            if (idx >= 1) {
                val key = butiranKeyFromRawRow(cols)
                if (key != null) {
                    keyToRowNum[key] = idx + 1
                }
            }
        }

        val dataUpdates = mutableListOf<Map<String, Any>>()
        val headerPresent = existingRows.firstOrNull()?.firstOrNull()?.trim()?.equals("Tarikh", ignoreCase = true) == true
        if (!headerPresent) {
            dataUpdates.add(
                mapOf(
                    "range" to "$BUTIRAN_TAB_NAME!A1:H1",
                    "majorDimension" to "ROWS",
                    "values" to listOf(BUTIRAN_HEADERS)
                )
            )
            if (lastPopulatedRowNum < 1) lastPopulatedRowNum = 1
        }

        var nextAppendRow = (lastPopulatedRowNum + 1).coerceAtLeast(2)
        val toAppend = mutableListOf<List<Any>>()
        val deduped = linkedMapOf<String, ButiranRow>()
        rowsToUpsert.forEach { row ->
            deduped[butiranKey(row.dateText, row.categoryName)] = row
        }

        deduped.forEach { (key, row) ->
            val valuesRow = butiranRowToValues(row)
            val matchedRowNum = keyToRowNum[key]
            if (matchedRowNum != null) {
                dataUpdates.add(
                    mapOf(
                        "range" to "$BUTIRAN_TAB_NAME!A$matchedRowNum:H$matchedRowNum",
                        "majorDimension" to "ROWS",
                        "values" to listOf(valuesRow)
                    )
                )
            } else {
                val assignedRow = nextAppendRow++
                keyToRowNum[key] = assignedRow
                toAppend.add(valuesRow)
            }
        }

        if (toAppend.isNotEmpty()) {
            val appendStart = nextAppendRow - toAppend.size
            val appendEnd = nextAppendRow - 1
            dataUpdates.add(
                mapOf(
                    "range" to "$BUTIRAN_TAB_NAME!A$appendStart:H$appendEnd",
                    "majorDimension" to "ROWS",
                    "values" to toAppend
                )
            )
        }

        if (dataUpdates.isEmpty()) return Result.success(Unit)
        return batchUpdateValues(
            spreadsheetId = spreadsheetId,
            data = dataUpdates,
            accessToken = accessToken
        )
    }

    private fun writeKategoriTabViaSheetsApi(
        spreadsheetId: String,
        categories: List<CategoryEntity>,
        accessToken: String
    ): Result<Unit> {
        ensureButiranAndKategoriTabs(spreadsheetId, accessToken)
            .getOrElse { return Result.failure(it) }

        val existingRows = readValuesRange(
            spreadsheetId = spreadsheetId,
            range = "$KATEGORI_TAB_NAME!A1:I",
            accessToken = accessToken
        ).getOrElse { emptyList() }
        val existingPopulatedCount = existingRows.indexOfLast { row -> row.any { it.isNotBlank() } } + 1

        val sortedCats = categories.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val rowsToWrite = mutableListOf<List<Any>>()
        rowsToWrite.add(KATEGORI_HEADERS)
        sortedCats.forEach { cat ->
            rowsToWrite.add(categoryToSheetRow(cat))
        }
        // Blank out trailing old rows in-place if category count shrank, never calling :clear
        while (rowsToWrite.size < existingPopulatedCount) {
            rowsToWrite.add(List(9) { "" })
        }

        return writeValuesRange(
            spreadsheetId = spreadsheetId,
            range = "$KATEGORI_TAB_NAME!A1:I${rowsToWrite.size}",
            values = rowsToWrite,
            accessToken = accessToken
        )
    }

    private fun batchUpdateValues(
        spreadsheetId: String,
        data: List<Map<String, Any>>,
        accessToken: String
    ): Result<Unit> {
        val bodyMap = mapOf(
            "valueInputOption" to "USER_ENTERED",
            "data" to data
        )
        val req = Request.Builder()
            .url("$sheetsApiBase/$spreadsheetId/values:batchUpdate")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(toJsonString(bodyMap).toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException("HTTP ${resp.code}: Gagal kemaskini data Google Sheet ($body)")
                )
            }
        }
        return Result.success(Unit)
    }

    private fun fetchSpreadsheetTabs(
        spreadsheetId: String,
        accessToken: String
    ): Result<LinkedHashMap<String, Int>> {
        val metaReq = Request.Builder()
            .url("$sheetsApiBase/$spreadsheetId?fields=sheets.properties")
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(metaReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || body.isBlank()) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}: Gagal menyemak tab Google Sheet"))
            }
            val metaJson = parseJsonObject(body) ?: emptyMap()
            val sheetsArr = metaJson["sheets"] as? List<*> ?: emptyList<Any?>()
            val map = linkedMapOf<String, Int>()
            for (item in sheetsArr) {
                val props = (item as? Map<*, *>)?.get("properties") as? Map<*, *> ?: continue
                val title = props["title"]?.toString()?.trim().orEmpty()
                val sheetId = (props["sheetId"] as? Number)?.toInt()
                if (title.isNotBlank() && sheetId != null) {
                    map[title] = sheetId
                }
            }
            return Result.success(map)
        }
    }

    private fun postBatchUpdate(
        spreadsheetId: String,
        requests: List<Map<String, Any>>,
        accessToken: String
    ): Result<Map<String, Any?>?> {
        val batchReqMap = mapOf("requests" to requests)
        val batchReq = Request.Builder()
            .url("$sheetsApiBase/$spreadsheetId:batchUpdate")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(toJsonString(batchReqMap).toRequestBody(jsonMediaType))
            .build()
        client.newCall(batchReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException("HTTP ${resp.code}: Gagal kemaskini format Google Sheet ($body)")
                )
            }
            return Result.success(parseJsonObject(body))
        }
    }

    private fun readValuesRange(
        spreadsheetId: String,
        range: String,
        accessToken: String
    ): Result<List<List<String>>> {
        val encodedRange = URLEncoder.encode(range, "UTF-8")
        val req = Request.Builder()
            .url("$sheetsApiBase/$spreadsheetId/values/$encodedRange")
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || body.isBlank()) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}"))
            }
            val json = parseJsonObject(body) ?: return Result.success(emptyList())
            return Result.success(jsonValuesToRows(json["values"]))
        }
    }

    private fun writeValuesRange(
        spreadsheetId: String,
        range: String,
        values: List<List<Any>>,
        accessToken: String
    ): Result<Unit> {
        val encodedWriteRange = URLEncoder.encode(range, "UTF-8")
        val updateMap = mapOf(
            "range" to range,
            "majorDimension" to "ROWS",
            "values" to values
        )
        val updateReq = Request.Builder()
            .url("$sheetsApiBase/$spreadsheetId/values/$encodedWriteRange?valueInputOption=USER_ENTERED")
            .addHeader("Authorization", "Bearer $accessToken")
            .put(toJsonString(updateMap).toRequestBody(jsonMediaType))
            .build()

        client.newCall(updateReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                return Result.failure(
                    IllegalStateException("HTTP ${resp.code}: Gagal tulis julat '$range'")
                )
            }
        }
        return Result.success(Unit)
    }

    private fun escapeDriveQuery(value: String): String =
        value.replace("\\", "\\\\").replace("'", "\\'")

    private fun findDriveFile(
        name: String,
        mimeType: String,
        parentId: String,
        accessToken: String
    ): Result<String?> {
        val escapedName = escapeDriveQuery(name)
        val escapedParent = escapeDriveQuery(parentId)
        val query = "name = '$escapedName' and mimeType = '$mimeType' and '$escapedParent' in parents and trashed = false"
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = "$driveApiBase?q=$encodedQuery&fields=files(id,name)&spaces=drive"

        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}: $body"))
            }
            val files = parseJsonObject(body)?.get("files") as? List<*>
            val firstObj = files?.firstOrNull() as? Map<*, *>
            val firstId = firstObj?.get("id")?.toString()
            return Result.success(firstId)
        }
    }

    private fun findOrCreateDriveFolder(
        folderName: String,
        parentId: String,
        accessToken: String
    ): Result<String> {
        val folderMime = "application/vnd.google-apps.folder"
        val existing = findDriveFile(
            name = folderName,
            mimeType = folderMime,
            parentId = parentId,
            accessToken = accessToken
        ).getOrElse { return Result.failure(it) }

        if (!existing.isNullOrBlank()) {
            return Result.success(existing)
        }

        val bodyMap = mapOf(
            "name" to folderName,
            "mimeType" to folderMime,
            "parents" to listOf(parentId)
        )
        val req = Request.Builder()
            .url("$driveApiBase?fields=id")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(toJsonString(bodyMap).toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}: Gagal cipta folder '$folderName'"))
            }
            val id = parseJsonObject(body)?.get("id")?.toString().orEmpty()
            if (id.isBlank()) {
                return Result.failure(IllegalStateException("Drive tidak memulangkan ID folder"))
            }
            return Result.success(id)
        }
    }

    private fun createDriveSpreadsheetInFolder(
        fileName: String,
        parentFolderId: String,
        accessToken: String
    ): Result<String> {
        val bodyMap = mapOf(
            "name" to fileName,
            "mimeType" to "application/vnd.google-apps.spreadsheet",
            "parents" to listOf(parentFolderId)
        )
        val req = Request.Builder()
            .url("$driveApiBase?fields=id")
            .addHeader("Authorization", "Bearer $accessToken")
            .post(toJsonString(bodyMap).toRequestBody(jsonMediaType))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}: Gagal cipta fail Google Sheet '$fileName'"))
            }
            val id = parseJsonObject(body)?.get("id")?.toString().orEmpty()
            if (id.isBlank()) {
                return Result.failure(IllegalStateException("Drive tidak memulangkan ID Google Sheet"))
            }
            return Result.success(id)
        }
    }

    private fun resolveBusinessName(explicitBusinessName: String, rootFolderName: String): String {
        val explicit = explicitBusinessName.trim()
        if (explicit.isNotBlank()) return explicit
        val fromFolder = rootFolderName.removeSuffix(" - RekodNiaga").trim()
        return fromFolder.ifBlank { "Bisnes Saya" }
    }

    /**
     * Resolves the exact 1-based sheet row (3..33) for [dayOfMonth] by inspecting `A3:A33`.
     */
    fun resolveDayRowNumber(
        dateColumnRows: List<List<String>>,
        year: Int,
        monthNumber: Int,
        dayOfMonth: Int
    ): Int {
        val maxDays = daysInMonth(year, monthNumber)
        val safeDay = dayOfMonth.coerceIn(1, maxDays)
        val targetDateText = formatTarikhCell(year, monthNumber, safeDay)

        // 1. Exact or parsed day match in A3:A33
        for (i in 0 until 31) {
            val cell = dateColumnRows.getOrNull(i)?.firstOrNull()?.trim().orEmpty()
            if (cell.isBlank()) continue
            if (cell.equals(targetDateText, ignoreCase = true) ||
                parseDayFromDateCell(cell, monthNumber, year) == safeDay
            ) {
                return 3 + i
            }
        }

        // 2. Default canonical row 2 + day if that slot is empty or unoccupied by another day
        val defaultIdx = safeDay - 1
        val cellAtDefault = dateColumnRows.getOrNull(defaultIdx)?.firstOrNull()?.trim().orEmpty()
        if (cellAtDefault.isBlank()) {
            return 3 + defaultIdx
        }

        // 3. Find chronological position in A3:A33
        for (i in 0 until 31) {
            val cell = dateColumnRows.getOrNull(i)?.firstOrNull()?.trim().orEmpty()
            if (cell.isBlank()) {
                return 3 + i
            }
            val existingDay = parseDayFromDateCell(cell, monthNumber, year)
            if (existingDay != null && existingDay > safeDay) {
                return 3 + i
            }
        }
        return 2 + safeDay
    }

    fun buildClosingBlockRows(closing: PeriodClosingEntity): List<List<Any>> {
        val dailyCashBalance = closing.cashExpected - closing.cashOpening + closing.cashWithdrawn
        return listOf(
            listOf("Jualan", "", closing.grossSales),
            listOf("Belian", "", closing.belianGoods),
            listOf("Modal", "", closing.bulkStock),
            listOf("Kos Jualan", "", closing.costOfSales),
            listOf("Overhead", "", closing.overhead),
            listOf("Untung Bersih", "", closing.netProfit),
            listOf("Tunai Awal", "", closing.cashOpening),
            listOf("Jumlah Baki Harian", "", dailyCashBalance),
            listOf("Wang Dikeluarkan", "", closing.cashWithdrawn),
            listOf("Tunai Akhir", "", closing.cashCounted),
            listOf("Beza", "", closing.cashVariance),
            listOf("Tarikh Tutup", "", closing.closedAt)
        )
    }

    fun parseMonthTabRows(
        monthTabName: String,
        monthNumber: Int,
        year: Int,
        rows: List<List<String>>
    ): MonthSheetRestorePayload {
        val dayRows = mutableListOf<ParsedMonthDayRow>()
        val maxDay = daysInMonth(year, monthNumber)

        // Rows 3..33 -> 0-based indices 2..32
        for (idx in 2..32) {
            val cols = rows.getOrNull(idx) ?: continue
            val dateCell = cols.getOrNull(0)?.trim().orEmpty()
            if (dateCell.isBlank()) continue
            val parsedDay = parseDayFromDateCell(dateCell, monthNumber, year)
                ?: (idx - 1).takeIf { it in 1..maxDay }
                ?: continue
            if (parsedDay !in 1..maxDay) continue

            val hasDataValue = (1..6).any { colIdx ->
                cols.getOrNull(colIdx)?.trim()?.isNotEmpty() == true
            } || cols.getOrNull(7)?.trim()?.isNotEmpty() == true

            if (!hasDataValue) continue

            val grossSales = parseSheetNumber(cols.getOrNull(1)) ?: 0.0
            val belianGoods = parseSheetNumber(cols.getOrNull(2)) ?: 0.0
            val costOfSales = parseSheetNumber(cols.getOrNull(3)) ?: 0.0
            val overhead = parseSheetNumber(cols.getOrNull(4)) ?: 0.0
            val cashInHand = parseSheetNumber(cols.getOrNull(5)) ?: 0.0
            val netProfit = parseSheetNumber(cols.getOrNull(6))
                ?: (grossSales - belianGoods - costOfSales - overhead)
            val notes = cols.getOrNull(7)?.trim().orEmpty()

            dayRows.add(
                ParsedMonthDayRow(
                    dayOfMonth = parsedDay,
                    dateText = dateCell,
                    grossSales = grossSales,
                    belianGoods = belianGoods,
                    costOfSales = costOfSales,
                    overhead = overhead,
                    cashInHand = cashInHand,
                    netProfit = netProfit,
                    notes = notes
                )
            )
        }

        // Closing block rows 37..48 -> 0-based indices 36..47 (value in Column C / index 2)
        val closingBlock = parseClosingBlockRows(rows)
        val weeklyRows = parseWeeklySummaryRows(rows)

        return MonthSheetRestorePayload(
            monthTabName = monthTabName,
            dayRows = dayRows.sortedBy { it.dayOfMonth },
            closingBlock = closingBlock,
            weeklyRows = weeklyRows
        )
    }

    private fun parseWeeklySummaryRows(rows: List<List<String>>): List<ParsedWeeklySummaryRow> {
        val result = mutableListOf<ParsedWeeklySummaryRow>()
        for (i in 0..4) {
            val cols = rows.getOrNull(52 + i) ?: continue
            val label = cols.getOrNull(0)?.trim().orEmpty()
            if (label.isBlank()) continue
            result.add(
                ParsedWeeklySummaryRow(
                    weekLabel = label,
                    grossSales = parseSheetNumber(cols.getOrNull(1)) ?: 0.0,
                    belianGoods = parseSheetNumber(cols.getOrNull(2)) ?: 0.0,
                    bulkStock = parseSheetNumber(cols.getOrNull(3)) ?: 0.0,
                    costOfSales = parseSheetNumber(cols.getOrNull(4)) ?: 0.0,
                    overhead = parseSheetNumber(cols.getOrNull(5)) ?: 0.0,
                    netProfit = parseSheetNumber(cols.getOrNull(6)) ?: 0.0,
                    cashEnding = parseSheetNumber(cols.getOrNull(7)) ?: 0.0
                )
            )
        }
        return result
    }

    private fun parseClosingBlockRows(rows: List<List<String>>): ParsedClosingBlock? {
        if (rows.size <= 47) return null
        val closedAt = rows.getOrNull(47)?.getOrNull(2)?.trim().orEmpty()
        if (closedAt.isBlank()) return null

        val grossSales = parseSheetNumber(rows.getOrNull(36)?.getOrNull(2)) ?: 0.0
        val belianGoods = parseSheetNumber(rows.getOrNull(37)?.getOrNull(2)) ?: 0.0
        val bulkStock = parseSheetNumber(rows.getOrNull(38)?.getOrNull(2)) ?: 0.0
        val costOfSales = parseSheetNumber(rows.getOrNull(39)?.getOrNull(2)) ?: 0.0
        val overhead = parseSheetNumber(rows.getOrNull(40)?.getOrNull(2)) ?: 0.0
        val netProfit = parseSheetNumber(rows.getOrNull(41)?.getOrNull(2)) ?: 0.0
        val cashOpening = parseSheetNumber(rows.getOrNull(42)?.getOrNull(2)) ?: 0.0
        val dailyCashBalance = parseSheetNumber(rows.getOrNull(43)?.getOrNull(2)) ?: 0.0
        val cashWithdrawn = parseSheetNumber(rows.getOrNull(44)?.getOrNull(2)) ?: 0.0
        val cashCounted = parseSheetNumber(rows.getOrNull(45)?.getOrNull(2)) ?: 0.0
        val cashVariance = parseSheetNumber(rows.getOrNull(46)?.getOrNull(2)) ?: 0.0

        return ParsedClosingBlock(
            grossSales = grossSales,
            belianGoods = belianGoods,
            bulkStock = bulkStock,
            costOfSales = costOfSales,
            overhead = overhead,
            netProfit = netProfit,
            cashOpening = cashOpening,
            dailyCashBalance = dailyCashBalance,
            cashWithdrawn = cashWithdrawn,
            cashCounted = cashCounted,
            cashVariance = cashVariance,
            closedAt = closedAt
        )
    }

    private fun parseDayFromDateCell(raw: String, monthNumber: Int, year: Int): Int? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null

        // "1 Dis 2026"
        val spaceMatch = Regex("^(\\d{1,2})\\s+([A-Za-z]+)\\s+(\\d{4})$").matchEntire(trimmed)
        if (spaceMatch != null) {
            return spaceMatch.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 }
        }

        // "2026-12-01"
        val isoMatch = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matchEntire(trimmed)
        if (isoMatch != null) {
            val y = isoMatch.groupValues[1].toIntOrNull()
            val m = isoMatch.groupValues[2].toIntOrNull()
            val d = isoMatch.groupValues[3].toIntOrNull()
            if (y == year && m == monthNumber && d != null && d in 1..31) return d
        }

        // "1/12/2026" or "01-12-2026"
        val slashMatch = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{2,4})$").matchEntire(trimmed)
        if (slashMatch != null) {
            return slashMatch.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 }
        }

        return trimmed.toIntOrNull()?.takeIf { it in 1..31 }
    }

    private fun parseSheetNumber(raw: String?): Double? {
        val clean = raw?.trim()
            ?.replace(",", "")
            ?.replace("RM", "", ignoreCase = true)
            ?.trim()
            ?: return null
        if (clean.isBlank()) return null
        return clean.toDoubleOrNull()
    }

    fun parseKategoriRows(rows: List<List<String>>): List<SheetCategoryRow> {
        if (rows.isEmpty()) return emptyList()
        val startIndex = if (rows.first().firstOrNull()?.trim()?.equals("name", ignoreCase = true) == true) 1 else 0
        val result = mutableListOf<SheetCategoryRow>()
        for (idx in startIndex until rows.size) {
            val cols = rows[idx]
            val name = cols.getOrNull(0)?.trim().orEmpty()
            if (name.isBlank()) continue
            val rawType = cols.getOrNull(1)?.trim()?.uppercase(Locale.ROOT).orEmpty()
            val catType = when (rawType) {
                CategoryType.SALES.name, CategoryType.EXPENSE.name, CategoryType.CAPITAL.name -> rawType
                else -> CategoryType.EXPENSE.name
            }
            val subGroup = cols.getOrNull(2)?.trim().orEmpty().ifBlank { "UMUM" }
            val isOverhead = parseSheetBoolean(cols.getOrNull(3), default = false)
            val isPaidFromCash = parseSheetBoolean(cols.getOrNull(4), default = (catType == CategoryType.EXPENSE.name))
            val defaultAmount = parseSheetNumber(cols.getOrNull(5)) ?: 0.0
            val sortOrder = cols.getOrNull(6)?.trim()?.toDoubleOrNull()?.toInt() ?: (result.size + 1)
            val isActive = parseSheetBoolean(cols.getOrNull(7), default = true)
            val isBelianGoods = parseSheetBoolean(cols.getOrNull(8), default = false)
            result.add(
                SheetCategoryRow(
                    name = name,
                    categoryType = catType,
                    subGroup = subGroup,
                    isOverhead = isOverhead,
                    isPaidFromCash = isPaidFromCash,
                    defaultAmount = defaultAmount,
                    sortOrder = sortOrder,
                    isActive = isActive,
                    isBelianGoods = isBelianGoods
                )
            )
        }
        return result
    }

    fun parseButiranRows(rows: List<List<String>>): List<ButiranRow> {
        if (rows.isEmpty()) return emptyList()
        val firstCell = rows.first().firstOrNull()?.trim().orEmpty()
        val startIndex = if (firstCell.equals("Tarikh", ignoreCase = true)) 1 else 0
        val result = mutableListOf<ButiranRow>()
        for (idx in startIndex until rows.size) {
            val cols = rows[idx]
            val rawDate = cols.getOrNull(0)?.trim().orEmpty()
            val categoryName = cols.getOrNull(3)?.trim().orEmpty()
            if (rawDate.isBlank() || categoryName.isBlank()) continue

            val parsedDate = parseButiranDate(rawDate)
            val dayCol = cols.getOrNull(1)?.trim()?.toDoubleOrNull()?.toInt()
            val monthCol = cols.getOrNull(2)?.trim()?.toDoubleOrNull()?.toInt()
            val day = (dayCol ?: parsedDate?.first ?: continue).takeIf { it in 1..31 } ?: continue
            val month = (monthCol ?: parsedDate?.second ?: continue).takeIf { it in 1..12 } ?: continue
            val year = parsedDate?.third
            val normalizedDate = if (year != null) {
                formatButiranDate(year, month, day)
            } else {
                rawDate
            }

            val rawType = cols.getOrNull(4)?.trim()?.uppercase(Locale.ROOT).orEmpty()
            val jenis = when (rawType) {
                CategoryType.SALES.name, CategoryType.EXPENSE.name, CategoryType.CAPITAL.name -> rawType
                else -> CategoryType.EXPENSE.name
            }
            val gunaCash = parseSheetBoolean(cols.getOrNull(5), default = false)
            val currentData = parseSheetNumber(cols.getOrNull(6)) ?: 0.0
            val updateData = parseSheetNumber(cols.getOrNull(7)) ?: currentData

            result.add(
                ButiranRow(
                    dateText = normalizedDate,
                    dayOfMonth = day,
                    monthNumber = month,
                    year = year,
                    categoryName = categoryName,
                    categoryType = jenis,
                    isPaidFromCash = gunaCash,
                    currentData = currentData,
                    updateData = updateData
                )
            )
        }
        return result
    }

    private fun parseSheetBoolean(raw: String?, default: Boolean): Boolean {
        val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (clean.isBlank()) return default
        return when (clean) {
            "ya", "yes", "true", "1" -> true
            "tidak", "no", "false", "0" -> false
            else -> default
        }
    }

    private fun butiranKeyFromRawRow(cols: List<String>): String? {
        val rawDate = cols.getOrNull(0)?.trim().orEmpty()
        val category = cols.getOrNull(3)?.trim().orEmpty()
        if (rawDate.isBlank() || category.isBlank()) return null
        val parsed = parseButiranDate(rawDate)
        val normalizedDate = if (parsed != null) {
            formatButiranDate(parsed.third, parsed.second, parsed.first)
        } else {
            rawDate
        }
        return butiranKey(normalizedDate, category)
    }

    private fun butiranRowToValues(row: ButiranRow): List<Any> = listOf(
        row.dateText,
        row.dayOfMonth,
        row.monthNumber,
        row.categoryName,
        row.categoryType,
        if (row.isPaidFromCash) "Ya" else "Tidak",
        row.currentData,
        row.updateData
    )

    private fun categoryToSheetRow(cat: CategoryEntity): List<Any> = listOf(
        cat.name,
        cat.categoryType,
        cat.subGroup,
        cat.isOverhead,
        cat.isPaidFromCash,
        cat.defaultAmount,
        cat.sortOrder,
        cat.isActive,
        cat.isBelianGoods
    )

    private fun buildAppsScriptDayPayload(
        businessName: String,
        sheet: MonthlySheetEntity,
        dayOfMonth: Int,
        dayRowValues: List<Any>,
        weeklyRows: List<List<Any>> = emptyList(),
        butiranRows: List<ButiranRow> = emptyList(),
        categories: List<CategoryEntity> = emptyList()
    ): Map<String, Any> {
        val (rootFolderName, sheetFileName) = buildYearlyDriveNames(businessName, sheet.year)
        return mapOf(
            "action" to "SYNC_DAILY_ROW",
            "rootFolderName" to rootFolderName,
            "yearFolderName" to sheet.year.toString(),
            "sheetFileName" to sheetFileName,
            "spreadsheetId" to sheet.spreadsheetId,
            "year" to sheet.year,
            "monthNumber" to sheet.monthNumber,
            "monthTabName" to getMonthTabName(sheet.monthNumber),
            "businessName" to businessName,
            "dayOfMonth" to dayOfMonth,
            "targetRow" to (2 + dayOfMonth),
            "dayRow" to dayRowValues,
            "weeklyRows" to weeklyRows,
            "butiranRows" to butiranRows.map { butiranRowToValues(it) },
            "kategoriRows" to categories.sortedWith(compareBy({ it.sortOrder }, { it.id })).map { categoryToSheetRow(it) },
            "monthTabs" to MONTH_TAB_NAMES
        )
    }

    private fun jsonValuesToRows(rawValues: Any?): List<List<String>> {
        val outer = rawValues as? List<*> ?: return emptyList()
        val result = ArrayList<List<String>>(outer.size)
        for (rowObj in outer) {
            val rowList = rowObj as? List<*> ?: continue
            val cells = ArrayList<String>(rowList.size)
            for (cell in rowList) {
                val cellStr = when (cell) {
                    null -> ""
                    is Double -> if (cell % 1.0 == 0.0) cell.toLong().toString() else cell.toString()
                    else -> cell.toString()
                }
                cells.add(cellStr)
            }
            result.add(cells)
        }
        return result
    }

    companion object {
        const val BUTIRAN_TAB_NAME = "Butiran"
        const val KATEGORI_TAB_NAME = "Kategori"

        val MONTH_TAB_NAMES = listOf(
            "Januari", "Februari", "Mac", "April", "Mei", "Jun",
            "Julai", "Ogos", "September", "Oktober", "November", "Disember"
        )

        val SHORT_MONTH_NAMES = listOf(
            "Jan", "Feb", "Mac", "Apr", "Mei", "Jun",
            "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis"
        )

        val DAILY_TABLE_HEADERS = listOf(
            "Tarikh",
            "Jualan",
            "Belian",
            "Kos Jualan",
            "Overhead",
            "Tunai",
            "Untung Bersih",
            "Nota"
        )

        val BUTIRAN_HEADERS = listOf(
            "Tarikh",
            "Hari",
            "Bulan",
            "Kategori",
            "Jenis",
            "Guna Cash",
            "Data Semasa",
            "Kemaskini Data"
        )

        val KATEGORI_HEADERS = listOf(
            "name",
            "categoryType",
            "subGroup",
            "isOverhead",
            "isPaidFromCash",
            "defaultAmount",
            "sortOrder",
            "isActive",
            "isBelianGoods"
        )

        val CLOSING_LABELS = listOf(
            "Jualan",
            "Belian",
            "Modal",
            "Kos Jualan",
            "Overhead",
            "Untung Bersih",
            "Tunai Awal",
            "Jumlah Baki Harian",
            "Wang Dikeluarkan",
            "Tunai Akhir",
            "Beza",
            "Tarikh Tutup"
        )

        val WEEKLY_TABLE_HEADERS = listOf(
            "Minggu",
            "Jualan",
            "Belian",
            "Modal",
            "Kos Jualan",
            "Overhead",
            "Untung Bersih",
            "Tunai Akhir"
        )

        val WEEKLY_BUCKET_LABELS = listOf(
            "1 - 7",
            "8 - 14",
            "15 - 21",
            "22 - 28",
            "29 - 31"
        )

        fun getMonthTabName(monthNumber: Int): String =
            MONTH_TAB_NAMES.getOrElse((monthNumber - 1).coerceIn(0, 11)) { "Bulan" }

        fun getShortMonthName(monthNumber: Int): String =
            SHORT_MONTH_NAMES.getOrElse((monthNumber - 1).coerceIn(0, 11)) { "Bln" }

        fun formatTarikhCell(year: Int, monthNumber: Int, dayOfMonth: Int): String =
            "$dayOfMonth ${getShortMonthName(monthNumber)} $year"

        fun formatButiranDate(year: Int, monthNumber: Int, dayOfMonth: Int): String =
            String.format(Locale.US, "%02d/%02d/%04d", dayOfMonth, monthNumber, year)

        fun butiranKey(dateText: String, categoryName: String): String =
            "${dateText.trim()}|${categoryName.trim().uppercase(Locale.ROOT)}"

        fun buildButiranRowsForDay(
            year: Int,
            monthNumber: Int,
            dayOfMonth: Int,
            entries: List<DailyEntryEntity>
        ): List<ButiranRow> {
            val dateText = formatButiranDate(year, monthNumber, dayOfMonth)
            return entries.map { entry ->
                ButiranRow(
                    dateText = dateText,
                    dayOfMonth = dayOfMonth,
                    monthNumber = monthNumber,
                    year = year,
                    categoryName = entry.categoryName.trim(),
                    categoryType = entry.categoryType,
                    isPaidFromCash = entry.isPaidFromCash,
                    currentData = entry.currentData,
                    updateData = entry.updateData
                )
            }
        }

        fun parseButiranDate(raw: String): Triple<Int, Int, Int>? {
            val trimmed = raw.trim()
            val dmy = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})$").matchEntire(trimmed)
            if (dmy != null) {
                val d = dmy.groupValues[1].toIntOrNull() ?: return null
                val m = dmy.groupValues[2].toIntOrNull() ?: return null
                val y = dmy.groupValues[3].toIntOrNull() ?: return null
                if (d in 1..31 && m in 1..12 && y in 1900..2999) {
                    return Triple(d, m, y)
                }
            }
            val ymd = Regex("^(\\d{4})[/-](\\d{1,2})[/-](\\d{1,2})$").matchEntire(trimmed)
            if (ymd != null) {
                val y = ymd.groupValues[1].toIntOrNull() ?: return null
                val m = ymd.groupValues[2].toIntOrNull() ?: return null
                val d = ymd.groupValues[3].toIntOrNull() ?: return null
                if (d in 1..31 && m in 1..12 && y in 1900..2999) {
                    return Triple(d, m, y)
                }
            }
            return null
        }

        fun daysInMonth(year: Int, monthNumber: Int): Int {
            val cal = Calendar.getInstance()
            cal.set(Calendar.YEAR, year)
            cal.set(Calendar.MONTH, (monthNumber - 1).coerceIn(0, 11))
            cal.set(Calendar.DAY_OF_MONTH, 1)
            return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        }

        fun buildYearlyDriveNames(businessName: String, year: Int): Pair<String, String> {
            val cleanBiz = businessName.trim().ifBlank { "Bisnes Saya" }
            val sanitizedPrefix = cleanBiz
                .replace(Regex("[^a-zA-Z0-9]+"), "_")
                .trim('_')
                .ifBlank { "Bisnes" }
            val rootFolderName = "$cleanBiz - RekodNiaga"
            val yearlyFileName = "${sanitizedPrefix}_RekodNiaga_$year"
            return rootFolderName to yearlyFileName
        }

        fun formatPrintTimestamp(): String {
            val cal = Calendar.getInstance()
            val day = cal.get(Calendar.DAY_OF_MONTH)
            val month = getShortMonthName(cal.get(Calendar.MONTH) + 1)
            val year = cal.get(Calendar.YEAR)
            val timePart = SimpleDateFormat("h:mm a", Locale.US).format(Date(cal.timeInMillis))
            return "$day $month $year, $timePart"
        }

        private fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val APPS_SCRIPT_TEMPLATE = """
            function doPost(e) {
              var data = JSON.parse(e.postData.contents);
              var rootName = data.rootFolderName || "Bisnes Saya - RekodNiaga";
              var yearName = String(data.yearFolderName || "2026");
              var fileName = data.sheetFileName || ("Bisnes_RekodNiaga_" + yearName);

              var rootIter = DriveApp.getFoldersByName(rootName);
              var rootFolder = rootIter.hasNext() ? rootIter.next() : DriveApp.createFolder(rootName);

              var yearIter = rootFolder.getFoldersByName(yearName);
              var yearFolder = yearIter.hasNext() ? yearIter.next() : rootFolder.createFolder(yearName);

              var fileIter = yearFolder.getFilesByName(fileName);
              var ss;
              var isNewFile = false;
              if (fileIter.hasNext()) {
                ss = SpreadsheetApp.open(fileIter.next());
              } else {
                ss = SpreadsheetApp.create(fileName);
                isNewFile = true;
                DriveApp.getFileById(ss.getId()).moveTo(yearFolder);
              }

              var monthTabs = data.monthTabs || [
                "Januari","Februari","Mac","April","Mei","Jun",
                "Julai","Ogos","September","Oktober","November","Disember"
              ];
              for (var i = 0; i < monthTabs.length; i++) {
                var name = monthTabs[i];
                if (!ss.getSheetByName(name)) {
                  if (isNewFile && i === 0 && ss.getSheets().length === 1) {
                    ss.getSheets()[0].setName(name);
                  } else {
                    ss.insertSheet(name);
                  }
                }
              }

              var tabName = data.monthTabName || "Januari";
              var sheet = ss.getSheetByName(tabName);
              if (sheet && data.action === "SYNC_DAILY_ROW" && data.dayRow) {
                var rowNum = Number(data.targetRow || 3);
                sheet.getRange(rowNum, 1, 1, 8).setValues([data.dayRow]);
                if (data.weeklyRows && data.weeklyRows.length === 5) {
                  sheet.getRange(53, 1, 5, 8).setValues(data.weeklyRows);
                }
                if (data.butiranRows && data.butiranRows.length > 0) {
                  var bSheet = ss.getSheetByName("Butiran") || ss.insertSheet("Butiran");
                  if (bSheet.getLastRow() === 0) {
                    bSheet.appendRow(["Tarikh","Hari","Bulan","Kategori","Jenis","Guna Cash","Data Semasa","Kemaskini Data"]);
                  }
                  var existing = bSheet.getDataRange().getValues();
                  for (var j = 0; j < data.butiranRows.length; j++) {
                    var bRow = data.butiranRows[j];
                    var matchedRow = -1;
                    for (var r = 1; r < existing.length; r++) {
                      if (String(existing[r][0]).trim() === String(bRow[0]).trim() &&
                          String(existing[r][3]).trim().toUpperCase() === String(bRow[3]).trim().toUpperCase()) {
                        matchedRow = r + 1;
                        break;
                      }
                    }
                    if (matchedRow > 0) {
                      bSheet.getRange(matchedRow, 1, 1, 8).setValues([bRow]);
                    } else {
                      bSheet.appendRow(bRow);
                    }
                  }
                }
                if (data.kategoriRows && data.kategoriRows.length > 0) {
                  var kSheet = ss.getSheetByName("Kategori") || ss.insertSheet("Kategori");
                  var kHeader = ["name","categoryType","subGroup","isOverhead","isPaidFromCash","defaultAmount","sortOrder","isActive","isBelianGoods"];
                  kSheet.getRange(1, 1, 1, 9).setValues([kHeader]);
                  kSheet.getRange(2, 1, data.kategoriRows.length, 9).setValues(data.kategoriRows);
                }
              } else if (sheet && data.action === "SYNC_MONTH_CLOSING" && data.closingRows) {
                sheet.getRange(37, 1, 12, 3).setValues(data.closingRows);
                if (data.weeklyRows && data.weeklyRows.length === 5) {
                  sheet.getRange(53, 1, 5, 8).setValues(data.weeklyRows);
                }
              }

              return ContentService.createTextOutput(JSON.stringify({
                status: "STATUS: BERJAYA",
                folderId: yearFolder.getId(),
                spreadsheetId: ss.getId(),
                fileUrl: ss.getUrl()
              })).setMimeType(ContentService.MimeType.JSON);
            }
        """.trimIndent()
    }
}
