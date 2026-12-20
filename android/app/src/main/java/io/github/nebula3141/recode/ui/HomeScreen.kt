package io.github.nebula3141.recode.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Attention
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.JsonCfg
import io.github.nebula3141.recode.LaunchOpts
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Session
import io.github.nebula3141.recode.State
import kotlinx.coroutines.launch

@Composable
fun Refreshable(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    @OptIn(ExperimentalMaterial3Api::class)
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; scope.launch { runCatching { Repo.refresh() }; refreshing = false } }, modifier = Modifier.fillMaxSize()) { content() }
}

@Composable
fun Loading() {
    val conn by Repo.conn.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (conn is Conn.Offline) Empty("Not connected", "Your sessions show up here once the phone reaches your PC.")
        else androidx.compose.material3.CircularProgressIndicator()
    }
}

fun visibleSessions(st: State): List<Session> {
    val pats = st.settings.hidePatterns.map { it.lowercase() }
    return st.sessions.filter { s -> !s.hidden && (st.settings.showArchived || !s.archived) && pats.none { p -> (s.cwd ?: "").lowercase().contains(p) } }
}

@Composable
fun HomeScreen() {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st by Repo.state.collectAsState()
    val pairing by Repo.pairing.collectAsState()
    val s = st ?: return Loading()
    val sessions = remember(s) { visibleSessions(s) }
    val byId = remember(s) { s.sessions.associateBy { it.id } }
    val hero = remember(s) { sessions.filter { !it.archived && s.live.none { l -> l.sessionId == it.id } }.maxByOrNull { it.lastUserTs ?: it.lastTs ?: 0 } }
    val recovery = s.recovery.filter { byId.containsKey(it.sessionId) }

    Refreshable {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item {
                Header("Home", pairing?.pc?.let { "Claude Code on $it" + (s.meta.claudeVersion?.let { v -> " · $v" } ?: "") }) {
                    FilledTonalButton(onClick = { ui.newSession() }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New") }
                }
            }
            if (recovery.isNotEmpty()) item {
                Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Restore, null, tint = LocalTones.current.wait); Spacer(Modifier.width(8.dp))
                            Text(if (recovery.size == 1) "A session was interrupted" else "${recovery.size} sessions were interrupted", fontWeight = FontWeight.SemiBold)
                        }
                        Text(recovery.take(3).joinToString(" · ") { it.title }, fontSize = 13.sp, color = LocalTones.current.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { ui.resumeRecovered(recovery) }) { Text(if (recovery.size == 1) "Resume" else "Resume all") }
                            TextButton(onClick = { ui.dismissRecovery(recovery) }) { Text("Dismiss") }
                        }
                    }
                }
            }
            if (s.attention.isNotEmpty()) {
                item { SectionTitle("Needs you", Modifier.padding(horizontal = 16.dp)) }
                items(s.attention, key = { "a" + it.sessionId }) { a -> AttentionCard(a, byId[a.sessionId]) }
            }
            if (hero != null) {
                item { SectionTitle("Where you left off", Modifier.padding(horizontal = 16.dp)) }
                item { HeroCard(hero) }
            }
            if (s.live.isNotEmpty()) {
                item { SectionTitle("Running now", Modifier.padding(horizontal = 16.dp)) { TextButton(onClick = { ui.tab(Route.Running) }) { Text("All") } } }
                items(s.live.take(4), key = { "l" + it.pid }) { l ->
                    val ss = byId[l.sessionId]
                    if (ss != null) SessionRow(ss, l, onClick = { ui.go(Route.SessionR(ss.id)) })
                    else LiveRow(l) { ui.go(Route.SessionR(l.sessionId)) }
                }
            }
            val projects = s.projects.filter { it.exists && it.sessions > 0 }.sortedByDescending { it.lastTs }.take(10)
            if (projects.isNotEmpty() || s.presets.isNotEmpty()) {
                item { SectionTitle("Start", Modifier.padding(horizontal = 16.dp)) }
                item {
                    LazyRow(contentPadding = PagePadding, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(s.presets, key = { "p" + it.id }) { p ->
                            QuickTile(p.label, "Preset", primary = true) {
                                val o = runCatching { JsonCfg.decodeFromJsonElement(LaunchOpts.serializer(), p.opts) }.getOrNull()
                                if (o != null) ui.launchInit = o.copy(title = p.label, remoteControl = o.remoteControl ?: true)
                            }
                        }
                        items(projects, key = { "q" + it.key }) { p -> QuickTile(p.name, "New session") { ui.newSession(p.path) } }
                    }
                }
            }
            val recent = sessions.filter { it.id != hero?.id }.sortedByDescending { it.lastTs ?: 0 }.take(12)
            if (recent.isNotEmpty()) {
                item { SectionTitle("Recent", Modifier.padding(horizontal = 16.dp)) { TextButton(onClick = { ui.tab(Route.Sessions) }) { Text("All sessions") } } }
                items(recent, key = { "r" + it.id }) { r -> SessionRow(r, ui.liveOf(r.id), onClick = { ui.go(Route.SessionR(r.id)) }) }
            }
            if (sessions.isEmpty()) item { Empty("No Claude Code sessions yet", "Start one with New, or from a project.") }
        }
    }
}

@Composable
fun AttentionCard(a: Attention, s: Session?) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val tones = LocalTones.current
    val waiting = a.kind == "waiting"
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), onClick = { ui.go(Route.SessionR(a.sessionId)) }) {
        Column(Modifier.padding(14.dp)) {
            StatusPill(if (waiting) Status.Waiting else Status.Idle, if (waiting) a.waitingFor else "finished")
            Text(a.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${baseName(a.cwd)} · ${ago(a.since)}", fontSize = 12.5.sp, color = tones.muted)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val url = s?.remoteUrl
                if (url != null) Button(onClick = { ui.ack(a.sessionId); openRemote(ctx, url) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Claude") }
                OutlinedButton(onClick = { ui.showOnPc(a.sessionId) }) { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Show on PC") }
            }
        }
    }
}

@Composable
fun HeroCard(s: Session) {
    val ui = LocalUi.current
    Panel(Modifier.padding(horizontal = 16.dp), onClick = { ui.go(Route.SessionR(s.id)) }) {
        Column(Modifier.padding(16.dp)) {
            Text(s.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(baseName(s.cwd), s.gitBranch, ago(s.lastTs)).joinToString(" · "), fontSize = 12.5.sp, color = LocalTones.current.muted)
            s.awaySummary?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp), maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
            if (s.lastPrompt.isNotBlank()) {
                Text("You said", fontSize = 11.5.sp, color = LocalTones.current.muted, modifier = Modifier.padding(top = 10.dp))
                Text(s.lastPrompt, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { ui.resume(s) }, enabled = !ui.busy) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Resume") }
                OutlinedButton(onClick = { ui.options(s) }) { Text("Options…") }
            }
        }
    }
}

@Composable
fun QuickTile(title: String, sub: String, primary: Boolean = false, onClick: () -> Unit) {
    Panel(Modifier.width(150.dp), onClick = onClick) {
        Column(Modifier.padding(12.dp)) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)).background(if (primary) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                Icon(if (primary) Icons.Filled.PlayArrow else Icons.Filled.Add, null, Modifier.size(16.dp), tint = if (primary) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 12.sp, color = LocalTones.current.muted)
        }
    }
}
