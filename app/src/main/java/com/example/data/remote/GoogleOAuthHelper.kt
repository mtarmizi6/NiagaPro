package com.example.data.remote

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import androidx.activity.result.IntentSenderRequest
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.example.BuildConfig
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class GoogleUserInfo(
    val email: String,
    val displayName: String
)

sealed class CredentialSignInOutcome {
    data class SignedIn(val userInfo: GoogleUserInfo) : CredentialSignInOutcome()
    data class Cancelled(val detailMessage: String) : CredentialSignInOutcome()
    data class Failed(val detailMessage: String) : CredentialSignInOutcome()
}

sealed class OAuthAuthorizeOutcome {
    data class AccessTokenReady(
        val accessToken: String,
        val userInfo: GoogleUserInfo?
    ) : OAuthAuthorizeOutcome()

    data class NeedsConsentUi(
        val intentSenderRequest: IntentSenderRequest
    ) : OAuthAuthorizeOutcome()

    data class Error(
        val statusCode: Int,
        val userFriendlyMessage: String
    ) : OAuthAuthorizeOutcome()
}

object GoogleOAuthHelper {

    val REQUIRED_SCOPES: List<Scope> = listOf(
        Scope("https://www.googleapis.com/auth/drive.file"),
        Scope("https://www.googleapis.com/auth/spreadsheets"),
        Scope("https://www.googleapis.com/auth/userinfo.email"),
        Scope("https://www.googleapis.com/auth/userinfo.profile")
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    /**
     * Computes the actual SHA-1 signing certificate fingerprint of the currently installed APK.
     * Useful when diagnosing Google Cloud Console Android OAuth Client ID mismatches (debug vs release APK).
     */
    fun getAppSigningSha1(context: Context): String {
        return try {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                info.signingInfo?.apkContentsSigners ?: info.signingInfo?.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return "Tidak diketahui"
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            "Tidak dapat dibaca"
        }
    }

    private fun generateNonce(): String {
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        return Base64.encodeToString(randomBytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    }

    /**
     * Step 1: Sign in with Google via Credential Manager to authenticate the user
     * and set the app's default Google account before requesting Drive/Sheets authorization.
     */
    suspend fun signInWithCredentialManager(context: Context): CredentialSignInOutcome {
        val clientId = BuildConfig.GOOGLE_OAUTH_CLIENT_ID
        if (clientId.isBlank()) {
            return CredentialSignInOutcome.Failed("GOOGLE_OAUTH_CLIENT_ID tiada dalam BuildConfig.")
        }
        val activity = context.findActivity() ?: return CredentialSignInOutcome.Failed("Aktiviti tidak ditemui.")
        return try {
            val option = GetSignInWithGoogleOption.Builder(clientId)
                .setNonce(generateNonce())
                .build()
            val req = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val result = CredentialManager.create(activity).getCredential(
                request = req,
                context = activity
            )
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleId = GoogleIdTokenCredential.createFrom(cred.data)
                val email = googleId.id
                val name = googleId.displayName?.takeIf { it.isNotBlank() }
                    ?: email.substringBefore("@").ifBlank { "Pengurus Bisnes" }
                CredentialSignInOutcome.SignedIn(GoogleUserInfo(email = email, displayName = name))
            } else {
                CredentialSignInOutcome.Failed("Jenis kelayakan tidak disokong.")
            }
        } catch (e: GetCredentialCancellationException) {
            CredentialSignInOutcome.Cancelled(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() } ?: "Log masuk Google dibatalkan."
            )
        } catch (e: GetCredentialException) {
            CredentialSignInOutcome.Failed(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: (e.localizedMessage ?: "Ralat Credential Manager (${e.type})")
            )
        } catch (e: Exception) {
            CredentialSignInOutcome.Failed(e.localizedMessage ?: "Ralat log masuk Google")
        }
    }

