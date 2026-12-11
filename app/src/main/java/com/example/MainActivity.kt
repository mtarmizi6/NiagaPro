package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.remote.GoogleOAuthHelper
import com.example.data.remote.OAuthAuthorizeOutcome
import com.example.ui.SalesUiState
import com.example.ui.SalesViewModel
import com.example.ui.screens.AnalyticsHistoryScreen
import com.example.ui.screens.CategoriesManagerScreen
import com.example.ui.screens.DailyEntryScreen
import com.example.ui.screens.SettingsSheetsThemeScreen
import com.example.ui.screens.TutupBukuScreen
import com.example.ui.theme.AppThemePreset
import com.example.ui.theme.RekodNiagaTheme

enum class AppDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    DAILY_ENTRY(
        route = "daily_entry",
        label = "Rekod Harian",
        selectedIcon = Icons.Filled.TableChart,
        unselectedIcon = Icons.Outlined.TableChart
    ),
    ANALYTICS_HISTORY(
        route = "analytics_history",
        label = "Laporan",
        selectedIcon = Icons.Filled.Analytics,
        unselectedIcon = Icons.Outlined.Analytics
    ),
    CLOSING(
        route = "tutup_buku",
        label = "Tutup Buku",
        selectedIcon = Icons.Filled.Lock,
        unselectedIcon = Icons.Outlined.Lock
    ),
    CATEGORIES(
        route = "categories",
        label = "Kategori & Gaji",
        selectedIcon = Icons.Filled.Category,
        unselectedIcon = Icons.Outlined.Category
    ),
    SETTINGS_SHEETS(
        route = "settings_sheets",
        label = "Sheet & Tema",
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val salesViewModel: SalesViewModel = viewModel(
                factory = SalesViewModel.Factory(context)
            )
            val uiState by salesViewModel.uiState.collectAsStateWithLifecycle()

            RekodNiagaTheme(themePreset = uiState.userConfig.themePreset) {
                RekodNiagaMainApp(
                    uiState = uiState,
                    viewModel = salesViewModel
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RekodNiagaMainApp(
    uiState: SalesUiState,
    viewModel: SalesViewModel
) {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(AppDestination.DAILY_ENTRY) }
    val snackbarHostState = remember { SnackbarHostState() }

    if (currentTab != AppDestination.DAILY_ENTRY) {
        BackHandler {
            currentTab = AppDestination.DAILY_ENTRY
        }
    }

    LaunchedEffect(uiState.userConfig.isLoggedIn, uiState.userConfig.hasOAuthToken) {
        if (uiState.userConfig.isLoggedIn && uiState.userConfig.hasOAuthToken) {
            GoogleOAuthHelper.startAuthorization(context) { outcome ->
                if (outcome is OAuthAuthorizeOutcome.AccessTokenReady) {
                    viewModel.refreshOAuthAccessTokenSilently(outcome.accessToken)
                }
            }
        }
    }

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage
        if (!msg.isNullOrBlank()) {
            val hasAction = uiState.toastActionCategoryId != null
            val result = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (hasAction) "Set lalai" else null,
                withDismissAction = hasAction,
                duration = if (hasAction) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.applyCashDefaultFromToast()
            viewModel.clearToast()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.userConfig.businessName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (uiState.userConfig.isSheetLinked) {
                                "📁 ${uiState.selectedSheet?.yearFolderName ?: "2026"} / 📄 ${uiState.selectedSheet?.sheetFileName ?: "RekodNiaga"}"
                            } else {
                                "Mod Offline (Templat Kosong) • Log Masuk Google (OAuth) untuk Auto-Jana Sheet"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    // Quick Theme Cycler Button in TopBar
                    val nextTheme = remember(uiState.userConfig.themePreset) {
                        val entries = AppThemePreset.entries
                        val nextIdx = (entries.indexOf(uiState.userConfig.themePreset) + 1) % entries.size
                        entries[nextIdx]
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { viewModel.selectTheme(nextTheme) }
                            .testTag("quick_theme_switcher_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = "Tukar Tema",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = uiState.userConfig.themePreset.title.split(" ").first(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                AppDestination.entries.forEach { dest ->
                    val selected = currentTab == dest
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = dest },
                        icon = {
                            Icon(
                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                contentDescription = dest.label
                            )
                        },
                        label = {
                            Text(
                                text = dest.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("nav_tab_${dest.route}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
        ) {
            when (currentTab) {
                AppDestination.DAILY_ENTRY -> {
                    DailyEntryScreen(
                        uiState = uiState,
                        onSelectDay = viewModel::selectDay,
                        onJumpToToday = viewModel::jumpToToday,
                        onSelectSheet = viewModel::selectSheet,
                        onCreateNewMonthlySheet = viewModel::createNewMonthlySheet,
                        onCurrentDataChange = viewModel::onCurrentDataChanged,
                        onUpdateDataChange = viewModel::onUpdateDataChanged,
                        onSetFocusedCategory = viewModel::setFocusedCategory,
                        onTogglePaidFromCash = viewModel::toggleRowPaidFromCash,
                        onDayNotesChange = viewModel::onDayNotesChanged,
                        onUpdateSalesTarget = viewModel::updateDailySalesTarget,
                        onCopyCurrentToUpdate = viewModel::copyCurrentToUpdateAll,
                        onToggleApplyMode = viewModel::toggleApplyUpdateMode,
                        onSubmitData = viewModel::submitCurrentDayData,
                        onPullFromGoogleSheet = viewModel::pullLatestFromGoogleSheet,
                        onShareWhatsApp = { viewModel.shareCurrentDayToWhatsApp(context) },
                        onSharePngReceipt = { viewModel.sharePngReceiptToWhatsApp(context) },
                        onExportCsv = { viewModel.exportCsvReport(context) },
                        onExportPdf = { viewModel.exportPdfReport(context) }
                    )
                }

                AppDestination.ANALYTICS_HISTORY -> {
                    AnalyticsHistoryScreen(
                        uiState = uiState,
                        onSelectDayToEdit = { day ->
                            viewModel.selectDay(day)
                            currentTab = AppDestination.DAILY_ENTRY
                        },
                        onShareMonthlyWhatsApp = { viewModel.shareMonthlySummaryToWhatsApp(context) },
                        onExportCsv = { viewModel.exportCsvReport(context) },
                        onExportPdf = { viewModel.exportPdfReport(context) },
                        onCetakPdf = { viewModel.cetakMonthPdf(context) },
                        onDismissCetakError = viewModel::dismissCetakError,
                        onClosePeriod = { periodType, periodKey, start, end, cashOpening, cashWithdrawn, cashCounted, notes ->
                            viewModel.closePeriod(
                                periodType = periodType,
                                periodKey = periodKey,
                                periodStart = start,
                                periodEnd = end,
                                cashOpening = cashOpening,
                                cashWithdrawn = cashWithdrawn,
                                cashCounted = cashCounted,
                                notes = notes
                            )
                        },
                        onReopenPeriod = { periodType, periodKey ->
                            viewModel.reopenPeriod(periodType, periodKey)
                        }
                    )
                }

                AppDestination.CLOSING -> {
                    TutupBukuScreen(
                        uiState = uiState,
                        onClosePeriod = { periodType, periodKey, start, end, cashOpening, cashWithdrawn, cashCounted, notes ->
                            viewModel.closePeriod(
                                periodType = periodType,
                                periodKey = periodKey,
                                periodStart = start,
                                periodEnd = end,
                                cashOpening = cashOpening,
                                cashWithdrawn = cashWithdrawn,
                                cashCounted = cashCounted,
                                notes = notes
                            )
                        },
                        onReopenPeriod = { periodType, periodKey ->
                            viewModel.reopenPeriod(periodType, periodKey)
                        },
                        onExportPdf = { periodType, periodKey, start, end, isClosed, closedAt, pnl, cashOpening, dailyCashBalance, cashWithdrawn, cashExpected, cashCounted, cashVariance ->
                            viewModel.exportTutupBukuPdf(
                                context = context,
                                periodType = periodType,
                                periodKey = periodKey,
                                periodStart = start,
                                periodEnd = end,
                                isClosed = isClosed,
                                closedAt = closedAt,
                                pnl = pnl,
                                cashOpening = cashOpening,
                                dailyCashBalance = dailyCashBalance,
                                cashWithdrawn = cashWithdrawn,
                                cashExpected = cashExpected,
                                cashCounted = cashCounted,
                                cashVariance = cashVariance
                            )
                        },
                        onCetakPdf = { viewModel.cetakMonthPdf(context) },
                        onDismissCetakError = viewModel::dismissCetakError
                    )
                }

                AppDestination.CATEGORIES -> {
                    CategoriesManagerScreen(
                        uiState = uiState,
                        onAddCategory = viewModel::addCategory,
                        onUpdateCategory = viewModel::updateCategory,
                        onDeleteCategory = viewModel::deleteCategory
                    )
                }

                AppDestination.SETTINGS_SHEETS -> {
                    SettingsSheetsThemeScreen(
                        uiState = uiState,
                        onSelectTheme = viewModel::selectTheme,
                        onLoginAndAutoGenerateSheet = viewModel::loginAndAutoGenerateBusinessSheet,
                        onSignOutGoogle = viewModel::signOutGoogleAccount,
                        onSaveSheetConfig = viewModel::saveSpreadsheetSettings,
                        onPullFromGoogleSheet = viewModel::pullLatestFromGoogleSheet,
                        onRestoreMonthFromGoogleSheet = viewModel::restoreMonthFromGoogleSheet,
                        onBackfillButiranToGoogleSheet = viewModel::backfillButiranToGoogleSheet,
                        onDismissRestoreMismatches = viewModel::dismissRestoreMismatches,
                        onResetAllData = { resetCategories, unlinkSheet ->
                            viewModel.resetAllDataToZero(resetCategories, unlinkSheet)
                        }
                    )
                }
            }
        }
    }
}
