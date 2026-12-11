package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.CategoryType
import com.example.data.repository.SalesRepository
import com.example.ui.EditableRowState
import com.example.ui.SalesUiState
import com.example.ui.theme.ExpenseRed
import com.example.ui.theme.ProfitGreen
import com.example.util.ReportExportManager
import java.util.Calendar
import java.util.Locale

@Composable
fun DailyEntryScreen(
    uiState: SalesUiState,
    onSelectDay: (Int) -> Unit,
    onJumpToToday: () -> Unit,
    onSelectSheet: (String) -> Unit,
    onCreateNewMonthlySheet: (Int, Int) -> Unit,
    onCurrentDataChange: (Int, String) -> Unit,
    onUpdateDataChange: (Int, String) -> Unit,
    onSetFocusedCategory: (Int) -> Unit,
    onTogglePaidFromCash: (Int) -> Unit,
    onDayNotesChange: (String) -> Unit,
    onUpdateSalesTarget: (Double) -> Unit,
    onCopyCurrentToUpdate: () -> Unit,
    onToggleApplyMode: (Boolean) -> Unit,
    onSubmitData: () -> Unit,
    onPullFromGoogleSheet: () -> Unit,
    onShareWhatsApp: () -> Unit,
    onSharePngReceipt: () -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showNewMonthDialog by remember { mutableStateOf(false) }
    var showSheetDropdown by remember { mutableStateOf(false) }
    var showTargetEditDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("daily_entry_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Top Yearly Drive Folder & Monthly Sheet Selector Bar
        item {
            MonthlySheetHeaderBar(
                uiState = uiState,
                showDropdown = showSheetDropdown,
                onToggleDropdown = { showSheetDropdown = it },
                onSelectSheet = {
                    showSheetDropdown = false
                    onSelectSheet(it)
                },
                onOpenNewMonthModal = { showNewMonthDialog = true },
                onPullFromGoogleSheet = onPullFromGoogleSheet
            )
        }

        // 2. Live Financial Summary Card + Daily Sales Target Progress + vs Yesterday Comparison
        item {
            LiveProfitHeroCard(
                uiState = uiState,
                onEditSalesTarget = { showTargetEditDialog = true }
            )
        }

        // 3. Linked Cash Drawer Reconciliation Card (Baki Cash + Kos Guna Cash = Jumlah Kutipan Cash)
        item {
            CashReconciliationCard(uiState = uiState)
        }

        // 4. Day Selector (Hari 1 .. 31) + "Hari Ini" Quick Button
        item {
            DaySelectorCard(
                selectedDay = uiState.selectedDay,
                recordedDays = uiState.monthSummaries.map { it.dayOfMonth }.toSet(),
                onSelectDay = onSelectDay,
                onJumpToToday = onJumpToToday
            )
        }

        // 5. Main Spreadsheet Ledger Card (Kategori + Hubungkait | Data Semasa | Kemaskini Data + Quick Chips)
        item {
            SpreadsheetLedgerCard(
                uiState = uiState,
                onCurrentDataChange = onCurrentDataChange,
                onUpdateDataChange = onUpdateDataChange,
                onSetFocusedCategory = onSetFocusedCategory,
                onTogglePaidFromCash = onTogglePaidFromCash,
                onDayNotesChange = onDayNotesChange,
                onCopyCurrentToUpdate = onCopyCurrentToUpdate,
                onToggleApplyMode = onToggleApplyMode,
                onSubmitData = onSubmitData
            )
        }

        // 6. Quick Export & Share Actions Bar (Resit PNG, WhatsApp Teks, CSV, PDF)
        item {
            QuickExportActionsCard(
                onSharePngReceipt = onSharePngReceipt,
                onShareWhatsApp = onShareWhatsApp,
                onExportCsv = onExportCsv,
                onExportPdf = onExportPdf
            )
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showNewMonthDialog) {
        NewMonthSheetDialog(
            onDismiss = { showNewMonthDialog = false },
            onConfirm = { month, year ->
                showNewMonthDialog = false
                onCreateNewMonthlySheet(month, year)
            }
        )
    }

    if (showTargetEditDialog) {
        SalesTargetEditDialog(
            currentTarget = uiState.dailySalesTarget,
            onDismiss = { showTargetEditDialog = false },
            onSave = { newTarget ->
                showTargetEditDialog = false
                onUpdateSalesTarget(newTarget)
            }
        )
    }
}

@Composable
private fun MonthlySheetHeaderBar(
    uiState: SalesUiState,
    showDropdown: Boolean,
    onToggleDropdown: (Boolean) -> Unit,
    onSelectSheet: (String) -> Unit,
    onOpenNewMonthModal: () -> Unit,
    onPullFromGoogleSheet: () -> Unit
) {
    val sheet = uiState.selectedSheet

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Breadcrumb Badge showing Google Drive Yearly Folder Structure
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = "Folder Tahun Google Drive",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Google Drive: ${sheet?.rootFolderName ?: "RekodNiaga Pro"} / Folder ${sheet?.yearFolderName ?: "2026"} / ${sheet?.sheetFileName ?: "Rekod_Jualan_Nov_2026"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("drive_folder_path_text")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Sheet Dropdown Trigger
                Box {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleDropdown(true) }
                            .testTag("sheet_selector_button"),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CreateNewFolder,
                                contentDescription = "Pilih Fail Bulanan",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = sheet?.displayName ?: "November 2026",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Fail: ${sheet?.sheetFileName ?: "Rekod_Jualan_Nov_2026"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Senarai Bulan",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showDropdown,
                        onDismissRequest = { onToggleDropdown(false) }
                    ) {
                        uiState.sheets.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = "${item.displayName} (Folder ${item.yearFolderName})",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Fail: ${item.sheetFileName}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                },
                                onClick = { onSelectSheet(item.sheetId) }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "+ Cipta Fail Bulan / Folder Tahun Baru",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            onClick = {
                                onToggleDropdown(false)
                                onOpenNewMonthModal()
                            }
                        )
                    }
                }

                // Right actions: New Month + Pull from Google Sheet
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenNewMonthModal,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("new_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddCircleOutline,
                            contentDescription = "Bulan Baru",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Bulan Baru", style = MaterialTheme.typography.labelMedium)
                    }

                    IconButton(
                        onClick = onPullFromGoogleSheet,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pull_sheet_button")
                    ) {
                        if (uiState.isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = "Tarik Data Semasa dari Google Sheet",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Last Updated Audit Log & Sync Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = "Log Masa",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    val lastTime = uiState.daySummary?.lastSubmittedAt
                    Text(
                        text = if (lastTime != null) {
                            "Dikemaskini: ${ReportExportManager.formatTimestampMalay(lastTime)}"
                        } else {
                            "Belum dikemaskini untuk Hari ${uiState.selectedDay}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = if (uiState.daySummary?.isSyncedToSheet == true) "✓ Terselaras Drive" else "● Storan Offline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun LiveProfitHeroCard(
    uiState: SalesUiState,
    onEditSalesTarget: () -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_profit_hero_card"),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(primaryColor, secondaryColor)
                    )
                )
                .padding(18.dp)
        ) {
            Column {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "UNTUNG BERSIH (HARI ${uiState.selectedDay})",
                        style = MaterialTheme.typography.labelMedium,
                        color = onPrimary.copy(alpha = 0.85f)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = ReportExportManager.formatCurrencyGrouped(uiState.liveCurrentNetProfit),
                        style = MaterialTheme.typography.displayMedium,
                        color = onPrimary,
                        modifier = Modifier.testTag("net_profit_value_text")
                    )

                    uiState.daySummary?.lastSubmittedAt?.let { savedAt ->
                        Text(
                            text = "Disimpan " + ReportExportManager.formatTime24(savedAt),
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 12.sp,
                            color = onPrimary.copy(alpha = 0.85f),
                            maxLines = 1
                        )
                    }

                    // Performance comparison vs Previous Day badge
                    uiState.vsYesterdayPercentChange?.let { diffPct ->
                        val sign = if (diffPct >= 0) "+" else ""
                        Text(
                            text = "${sign}${String.format(Locale.US, "%.1f", diffPct)}% jualan berbanding Hari ${uiState.selectedDay - 1}",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 12.sp,
                            color = onPrimary.copy(alpha = 0.92f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Daily Sales Target Progress Bar
                Surface(
                    color = onPrimary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onEditSalesTarget() }
                        .testTag("sales_target_progress_box")
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Flag,
                                    contentDescription = "Sasaran Jualan",
                                    tint = onPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Sasaran Jualan Harian: ${ReportExportManager.formatCurrency(uiState.dailySalesTarget)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 12.sp,
                                    color = onPrimary
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${uiState.targetProgressPercent}% Tercapai",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 12.sp,
                                    color = onPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Ubah Sasaran",
                                    tint = onPrimary.copy(alpha = 0.8f),
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { uiState.targetProgressRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = onPrimary,
                            trackColor = onPrimary.copy(alpha = 0.25f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Gross Sales (Total Cash Collection + QR)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(onPrimary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TrendingUp,
                                    contentDescription = "Jualan Kasar",
                                    tint = onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Jualan Kasar Sebenar",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 12.sp,
                                color = onPrimary.copy(alpha = 0.85f)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = ReportExportManager.formatCurrencyGrouped(uiState.liveCurrentGrossSales),
                            style = MaterialTheme.typography.titleSmall,
                            color = onPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Total Expenses
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(onPrimary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TrendingDown,
                                    contentDescription = "Kos",
                                    tint = onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Semua Kos & Gaji",
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 12.sp,
                                color = onPrimary.copy(alpha = 0.85f)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = ReportExportManager.formatCurrencyGrouped(uiState.liveCurrentTotalExpenses),
                            style = MaterialTheme.typography.titleSmall,
                            color = onPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (uiState.liveCurrentTotalCapital > 0.0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = onPrimary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("daily_capital_info_banner")
                    ) {
                        Text(
                            text = "Modal Direkod: ${ReportExportManager.formatCurrencyGrouped(uiState.liveCurrentTotalCapital)} (Tidak dikira Jualan/Untung Harian, Ditolak di Closing Mingguan/Bulanan)",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 12.sp,
                            color = onPrimary.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dedicated visual card explaining the Linked Category Cash Reconciliation logic:
 * Baki Cash Di Tangan + Kos Dibayar Guna Cash = Jumlah Kutipan Cash Sebenar
 */
@Composable
private fun CashReconciliationCard(uiState: SalesUiState) {
    val saved = uiState.savedMetrics
    val upd = uiState.updateMetrics

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cash_reconciliation_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Link,
                        contentDescription = "Hubungkait Tunai",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "Hubungkait Tunai: Kiraan Kutipan Cash Sebenar",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Auto kira duit jualan Cash yang telah digunakan untuk bayar barang/gaji",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Visual Equation Row: [ Baki Cash ] + [ Kos Guna Cash ] = [ Jumlah Kutipan Cash ]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ReconcileFormulaBox(
                    title = "Baki Cash Di Tangan",
                    subtitle = "(Input CASH)",
                    amountText = ReportExportManager.formatCurrency(saved.cashInHand),
                    updateText = "Kemaskini: ${ReportExportManager.formatCurrency(upd.cashInHand)}",
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    textColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "+",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                ReconcileFormulaBox(
                    title = "Kos Guna Cash",
                    subtitle = "(🔗 Item Berkaitan)",
                    amountText = ReportExportManager.formatCurrency(saved.cashLinkedExpenses),
                    updateText = "Kemaskini: ${ReportExportManager.formatCurrency(upd.cashLinkedExpenses)}",
                    containerColor = ExpenseRed.copy(alpha = 0.1f),
                    textColor = ExpenseRed,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "=",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = ProfitGreen
                )

                ReconcileFormulaBox(
                    title = "Kutipan Cash",
                    subtitle = "(Jualan Cash Sebenar)",
                    amountText = ReportExportManager.formatCurrency(saved.totalCashCollection),
                    updateText = "Kemaskini: ${ReportExportManager.formatCurrency(upd.totalCashCollection)}",
                    containerColor = ProfitGreen.copy(alpha = 0.14f),
                    textColor = ProfitGreen,
                    modifier = Modifier
                        .weight(1.1f)
                        .testTag("total_cash_collection_box")
                )
            }
        }
    }
}

@Composable
private fun ReconcileFormulaBox(
    title: String,
    subtitle: String,
    amountText: String,
    updateText: String,
    containerColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleSmall,
                color = textColor,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = updateText,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun DaySelectorCard(
    selectedDay: Int,
    recordedDays: Set<Int>,
    onSelectDay: (Int) -> Unit,
    onJumpToToday: () -> Unit
) {
    var showCalendarGridModal by remember { mutableStateOf(false) }

    // Automatically determine which week group (0..4) the selectedDay belongs to
    val activeWeekIndex = remember(selectedDay) {
        when (selectedDay) {
            in 1..7 -> 0
            in 8..14 -> 1
            in 15..21 -> 2
            in 22..28 -> 3
            else -> 4
        }
    }

    val weekRanges = remember {
        listOf(
            "M1 (1-7)" to (1..7),
            "M2 (8-14)" to (8..14),
            "M3 (15-21)" to (15..21),
            "M4 (22-28)" to (22..28),
            "M5 (29-31)" to (29..31)
        )
    }

    val currentWeekDays = weekRanges[activeWeekIndex].second.toList()

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(vertical = 12.dp, horizontal = 14.dp)) {
            // Row 1: Ergonomic Stepper ( ◀ Hari X ▶ ) + Calendar Grid Popup + Hari Ini button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left/Right Stepper + Clickable Day Badge (opens 31-day grid)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedDay > 1) {
                                onSelectDay((selectedDay - 1).coerceAtLeast(1))
                            }
                            .testTag("prev_day_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "◀",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selectedDay > 1) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                            )
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showCalendarGridModal = true }
                            .testTag("open_calendar_grid_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "HARI KE-$selectedDay",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Text(
                                    text = "Ketik pilih kalendar ▾",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedDay < 31) {
                                onSelectDay((selectedDay + 1).coerceAtMost(31))
                            }
                            .testTag("next_day_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "▶",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selectedDay < 31) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                            )
                        }
                    }
                }

                // Right buttons: Grid Icon + Hari Ini
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { showCalendarGridModal = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("calendar_popup_button")
                    ) {
                        Text("Semua (1-31)", style = MaterialTheme.typography.labelSmall)
                    }

                    OutlinedButton(
                        onClick = onJumpToToday,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("jump_to_today_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Today,
                            contentDescription = "Hari Ini",
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Hari Ini", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 2: Compact Week Tabs (M1 .. M5) — No scrolling needed!
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                weekRanges.forEachIndexed { idx, (label, range) ->
                    val isWeekSelected = idx == activeWeekIndex
                    val hasRecordedInWeek = range.any { recordedDays.contains(it) }

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                if (!isWeekSelected) {
                                    onSelectDay(range.first)
                                }
                            }
                            .testTag("week_tab_${idx + 1}"),
                        color = if (isWeekSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = if (isWeekSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isWeekSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1
                            )
                            if (hasRecordedInWeek) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(ProfitGreen)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Row 3: Fixed 7-Day Row for the Active Week (Fits 100% on screen without scrolling!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("day_selector_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                currentWeekDays.forEach { dayNum ->
                    val isSelected = dayNum == selectedDay
                    val hasRecord = recordedDays.contains(dayNum)

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    hasRecord -> ProfitGreen.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                },
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable { onSelectDay(dayNum) }
                            .testTag("day_chip_$dayNum"),
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.primary
                            hasRecord -> ProfitGreen.copy(alpha = 0.1f)
                            else -> MaterialTheme.colorScheme.surface
                        }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Hari",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Text(
                                text = "$dayNum",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isSelected && hasRecord -> MaterialTheme.colorScheme.onPrimary
                                            hasRecord -> ProfitGreen
                                            else -> Color.Transparent
                                        }
                                    )
                            )
                        }
                    }
                }
                // Fill remaining slots in Week 5 (29..31) so buttons stay uniform size
                val emptySlots = (7 - currentWeekDays.size).coerceAtLeast(0)
                repeat(emptySlots) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }

    // Full 31-Day Calendar Grid Modal Dialog for instant 1-tap jump to any day
    if (showCalendarGridModal) {
        AlertDialog(
            onDismissRequest = { showCalendarGridModal = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pilih Hari (1 – 31)",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = ProfitGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "${recordedDays.size}/31 Direkod",
                            style = MaterialTheme.typography.labelSmall,
                            color = ProfitGreen,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Ketik mana-mana nombor hari untuk terus membuka rekod tanpa perlu skrol:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    val rowsOfDays = (1..31).chunked(7)
                    rowsOfDays.forEach { weekChunk ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            weekChunk.forEach { dayNum ->
                                val isSelected = dayNum == selectedDay
                                val hasRecord = recordedDays.contains(dayNum)

                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .border(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = when {
                                                isSelected -> MaterialTheme.colorScheme.primary
                                                hasRecord -> ProfitGreen
                                                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            showCalendarGridModal = false
                                            onSelectDay(dayNum)
                                        }
                                        .testTag("grid_day_$dayNum"),
                                    color = when {
                                        isSelected -> MaterialTheme.colorScheme.primary
                                        hasRecord -> ProfitGreen.copy(alpha = 0.14f)
                                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    }
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "$dayNum",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                        if (hasRecord) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isSelected) MaterialTheme.colorScheme.onPrimary else ProfitGreen
                                                    )
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(7 - weekChunk.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCalendarGridModal = false
                        onJumpToToday()
                    }
                ) {
                    Text("Lompat ke Hari Ini")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCalendarGridModal = false }) {
                    Text("Tutup")
                }
            }
        )
    }
}

@Composable
private fun SpreadsheetLedgerCard(
    uiState: SalesUiState,
    onCurrentDataChange: (Int, String) -> Unit,
    onUpdateDataChange: (Int, String) -> Unit,
    onSetFocusedCategory: (Int) -> Unit,
    onTogglePaidFromCash: (Int) -> Unit,
    onDayNotesChange: (String) -> Unit,
    onCopyCurrentToUpdate: () -> Unit,
    onToggleApplyMode: (Boolean) -> Unit,
    onSubmitData: () -> Unit
) {
    val focusedRow = uiState.editableRows.find { it.categoryId == uiState.focusedCategoryId }
        ?: uiState.editableRows.firstOrNull()

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("spreadsheet_ledger_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Top Spreadsheet Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Jadual Rekod Jualan & Hubungkait Kos",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Klik lencana [🔗 Guna Cash] pada kos jika dibayar guna duit jualan Cash hari itu",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = onCopyCurrentToUpdate,
                    modifier = Modifier.testTag("copy_current_to_update_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Salin",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Salin Semasa", style = MaterialTheme.typography.labelMedium)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Quick Calculator Chips Bar (+5, +10, +50, +100, Reset) for active row
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(
                        text = "Input Pantas Kemaskini Data: ${focusedRow?.categoryName ?: "CASH"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Spreadsheet Column Headers: | Kategori & Hubungkait | Data Semasa | Kemaskini Data |
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Kategori & Hubungkait",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.25f)
                    )
                    Text(
                        text = "Data Semasa",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(0.9f)
                    )
                    Text(
                        text = "Kemaskini Data",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1.0f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Spreadsheet Rows (CASH, QR, AIS, GAS, GAJI YAH, GAJI MIZI, BELIAN, etc.)
            uiState.editableRows.forEach { row ->
                SpreadsheetCategoryRowItem(
                    row = row,
                    isFocused = row.categoryId == uiState.focusedCategoryId,
                    onFocusRow = { onSetFocusedCategory(row.categoryId) },
                    onTogglePaidFromCash = { onTogglePaidFromCash(row.categoryId) },
                    onCurrentChange = { onCurrentDataChange(row.categoryId, it) },
                    onUpdateChange = { onUpdateDataChange(row.categoryId, it) }
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Daily Notes Field (Nota Catatan Harian)
            OutlinedTextField(
                value = uiState.dayNotesText,
                onValueChange = onDayNotesChange,
                label = { Text("Nota Catatan Hari ${uiState.selectedDay} (cth: Beli gas 2 tong guna duit laci)") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.EditNote,
                        contentDescription = "Catatan"
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("daily_notes_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Mode toggle: Apply Kemaskini Data -> Data Semasa on submit
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Jadikan 'Kemaskini Data' sebagai 'Data Semasa' apabila Submit",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Matikan jika mahu simpan angka berbeza dalam kedua-dua lajur seperti Hari 7 asal",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = uiState.applyUpdateAsCurrentOnSubmit,
                    onCheckedChange = onToggleApplyMode,
                    modifier = Modifier.testTag("toggle_apply_update_switch")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Bottom Row matching spreadsheet: | Status | STATUS: BERJAYA | [ 🔘 SUBMIT DATA ] |
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = ProfitGreen.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, ProfitGreen.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Status Berjaya",
                            tint = ProfitGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Status",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = uiState.statusBannerText,
                                style = MaterialTheme.typography.labelLarge,
                                color = ProfitGreen,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("status_banner_text")
                            )
                        }
                    }
                }

                Button(
                    onClick = onSubmitData,
                    enabled = !uiState.isSyncing,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    modifier = Modifier
                        .weight(1.1f)
                        .testTag("submit_data_button")
                ) {
                    if (uiState.isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.CloudSync,
                            contentDescription = "Submit Data",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = "SUBMIT DATA",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SpreadsheetCategoryRowItem(
    row: EditableRowState,
    isFocused: Boolean,
    onFocusRow: () -> Unit,
    onTogglePaidFromCash: () -> Unit,
    onCurrentChange: (String) -> Unit,
    onUpdateChange: (String) -> Unit
) {
    val isSales = row.categoryType == CategoryType.SALES.name
    val isCapital = row.categoryType == CategoryType.CAPITAL.name

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isFocused) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f)
                else Color.Transparent
            )
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Column 1: Kategori Name + Interactive Cash Link Chip
        Column(modifier = Modifier.weight(1.25f)) {
            Text(
                text = row.categoryName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(3.dp))

            if (isSales) {
                val salesBadgeText = if (row.isCashBalanceCategory) {
                    "💵 Baki Cash Di Tangan"
                } else {
                    "📲 Jualan QR / Masuk"
                }
                Surface(
                    color = ProfitGreen.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = salesBadgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = ProfitGreen,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            } else if (isCapital) {
                val capitalColor = MaterialTheme.colorScheme.tertiary
                Surface(
                    color = capitalColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("capital_badge_${row.categoryName}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountBalance,
                            contentDescription = "Modal Closing",
                            tint = capitalColor,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "💼 Modal (PnL Closing Sahaja)",
                            style = MaterialTheme.typography.labelSmall,
                            color = capitalColor,
                            fontSize = 10.sp
                        )
                    }
                }
            } else {
                // Interactive toggle badge for Expense Categories: [🔗 Guna Cash] vs [🏦 Bank/Modal]
                val chipColor = if (row.isPaidFromCash) ProfitGreen else MaterialTheme.colorScheme.secondary
                val chipLabel = if (row.isPaidFromCash) "🔗 Guna Cash (+Kutipan)" else "🏦 Bank / Modal Luar"

                Surface(
                    color = chipColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onTogglePaidFromCash() }
                        .testTag("toggle_cash_link_${row.categoryName}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (row.isPaidFromCash) Icons.Default.Payments else Icons.Default.AccountBalance,
                            contentDescription = "Tukar Sumber Bayaran",
                            tint = chipColor,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = chipLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = chipColor,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }

        // Column 2: Data Semasa
        OutlinedTextField(
            value = row.currentDataText,
            onValueChange = onCurrentChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                textAlign = TextAlign.End,
                fontWeight = FontWeight.SemiBold
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next
            ),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                focusedContainerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier
                .weight(0.9f)
                .onFocusChanged { if (it.isFocused) onFocusRow() }
                .testTag("current_input_${row.categoryName}")
        )

        // Column 3: Kemaskini Data
        OutlinedTextField(
            value = row.updateDataText,
            onValueChange = onUpdateChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                textAlign = TextAlign.End,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                unfocusedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                focusedContainerColor = MaterialTheme.colorScheme.surface
            ),
            modifier = Modifier
                .weight(1.0f)
                .onFocusChanged { if (it.isFocused) onFocusRow() }
                .testTag("update_input_${row.categoryName}")
        )
    }
}

@Composable
private fun QuickExportActionsCard(
    onSharePngReceipt: () -> Unit,
    onShareWhatsApp: () -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Kongsi Resit Bergambar & Eksport Laporan Harian",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSharePngReceipt,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("share_png_receipt_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = "Resit PNG",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Resit Bergambar (PNG)", style = MaterialTheme.typography.labelLarge)
                }

                Button(
                    onClick = onShareWhatsApp,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("share_whatsapp_daily_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "WhatsApp Teks",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("WhatsApp Teks", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onExportCsv,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("export_csv_daily_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = "Eksport CSV",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("CSV", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onExportPdf,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("export_pdf_daily_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = "Eksport PDF",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("PDF", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun NewMonthSheetDialog(
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    val cal = Calendar.getInstance()
    var selectedMonth by remember { mutableIntStateOf((cal.get(Calendar.MONTH) + 2).coerceIn(1, 12)) }
    var selectedYear by remember { mutableIntStateOf(cal.get(Calendar.YEAR)) }
    val previewSheetId = SalesRepository.formatSheetId(selectedMonth, selectedYear)
    val previewFileName = "Rekod_Jualan_$previewSheetId"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Cipta Fail Sheet Bulanan Dalam Folder Tahun",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Struktur Google Drive Automatik:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "📁 RekodNiaga Pro / 📁 $selectedYear / 📄 $previewFileName",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Text(
                    text = "Pilih Bulan:",
                    style = MaterialTheme.typography.labelLarge
                )

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items((1..12).toList()) { m ->
                        FilterChip(
                            selected = selectedMonth == m,
                            onClick = { selectedMonth = m },
                            label = { Text(SalesRepository.getMalayMonthName(m)) }
                        )
                    }
                }

                Text(
                    text = "Pilih Folder Tahun:",
                    style = MaterialTheme.typography.labelLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2025, 2026, 2027, 2028).forEach { yr ->
                        FilterChip(
                            selected = selectedYear == yr,
                            onClick = { selectedYear = yr },
                            label = { Text("Folder $yr") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedMonth, selectedYear) },
                modifier = Modifier.testTag("confirm_new_month_button")
            ) {
                Text("Bina '$selectedYear/$previewFileName'")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}

@Composable
private fun SalesTargetEditDialog(
    currentTarget: Double,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit
) {
    var targetText by remember {
        mutableStateOf(ReportExportManager.formatNumberClean(currentTarget))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Tetapkan Sasaran Jualan Harian", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Masukkan jumlah sasaran jualan kasar harian (RM) untuk mengukur peratusan prestasi jualan anda.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = it },
                    label = { Text("Sasaran Jualan Harian (RM)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = targetText.toDoubleOrNull() ?: currentTarget
                    onSave(parsed)
                }
            ) {
                Text("Simpan Sasaran")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        }
    )
}
