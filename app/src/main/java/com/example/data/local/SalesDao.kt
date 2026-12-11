package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SalesDao {

    // Monthly Sheets
    @Query("SELECT * FROM monthly_sheets ORDER BY year DESC, monthNumber DESC")
    fun observeAllSheets(): Flow<List<MonthlySheetEntity>>

    @Query("SELECT * FROM monthly_sheets ORDER BY year DESC, monthNumber DESC")
    suspend fun getAllSheetsOnce(): List<MonthlySheetEntity>

    @Query("SELECT * FROM monthly_sheets WHERE sheetId = :sheetId LIMIT 1")
    suspend fun getSheetById(sheetId: String): MonthlySheetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSheet(sheet: MonthlySheetEntity)

    @Query("UPDATE monthly_sheets SET isCreatedOnRemote = :isCreated, lastSyncedAt = :syncedAt, driveFolderId = :folderId, spreadsheetId = :spreadsheetId WHERE sheetId = :sheetId")
    suspend fun updateSheetRemoteMetadata(
        sheetId: String,
        isCreated: Boolean,
        syncedAt: Long,
        folderId: String,
        spreadsheetId: String
    )

    @Query("UPDATE monthly_sheets SET rootFolderName = :rootFolderName, sheetFileName = :sheetFileName, spreadsheetId = :spreadsheetId, driveFolderId = :folderId, isCreatedOnRemote = :isCreated, lastSyncedAt = :syncedAt WHERE sheetId = :sheetId")
    suspend fun updateSheetBusinessLink(
        sheetId: String,
        rootFolderName: String,
        sheetFileName: String,
        spreadsheetId: String,
        folderId: String,
        isCreated: Boolean,
        syncedAt: Long
    )

    @Query("UPDATE monthly_sheets SET dailySalesTarget = :target WHERE sheetId = :sheetId")
    suspend fun updateSheetDailyTarget(sheetId: String, target: Double)

    // Categories
    @Query("SELECT * FROM categories WHERE isActive = 1 ORDER BY sortOrder ASC, id ASC")
    fun observeActiveCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, id ASC")
    fun observeAllCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE isActive = 1 ORDER BY sortOrder ASC, id ASC")
    suspend fun getActiveCategoriesOnce(): List<CategoryEntity>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllCategoriesOnce(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun getCategoryCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategory(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<CategoryEntity>)

    @Update
    suspend fun updateCategory(category: CategoryEntity)

    @Query("UPDATE categories SET isPaidFromCash = :paidFromCash WHERE id = :categoryId")
    suspend fun updateCategoryPaidFromCash(categoryId: Int, paidFromCash: Boolean)

    @Query("SELECT * FROM categories WHERE isBelianGoods = 1")
    suspend fun getBelianGoodsCategoriesOnce(): List<CategoryEntity>

    @Query("UPDATE categories SET isBelianGoods = 0 WHERE id != :keepCategoryId AND isBelianGoods = 1")
    suspend fun clearBelianGoodsExcept(keepCategoryId: Int)

    @Query("DELETE FROM categories WHERE id = :categoryId")
    suspend fun deleteCategory(categoryId: Int)

    // Daily Entries
    @Query("SELECT * FROM daily_entries WHERE sheetId = :sheetId AND dayOfMonth = :day ORDER BY id ASC")
    fun observeEntriesForDay(sheetId: String, day: Int): Flow<List<DailyEntryEntity>>

    @Query("SELECT * FROM daily_entries WHERE sheetId = :sheetId AND dayOfMonth = :day ORDER BY id ASC")
    suspend fun getEntriesForDayOnce(sheetId: String, day: Int): List<DailyEntryEntity>

    @Query("SELECT * FROM daily_entries WHERE sheetId = :sheetId ORDER BY dayOfMonth ASC, id ASC")
    fun observeAllEntriesForSheet(sheetId: String): Flow<List<DailyEntryEntity>>

    @Query("SELECT * FROM daily_entries WHERE sheetId = :sheetId ORDER BY dayOfMonth ASC, id ASC")
    suspend fun getAllEntriesForSheetOnce(sheetId: String): List<DailyEntryEntity>

    @Query("SELECT * FROM daily_entries WHERE sheetId = :sheetId AND dayOfMonth BETWEEN :startDay AND :endDay ORDER BY dayOfMonth ASC, id ASC")
    suspend fun getEntriesForDayRangeOnce(sheetId: String, startDay: Int, endDay: Int): List<DailyEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDailyEntries(entries: List<DailyEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDailyEntry(entry: DailyEntryEntity)

    @Query("UPDATE daily_entries SET isPaidFromCash = :paidFromCash WHERE sheetId = :sheetId AND dayOfMonth = :day AND categoryId = :categoryId")
    suspend fun updateEntryPaidFromCash(sheetId: String, day: Int, categoryId: Int, paidFromCash: Boolean)

    // Daily Summaries
    @Query("SELECT * FROM daily_summaries WHERE sheetId = :sheetId AND dayOfMonth = :day LIMIT 1")
    fun observeSummaryForDay(sheetId: String, day: Int): Flow<DailySummaryEntity?>

    @Query("SELECT * FROM daily_summaries WHERE sheetId = :sheetId AND dayOfMonth = :day LIMIT 1")
    suspend fun getSummaryForDayOnce(sheetId: String, day: Int): DailySummaryEntity?

    @Query("SELECT * FROM daily_summaries WHERE sheetId = :sheetId ORDER BY dayOfMonth ASC")
    fun observeSummariesForSheet(sheetId: String): Flow<List<DailySummaryEntity>>

    @Query("SELECT * FROM daily_summaries WHERE sheetId = :sheetId ORDER BY dayOfMonth ASC")
    suspend fun getSummariesForSheetOnce(sheetId: String): List<DailySummaryEntity>

    @Query("SELECT * FROM daily_summaries WHERE isSyncedToSheet = 0")
    suspend fun getUnsyncedSummaries(): List<DailySummaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDailySummary(summary: DailySummaryEntity)

    @Query("UPDATE daily_summaries SET isSyncedToSheet = :isSynced WHERE sheetId = :sheetId AND dayOfMonth = :day")
    suspend fun markDaySynced(sheetId: String, day: Int, isSynced: Boolean)

    // Period Closings
    @Query("SELECT * FROM period_closings WHERE sheetId = :sheetId AND periodType = :periodType AND periodKey = :periodKey LIMIT 1")
    suspend fun getClosing(sheetId: String, periodType: String, periodKey: String): PeriodClosingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClosing(entity: PeriodClosingEntity): Long

    @Query("SELECT * FROM period_closings WHERE sheetId = :sheetId AND (periodStart LIKE :monthPrefix || '%' OR periodKey LIKE :monthPrefix || '%') ORDER BY periodType ASC, periodStart ASC")
    suspend fun listClosingsByMonth(sheetId: String, monthPrefix: String): List<PeriodClosingEntity>

    @Query("SELECT * FROM period_closings WHERE sheetId = :sheetId AND (periodStart LIKE :monthPrefix || '%' OR periodKey LIKE :monthPrefix || '%') ORDER BY periodType ASC, periodStart ASC")
    fun observeClosingsByMonth(sheetId: String, monthPrefix: String): Flow<List<PeriodClosingEntity>>

    @Query("SELECT * FROM period_closings WHERE reopenedAt IS NULL ORDER BY periodEnd DESC")
    fun observeAllActiveClosings(): Flow<List<PeriodClosingEntity>>

    @Query("SELECT * FROM period_closings WHERE periodType = :periodType AND periodEnd < :periodStart AND reopenedAt IS NULL ORDER BY periodEnd DESC LIMIT 1")
    suspend fun getPreviousClosedClosing(periodType: String, periodStart: String): PeriodClosingEntity?

    @Query("DELETE FROM period_closings")
    suspend fun clearAllPeriodClosings()

    @Query("DELETE FROM daily_entries WHERE sheetId = :sheetId")
    suspend fun deleteEntriesForSheet(sheetId: String)

    @Query("DELETE FROM daily_summaries WHERE sheetId = :sheetId")
    suspend fun deleteSummariesForSheet(sheetId: String)

    @Query("DELETE FROM daily_entries")
    suspend fun clearAllDailyEntries()

    @Query("DELETE FROM daily_summaries")
    suspend fun clearAllDailySummaries()

    @Query("DELETE FROM monthly_sheets")
    suspend fun clearAllSheets()

    @Query("DELETE FROM categories")
    suspend fun clearAllCategories()

    @Transaction
    suspend fun saveDaySubmission(
        entries: List<DailyEntryEntity>,
        summary: DailySummaryEntity
    ) {
        insertDailyEntries(entries)
        insertDailySummary(summary)
    }

    @Transaction
    suspend fun eraseAllDataTransaction(includeCategories: Boolean) {
        clearAllDailyEntries()
        clearAllDailySummaries()
        clearAllPeriodClosings()
        clearAllSheets()
        if (includeCategories) {
            clearAllCategories()
        }
    }
}
