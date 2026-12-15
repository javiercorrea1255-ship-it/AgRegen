package com.agregen.campo

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

class CampoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Api.init(this)
        Repo.init(this)
        Configuration.getInstance().apply {
            userAgentValue = "AgRegenCampo/$packageName"
            osmdroidBasePath = File(filesDir, "osmdroid")
            osmdroidTileCache = File(cacheDir, "tiles")
            tileFileSystemCacheMaxBytes = 600L * 1024 * 1024
        }
        Repo.scheduleSync()
    }
}

/** Ubicación en vivo (GPS y red). Devuelve la mejor lectura reciente. */
@SuppressLint("MissingPermission")
@Composable
fun rememberLiveLocation(enabled: Boolean): Location? {
    val ctx = LocalContext.current
    var best by remember { mutableStateOf<Location?>(null) }
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                val cur = best
                if (cur == null || loc.time - cur.time > 10_000 || loc.accuracy <= cur.accuracy) best = loc
            }
            @Deprecated("API antigua")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        for (p in providers) {
            runCatching { lm.getLastKnownLocation(p) }.getOrNull()?.let { last ->
                if (System.currentTimeMillis() - last.time < 120_000 && (best == null || last.accuracy < best!!.accuracy)) best = last
            }
            runCatching { lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper()) }
        }
        onDispose { runCatching { lm.removeUpdates(listener) } }
    }
    return best
}

fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
    val r = FloatArray(1); Location.distanceBetween(lat1, lon1, lat2, lon2, r); return r[0]
}

/** Reduce la foto a 1600 px y respeta la orientación de la cámara. */
fun compressPhoto(file: File): File {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, opts)
        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / (sample * 2) >= 1600) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return file
        val rot = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val scale = 1600f / max(bmp.width, bmp.height)
        val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); postRotate(rot) }
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val dest = File(file.parentFile, file.nameWithoutExtension + "-c.jpg")
        FileOutputStream(dest).use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        file.delete()
        dest
    }.getOrDefault(file)
}

fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
fun dayIso(offsetDays: Int): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() + offsetDays * 86_400_000L))

fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")
fun JSONObject.dbl(key: String): Double? = if (isNull(key)) null else optString(key, "").toDoubleOrNull()
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

fun fmtArea(v: String): String = v.toDoubleOrNull()?.let { String.format(Locale.US, "%.2f ha", it) } ?: v
