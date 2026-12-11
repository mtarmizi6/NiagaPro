package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class CategoryType {
    SALES,      // Jualan Masuk (cth: CASH, QR)
    EXPENSE,    // Kos / Gaji Keluar (cth: AIS, GAS, GAJI PEKERJA 1, BELIAN)
    CAPITAL     // Modal / Belian Stok Pukal (TIDAK dikira dalam jualan/untung harian; hanya dikira dalam PnL Mingguan & Bulanan semasa closing)
}

@Entity(tableName = "monthly_sheets")
data class MonthlySheetEntity(
    @PrimaryKey val sheetId: String,                 // e.g., "Nov_2026"
    val monthNumber: Int,                            // 1..12
    val year: Int,                                   // e.g., 2026
    val displayName: String,                         // e.g., "November 2026"
    val rootFolderName: String = "Bisnes Saya - RekodNiaga",
    val yearFolderName: String = year.toString(),    // e.g., "2026"
    val driveFolderId: String = "",                  // ID Folder Tahun di Google Drive
    val sheetFileName: String = "Rekod_Jualan_${sheetId}", // 1 Fail Sheet bagi setiap Bulan
    val spreadsheetId: String,                       // ID Fail Spreadsheet sebenar bagi bulan tersebut
    val dailySalesTarget: Double = 350.0,            // Sasaran jualan harian (RM)
    val isCreatedOnRemote: Boolean = false,
    val lastSyncedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val drivePathDisplay: String
        get() = "$rootFolderName / $yearFolderName / $sheetFileName"
}

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,                // e.g., "CASH", "QR", "AIS", "GAS", "GAJI PEKERJA 1", "BELIAN", "BELIAN STOK PUKAL"
    val categoryType: String,        // "SALES", "EXPENSE", or "CAPITAL"
    val subGroup: String = "UMUM",   // "JUALAN TUNAI", "JUALAN QR", "BAHAN", "GAJI", "OVERHEAD", "STOK & BELIAN"
    val isPaidFromCash: Boolean = true, // Jika EXPENSE/CAPITAL: adakah dibayar guna duit CASH jualan hari itu?
    val isCashBalanceCategory: Boolean = false, // True untuk baris "CASH" (Baki Cash Di Tangan)
    val sortOrder: Int = 0,
    val isActive: Boolean = true,
    val defaultAmount: Double = 0.0,
    @ColumnInfo(defaultValue = "0")
    val isOverhead: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val isBelianGoods: Boolean = false
)

@Entity(
    tableName = "daily_entries",
    indices = [Index(value = ["sheetId", "dayOfMonth", "categoryId"], unique = true)]
)
data class DailyEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sheetId: String,             // e.g., "Nov_2026"
    val dayOfMonth: Int,             // 1..31
    val categoryId: Int,
    val categoryName: String,
    val categoryType: String,        // "SALES", "EXPENSE", or "CAPITAL"
    val isPaidFromCash: Boolean = true,
    val currentData: Double,         // Lajur "Data Semasa"
    val updateData: Double,          // Lajur "Kemaskini Data"
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "daily_summaries",
    primaryKeys = ["sheetId", "dayOfMonth"]
)
data class DailySummaryEntity(
    val sheetId: String,
    val dayOfMonth: Int,
    val cashInHand: Double = 0.0,            // Baki Cash Di Tangan (Input baris CASH)
    val cashLinkedExpenses: Double = 0.0,    // Jumlah Kos yang dibayar guna duit Cash hari itu
    val totalCashCollection: Double = 0.0,   // Baki Cash Di Tangan + Kos Guna Cash = Jumlah Kutipan Cash Sebenar
    val nonCashSales: Double = 0.0,          // Jualan QR / Bank Transfer
    val grossSales: Double,                  // totalCashCollection + nonCashSales = Jumlah Jualan Kasar Sebenar
    val totalExpenses: Double,               // Jumlah semua kos operasi harian (tidak termasuk MODAL)
    val netProfit: Double,                   // Untung Operasi Harian = grossSales - totalExpenses (tidak termasuk MODAL)
    val totalCapital: Double = 0.0,          // Jumlah Modal (CAPITAL) direkod pada hari ini — hanya ditolak dalam PnL Mingguan/Bulanan semasa Closing
    val statusText: String,                  // e.g. "STATUS: BERJAYA"
    val notes: String = "",                  // Nota catatan harian
    val isSyncedToSheet: Boolean = false,
    val lastSubmittedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "period_closings",
    indices = [Index(value = ["sheetId", "periodType", "periodKey"], unique = true)]
)
data class PeriodClosingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sheetId: String,
    val periodType: String,        // "WEEK" atau "MONTH"
    val periodKey: String,         // minggu: "2026-W50", bulan: "2026-12"
    val periodStart: String,       // yyyy-MM-dd
    val periodEnd: String,         // yyyy-MM-dd
    val grossSales: Double,
    @ColumnInfo(defaultValue = "0.0")
    val belianGoods: Double = 0.0,
    val costOfSales: Double,
    val grossProfit: Double,
    val bulkStock: Double,
    val operatingProfit: Double,
    val overhead: Double,
    val netProfit: Double,
    val cashOpening: Double,       // tunai dalam tangan pada awal tempoh
    val cashWithdrawn: Double,     // wang dikeluarkan untuk diri sendiri
    val cashExpected: Double,      // dikira oleh sistem
    val cashCounted: Double,       // ditaip oleh pengguna masa tutup
    val cashVariance: Double,      // cashCounted - cashExpected
    val notes: String = "",
    val closedAt: String,
    val reopenedAt: String? = null // null selagi belum dibuka semula
)

