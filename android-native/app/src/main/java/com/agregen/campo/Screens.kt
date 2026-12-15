package com.agregen.campo

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.IOException

// ---------------------------------------------------------------- carga con caché

class Remote(val data: JSONArray?, val loading: Boolean, val error: String?, val offline: Boolean, val reload: () -> Unit)

/** Muestra lo guardado en el teléfono y lo actualiza desde AgRegen cuando hay señal. */
@Composable
fun rememberRemote(cacheKey: String, fetch: suspend () -> JSONArray): Remote {
    var data by remember(cacheKey) { mutableStateOf(Repo.cacheArray(cacheKey)) }
    var loading by remember(cacheKey) { mutableStateOf(false) }
    var error by remember(cacheKey) { mutableStateOf<String?>(null) }
    var offline by remember(cacheKey) { mutableStateOf(false) }
    var tick by remember(cacheKey) { mutableIntStateOf(0) }
    LaunchedEffect(cacheKey, tick) {
        loading = true; error = null
        try {
            val fresh = fetch()
            Repo.saveCache(cacheKey, fresh.toString())
            data = fresh; offline = false
        } catch (e: HttpError) {
            error = e.message
        } catch (e: IOException) {
            offline = true
        } catch (e: Exception) {
            error = e.message ?: "Error al leer los datos"
        }
        loading = false
    }
    return Remote(data, loading, error, offline, reload = { tick++ })
}

@Composable
fun StatusLine(r: Remote) {
    when {
        r.offline -> Text("Sin conexión: mostrando lo guardado en el teléfono",
            color = Color(0xFFB45309), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        r.error != null -> Text(r.error, color = Color(0xFFB91C1C), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
    }
}

// ---------------------------------------------------------------- acceso

@Composable
fun LoginScreen(message: String? = null, onLogged: (String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center) {
        Text("AgRegen Campo", style = MaterialTheme.typography.headlineMedium, color = Verde, fontWeight = FontWeight.Bold)
        Text("Entra con tu cuenta de ag-regen.com", style = MaterialTheme.typography.bodyMedium, color = Color.Gray)
        if (message != null) {
            Spacer(Modifier.height(12.dp)); Text(message, color = Color(0xFFB45309))
        }
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(email, { email = it }, label = { Text("Correo") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pass, { pass = it }, label = { Text("Contraseña") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Color(0xFFB91C1C)) }
        Spacer(Modifier.height(20.dp))
        Button(
            enabled = !busy && email.isNotBlank() && pass.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val u = Api.login(email, pass)
                        onLogged(u.str("name").ifBlank { u.str("email") })
                    } catch (e: HttpError) {
                        error = e.message
                    } catch (e: IOException) {
                        error = "Sin conexión. Para entrar la primera vez necesitas señal."
                    }
                    busy = false
                }
            },
        ) { Text(if (busy) "Entrando…" else "Entrar") }
    }
}

// ---------------------------------------------------------------- parcelas

