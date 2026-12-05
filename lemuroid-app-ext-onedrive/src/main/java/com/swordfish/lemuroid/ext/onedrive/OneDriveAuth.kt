package com.swordfish.lemuroid.ext.onedrive

import android.content.Context
import com.swordfish.lemuroid.ext.onedrive.BuildConfig
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Microsoft identity platform authentication using the OAuth 2.0 device code flow.
 *
 * The device code flow does not need a browser on the device: the user opens
 * https://microsoft.com/devicelogin on another device (phone/PC) and types a short
 * code. This makes it usable on Android TV. No proprietary SDK is required, so
 * the "free" flavor stays fully open source.
 *
 * All the network methods are blocking: call them from a background thread.
 */
class OneDriveAuth(context: Context) {
    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresInSeconds: Long,
        val intervalSeconds: Long,
    )

    sealed class PollResult {
        object Pending : PollResult()

        object SlowDown : PollResult()

        object Success : PollResult()

        object Expired : PollResult()

        data class Failure(val error: String) : PollResult()
    }

    fun isClientConfigured(): Boolean = clientId().isNotBlank()

    fun isSignedIn(): Boolean = prefs.getString(KEY_REFRESH_TOKEN, null) != null

    fun getAccountName(): String? = prefs.getString(KEY_ACCOUNT_NAME, null)

    fun requestDeviceCode(): DeviceCode {
        val body =
            FormBody.Builder()
                .add("client_id", clientId())
                .add("scope", SCOPES)
                .build()

        val json = postForm(DEVICE_CODE_URL, body)
        if (json.has("error")) {
            throw IOException(json.optString("error_description", json.optString("error")))
        }

        return DeviceCode(
            deviceCode = json.getString("device_code"),
            userCode = json.getString("user_code"),
            verificationUri = json.optString("verification_uri", "https://microsoft.com/devicelogin"),
            expiresInSeconds = json.optLong("expires_in", 900),
            intervalSeconds = json.optLong("interval", 5),
        )
    }

    fun pollToken(deviceCode: String): PollResult {
        val body =
            FormBody.Builder()
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .add("client_id", clientId())
                .add("device_code", deviceCode)
                .build()

        val json =
            try {
                postForm(TOKEN_URL, body)
            } catch (e: IOException) {
                Timber.w(e, "Network error while polling OneDrive token")
                return PollResult.Pending
            }

        return when (json.optString("error")) {
            "" -> {
                storeTokens(json)
                runCatching { fetchAccountName() }
                    .onFailure { Timber.w(it, "Unable to read OneDrive account name") }
                PollResult.Success
            }
            "authorization_pending" -> PollResult.Pending
            "slow_down" -> PollResult.SlowDown
            "expired_token", "code_expired" -> PollResult.Expired
            else -> PollResult.Failure(json.optString("error_description", json.optString("error")))
        }
    }

    /** Returns a valid access token, refreshing it if needed. Null if not signed in. */
    @Synchronized
    fun getAccessToken(): String? {
        val refreshToken = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return null
        val accessToken = prefs.getString(KEY_ACCESS_TOKEN, null)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)

        if (accessToken != null && System.currentTimeMillis() < expiresAt - EXPIRY_MARGIN_MS) {
            return accessToken
        }

        val body =
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", clientId())
                .add("refresh_token", refreshToken)
                .add("scope", SCOPES)
                .build()

        val json = postForm(TOKEN_URL, body)
        val error = json.optString("error")
        if (error.isNotEmpty()) {
            Timber.e("OneDrive token refresh failed: $error ${json.optString("error_description")}")
            if (error == "invalid_grant") {
                // Refresh token revoked or expired: the user has to sign in again.
                signOut()
            }
            return null
        }

        storeTokens(json)
        return prefs.getString(KEY_ACCESS_TOKEN, null)
    }

    fun signOut() {
        prefs.edit().clear().apply()
    }

    private fun fetchAccountName() {
        val token = getAccessToken() ?: return
        val request =
            Request.Builder()
                .url("$GRAPH_URL/me?\$select=displayName,userPrincipalName,mail")
                .header("Authorization", "Bearer $token")
                .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return
            val json = JSONObject(response.body?.string() ?: return)
            val name =
                json.optString("mail").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optString("userPrincipalName").takeIf { it.isNotBlank() && it != "null" }
                    ?: json.optString("displayName")
            prefs.edit().putString(KEY_ACCOUNT_NAME, name).apply()
        }
    }

    private fun storeTokens(json: JSONObject) {
        val editor = prefs.edit()
        editor.putString(KEY_ACCESS_TOKEN, json.getString("access_token"))
        editor.putLong(
            KEY_EXPIRES_AT,
            System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000,
        )
        // Microsoft may rotate the refresh token: always keep the latest one.
        json.optString("refresh_token").takeIf { it.isNotBlank() }?.let {
            editor.putString(KEY_REFRESH_TOKEN, it)
        }
        editor.apply()
    }

    private fun postForm(
        url: String,
        body: FormBody,
    ): JSONObject {
        val request = Request.Builder().url(url).post(body).build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IOException("Unexpected response (${response.code}) from $url")
            }
        }
    }

    private fun clientId(): String = BuildConfig.ONEDRIVE_CLIENT_ID

    companion object {
        // "common" accepts both personal Microsoft accounts and work/school accounts.
        private const val AUTHORITY = "https://login.microsoftonline.com/common/oauth2/v2.0"
        private const val DEVICE_CODE_URL = "$AUTHORITY/devicecode"
        private const val TOKEN_URL = "$AUTHORITY/token"
        const val GRAPH_URL = "https://graph.microsoft.com/v1.0"

        // App folder access only: Lemuroid cannot see the rest of the user's OneDrive.
        private const val SCOPES = "Files.ReadWrite.AppFolder User.Read offline_access"

        private const val PREFS_NAME = "onedrive_auth"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_ACCOUNT_NAME = "account_name"
        private const val EXPIRY_MARGIN_MS = 5 * 60 * 1000L

        val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .build()
        }
    }
}
