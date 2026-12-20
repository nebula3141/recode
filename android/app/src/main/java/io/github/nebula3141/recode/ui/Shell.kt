package io.github.nebula3141.recode.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.MainActivity
import io.github.nebula3141.recode.Repo

@Composable
fun AppRoot(activity: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui = remember { Ui(ctx, scope) }
    val pairing by Repo.pairing.collectAsState()

    if (activity.locked) { LockScreen { activity.unlock() }; return }

    CompositionLocalProvider(LocalUi provides ui) {
        if (pairing == null) { PairScreen(); return@CompositionLocalProvider }

        LaunchedEffect(activity.openSession) {
            activity.openSession?.let { id -> ui.tab(Route.Home); ui.go(Route.SessionR(id)); activity.openSession = null }
        }
        BackHandler(enabled = ui.stack.size > 1 || ui.route != Route.Home) { ui.back() }

        val state by Repo.state.collectAsState()
        val conn by Repo.conn.collectAsState()
        val waiting = state?.attention?.count { it.kind == "waiting" } ?: 0
        val running = state?.live?.size ?: 0

        Scaffold(
            topBar = { ConnBanner(conn) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                    val tabOf = ui.stack.firstOrNull() ?: Route.Home
                    fun icon(r: Route): ImageVector = when (r) { Route.Home -> Icons.Filled.Home; Route.Sessions -> Icons.AutoMirrored.Filled.List; Route.Running -> Icons.Filled.Bolt; Route.Projects -> Icons.Filled.Folder; else -> Icons.Filled.MoreHoriz }
                    fun label(r: Route) = when (r) { Route.Home -> "Home"; Route.Sessions -> "Sessions"; Route.Running -> "Running"; Route.Projects -> "Projects"; else -> "More" }
                    for (r in TABS) {
                        val on = tabOf == r || (r == Route.More && tabOf in listOf(Route.Prompts, Route.Timeline, Route.Insights, Route.Settings))
                        NavigationBarItem(
                            selected = on, onClick = { ui.tab(r) }, label = { Text(label(r)) },
                            icon = {
                                if (r == Route.Running && running > 0) BadgedBox(badge = { Badge(containerColor = if (waiting > 0) LocalTones.current.wait else MaterialTheme.colorScheme.primary) { Text("${if (waiting > 0) waiting else running}") } }) { Icon(icon(r), null) }
                                else Icon(icon(r), null)
                            },
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (val r = ui.route) {
                    Route.Home -> HomeScreen()
                    Route.Sessions -> SessionsScreen()
                    Route.Running -> RunningScreen()
                    Route.Projects -> ProjectsScreen()
                    Route.More -> MoreScreen()
                    Route.Prompts -> PromptsScreen()
                    Route.Timeline -> TimelineScreen()
                    Route.Insights -> InsightsScreen()
                    Route.Settings -> SettingsScreen(activity)
                    is Route.SessionR -> SessionScreen(r.id)
                }
            }
        }
        ui.launchInit?.let { LaunchSheet(it) }
        ui.tracking?.let { TrackingDialog(it) }
    }
}

@Composable
fun ConnBanner(conn: Conn) {
    val tones = LocalTones.current
    val (text, color) = when (conn) {
        is Conn.Online -> return Spacer(Modifier.statusBarsPadding())
        Conn.Connecting -> "Connecting to your PC…" to tones.busy
        is Conn.Offline -> conn.message to tones.wait
        Conn.Unpaired -> return Spacer(Modifier.statusBarsPadding())
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).statusBarsPadding().clickable { Repo.retryNow() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (conn == Conn.Connecting) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = color)
        else Icon(Icons.Filled.WifiOff, null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 3)
        if (conn is Conn.Offline) Text("Retry", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("ReCode is locked", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text("Unlock to see your Claude Code sessions.", color = LocalTones.current.muted, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(24.dp))
        Button(onClick = onUnlock) { Text("Unlock") }
    }
}

// Screen header: title, optional subtitle and actions.
@Composable
fun Header(title: String, sub: String? = null, back: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = if (back != null) 4.dp else 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) androidx.compose.material3.IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 13.sp, color = LocalTones.current.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        actions()
    }
}
