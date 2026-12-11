package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppThemePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "rekod_niaga_v3_prefs")

data class UserAppConfig(
    val themePreset: AppThemePreset = AppThemePreset.EMERALD_NIAGA,
    val googleUserEmail: String = "",
    val googleUserName: String = "",
    val googleAccessToken: String = "",
    val spreadsheetId: String = DEFAULT_SPREADSHEET_ID,
    val spreadsheetUrl: String = DEFAULT_SPREADSHEET_URL,
    val appsScriptWebAppUrl: String = "",
    val autoSyncOnSubmit: Boolean = true,
    val autoCreateMonthlySheet: Boolean = true,
    val businessName: String = "Bisnes Saya"
) {
    val isSheetLinked: Boolean
        get() = spreadsheetId.isNotBlank()

    val isLoggedIn: Boolean
        get() = googleUserEmail.isNotBlank()

    val hasOAuthToken: Boolean
        get() = googleAccessToken.isNotBlank()

    val hasAppsScriptBridge: Boolean
        get() = appsScriptWebAppUrl.startsWith("https://script.google.com")

    val hasRemoteWriteBridge: Boolean
        get() = hasOAuthToken || hasAppsScriptBridge

    companion object {
        // 100% blank on new install (never references any pre-existing owner's spreadsheet)
        const val DEFAULT_SPREADSHEET_ID = ""
        const val DEFAULT_SPREADSHEET_URL = ""
    }
}

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_PRESET = stringPreferencesKey("theme_preset")
        val GOOGLE_EMAIL = stringPreferencesKey("google_email")
        val GOOGLE_NAME = stringPreferencesKey("google_name")
        val GOOGLE_ACCESS_TOKEN = stringPreferencesKey("google_access_token")
        val SPREADSHEET_ID = stringPreferencesKey("spreadsheet_id")
        val SPREADSHEET_URL = stringPreferencesKey("spreadsheet_url")
        val APPS_SCRIPT_URL = stringPreferencesKey("apps_script_url")
        val AUTO_SYNC = booleanPreferencesKey("auto_sync_on_submit")
        val AUTO_CREATE_MONTHLY = booleanPreferencesKey("auto_create_monthly_sheet")
        val BUSINESS_NAME = stringPreferencesKey("business_name")
    }

    val userConfigFlow: Flow<UserAppConfig> = context.dataStore.data.map { prefs ->
        val rawId = prefs[Keys.SPREADSHEET_ID] ?: UserAppConfig.DEFAULT_SPREADSHEET_ID
        // Automatically purge any legacy synthetic "rn_" placeholder IDs if present
        val validSheetId = if (rawId.startsWith("rn_")) "" else rawId
        val validSheetUrl = if (validSheetId.isBlank()) "" else (prefs[Keys.SPREADSHEET_URL] ?: "")

        UserAppConfig(
            themePreset = AppThemePreset.fromId(
                prefs[Keys.THEME_PRESET] ?: AppThemePreset.EMERALD_NIAGA.id
            ),
            googleUserEmail = prefs[Keys.GOOGLE_EMAIL] ?: "",
            googleUserName = prefs[Keys.GOOGLE_NAME] ?: "",
            googleAccessToken = prefs[Keys.GOOGLE_ACCESS_TOKEN] ?: "",
            spreadsheetId = validSheetId,
            spreadsheetUrl = validSheetUrl,
            appsScriptWebAppUrl = prefs[Keys.APPS_SCRIPT_URL] ?: "",
            autoSyncOnSubmit = prefs[Keys.AUTO_SYNC] ?: true,
            autoCreateMonthlySheet = prefs[Keys.AUTO_CREATE_MONTHLY] ?: true,
            businessName = prefs[Keys.BUSINESS_NAME] ?: "Bisnes Saya"
        )
    }

    suspend fun setThemePreset(preset: AppThemePreset) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_PRESET] = preset.id
        }
    }

    suspend fun updateOAuthAccessToken(accessToken: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GOOGLE_ACCESS_TOKEN] = accessToken.trim()
        }
    }

    suspend fun saveLoginAndLinkedBusinessSheet(
        email: String,
        userName: String,
        businessName: String,
        oauthAccessToken: String,
        appsScriptUrl: String,
        generatedSpreadsheetId: String,
        generatedSpreadsheetUrl: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GOOGLE_EMAIL] = email.trim()
            prefs[Keys.GOOGLE_NAME] = userName.trim()
            if (oauthAccessToken.isNotBlank()) {
                prefs[Keys.GOOGLE_ACCESS_TOKEN] = oauthAccessToken.trim()
            }
            prefs[Keys.BUSINESS_NAME] = businessName.trim().ifBlank { "Bisnes Saya" }
            if (appsScriptUrl.isNotBlank()) {
                prefs[Keys.APPS_SCRIPT_URL] = appsScriptUrl.trim()
            }
            if (generatedSpreadsheetId.isNotBlank()) {
                prefs[Keys.SPREADSHEET_ID] = generatedSpreadsheetId.trim()
                prefs[Keys.SPREADSHEET_URL] = generatedSpreadsheetUrl.trim()
            }
        }
    }

    suspend fun clearGoogleAccount(unlinkSheet: Boolean = false) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GOOGLE_EMAIL] = ""
            prefs[Keys.GOOGLE_NAME] = ""
            prefs[Keys.GOOGLE_ACCESS_TOKEN] = ""
            if (unlinkSheet) {
                prefs[Keys.SPREADSHEET_ID] = ""
                prefs[Keys.SPREADSHEET_URL] = ""
                prefs[Keys.APPS_SCRIPT_URL] = ""
                prefs[Keys.BUSINESS_NAME] = "Bisnes Saya"
            }
        }
    }

    suspend fun updateSpreadsheetConfig(
        spreadsheetInput: String,
        appsScriptUrl: String,
        businessName: String,
        autoSync: Boolean,
        autoCreateMonthly: Boolean
    ) {
        val extractedId = extractSpreadsheetId(spreadsheetInput)
        val fullUrl = when {
            extractedId.isBlank() -> ""
            spreadsheetInput.startsWith("http") -> spreadsheetInput.trim()
            else -> "https://docs.google.com/spreadsheets/d/$extractedId/edit"
        }
        context.dataStore.edit { prefs ->
            prefs[Keys.SPREADSHEET_ID] = extractedId
            prefs[Keys.SPREADSHEET_URL] = fullUrl
            prefs[Keys.APPS_SCRIPT_URL] = appsScriptUrl.trim()
            prefs[Keys.BUSINESS_NAME] = businessName.trim().ifBlank { "Bisnes Saya" }
            prefs[Keys.AUTO_SYNC] = autoSync
            prefs[Keys.AUTO_CREATE_MONTHLY] = autoCreateMonthly
        }
    }

    companion object {
        fun extractSpreadsheetId(input: String): String {
            val trimmed = input.trim()
            if (trimmed.isBlank()) return ""
            val regex = Regex("/spreadsheets/d/([a-zA-Z0-9-_]+)")
            val match = regex.find(trimmed)
            return match?.groupValues?.getOrNull(1) ?: trimmed
        }
    }
}
