package com.agregen.campo

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class LocationPermission(val granted: Boolean, val request: () -> Unit)

@Composable
fun rememberLocationPermission(): LocationPermission {
    val ctx = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res.values.any { it } || check()
    }
    return LocationPermission(granted) {
        launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
}

val SOIL_CONDITIONS = listOf("normal", "seco", "húmedo", "saturado", "compactado")

private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

@Composable
fun CaptureScreen(parcel: JSONObject, campaign: JSONObject, point: JSONObject) {
    val ctx = LocalContext.current
    val nav = LocalNav.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    val perms = rememberLocationPermission()
    val loc = rememberLiveLocation(perms.granted)
    val pointId = point.str("id")
    val prev = remember { Repo.pendingPoint(pointId)?.optJSONObject("patch") ?: point }

    var value by remember { mutableStateOf(prev.str("value")) }
    var subs by remember { mutableStateOf(prev.str("nSubsamples").ifBlank { "1" }) }
    var temp by remember { mutableStateOf(prev.str("temperatureC")) }
    var soil by remember { mutableStateOf(prev.str("soilCondition").ifBlank { "normal" }) }
    var notes by remember { mutableStateOf(prev.str("notes")) }
    var fixed by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var fixedAcc by remember { mutableStateOf<Float?>(null) }
    var photo by remember { mutableStateOf<File?>(null) }
    var pendingShot by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val la = point.dbl("latPlanned"); val lo = point.dbl("lonPlanned")
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingShot
        if (ok && f != null && f.exists() && f.length() > 0) {
            scope.launch { photo = withContext(Dispatchers.IO) { compressPhoto(f) } }
        } else f?.delete()
    }
    if (!perms.granted) androidx.compose.runtime.LaunchedEffect(Unit) { perms.request() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        MapPanel(
            polygonOf(parcel.opt("polygonCoordinates")), null,
            if (la != null && lo != null) listOf(MapPoint(la, lo, "Punto ${point.optInt("pointIndex") + 1}", false)) else emptyList(),
            loc?.let { GeoPoint(it.latitude, it.longitude) },
            modifier = Modifier.fillMaxWidth().height(240.dp),
        )
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF6F8F4)), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    if (la != null && lo != null)
                        Text(String.format(Locale.US, "Punto planeado: %.6f, %.6f", la, lo), style = MaterialTheme.typography.bodySmall)
                    if (!perms.granted) Text("Activa el permiso de ubicación para capturar el punto.", color = Color(0xFFB45309))
                    else if (loc == null) Text("Buscando señal GPS… sal a cielo abierto.", color = Color(0xFFB45309))
                    else {
                        Text(String.format(Locale.US, "GPS: %.6f, %.6f · precisión ±%.0f m", loc.latitude, loc.longitude, loc.accuracy),
                            fontWeight = FontWeight.SemiBold)
                        if (la != null && lo != null)
                            Text("Distancia al punto: ${fmtDist(distanceM(loc.latitude, loc.longitude, la, lo))}",
                                style = MaterialTheme.typography.bodySmall)
                    }
                    val f = fixed
                    if (f != null) Text(String.format(Locale.US, "Ubicación registrada: %.6f, %.6f (±%.0f m)", f.first, f.second, fixedAcc ?: 0f),
                        color = Color(0xFF15803D), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        enabled = loc != null,
                        onClick = { loc?.let { fixed = it.latitude to it.longitude; fixedAcc = it.accuracy } },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (fixed == null) "Registrar mi ubicación en este punto" else "Volver a registrar ubicación") }
                }
            }
            OutlinedTextField(value, { value = it }, label = { Text("Valor medido") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(subs, { subs = it }, label = { Text("Submuestras") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(temp, { temp = it }, label = { Text("Temperatura °C") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            }
            Text("Condición del suelo", fontWeight = FontWeight.SemiBold)
            FlowChips(SOIL_CONDITIONS, soil) { soil = it }
            OutlinedTextField(notes, { notes = it }, label = { Text("Notas") }, minLines = 2, modifier = Modifier.fillMaxWidth())

            val ph = photo
            if (ph != null) {
                val bmp = remember(ph) { BitmapFactory.decodeFile(ph.path)?.asImageBitmap() }
                if (bmp != null) Image(bmp, contentDescription = "Foto del punto", contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(200.dp))
            }
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val f = File(Repo.photosDir(), "punto-$pointId-${System.currentTimeMillis()}.jpg")
                    pendingShot = f
                    val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                    runCatching { camera.launch(uri) }.onFailure { error = "No se pudo abrir la cámara" }
                },
            ) { Text(if (photo == null) "Tomar foto" else "Tomar otra foto") }

            error?.let { Text(it, color = Color(0xFFB91C1C)) }
            Button(
                modifier = Modifier.fillMaxWidth().height(54.dp),
                onClick = {
                    error = null
                    val v = value.replace(",", ".").toDoubleOrNull()
                    if (v == null) { error = "Escribe el valor medido"; return@Button }
                    val patch = JSONObject()
                        .put("value", v)
                        .put("nSubsamples", subs.toIntOrNull()?.coerceIn(1, 20) ?: 1)
                        .put("soilCondition", soil)
                        .put("notes", notes.trim().ifBlank { null } ?: JSONObject.NULL)
                        .put("temperatureC", temp.replace(",", ".").toDoubleOrNull() ?: JSONObject.NULL)
                    val f = fixed
                    if (f != null) patch.put("latActual", f.first).put("lonActual", f.second).put("capturedAt", isoNow())
                    scope.launch {
                        val op = JSONObject()
                            .put("type", "point").put("pointId", pointId)
                            .put("parcelId", parcel.str("id")).put("parcelName", parcel.str("name"))
                            .put("campaignId", campaign.str("id"))
                            .put("patch", patch)
                            .put("label", "Punto ${point.optInt("pointIndex") + 1} · ${campaign.str("name")}")
                        photo?.let { op.put("photo", it.path) }
                        Repo.enqueue(op)
                        updateCachedPoint(campaign.str("id"), pointId, patch)
                        snack.showSnackbar("Punto guardado. Se enviará a AgRegen en cuanto haya señal.")
                        nav.back()
                    }
                },
            ) { Text("Guardar punto") }
            Spacer(Modifier.height(30.dp))
        }
    }
}

/** Refleja en la lista guardada que el punto ya se capturó. */
private fun updateCachedPoint(campaignId: String, pointId: String, patch: JSONObject) {
    val key = "points_$campaignId"
    val arr = Repo.cacheArray(key) ?: return
    val out = JSONArray()
    for (p in arr.objects()) {
        if (p.str("id") == pointId) {
            val keys = patch.keys()
            while (keys.hasNext()) { val k = keys.next(); p.put(k, patch.get(k)) }
        }
        out.put(p)
    }
    Repo.saveCache(key, out.toString())
}