@Composable
fun ParcelsScreen(userName: String, onSync: () -> Unit, onLogout: () -> Unit) {
    val nav = LocalNav.current
    val r = rememberRemote("parcels") { Api.parcels() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(userName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { r.reload(); onSync() }) { Text("Actualizar") }
            TextButton(onClick = onLogout) { Text("Salir") }
        }
        StatusLine(r)
        val list = r.data?.objects().orEmpty()
        when {
            list.isEmpty() && r.loading -> Loading()
            list.isEmpty() -> CenteredMessage("No hay parcelas en tu cuenta. Dalas de alta en ag-regen.com.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.str("id") }) { p ->
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                            .clickable { nav.go(Screen.Parcel(p)) },
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFF6F8F4)),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(p.str("name"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${p.str("crop")} · ${fmtArea(p.str("area"))}", style = MaterialTheme.typography.bodyMedium)
                            Text(p.str("location"), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            val n = Repo.pendingFor(p.str("id"), "log").size
                            if (n > 0) Text("$n labor(es) por enviar", color = Color(0xFFB45309), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ParcelScreen(parcel: JSONObject) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val poly = remember(parcel) { polygonOf(parcel.opt("polygonCoordinates")) }
    val center = remember(parcel) {
        val la = parcel.dbl("latitude"); val lo = parcel.dbl("longitude")
        if (la != null && lo != null) GeoPoint(la, lo) else null
    }
    Column(Modifier.fillMaxSize()) {
        MapPanel(poly, center, modifier = Modifier.fillMaxWidth().height(280.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${parcel.str("crop")} · ${fmtArea(parcel.str("area"))} · ${parcel.str("location")}",
                style = MaterialTheme.typography.bodyMedium)
            val stage = parcel.str("phenologicalStage"); val irr = parcel.str("irrigationSystem")
            if (stage.isNotBlank() || irr.isNotBlank())
                Text("Etapa: $stage · Riego: $irr", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            Button(onClick = { nav.go(Screen.Logs(parcel)) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Bitácora de labores")
            }
            Button(onClick = { nav.go(Screen.Campaigns(parcel)) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Muestreo y puntos GPS")
            }
            OutlinedButton(
                onClick = {
                    val full = ctx.packageManager.getLaunchIntentForPackage("com.agregen.app")
                    ctx.startActivity(full ?: Intent(Intent.ACTION_VIEW, Uri.parse("${Api.BASE}/parcel/${parcel.str("id")}")))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Mapas NDVI, agente y análisis (AgRegen completo)") }
        }
    }
}

// ---------------------------------------------------------------- pendientes

@Composable
fun PendingScreen(onSync: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    val ops = remember(tick, Repo.pending.value) { Repo.queueItems() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSync(); tick++ }, modifier = Modifier.weight(1f)) { Text("Enviar ahora") }
        }
        if (ops.isEmpty()) CenteredMessage("No hay nada pendiente.")
        LazyColumn {
            items(ops, key = { it.getString("id") }) { op ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(op.optString("label"), fontWeight = FontWeight.SemiBold)
                    Text(op.optString("parcelName"), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    val err = op.optString("error")
                    if (err.isNotBlank()) {
                        Text("No se aceptó: $err", color = Color(0xFFB91C1C), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { scope.launch { Repo.discard(op.getString("id")); tick++ } }) {
                            Text("Descartar este registro")
                        }
                    } else {
                        Text("Esperando señal para enviarse", style = MaterialTheme.typography.bodySmall, color = Color(0xFFB45309))
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

// ---------------------------------------------------------------- bitácora

@Composable
fun LogsScreen(parcel: JSONObject) {
    val nav = LocalNav.current
    val id = parcel.str("id")
    val r = rememberRemote("logs_$id") { Api.fieldLogs(id) }
    val pend = remember(Repo.pending.value) { Repo.pendingFor(id, "log") }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            StatusLine(r)
            val list = r.data?.objects().orEmpty()
            if (list.isEmpty() && pend.isEmpty() && r.loading) Loading()
            else if (list.isEmpty() && pend.isEmpty()) CenteredMessage("Aún no hay labores registradas en esta parcela.")
            LazyColumn(Modifier.fillMaxSize()) {
                items(pend, key = { it.getString("id") }) { op ->
                    LogRow(op.getJSONObject("record"), "Por enviar", Color(0xFFB45309))
                }
                items(list, key = { it.str("id") }) { e ->
                    val sd = e.optJSONObject("structuredData") ?: JSONObject()
                    val rec = JSONObject()
                        .put("activityType", e.str("activityType").ifBlank { sd.str("activityType") })
                        .put("occurredAt", sd.str("occurredOn").ifBlank { e.str("occurredAt").take(10) })
                        .put("items", sd.optJSONArray("items") ?: JSONArray())
                        .put("observations", sd.str("observations"))
                    LogRow(rec, statusLabel(e.str("status")), Color(0xFF15803D))
                }
                item { Spacer(Modifier.height(90.dp)) }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { nav.go(Screen.LogForm(parcel)) },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Registrar labor") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

fun statusLabel(s: String) = when (s) {
    "confirmed" -> "Confirmada"; "corrected" -> "Corregida"; "pending" -> "Por confirmar"
    "draft" -> "Borrador"; "rejected" -> "Descartada"; else -> "Registrada"
}

@Composable
fun LogRow(rec: JSONObject, status: String, statusColor: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(rec.str("activityType").replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            Text(status, color = statusColor, style = MaterialTheme.typography.bodySmall)
        }
        val date = rec.str("occurredAt")
        Text(if (date.isBlank()) "Sin fecha" else date, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        val items = rec.optJSONArray("items")?.objects().orEmpty()
        for (it in items) {
            val q = it.dbl("quantity")?.let { v -> " · ${fmtNum(v)} ${it.str("unit")}" } ?: ""
            val c = it.dbl("cost")?.let { v -> " · $${fmtNum(v)}" } ?: ""
            Text("• ${it.str("name")}$q$c", style = MaterialTheme.typography.bodyMedium)
        }
        val obs = rec.str("observations")
        if (obs.isNotBlank()) Text(obs, style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}

fun fmtNum(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(java.util.Locale.US, "%.2f", v)

val ACTIVITIES = listOf(
    "siembra", "fertilización", "riego", "aplicación", "labranza", "deshierbe",
    "cosecha", "venta", "recorrido", "observación", "otra labor",
)
val CATEGORIES = listOf(
    "input" to "Insumo", "labor" to "Mano de obra", "machinery" to "Maquinaria",
    "harvest" to "Cosecha", "sale" to "Venta", "observation" to "Observación",
)

class ItemDraft(cat: String = "input") {
    var category by mutableStateOf(cat)
    var name by mutableStateOf("")
    var quantity by mutableStateOf("")
    var unit by mutableStateOf("")
    var cost by mutableStateOf("")
}

@Composable
fun LogFormScreen(parcel: JSONObject) {
    val nav = LocalNav.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    var activity by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(todayIso()) }
    var obs by remember { mutableStateOf("") }
    var addGps by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(listOf(ItemDraft())) }
    var error by remember { mutableStateOf<String?>(null) }
    val perms = rememberLocationPermission()
    val loc = rememberLiveLocation(addGps && perms.granted)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("¿Qué se hizo?", fontWeight = FontWeight.SemiBold)
            FlowChips(ACTIVITIES, activity) { activity = it }
            OutlinedTextField(activity, { activity = it }, label = { Text("Labor") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Text("Fecha", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AssistChip(onClick = { date = todayIso() }, label = { Text("Hoy") })
                AssistChip(onClick = { date = dayIso(-1) }, label = { Text("Ayer") })
                OutlinedTextField(date, { date = it }, label = { Text("AAAA-MM-DD") }, singleLine = true,
                    modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Text("Insumos, mano de obra, maquinaria o venta", fontWeight = FontWeight.SemiBold)
        }
        items(drafts.size) { i ->
            val it = drafts[i]
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF6F8F4))) {
                Column(Modifier.padding(10.dp)) {
                    FlowChips(CATEGORIES.map { c -> c.second }, CATEGORIES.firstOrNull { c -> c.first == it.category }?.second ?: "") { label ->
                        it.category = CATEGORIES.first { c -> c.second == label }.first
                    }
                    OutlinedTextField(it.name, { v -> it.name = v }, label = { Text("Concepto (p. ej. urea, jornal, tractor)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(it.quantity, { v -> it.quantity = v }, label = { Text("Cantidad") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(it.unit, { v -> it.unit = v }, label = { Text("Unidad") }, singleLine = true,
                            modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(it.cost, { v -> it.cost = v },
                        label = { Text(if (it.category == "sale") "Ingreso total (MXN)" else "Costo total (MXN)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth())
                    if (drafts.size > 1) TextButton(onClick = { drafts = drafts.filterIndexed { j, _ -> j != i } }) { Text("Quitar") }
                }
            }
        }
        item {
            TextButton(onClick = { if (drafts.size < 20) drafts = drafts + ItemDraft() }) { Text("+ Agregar otro concepto") }
            OutlinedTextField(obs, { obs = it }, label = { Text("Observaciones (cultivo, clima, plagas…)") },
                minLines = 3, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(addGps, { v -> addGps = v; if (v && !perms.granted) perms.request() })
                Text("Agregar mi ubicación GPS")
            }
            if (addGps) Text(
                loc?.let { String.format(java.util.Locale.US, "Ubicación: %.6f, %.6f (±%.0f m)", it.latitude, it.longitude, it.accuracy) }
                    ?: "Buscando señal GPS…",
                style = MaterialTheme.typography.bodySmall, color = Color.Gray,
            )
            error?.let { Text(it, color = Color(0xFFB91C1C)) }
            Spacer(Modifier.height(12.dp))
            Button(
                modifier = Modifier.fillMaxWidth().height(54.dp),
                onClick = {
                    error = null
                    val act = activity.trim()
                    if (act.isEmpty()) { error = "Indica qué labor se hizo"; return@Button }
                    if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(date.trim())) { error = "La fecha debe ser AAAA-MM-DD"; return@Button }
                    val arr = JSONArray()
                    for (d in drafts) {
                        if (d.name.isBlank()) continue
                        arr.put(JSONObject()
                            .put("category", d.category).put("name", d.name.trim())
                            .put("quantity", d.quantity.replace(",", ".").toDoubleOrNull() ?: JSONObject.NULL)
                            .put("unit", d.unit.trim().ifBlank { null } ?: JSONObject.NULL)
                            .put("personnel", JSONObject.NULL).put("machinery", JSONObject.NULL)
                            .put("cost", d.cost.replace(",", ".").toDoubleOrNull()?.takeIf { v -> v >= 0 } ?: JSONObject.NULL)
                            .put("currency", "MXN"))
                    }
                    var observations = obs.trim()
                    if (addGps && loc != null) observations = (observations + String.format(java.util.Locale.US, "\nUbicación GPS: %.6f, %.6f (±%.0f m)", loc.latitude, loc.longitude, loc.accuracy)).trim()
                    val record = JSONObject()
                        .put("activityType", act).put("occurredAt", date.trim()).put("datePrecision", "exact")
                        .put("items", arr).put("observations", observations.ifBlank { null } ?: JSONObject.NULL)
                        .put("confidence", 1.0)
                    val summary = buildString {
                        append("$act ($date)")
                        for (d in drafts) if (d.name.isNotBlank()) append("; ${d.name} ${d.quantity} ${d.unit} ${if (d.cost.isNotBlank()) "$" + d.cost else ""}".trimEnd())
                        if (observations.isNotBlank()) append(". $observations")
                    }
                    scope.launch {
                        Repo.enqueue(JSONObject()
                            .put("type", "log").put("parcelId", parcel.str("id")).put("parcelName", parcel.str("name"))
                            .put("requestId", java.util.UUID.randomUUID().toString())
                            .put("text", summary).put("record", record)
                            .put("label", "Labor: $act · $date"))
                        snack.showSnackbar("Labor guardada. Se enviará a AgRegen en cuanto haya señal.")
                        nav.back()
                    }
                },
            ) { Text("Guardar labor") }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
fun FlowChips(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    // Filas simples de chips; evita depender de APIs experimentales de FlowRow.
    val rows = options.chunked(3)
    Column {
        for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (o in row) androidx.compose.material3.FilterChip(
                selected = o == selected, onClick = { onSelect(o) },
                label = { Text(o.replaceFirstChar { c -> c.uppercase() }) },
            )
        }
    }
}

// ---------------------------------------------------------------- muestreo

@Composable
fun CampaignsScreen(parcel: JSONObject) {
    val nav = LocalNav.current
    val id = parcel.str("id")
    val r = rememberRemote("campaigns_$id") { Api.campaigns(id) }
    Column(Modifier.fillMaxSize()) {
        StatusLine(r)
        val list = r.data?.objects().orEmpty()
        when {
            list.isEmpty() && r.loading -> Loading()
            list.isEmpty() -> CenteredMessage("Esta parcela no tiene campañas de muestreo. Diséñalas en ag-regen.com (Diseño de muestreo) y aparecerán aquí.")
            else -> LazyColumn {
                items(list, key = { it.str("id") }) { c ->
                    Column(Modifier.fillMaxWidth().clickable { nav.go(Screen.Points(parcel, c)) }.padding(16.dp)) {
                        Text(c.str("name"), fontWeight = FontWeight.SemiBold)
                        Text("${c.optInt("nPointsDone")} de ${c.optInt("nPointsPlanned")} puntos · ${campaignStatus(c.str("status"))}",
                            style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

fun campaignStatus(s: String) = when (s) {
    "designing" -> "en diseño"; "in_progress", "active", "sampling" -> "en campo"
    "completed" -> "terminada"; else -> s
}

fun pointDone(p: JSONObject): Boolean =
    p.dbl("latActual") != null || p.dbl("value") != null || Repo.pendingPoint(p.str("id")) != null

@Composable
fun PointsScreen(parcel: JSONObject, campaign: JSONObject) {
    val nav = LocalNav.current
    val cid = campaign.str("id")
    val r = rememberRemote("points_$cid") { Api.points(cid) }
    val perms = rememberLocationPermission()
    LaunchedEffect(Unit) { if (!perms.granted) perms.request() }
    val loc = rememberLiveLocation(perms.granted)
    val poly = remember(parcel) { polygonOf(parcel.opt("polygonCoordinates")) }
    val list = r.data?.objects().orEmpty().sortedBy { it.optInt("pointIndex") }
    val pendingVersion = Repo.pending.value
    val markers = remember(list, pendingVersion) {
        list.mapNotNull { p ->
            val la = p.dbl("latPlanned") ?: return@mapNotNull null
            val lo = p.dbl("lonPlanned") ?: return@mapNotNull null
            MapPoint(la, lo, "Punto ${p.optInt("pointIndex") + 1}", pointDone(p), p.str("id"))
        }
    }
    Column(Modifier.fillMaxSize()) {
        MapPanel(
            poly, null, markers, loc?.let { GeoPoint(it.latitude, it.longitude) },
            modifier = Modifier.fillMaxWidth().height(300.dp),
            onPointClick = { mp -> list.firstOrNull { it.str("id") == mp.id }?.let { nav.go(Screen.Capture(parcel, campaign, it)) } },
        )
        StatusLine(r)
        if (list.isEmpty() && r.loading) Loading()
        LazyColumn {
            items(list, key = { it.str("id") }) { p ->
                val la = p.dbl("latPlanned"); val lo = p.dbl("lonPlanned")
                val dist = if (loc != null && la != null && lo != null) distanceM(loc.latitude, loc.longitude, la, lo) else null
                Row(Modifier.fillMaxWidth().clickable { nav.go(Screen.Capture(parcel, campaign, p)) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Punto ${p.optInt("pointIndex") + 1}", fontWeight = FontWeight.SemiBold)
                        Text(dist?.let { "A ${fmtDist(it)} de ti" } ?: "—", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    }
                    val pend = Repo.pendingPoint(p.str("id")) != null
                    Text(
                        when { pend -> "Por enviar"; pointDone(p) -> "Capturado"; else -> "Pendiente" },
                        color = when { pend -> Color(0xFFB45309); pointDone(p) -> Color(0xFF15803D); else -> Color.Gray },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

fun fmtDist(m: Float): String = if (m >= 1000) String.format(java.util.Locale.US, "%.1f km", m / 1000) else "${m.toInt()} m"