    /**
     * Step 2: Authorizes Google Drive & Google Sheets access via AuthorizationClient.
     */
    fun startAuthorization(
        context: Context,
        onOutcome: (OAuthAuthorizeOutcome) -> Unit
    ) {
        val activityOrContext = context.findActivity() ?: context
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(REQUIRED_SCOPES)
            .build()

        Identity.getAuthorizationClient(activityOrContext)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution() && result.pendingIntent != null) {
                    val senderRequest = IntentSenderRequest.Builder(
                        result.pendingIntent!!.intentSender
                    ).build()
                    onOutcome(OAuthAuthorizeOutcome.NeedsConsentUi(senderRequest))
                } else {
                    val token = result.accessToken.orEmpty()
                    if (token.isNotBlank()) {
                        onOutcome(OAuthAuthorizeOutcome.AccessTokenReady(token, null))
                    } else {
                        onOutcome(
                            OAuthAuthorizeOutcome.Error(
                                statusCode = -1,
                                userFriendlyMessage = "Token akses Google tidak diterima. Sila cuba lagi."
                            )
                        )
                    }
                }
            }
            .addOnFailureListener { exc ->
                val apiEx = exc as? ApiException
                val code = apiEx?.statusCode ?: -1
                onOutcome(
                    OAuthAuthorizeOutcome.Error(
                        code,
                        formatApiExceptionMessage(activityOrContext, code, exc)
                    )
                )
            }
    }

    /**
     * Extracts either the granted OAuth access token OR the real ApiException error from the
     * Intent returned by AuthorizationClient's PendingIntent (even when resultCode != RESULT_OK).
     */
    fun extractAuthorizationFromIntent(
        context: Context,
        resultCode: Int,
        data: Intent?
    ): Result<String> {
        val activityOrContext = context.findActivity() ?: context
        if (data == null) {
            return Result.failure(
                IllegalStateException(
                    if (resultCode == Activity.RESULT_CANCELED) {
                        "Paparan kebenaran OAuth ditutup/ditolak oleh Google Play Services (resultCode=CANCELED, tiada data). Sila semak sama ada Android OAuth Client ID di Google Cloud Console sepadan dengan Package Name & SHA-1 APK ini, dan e-mel anda ditambah dalam Test Users."
                    } else {
                        "Tiada data dipulangkan daripada paparan kebenaran OAuth (resultCode=$resultCode)."
                    }
                )
            )
        }
        return try {
            val authResult = Identity.getAuthorizationClient(activityOrContext)
                .getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken.orEmpty()
            if (token.isNotBlank()) {
                Result.success(token)
            } else {
                Result.failure(IllegalStateException("Tiada token akses dikembalikan daripada Google."))
            }
        } catch (e: ApiException) {
            Result.failure(
                IllegalStateException(formatApiExceptionMessage(activityOrContext, e.statusCode, e))
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchGoogleUserInfo(accessToken: String): Result<GoogleUserInfo> =
        withContext(Dispatchers.IO) {
            if (accessToken.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Token akses kosong"))
            }
            try {
                val req = Request.Builder()
                    .url("https://www.googleapis.com/oauth2/v3/userinfo")
                    .addHeader("Authorization", "Bearer $accessToken")
                    .get()
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful || body.isBlank()) {
                        return@withContext Result.failure(
                            IllegalStateException("HTTP ${resp.code}: Gagal mendapatkan maklumat profil Google")
                        )
                    }
                    val json = JSONObject(body)
                    val email = json.optString("email").trim()
                    val name = json.optString("name").trim()
                        .ifBlank { email.substringBefore("@").ifBlank { "Pengurus Bisnes" } }
                    if (email.isBlank()) {
                        return@withContext Result.failure(
                            IllegalStateException("E-mel Google tidak dikembalikan dalam profil")
                        )
                    }
                    Result.success(GoogleUserInfo(email = email, displayName = name))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun clearCredentialSession(context: Context) {
        try {
            CredentialManager.create(context)
                .clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
            // Safe ignore if CredentialManager session is not active
        }
    }

    private fun formatApiExceptionMessage(
        context: Context,
        statusCode: Int,
        exc: Exception
    ): String {
        val rawMsg = exc.localizedMessage?.takeIf { it.isNotBlank() } ?: ""
        return when (statusCode) {
            CommonStatusCodes.DEVELOPER_ERROR ->
                "Ralat Konfigurasi OAuth (Kod 10 - DEVELOPER_ERROR): Package Name atau SHA-1 APK ini tidak sepadan dengan Android OAuth 2.0 Client ID dalam Google Cloud Console. ($rawMsg)"
            CommonStatusCodes.CANCELED ->
                "Kebenaran OAuth dibatalkan atau disekat oleh Google (Kod 16). Pastikan e-mel anda ada dalam Test Users di Google Cloud Console & SHA-1 APK sepadan. ($rawMsg)"
            CommonStatusCodes.NETWORK_ERROR ->
                "Tiada sambungan internet untuk mengesahkan akaun Google (Kod 7)."
            CommonStatusCodes.SIGN_IN_REQUIRED ->
                "Sila log masuk akaun Google pada peranti Android ini terlebih dahulu (Kod 4)."
            12500 ->
                "Ralat Log Masuk Google (Kod 12500): Semak Google Auth Platform / OAuth Consent Screen & SHA-1 APK di Google Cloud Console. ($rawMsg)"
            12501 ->
                "Log masuk Google dibatalkan oleh pengguna (Kod 12501)."
            else ->
                "Ralat OAuth Google (Kod: $statusCode): $rawMsg"
        }
    }
}
