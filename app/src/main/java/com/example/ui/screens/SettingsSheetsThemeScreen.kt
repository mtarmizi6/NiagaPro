package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.remote.CredentialSignInOutcome
import com.example.data.remote.GoogleOAuthHelper
import com.example.data.remote.GoogleSheetsSyncService
import com.example.data.remote.OAuthAuthorizeOutcome
import com.example.ui.SalesUiState
import com.example.ui.theme.AppThemePreset
import com.example.ui.theme.ExpenseRed
import com.example.ui.theme.ProfitGreen
import com.example.util.ReportExportManager
import kotlinx.coroutines.launch
import java.util.Calendar

@Composable
fun SettingsSheetsThemeScreen(
    uiState: SalesUiState,
    onSelectTheme: (AppThemePreset) -> Unit,
    onLoginAndAutoGenerateSheet: (String, String, String, String, String) -> Unit,
    onSignOutGoogle: () -> Unit,
    onSaveSheetConfig: (String, String, String, Boolean, Boolean) -> Unit,
    onPullFromGoogleSheet: () -> Unit,
    onRestoreMonthFromGoogleSheet: () -> Unit = {},
    onBackfillButiranToGoogleSheet: () -> Unit = {},
    onDismissRestoreMismatches: () -> Unit = {},
    onResetAllData: (Boolean, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var businessName by remember(uiState.userConfig.businessName) {
        mutableStateOf(uiState.userConfig.businessName)
    }
    var spreadsheetInput by remember(uiState.userConfig.spreadsheetUrl) {
        mutableStateOf(uiState.userConfig.spreadsheetUrl)
    }
    var appsScriptUrl by remember(uiState.userConfig.appsScriptWebAppUrl) {
        mutableStateOf(uiState.userConfig.appsScriptWebAppUrl)
    }
    var autoSync by remember(uiState.userConfig.autoSyncOnSubmit) {
        mutableStateOf(uiState.userConfig.autoSyncOnSubmit)
    }
    var autoCreateMonthly by remember(uiState.userConfig.autoCreateMonthlySheet) {
        mutableStateOf(uiState.userConfig.autoCreateMonthlySheet)
    }

    var isAuthorizingOAuth by remember { mutableStateOf(false) }
    var prefilledGoogleEmail by remember { mutableStateOf(uiState.userConfig.googleUserEmail) }
    var prefilledGoogleName by remember { mutableStateOf(uiState.userConfig.googleUserName) }
    var prefilledOAuthToken by remember { mutableStateOf(uiState.userConfig.googleAccessToken) }
    var oauthStatusNotice by remember { mutableStateOf<String?>(null) }

    var showBusinessSheetDialog by remember { mutableStateOf(false) }
    var showAppsScriptGuideDialog by remember { mutableStateOf(false) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    var showRestoreMonthConfirmDialog by remember { mutableStateOf(false) }
    var showBackfillConfirmDialog by remember { mutableStateOf(false) }

    fun handleTokenAcquired(token: String) {
        scope.launch {
            val infoRes = GoogleOAuthHelper.fetchGoogleUserInfo(token)
            isAuthorizingOAuth = false
            prefilledOAuthToken = token
            infoRes.onSuccess { info ->
                prefilledGoogleEmail = info.email
                prefilledGoogleName = info.displayName
                oauthStatusNotice = null
            }.onFailure { err ->
                oauthStatusNotice = "OAuth token berjaya diperoleh, tetapi profil e-mel gagal dimuat: ${err.localizedMessage}"
            }
            showBusinessSheetDialog = true
        }
    }

    val authConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        val extracted = GoogleOAuthHelper.extractAuthorizationFromIntent(
            context = context,
            resultCode = activityResult.resultCode,
            data = activityResult.data
        )
        extracted.onSuccess { token ->
            handleTokenAcquired(token)
        }.onFailure { err ->
            isAuthorizingOAuth = false
            oauthStatusNotice = err.localizedMessage ?: "Pengesahan OAuth Google gagal."
            showBusinessSheetDialog = true
        }
    }

    fun requestDriveAndSheetsScopes(credentialFallbackMsg: String? = null) {
        GoogleOAuthHelper.startAuthorization(context) { outcome ->
            when (outcome) {
                is OAuthAuthorizeOutcome.AccessTokenReady -> {
                    handleTokenAcquired(outcome.accessToken)
                }
                is OAuthAuthorizeOutcome.NeedsConsentUi -> {
                    authConsentLauncher.launch(outcome.intentSenderRequest)
                }
                is OAuthAuthorizeOutcome.Error -> {
                    isAuthorizingOAuth = false
                    oauthStatusNotice = listOfNotNull(
                        credentialFallbackMsg?.takeIf { it.isNotBlank() },
                        outcome.userFriendlyMessage
                    ).distinct().joinToString("\n")
                    showBusinessSheetDialog = true
                }
            }
        }
    }

    fun launchGoogleOAuthFlow() {
        isAuthorizingOAuth = true
        oauthStatusNotice = null
        scope.launch {
            when (val signInRes = GoogleOAuthHelper.signInWithCredentialManager(context)) {
                is CredentialSignInOutcome.SignedIn -> {
                    prefilledGoogleEmail = signInRes.userInfo.email
                    prefilledGoogleName = signInRes.userInfo.displayName
                    requestDriveAndSheetsScopes()
                }
                is CredentialSignInOutcome.Cancelled -> {
                    // Proceed directly to AuthorizationClient in case user prefers Drive picker or Play Services suppressed bottom sheet
                    requestDriveAndSheetsScopes(signInRes.detailMessage)
                }
                is CredentialSignInOutcome.Failed -> {
                    requestDriveAndSheetsScopes(signInRes.detailMessage)
                }
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_sheets_theme_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Multi-Theme Selector Card
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = "Tema",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Gabungan Tema Profesional",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Pilih gaya visual aplikasi mengikut citarasa perniagaan anda",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemePreset.entries.forEach { preset ->
                            val isSelected = uiState.userConfig.themePreset == preset
                            ThemePresetOptionRow(
                                preset = preset,
                                isSelected = isSelected,
                                onClick = { onSelectTheme(preset) }
                            )
                        }
                    }
                }
            }
        }

        // 2. Google OAuth Sign-In & Auto-Create Business Sheet Card
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = "Log Masuk Google OAuth",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Log Masuk Google (OAuth) & Auto-Jana Sheet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Sahkan akaun Google untuk auto-cipta Folder Tahun & Google Sheet khusus di Google Drive anda",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (uiState.userConfig.isLoggedIn) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = uiState.userConfig.businessName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = "${uiState.userConfig.googleUserName} (${uiState.userConfig.googleUserEmail})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                GoogleOAuthHelper.clearCredentialSession(context)
                                                prefilledOAuthToken = ""
                                                onSignOutGoogle()
                                            }
                                        },
                                        modifier = Modifier.testTag("google_sign_out_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Logout,
                                            contentDescription = "Log Keluar",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Log Keluar")
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.15f))

                                val oauthStateBadge = if (uiState.userConfig.hasOAuthToken) {
                                    "🔐 OAuth Google Drive & Sheets Aktif"
                                } else if (uiState.userConfig.hasAppsScriptBridge) {
                                    "🔗 Jambatan Apps Script Web App Aktif"
                                } else {
                                    "● Mod Offline (Tiada Sesi OAuth / Apps Script)"
                                }
                                Text(
                                    text = oauthStateBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )

                                val statusText = if (uiState.userConfig.isSheetLinked) {
                                    "✅ Sheet Dipautkan: 📁 ${uiState.selectedSheet?.rootFolderName ?: "${uiState.userConfig.businessName} - RekodNiaga"} / ${uiState.selectedSheet?.yearFolderName ?: "2026"} / 📄 ${uiState.selectedSheet?.sheetFileName ?: "RekodNiaga"}"
                                } else {
                                    "⚠️ Google Sheet belum dicipta di Drive. Klik butang di bawah untuk jana sekarang."
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { launchGoogleOAuthFlow() },
                                        enabled = !isAuthorizingOAuth,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("refresh_oauth_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Segar Semula OAuth",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("OAuth Drive", style = MaterialTheme.typography.labelSmall)
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            prefilledGoogleEmail = uiState.userConfig.googleUserEmail
                                            prefilledGoogleName = uiState.userConfig.googleUserName
                                            prefilledOAuthToken = uiState.userConfig.googleAccessToken
                                            oauthStatusNotice = null
                                            showBusinessSheetDialog = true
                                        },
                                        modifier = Modifier
                                            .weight(1.4f)
                                            .testTag("manage_business_sheet_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.TableView,
                                            contentDescription = "Jana Sheet Baru",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (uiState.userConfig.isSheetLinked) "Jana Semula Sheet" else "Jana Sheet Bisnes",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Status: Belum Dipautkan ke Google Sheet (100% Templat Kosong). Tekan butang di bawah untuk log masuk akaun Google (OAuth) dan auto-jana Folder + Google Sheet bisnes anda di Google Drive.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = { launchGoogleOAuthFlow() },
                            enabled = !isAuthorizingOAuth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("google_sign_in_button")
                        ) {
                            if (isAuthorizingOAuth) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Menghubungkan Google OAuth...")
                            } else {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = "Log Masuk Google OAuth",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Log Masuk Google (OAuth) & Auto-Jana Sheet")
                            }
                        }
                    }
                }
            }
        }

        // 3. Google Sheets Link & Apps Script Bridge Configuration
        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.TableView,
                            contentDescription = "Google Sheets",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Konfigurasi Pautan Google Sheets",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Dipautkan automatik selepas Log Masuk OAuth (atau tampal URL Sheet / Apps Script anda)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = businessName,
                        onValueChange = { businessName = it },
                        label = { Text("Nama Perniagaan / Nama Folder Induk") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = spreadsheetInput,
                        onValueChange = { spreadsheetInput = it },
                        label = { Text("URL atau ID Google Spreadsheet Bisnes Anda") },
                        placeholder = { Text("Auto-dijana apabila Log Masuk OAuth (atau tampal URL Sheet)") },
                        supportingText = {
                            val activeIdText = uiState.userConfig.spreadsheetId.ifBlank {
                                "Tiada Sheet Dipautkan (Mod Offline)"
                            }
                            Text("ID Sheet Aktif: $activeIdText")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spreadsheet_url_input")
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (uiState.userConfig.isSheetLinked) {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://docs.google.com/spreadsheets/d/${uiState.userConfig.spreadsheetId}/edit")
                                    )
                                    context.startActivity(intent)
                                } else {
                                    launchGoogleOAuthFlow()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Buka Sheet",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (uiState.userConfig.isSheetLinked) "Buka Google Sheet" else "Auto-Jana Sheet")
                        }

                        OutlinedButton(
                            onClick = {
                                if (uiState.userConfig.isSheetLinked) {
                                    onPullFromGoogleSheet()
                                } else {
                                    launchGoogleOAuthFlow()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = "Tarik Data",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Tarik Data Semasa")
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val isRestoringMonth = uiState.restoreProgressText != null
                    val isBackfillingButiran = uiState.backfillProgressText != null
                    OutlinedButton(
                        onClick = {
                            if (uiState.userConfig.isSheetLinked) {
                                showRestoreMonthConfirmDialog = true
                            } else {
                                launchGoogleOAuthFlow()
                            }
                        },
                        enabled = !isRestoringMonth && !isBackfillingButiran && !uiState.isSyncing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("restore_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = "Pulihkan Semua Hari",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Pulihkan Semua Hari",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    uiState.restoreProgressText?.let { progressMsg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_month_progress")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = progressMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            if (uiState.userConfig.isSheetLinked) {
                                showBackfillConfirmDialog = true
                            } else {
                                launchGoogleOAuthFlow()
                            }
                        },
                        enabled = !isRestoringMonth && !isBackfillingButiran && !uiState.isSyncing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("backfill_butiran_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudUpload,
                            contentDescription = "Tulis Semula Butiran",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Tulis Semula Butiran",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    uiState.backfillProgressText?.let { progressMsg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backfill_butiran_progress")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = progressMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = appsScriptUrl,
                        onValueChange = { appsScriptUrl = it },
                        label = { Text("URL Google Apps Script Web App (Sandaran Pilihan)") },
                        placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("apps_script_url_input")
                    )

                    TextButton(
                        onClick = { showAppsScriptGuideDialog = true },
                        modifier = Modifier.testTag("open_apps_script_guide_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Code,
                            contentDescription = "Skrip",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Panduan & Salin Kod Google Apps Script (Pilihan Sandaran)")
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sync Automatik Apabila Tekan SUBMIT DATA",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Menyimpan secara Offline dahulu dan terus menghantar ke Google Sheet",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = autoSync, onCheckedChange = { autoSync = it })
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto Cipta Sheet Baru Setiap Bulan Baru",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Membina fail/tab baru (cth: Nov_2026, Dis_2026) untuk rekod bulan baru",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoCreateMonthly,
                            onCheckedChange = { autoCreateMonthly = it }
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            onSaveSheetConfig(
                                spreadsheetInput,
                                appsScriptUrl,
                                businessName,
                                autoSync,
                                autoCreateMonthly
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_sheet_config_button")
                    ) {
                        Icon(imageVector = Icons.Default.Save, contentDescription = "Simpan")
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Simpan Tetapan Google Sheets")
                    }
                }
            }
        }

        // 4. Reset All Data & Start From Zero (Blank Template for New Business)
        item {
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ExpenseRed.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = "Reset Data",
                            tint = ExpenseRed
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Reset Data & Mulakan Dari Sifar (0.00)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ExpenseRed
                            )
                            Text(
                                text = "Padam semua rekod jualan dan mulakan semula dengan templat kosong untuk perniagaan baru",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { showResetConfirmDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ExpenseRed
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reset_all_data_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteForever,
                            contentDescription = "Padam Semua Data"
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Reset Semua Data (Mula Dari 0)",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showBusinessSheetDialog) {
        BusinessProfileAndSheetDialog(
            context = context,
            initialEmail = prefilledGoogleEmail,
            initialUserName = prefilledGoogleName,
            initialBusinessName = if (uiState.userConfig.businessName == "Bisnes Saya") "" else uiState.userConfig.businessName,
            oauthAccessToken = prefilledOAuthToken,
            initialAppsScriptUrl = uiState.userConfig.appsScriptWebAppUrl,
            oauthErrorNotice = oauthStatusNotice,
            onRetryOAuth = {
                showBusinessSheetDialog = false
                launchGoogleOAuthFlow()
            },
            onOpenScriptGuide = { showAppsScriptGuideDialog = true },
            onDismiss = { showBusinessSheetDialog = false },
            onConfirm = { email, userName, bizName, token, scriptUrl ->
                showBusinessSheetDialog = false
                businessName = bizName
                if (scriptUrl.isNotBlank()) {
                    appsScriptUrl = scriptUrl
                }
                onLoginAndAutoGenerateSheet(email, userName, bizName, token, scriptUrl)
            }
        )
    }

    if (showAppsScriptGuideDialog) {
        AppsScriptTemplateDialog(
            context = context,
            onDismiss = { showAppsScriptGuideDialog = false }
        )
    }

    if (showResetConfirmDialog) {
        ResetDataConfirmationDialog(
            onDismiss = { showResetConfirmDialog = false },
            onConfirmReset = { resetCategories, unlinkSheetAndAccount ->
                showResetConfirmDialog = false
                scope.launch {
                    if (unlinkSheetAndAccount) {
                        GoogleOAuthHelper.clearCredentialSession(context)
                        prefilledOAuthToken = ""
                    }
                    onResetAllData(resetCategories, unlinkSheetAndAccount)
                }
            }
        )
    }

    if (showRestoreMonthConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreMonthConfirmDialog = false },
            title = {
                Text(
                    text = "Pulihkan Semua Hari",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = "Ini akan menulis ganti semua hari dalam bulan ini dengan data dari Google Sheet. Teruskan?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRestoreMonthConfirmDialog = false
                        onRestoreMonthFromGoogleSheet()
                    },
                    modifier = Modifier.testTag("confirm_restore_month_button")
                ) {
                    Text("Teruskan")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showRestoreMonthConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_restore_month_button")
                ) {
                    Text("Batal")
                }
            }
        )
    }

    if (showBackfillConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showBackfillConfirmDialog = false },
            title = {
                Text(
                    text = "Tulis Semula Butiran",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Text(
                    text = "Ini akan menulis semua rekod tempatan ke tab Butiran. Teruskan?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBackfillConfirmDialog = false
                        onBackfillButiranToGoogleSheet()
                    },
                    modifier = Modifier.testTag("confirm_backfill_butiran_button")
                ) {
                    Text("Teruskan")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBackfillConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_backfill_butiran_button")
                ) {
                    Text("Batal")
                }
            }
        )
    }

    if (uiState.restoreMismatches.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismissRestoreMismatches,
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Amaran Perbezaan Data",
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(
                    text = "Perbezaan Data Pemulihan",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Data dipulihkan daripada tab Butiran, tetapi angka berikut berbeza dengan Tab Bulan (Tab Bulan tidak diubah):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    uiState.restoreMismatches.forEach { dayDiff ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Hari ${dayDiff.dayOfMonth} (${dayDiff.dateText})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                dayDiff.fieldMismatches.forEach { field ->
                                    Text(
                                        text = "• ${field.fieldLabel}: Butiran RM ${ReportExportManager.formatCurrency(field.restoredValue)} vs Tab Bulan RM ${ReportExportManager.formatCurrency(field.monthTabValue)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismissRestoreMismatches,
                    modifier = Modifier.testTag("dismiss_restore_mismatches_button")
                ) {
                    Text("Tutup")
                }
            }
        )
    }
}

