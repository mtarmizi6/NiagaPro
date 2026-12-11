package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppDatabaseMigrationTest {

    @Test
    fun migration7to8_flagsOnlyBelianExpense_addsBelianGoodsToClosings_andPreservesExistingRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_7_8_test.db"
        context.deleteDatabase(dbName)

        // 1. Seed a real SQLite v7 database with pre-existing categories and a period_closings row
        val v7Helper = object : SQLiteOpenHelper(context, dbName, null, 7) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `monthly_sheets` (
                        `sheetId` TEXT NOT NULL,
                        `monthNumber` INTEGER NOT NULL,
                        `year` INTEGER NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `rootFolderName` TEXT NOT NULL,
                        `yearFolderName` TEXT NOT NULL,
                        `driveFolderId` TEXT NOT NULL,
                        `sheetFileName` TEXT NOT NULL,
                        `spreadsheetId` TEXT NOT NULL,
                        `dailySalesTarget` REAL NOT NULL,
                        `isCreatedOnRemote` INTEGER NOT NULL,
                        `lastSyncedAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sheetId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `categories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `categoryType` TEXT NOT NULL,
                        `subGroup` TEXT NOT NULL,
                        `isPaidFromCash` INTEGER NOT NULL,
                        `isCashBalanceCategory` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `defaultAmount` REAL NOT NULL,
                        `isOverhead` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sheetId` TEXT NOT NULL,
                        `dayOfMonth` INTEGER NOT NULL,
                        `categoryId` INTEGER NOT NULL,
                        `categoryName` TEXT NOT NULL,
                        `categoryType` TEXT NOT NULL,
                        `isPaidFromCash` INTEGER NOT NULL,
                        `currentData` REAL NOT NULL,
                        `updateData` REAL NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_daily_entries_sheetId_dayOfMonth_categoryId` ON `daily_entries` (`sheetId`, `dayOfMonth`, `categoryId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_summaries` (
                        `sheetId` TEXT NOT NULL,
                        `dayOfMonth` INTEGER NOT NULL,
                        `cashInHand` REAL NOT NULL,
                        `cashLinkedExpenses` REAL NOT NULL,
                        `totalCashCollection` REAL NOT NULL,
                        `nonCashSales` REAL NOT NULL,
                        `grossSales` REAL NOT NULL,
                        `totalExpenses` REAL NOT NULL,
                        `netProfit` REAL NOT NULL,
                        `totalCapital` REAL NOT NULL,
                        `statusText` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `isSyncedToSheet` INTEGER NOT NULL,
                        `lastSubmittedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sheetId`, `dayOfMonth`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `period_closings` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sheetId` TEXT NOT NULL,
                        `periodType` TEXT NOT NULL,
                        `periodKey` TEXT NOT NULL,
                        `periodStart` TEXT NOT NULL,
                        `periodEnd` TEXT NOT NULL,
                        `grossSales` REAL NOT NULL,
                        `costOfSales` REAL NOT NULL,
                        `grossProfit` REAL NOT NULL,
                        `bulkStock` REAL NOT NULL,
                        `operatingProfit` REAL NOT NULL,
                        `overhead` REAL NOT NULL,
                        `netProfit` REAL NOT NULL,
                        `cashOpening` REAL NOT NULL,
                        `cashWithdrawn` REAL NOT NULL,
                        `cashExpected` REAL NOT NULL,
                        `cashCounted` REAL NOT NULL,
                        `cashVariance` REAL NOT NULL,
                        `notes` TEXT NOT NULL,
                        `closedAt` TEXT NOT NULL,
                        `reopenedAt` TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_period_closings_sheetId_periodType_periodKey` ON `period_closings` (`sheetId`, `periodType`, `periodKey`)"
                )

                // Existing v7 categories
                db.execSQL("INSERT INTO categories VALUES (1, 'CASH', 'SALES', 'BAKI TUNAI DI TANGAN', 0, 1, 1, 1, 0.0, 0)")
                db.execSQL("INSERT INTO categories VALUES (2, 'QR', 'SALES', 'JUALAN QR / DUITNOW', 0, 0, 2, 1, 0.0, 0)")
                db.execSQL("INSERT INTO categories VALUES (3, 'AIS', 'EXPENSE', 'BAHAN MENTAH', 1, 0, 3, 1, 0.0, 0)")
                db.execSQL("INSERT INTO categories VALUES (7, 'BELIAN', 'EXPENSE', 'STOK & BELIAN', 1, 0, 7, 1, 0.0, 0)")
                db.execSQL("INSERT INTO categories VALUES (8, 'BELIAN STOK PUKAL', 'CAPITAL', 'STOK & BELIAN', 0, 0, 8, 1, 0.0, 0)")
                db.execSQL("INSERT INTO categories VALUES (11, 'SEWA', 'EXPENSE', 'OVERHEAD', 0, 0, 11, 1, 0.0, 1)")

                // Existing v7 closed snapshot
                db.execSQL(
                    """
                    INSERT INTO period_closings (
                        id, sheetId, periodType, periodKey, periodStart, periodEnd,
                        grossSales, costOfSales, grossProfit, bulkStock, operatingProfit, overhead, netProfit,
                        cashOpening, cashWithdrawn, cashExpected, cashCounted, cashVariance, notes, closedAt, reopenedAt
                    ) VALUES (
                        1, 'Dis_2026', 'MONTH', '2026-12', '2026-12-01', '2026-12-31',
                        1200.0, 300.0, 900.0, 200.0, 700.0, 100.0, 600.0,
                        50.0, 40.0, 800.0, 800.0, 0.0, 'Tutup Disember v7', '2026-12-31 21:40:00', NULL
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        v7Helper.writableDatabase.close()
        v7Helper.close()

        // 2. Open with Room at version 8 using MIGRATION_7_8 (NO destructive fallback)
        val migratedDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()

        try {
            val categories = migratedDb.salesDao().getAllCategoriesOnce()
            assertEquals(6, categories.size)

            val belian = categories.first { it.id == 7 }
            assertEquals("BELIAN", belian.name)
            assertTrue(belian.isBelianGoods)

            categories.filter { it.id != 7 }.forEach { other ->
                assertFalse("Category ${other.name} should have isBelianGoods = false", other.isBelianGoods)
            }

            val closing = migratedDb.salesDao().getClosing("Dis_2026", "MONTH", "2026-12")
            assertNotNull(closing)
            assertEquals(0.0, closing!!.belianGoods, 0.001)
            assertEquals(1200.0, closing.grossSales, 0.001)
            assertEquals(600.0, closing.netProfit, 0.001)
            assertEquals("Tutup Disember v7", closing.notes)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}
