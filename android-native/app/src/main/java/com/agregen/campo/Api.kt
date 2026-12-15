package com.agregen.campo

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Error HTTP con el código y el mensaje que devuelve AgRegen. */
class HttpError(val code: Int, message: String) : IOException(message)

/** Cliente de la API de ag-regen.com. La sesión es la misma cookie que usa la web. */
object Api {
    const val BASE = "https://ag-regen.com"
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private lateinit var client: OkHttpClient
    private lateinit var jar: PrefsCookieJar

    fun init(ctx: Context) {
        jar = PrefsCookieJar(ctx.applicationContext)
        client = OkHttpClient.Builder()
            .cookieJar(jar)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    fun clearSession() = jar.clear()

    private fun messageOf(text: String): String? =
        runCatching { JSONObject(text).optString("message").ifBlank { null } }.getOrNull()

    suspend fun request(method: String, path: String, body: JSONObject? = null): String =
        withContext(Dispatchers.IO) {
            val rb = when {
                body != null -> body.toString().toRequestBody(JSON_TYPE)
                method == "GET" -> null
                else -> "{}".toRequestBody(JSON_TYPE)
            }
            val req = Request.Builder()
                .url(BASE + path)
                .method(method, rb)
                .header("Accept", "application/json")
                .header("X-Client", "AgRegenCampo/Android")
                .build()
            client.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw HttpError(r.code, messageOf(text) ?: "Error ${r.code}")
                text
            }
        }

    suspend fun login(email: String, password: String): JSONObject {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        return JSONObject(request("POST", "/api/auth/login", body)).getJSONObject("user")
    }

    /** Usuario de la sesión guardada; null si ya no es válida. */
    suspend fun me(): JSONObject? = try {
        JSONObject(request("GET", "/api/auth/me")).getJSONObject("user")
    } catch (e: HttpError) {
        if (e.code == 401) null else throw e
    }

    suspend fun logout() {
        runCatching { request("POST", "/api/auth/logout") }
        clearSession()
    }

    suspend fun parcels(): JSONArray =
        JSONObject(request("GET", "/api/parcels")).optJSONArray("parcels") ?: JSONArray()

    suspend fun fieldLogs(parcelId: String): JSONArray =
        JSONObject(request("GET", "/api/parcels/$parcelId/field-logs")).optJSONArray("entries") ?: JSONArray()

    suspend fun campaigns(parcelId: String): JSONArray =
        JSONArray(request("GET", "/api/parcels/$parcelId/sampling-campaigns"))

    suspend fun points(campaignId: String): JSONArray =
        JSONArray(request("GET", "/api/sampling-campaigns/$campaignId/points"))

    /** Registra una labor en la bitácora. El requestId hace que un reintento no la duplique. */
    suspend fun importFieldLog(parcelId: String, requestId: String, text: String, record: JSONObject) {
        val body = JSONObject()
            .put("requestId", requestId)
            .put("text", text)
            .put("source", "app de campo Android")
            .put("records", JSONArray().put(record))
        request("POST", "/api/parcels/$parcelId/field-logs/import", body)
    }

    suspend fun patchPoint(pointId: String, patch: JSONObject) {
        request("PATCH", "/api/sampling-points/$pointId", patch)
    }

    suspend fun uploadPointPhoto(pointId: String, file: File): String = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("photo", file.name, file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        val req = Request.Builder().url("$BASE/api/sampling-points/$pointId/photo").post(body)
            .header("Accept", "application/json").build()
        client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw HttpError(r.code, messageOf(text) ?: "Error ${r.code}")
            JSONObject(text).optString("photoUrl")
        }
    }
}

/** Guarda las cookies de sesión en el teléfono para no pedir la contraseña cada vez. */
class PrefsCookieJar(ctx: Context) : CookieJar {
    private val prefs = ctx.getSharedPreferences("cookies", Context.MODE_PRIVATE)
    private val cookies = mutableListOf<Cookie>()

    init {
        val raw = prefs.getString("all", null)
        if (raw != null) runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val b = Cookie.Builder().name(o.getString("n")).value(o.getString("v"))
                    .path(o.optString("p", "/")).expiresAt(o.getLong("e"))
                val domain = o.getString("d")
                if (o.optBoolean("ho")) b.hostOnlyDomain(domain) else b.domain(domain)
                if (o.optBoolean("s")) b.secure()
                if (o.optBoolean("h")) b.httpOnly()
                cookies.add(b.build())
            }
        }
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (c in cookies) {
            this.cookies.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            if (c.expiresAt > System.currentTimeMillis()) this.cookies.add(c)
        }
        persist()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt <= now }
        return cookies.filter { it.matches(url) }
    }

    @Synchronized
    fun clear() {
        cookies.clear(); persist()
    }

    private fun persist() {
        val arr = JSONArray()
        for (c in cookies) arr.put(
            JSONObject().put("n", c.name).put("v", c.value).put("d", c.domain).put("p", c.path)
                .put("e", c.expiresAt).put("s", c.secure).put("h", c.httpOnly).put("ho", c.hostOnly)
        )
        prefs.edit().putString("all", arr.toString()).apply()
    }
}
