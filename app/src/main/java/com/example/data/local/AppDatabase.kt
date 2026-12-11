package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MonthlySheetEntity::class,
        CategoryEntity::class,
        DailyEntryEntity::class,
        DailySummaryEntity::class,
        PeriodClosingEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun salesDao(): SalesDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE daily_summaries ADD COLUMN totalCapital REAL NOT NULL DEFAULT 0.0"
                )
                // Add default MODAL category for existing installations if not already present
                db.execSQL(
                    """
                    INSERT INTO categories (name, categoryType, subGroup, isPaidFromCash, isCashBalanceCategory, sortOrder, isActive, defaultAmount)
                    SELECT 'MODAL', 'CAPITAL', 'MODAL PERNIAGAAN', 0, 0, 8, 1, 0.0
                    WHERE NOT EXISTS (SELECT 1 FROM categories WHERE categoryType = 'CAPITAL' OR UPPER(name) = 'MODAL')
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE categories ADD COLUMN isOverhead INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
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
            }
        }

        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE categories ADD COLUMN isBelianGoods INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE period_closings ADD COLUMN belianGoods REAL NOT NULL DEFAULT 0.0"
                )
                db.execSQL(
                    "UPDATE categories SET isBelianGoods = 1 WHERE categoryType = 'EXPENSE' AND UPPER(TRIM(name)) = 'BELIAN'"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "rekod_niaga_offline.db"
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
