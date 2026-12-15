package com.agregen.campo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Resultado de una sincronización. */
enum class SyncResult { OK, OFFLINE, NEED_LOGIN, PARTIAL }

/**
 * Datos guardados en el teléfono y cola de envíos pendientes.
 * Todo lo que se captura en campo se guarda primero aquí y se envía a
 * ag-regen.com en cuanto hay señal.
 */
object Repo {
    private lateinit var dir: File
    private lateinit var appCtx: Context
    private val queueLock = Mutex()
    private val syncLock = Mutex()

    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = File(appCtx.filesDir, "datos").apply { mkdirs() }
        photosDir().mkdirs()
        _pending.value = readQueue().length()
    }

    fun photosDir(): File = File(appCtx.filesDir, "photos")

    // ---------- caché ----------
    private fun cacheFile(key: String) = File(dir, "$key.json")

    fun saveCache(key: String, value: String) = cacheFile(key).writeText(value)
    fun cache(key: String): String? = cacheFile(key).takeIf { it.exists() }?.readText()
    fun cacheArray(key: String): JSONArray? = cache(key)?.let { runCatching { JSONArray(it) }.getOrNull() }

    var userName: String?
        get() = appCtx.getSharedPreferences("app", Context.MODE_PRIVATE).getString("user", null)
        set(v) = appCtx.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("user", v).apply()

    fun clearAll() {
        dir.listFiles()?.forEach { if (it.name != "queue.json") it.delete() }
        userName = null
    }

    // ---------- cola ----------
    private fun queueFile() = File(dir, "queue.json")
    private fun readQueue(): JSONArray =
        queueFile().takeIf { it.exists() }?.let { runCatching { JSONArray(it.readText()) }.getOrNull() } ?: JSONArray()

    private fun writeQueue(q: JSONArray) {
        val tmp = File(dir, "queue.tmp"); tmp.writeText(q.toString()); tmp.renameTo(queueFile())
        _pending.value = q.length()
    }

    fun queueItems(): List<JSONObject> {
        val q = readQueue(); return (0 until q.length()).map { q.getJSONObject(it) }
    }

    suspend fun enqueue(op: JSONObject) {
        queueLock.withLock {
            val q = readQueue()
            op.put("id", UUID.randomUUID().toString()).put("createdAt", System.currentTimeMillis())
            q.put(op); writeQueue(q)
        }
        scheduleSync()
    }

    private suspend fun updateOp(id: String, change: (JSONObject) -> JSONObject?) {
        queueLock.withLock {
            val q = readQueue(); val out = JSONArray()
            for (i in 0 until q.length()) {
                val o = q.getJSONObject(i)
                if (o.getString("id") == id) change(o)?.let { out.put(it) } else out.put(o)
            }
            writeQueue(out)
        }
    }

    suspend fun discard(id: String) {
        queueItems().firstOrNull { it.getString("id") == id }?.optString("photo")?.takeIf { it.isNotBlank() }
            ?.let { File(it).delete() }
        updateOp(id) { null }
    }

    /** Pendientes de una parcela, para mostrarlos junto a lo que ya está en el servidor. */
    fun pendingFor(parcelId: String, type: String) =
        queueItems().filter { it.optString("parcelId") == parcelId && it.optString("type") == type }

    fun pendingPoint(pointId: String) =
        queueItems().lastOrNull { it.optString("type") == "point" && it.optString("pointId") == pointId }

    fun scheduleSync() {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(appCtx).enqueueUniqueWork("sync", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /** Envía la cola en orden. Se detiene sin borrar nada si no hay señal o la sesión venció. */
    suspend fun syncAll(): SyncResult = syncLock.withLock {
        _syncing.value = true
        try {
            var partial = false
            for (op in queueItems()) {
                val id = op.getString("id")
                try {
                    when (op.getString("type")) {
                        "log" -> {
                            Api.importFieldLog(
                                op.getString("parcelId"), op.getString("requestId"),
                                op.optString("text"), op.getJSONObject("record")
                            )
                            updateOp(id) { null }
                        }
                        "point" -> {
                            val pointId = op.getString("pointId")
                            if (!op.optBoolean("patchDone")) {
                                Api.patchPoint(pointId, op.getJSONObject("patch"))
                                updateOp(id) { it.put("patchDone", true) }
                            }
                            val photo = op.optString("photo")
                            if (photo.isNotBlank() && File(photo).exists()) {
                                Api.uploadPointPhoto(pointId, File(photo))
                                File(photo).delete()
                            }
                            updateOp(id) { null }
                        }
                        else -> updateOp(id) { null }
                    }
                } catch (e: HttpError) {
                    if (e.code == 401) return@withLock SyncResult.NEED_LOGIN
                    if (e.code == 429 || e.code >= 500) return@withLock SyncResult.OFFLINE
                    updateOp(id) { it.put("error", e.message ?: "Error ${e.code}") }
                    partial = true
                } catch (e: IOException) {
                    return@withLock SyncResult.OFFLINE
                }
            }
            if (partial) SyncResult.PARTIAL else SyncResult.OK
        } finally {
            _syncing.value = false
        }
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = when (Repo.syncAll()) {
        SyncResult.OFFLINE -> Result.retry()
        else -> Result.success()
    }
}
