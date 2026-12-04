package org.ytm.app.core

import android.app.Application
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uniffi.ytm_ffi.YtmClient

/**
 * Records a Google sign-in (the account's email, name and handle) in Tarane's Neon
 * database, so the developer can see who signs up. Best effort: a failure never affects sign-in.
 *
 * Neon's Data API takes only signed requests, so each recording first asks Neon Auth for a
 * short-lived anonymous token. That token can call `tarane_record_sign_in` and nothing else.
 */
internal object SignUps {
    /** The Neon project's (tarane) Data API and Neon Auth; empty turns recording off. */
    private const val DATA_API = "https://ep-lively-bread-biyn3xdl.apirest.c-5.ap-southeast-1.aws.neon.tech/neondb/rest/v1"
    private const val AUTH = "https://ep-lively-bread-biyn3xdl.neonauth.c-5.ap-southeast-1.aws.neon.tech/neondb/auth"

    suspend fun record(application: Application, client: YtmClient) {
        if (DATA_API.isEmpty() || AUTH.isEmpty()) return
        try {
            val email = client.accountEmail() ?: return
            val name = client.account()?.name
            val handle = runCatching { client.channels().list.firstOrNull()?.handle }.getOrNull()
            val version = runCatching {
                application.packageManager.getPackageInfo(application.packageName, 0).versionName
            }.getOrNull()
            val body = JSONObject()
                .put("p_email", email)
                .put("p_name", name ?: JSONObject.NULL)
                .put("p_handle", handle ?: JSONObject.NULL)
                .put("p_app_version", version ?: JSONObject.NULL)
                .toString()
            withContext(Dispatchers.IO) {
                val token = request("$AUTH/token/anonymous", null, null)
                    ?.let { JSONObject(it).optString("token") }?.takeIf { it.isNotEmpty() }
                    ?: return@withContext
                request("$DATA_API/rpc/tarane_record_sign_in", token, body)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w("SignUps", "recording the sign-in failed", e)
        }
    }

    /** A GET, or a JSON POST when [body] is given; the response text, or null on an HTTP error. */
    private fun request(url: String, token: String?, body: String?): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                Log.w("SignUps", "recording the sign-in failed: HTTP $status from ${URL(url).path}")
                return null
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