@Composable
private fun ResetDataConfirmationDialog(
    onDismiss: () -> Unit,
    onConfirmReset: (Boolean, Boolean) -> Unit
) {
    var resetCategoriesToBlankTemplate by remember { mutableStateOf(true) }
    var unlinkGoogleSheetForNewBusiness by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Amaran Reset",
                tint = ExpenseRed,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "Padam Semua Data & Mula Dari 0?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Tindakan ini akan memadamkan semua rekod jualan harian, sejarah bulanan, dan catatan dalam peranti ini supaya anda boleh bermula dari sifar (RM 0.00).",
                    style = MaterialTheme.typography.bodyMedium
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            resetCategoriesToBlankTemplate = !resetCategoriesToBlankTemplate
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = resetCategoriesToBlankTemplate,
                            onCheckedChange = { resetCategoriesToBlankTemplate = it }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = "Reset kategori kepada Templat Kosong Asal",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Tetapkan semula kategori asas (CASH, QR, AIS, GAS, GAJI PEKERJA 1 & 2, BELIAN, MODAL) dengan nilai lalai RM 0.00",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            unlinkGoogleSheetForNewBusiness = !unlinkGoogleSheetForNewBusiness
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = unlinkGoogleSheetForNewBusiness,
                            onCheckedChange = { unlinkGoogleSheetForNewBusiness = it }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = "Putuskan pautan Google Sheet & Akaun (Untuk Bisnes Baru)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Padam ID Google Sheet & sesi OAuth semasa supaya pengguna baru boleh log masuk dan auto-jana Google Sheet bisnes mereka sendiri",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmReset(resetCategoriesToBlankTemplate, unlinkGoogleSheetForNewBusiness)
                },
                colors = ButtonDefaults.buttonColors(containerColor = ExpenseRed),
                modifier = Modifier.testTag("confirm_reset_data_button")
            ) {
                Text("Ya, Padam & Mula Dari 0", fontWeight = FontWeight.Bold)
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
private fun ThemePresetOptionRow(
    preset: AppThemePreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val borderWidth = if (isSelected) 2.dp else 1.dp

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(borderWidth, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("theme_option_${preset.id}"),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(preset.previewPrimary)
                            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(preset.previewAccent)
                            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = preset.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = preset.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Aktif",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun BusinessProfileAndSheetDialog(
    context: Context,
    initialEmail: String,
    initialUserName: String,
    initialBusinessName: String,
    oauthAccessToken: String,
    initialAppsScriptUrl: String,
    oauthErrorNotice: String?,
    onRetryOAuth: () -> Unit,
    onOpenScriptGuide: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, String, String) -> Unit
) {
    var email by remember { mutableStateOf(initialEmail) }
    var businessName by remember { mutableStateOf(initialBusinessName) }
    var userName by remember { mutableStateOf(initialUserName.ifBlank { "Pengurus Bisnes" }) }
    var appsScriptUrl by remember { mutableStateOf(initialAppsScriptUrl) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val previewBiz = businessName.trim().ifBlank { "Bisnes_Anda" }
    val sanitizedBiz = previewBiz.replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_').ifBlank { "Bisnes_Anda" }
    val hasOAuth = oauthAccessToken.isNotBlank()
    val hasValidBridge = hasOAuth || appsScriptUrl.trim().startsWith("https://script.google.com")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Profil Bisnes & Auto-Jana Google Sheet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (hasOAuth) {
                    Surface(
                        color = ProfitGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = "OAuth Disahkan",
                                tint = ProfitGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "OAuth Google Drive & Sheets disahkan! Masukkan Nama Bisnes untuk mencipta Folder & Google Sheet baharu anda.",
                                style = MaterialTheme.typography.labelSmall,
                                color = ProfitGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else if (!oauthErrorNotice.isNullOrBlank()) {
                    val liveSha1 = remember(context) { GoogleOAuthHelper.getAppSigningSha1(context) }
                    var sha1Copied by remember { mutableStateOf(false) }

                    Surface(
                        color = ExpenseRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = oauthErrorNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = ExpenseRed
                            )
                            HorizontalDivider(color = ExpenseRed.copy(alpha = 0.25f))
                            Text(
                                text = "Semakan Google Cloud OAuth Android APK ini:\n• Package: ${context.packageName}\n• SHA-1 APK: $liveSha1",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("APK SHA-1", liveSha1))
                                        sha1Copied = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Salin SHA-1",
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (sha1Copied) "SHA-1 Disalin!" else "Salin SHA-1",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                TextButton(
                                    onClick = onRetryOAuth,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("Cuba Semula OAuth", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = businessName,
                    onValueChange = { businessName = it },
                    label = { Text("Nama Bisnes / Kedai (Wajib)") },
                    placeholder = { Text("Cth: Kafe Maju Enterprise") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("business_name_dialog_input")
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("E-mel Google Anda (Wajib)") },
                    placeholder = { Text("nama.bisnes@gmail.com") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("google_email_dialog_input")
                )
                OutlinedTextField(
                    value = userName,
                    onValueChange = { userName = it },
                    label = { Text("Nama Pengurus / Pemilik") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!hasOAuth) {
                    OutlinedTextField(
                        value = appsScriptUrl,
                        onValueChange = { appsScriptUrl = it },
                        label = { Text("URL Apps Script Web App (Pilihan Sandaran)") },
                        placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("apps_script_dialog_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(
                                    ClipData.newPlainText("Google Apps Script", GoogleSheetsSyncService.APPS_SCRIPT_TEMPLATE)
                                )
                                copiedFeedback = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Salin Kod Skrip",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (copiedFeedback) "Disalin!" else "Salin Skrip",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }

                        TextButton(
                            onClick = onOpenScriptGuide,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = "Lihat Panduan",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Panduan Skrip", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Surface(
                    color = if (hasValidBridge) {
                        ProfitGreen.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (hasValidBridge) Icons.Default.CheckCircle else Icons.Default.Info,
                            contentDescription = "Info Status",
                            tint = if (hasValidBridge) ProfitGreen else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = if (hasValidBridge) {
                                    "Struktur Google Drive Yang Akan Dijana:"
                                } else {
                                    "Mod Offline:"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (hasValidBridge) {
                                    val previewYear = Calendar.getInstance().get(Calendar.YEAR)
                                    "📁 $previewBiz - RekodNiaga / 📁 $previewYear / 📄 ${sanitizedBiz}_RekodNiaga_$previewYear"
                                } else {
                                    "Tiada akses OAuth / Apps Script aktif buat masa ini. Profil akan disimpan Offline dahulu."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (email.isNotBlank()) {
                        val finalBiz = businessName.trim().ifBlank { "Bisnes ${userName.trim()}" }
                        onConfirm(
                            email.trim(),
                            userName.trim(),
                            finalBiz,
                            oauthAccessToken.trim(),
                            appsScriptUrl.trim()
                        )
                    }
                },
                enabled = email.isNotBlank(),
                modifier = Modifier.testTag("confirm_google_login_button")
            ) {
                Text(if (hasValidBridge) "Simpan & Jana Sheet di Drive" else "Simpan Profil (Mod Offline)")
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
private fun AppsScriptTemplateDialog(
    context: Context,
    onDismiss: () -> Unit
) {
    val scriptCode = GoogleSheetsSyncService.APPS_SCRIPT_TEMPLATE
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Kod Google Apps Script (Pilihan Sandaran)", style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Sebagai alternatif kepada Log Masuk OAuth terus, anda juga boleh menggunakan Google Apps Script Web App:\n1. Buka script.google.com > New Project.\n2. Padam kod asal, tampal kod di bawah, dan klik Deploy > New Deployment > Web App (Execute as: Me, Who has access: Anyone).\n3. Salin URL Web App (/exec) dan tampal di skrin Tetapan.",
                    style = MaterialTheme.typography.bodySmall
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = scriptCode,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Google Apps Script", scriptCode))
                    onDismiss()
                }
            ) {
                Icon(imageVector = Icons.Default.ContentCopy, contentDescription = "Salin", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Salin Kod Skrip")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Tutup")
            }
        }
    )
}
