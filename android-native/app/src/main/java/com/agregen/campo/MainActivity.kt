package com.agregen.campo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

val Verde = Color(0xFF1F5130)
val VerdeClaro = Color(0xFF15803D)

/** Pantallas de la app. */
sealed class Screen {
    data object Parcels : Screen()
    data class Parcel(val parcel: JSONObject) : Screen()
    data class Logs(val parcel: JSONObject) : Screen()
    data class LogForm(val parcel: JSONObject) : Screen()
    data class Campaigns(val parcel: JSONObject) : Screen()
    data class Points(val parcel: JSONObject, val campaign: JSONObject) : Screen()
    data class Capture(val parcel: JSONObject, val campaign: JSONObject, val point: JSONObject) : Screen()
    data object Pending : Screen()
}

class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Parcels)
    val current: Screen get() = stack.last()
    fun go(s: Screen) { stack.add(s) }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
}

val LocalNav = staticCompositionLocalOf { Nav() }
val LocalSnack = staticCompositionLocalOf { SnackbarHostState() }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = VerdeClaro, onPrimary = Color.White,
                    secondary = Verde, primaryContainer = Color(0xFFDCFCE7),
                )
            ) { Root() }
        }
    }
}

@Composable
fun Root() {
    var user by remember { mutableStateOf(Repo.userName) }
    var checked by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // Si hay señal, confirma que la sesión siga vigente; sin señal se trabaja con lo guardado.
        if (user != null) {
            try {
                if (Api.me() == null) { user = null; Repo.userName = null }
            } catch (_: Exception) { }
        }
        checked = true
    }

    if (user == null) {
        LoginScreen(onLogged = { name -> Repo.userName = name; user = name })
    } else {
        Main(user!!, onLogout = { Repo.clearAll(); user = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Main(userName: String, onLogout: () -> Unit) {
    val nav = remember { Nav() }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pending by Repo.pending.collectAsState()
    val syncing by Repo.syncing.collectAsState()
    var needLogin by remember { mutableStateOf(false) }

    BackHandler(enabled = nav.stack.size > 1) { nav.back() }

    fun sync() = scope.launch {
        when (Repo.syncAll()) {
            SyncResult.OK -> snack.showSnackbar("Todo está enviado a AgRegen")
            SyncResult.OFFLINE -> snack.showSnackbar("Sin conexión: se enviará cuando haya señal")
            SyncResult.NEED_LOGIN -> needLogin = true
            SyncResult.PARTIAL -> snack.showSnackbar("Algunos registros tienen errores; revisa Pendientes")
        }
    }

    if (needLogin) {
        LoginScreen(
            message = "Tu sesión venció. Entra de nuevo para enviar lo pendiente.",
            onLogged = { name -> Repo.userName = name; needLogin = false; sync() },
        )
        return
    }

    CompositionLocalProvider(LocalNav provides nav, LocalSnack provides snack) {
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Verde, titleContentColor = Color.White,
                        navigationIconContentColor = Color.White, actionIconContentColor = Color.White,
                    ),
                    title = { Text(titleOf(nav.current), maxLines = 1) },
                    navigationIcon = {
                        if (nav.stack.size > 1) IconButton(onClick = { nav.back() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
                        }
                    },
                    actions = {
                        if (syncing) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.padding(8.dp).padding(end = 4.dp))
                        } else if (pending > 0) {
                            TextButton(onClick = { if (nav.current != Screen.Pending) nav.go(Screen.Pending) }) {
                                BadgedBox(badge = { Badge { Text("$pending") } }) {
                                    Text("Pendientes", color = Color.White)
                                }
                            }
                        }
                    },
                )
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (val s = nav.current) {
                    Screen.Parcels -> ParcelsScreen(userName, onSync = { sync() }, onLogout = {
                        scope.launch { Api.logout(); onLogout() }
                    })
                    is Screen.Parcel -> ParcelScreen(s.parcel)
                    is Screen.Logs -> LogsScreen(s.parcel)
                    is Screen.LogForm -> LogFormScreen(s.parcel)
                    is Screen.Campaigns -> CampaignsScreen(s.parcel)
                    is Screen.Points -> PointsScreen(s.parcel, s.campaign)
                    is Screen.Capture -> CaptureScreen(s.parcel, s.campaign, s.point)
                    Screen.Pending -> PendingScreen(onSync = { sync() })
                }
            }
        }
    }
}

fun titleOf(s: Screen): String = when (s) {
    Screen.Parcels -> "AgRegen Campo"
    is Screen.Parcel -> s.parcel.str("name")
    is Screen.Logs -> "Bitácora · ${s.parcel.str("name")}"
    is Screen.LogForm -> "Nueva labor"
    is Screen.Campaigns -> "Muestreo · ${s.parcel.str("name")}"
    is Screen.Points -> s.campaign.str("name")
    is Screen.Capture -> "Punto ${s.point.optInt("pointIndex") + 1}"
    Screen.Pending -> "Pendientes de envío"
}

@Composable
fun CenteredMessage(text: String) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Color.Gray)
    }
}

@Composable
fun Loading() {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator()
    }
}
