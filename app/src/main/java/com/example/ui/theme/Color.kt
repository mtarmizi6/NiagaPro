package com.example.ui.theme

import androidx.compose.ui.graphics.Color

enum class AppThemePreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val isDark: Boolean,
    val previewPrimary: Color,
    val previewAccent: Color,
    val previewBg: Color
) {
    EMERALD_NIAGA(
        id = "EMERALD_NIAGA",
        title = "Emerald Niaga",
        subtitle = "Hijau Zamrud Korporat & Segar",
        isDark = false,
        previewPrimary = Color(0xFF065F46),
        previewAccent = Color(0xFF10B981),
        previewBg = Color(0xFFF4FBF7)
    ),
    ROYAL_BLUE(
        id = "ROYAL_BLUE",
        title = "Biru Korporat Diraja",
        subtitle = "Biru Eksekutif Perbankan Digital",
        isDark = false,
        previewPrimary = Color(0xFF1E3A8A),
        previewAccent = Color(0xFF2563EB),
        previewBg = Color(0xFFF1F5F9)
    ),
    OBSIDIAN_GOLD(
        id = "OBSIDIAN_GOLD",
        title = "Obsidian Emas (Dark)",
        subtitle = "Tema Gelap Mewah & Kontras Tinggi",
        isDark = true,
        previewPrimary = Color(0xFFF59E0B),
        previewAccent = Color(0xFF34D399),
        previewBg = Color(0xFF0F172A)
    ),
    WARM_TERRACOTTA(
        id = "WARM_TERRACOTTA",
        title = "Terracotta & Olive",
        subtitle = "Gaya Kafe & Usahawan Moden",
        isDark = false,
        previewPrimary = Color(0xFF9A3412),
        previewAccent = Color(0xFF65A30D),
        previewBg = Color(0xFFFAF7F2)
    );

    companion object {
        fun fromId(id: String): AppThemePreset {
            return entries.find { it.id == id } ?: EMERALD_NIAGA
        }
    }
}

// Semantic status colors
val ProfitGreen = Color(0xFF059669)
val ProfitGreenDark = Color(0xFF34D399)
val ExpenseRed = Color(0xFFDC2626)
val ExpenseRedDark = Color(0xFFF87171)
val WarningAmber = Color(0xFFD97706)
