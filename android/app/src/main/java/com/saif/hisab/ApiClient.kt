package com.saif.hisab

import android.content.Context
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Callback for API calls: (success, parsed JSON, error message). Runs on a background thread. */
typealias ApiCallback = (ok: Boolean, json: JSONObject?, error: String?) -> Unit

/**
 * Thin client for the SaifCulus backend. Only auth (register/login) and the
 * offline-first sync endpoint live here — all other data flows through Room.
 */
object ApiClient {
    const val API_BASE = "https://hisab.fuelfreepowerplant.com/api/"

    private lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun str(resId: Int): String =
        if (::appContext.isInitialized) appContext.getString(resId) else ""

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // ---------- public API ----------

    fun register(name: String, username: String, password: String, cb: ApiCallback) {
        val body = JSONObject()
            .put("name", name)
            .put("username", username)
            .put("password", password)
        post("register.php", body, null, cb)
    }

    fun login(username: String, password: String, cb: ApiCallback) {
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
        post("login.php", body, null, cb)
    }

    /**
     * POST sync.php — uploads [upserts] (locally dirty rows) and asks for every
     * server row changed after [since] (null = full download).
     */
    fun sync(token: String, since: String?, upserts: JSONArray, cb: ApiCallback) {
        val body = JSONObject()
            .put("since", since ?: JSONObject.NULL)
            .put("upserts", upserts)
        post("sync.php", body, token, cb)
    }

    /**
     * GET profile.php — the account profile: {name, username, created_at,
     * avatar} (avatar is the stored base64 JPEG, or null).
     */
    fun getProfile(token: String, cb: ApiCallback) {
        get("profile.php", token, cb)
    }

    /**
     * POST update_profile.php — updates only the fields that are non-null:
     * the display [name] and/or the base64-encoded JPEG [avatarBase64].
     */
    fun updateProfile(
        token: String,
        name: String?,
        avatarBase64: String?,
        cb: ApiCallback
    ) {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (avatarBase64 != null) body.put("avatar", avatarBase64)
        post("update_profile.php", body, token, cb)
    }

    /**
     * POST change_password.php — verifies [currentPassword] on the server and
     * replaces it with [newPassword]. Server error codes: "wrong_password",
     * "weak_password".
     */
    fun changePassword(token: String, currentPassword: String, newPassword: String, cb: ApiCallback) {
        val body = JSONObject()
            .put("current_password", currentPassword)
            .put("new_password", newPassword)
        post("change_password.php", body, token, cb)
    }

    /**
     * GET version.php — the in-app update check. Expected shape:
     * {code: int, name: string, url: string}. The endpoint is deployed
     * separately and does not exist yet on the server, so EVERY failure
     * (offline, 404, malformed body) is reported as a null JSON — the
     * caller stays completely silent in that case.
     */
    fun checkVersion(cb: (JSONObject?) -> Unit) {
        val request = Request.Builder()
            .url(API_BASE + "version.php")
            .get()
            .applyClientHeaders()
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cb(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val text = response.body?.string()
                if (!response.isSuccessful || text.isNullOrEmpty()) {
                    cb(null)
                    return
                }
                cb(
                    try {
                        JSONObject(text)
                    } catch (e: Exception) {
                        null
                    }
                )
            }
        })
    }

    // ---------- internals ----------

    /**
     * Client identity headers sent on EVERY API request: the server can use
     * X-App-Sig (the running app's own signing-certificate SHA-256, computed
     * once by [SignatureGuard] and cached there) to refuse service to
     * re-signed copies of the app.
     */
    private fun Request.Builder.applyClientHeaders(): Request.Builder {
        header("X-Client", "android-app")
        if (::appContext.isInitialized) {
            // Read the certificate from the APK file itself first (a
            // signature-killed copy therefore reports its REAL, wrong
            // signature to the server and is refused); SignatureGuard's
            // cached digest is the fallback.
            val sig = ApkSign.apkCertSha256(appContext)?.takeIf { it.isNotEmpty() }
                ?: SignatureGuard.signingCertSha256(appContext)
            if (sig.isNotEmpty()) {
                header("X-App-Sig", sig)
            }
        }
        return this
    }

    private fun get(path: String, token: String?, cb: ApiCallback) {
        val builder = Request.Builder()
            .url(API_BASE + path)
            .get()
            .applyClientHeaders()
        if (!token.isNullOrEmpty()) {
            builder.header("Authorization", "Bearer $token")
        }
        execute(builder.build(), cb)
    }

    private fun post(path: String, body: JSONObject, token: String?, cb: ApiCallback) {
        val builder = Request.Builder()
            .url(API_BASE + path)
            .post(body.toString().toRequestBody(jsonMediaType))
            .applyClientHeaders()
        if (!token.isNullOrEmpty()) {
            builder.header("Authorization", "Bearer $token")
        }
        execute(builder.build(), cb)
    }

    private fun execute(request: Request, cb: ApiCallback) {
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cb(false, null, str(R.string.error_network))
            }

            override fun onResponse(call: Call, response: Response) {
                val text = response.body?.string()
                if (text.isNullOrEmpty()) {
                    cb(false, null, str(R.string.error_no_response))
                    return
                }
                try {
                    val json = JSONObject(text)
                    if (json.optBoolean("ok", false)) {
                        cb(true, json, null)
                    } else {
                        cb(false, json, json.optString("error", str(R.string.error_unknown)))
                    }
                } catch (e: Exception) {
                    cb(false, null, str(R.string.error_bad_response))
                }
            }
        })
    }
}
