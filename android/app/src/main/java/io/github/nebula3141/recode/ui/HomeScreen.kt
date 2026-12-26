package io.github.nebula3141.recode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import io.github.nebula3141.recode.Ask
import io.github.nebula3141.recode.Attention
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.JsonCfg
import io.github.nebula3141.recode.LaunchOpts
import io.github.nebula3141.recode.linkOf
import io.github.nebula3141.recode.Pairing
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Updater
import io.github.nebula3141.recode.Run
import io.github.nebula3141.recode.Session
import io.github.nebula3141.recode.State
import kotlinx.coroutines.launch

@Composable
fun Refreshable(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var refreshing by remember { mutableStateOf(false) }
    @OptIn(ExperimentalMaterial3Api::class)
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; scope.launch { if (Repo.conn.value !is Conn.Online) { Repo.retryNow(); kotlinx.coroutines.delay(800) } else attempt { Repo.refresh() }.onFailure { toast(ctx, it.message ?: "Couldn't refresh") }; refreshing = false } }, modifier = Modifier.fillMaxSize()) { content() }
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

// Automatic updates need one permission that only Android's settings can give.
@Composable
private fun AutoUpdateCard() {
    val ctx = LocalContext.current
    val prefs = Repo.prefs
    var asked by remember { mutableStateOf(prefs.autoUpdateAsked) }
    if (asked || !prefs.autoUpdate || !prefs.checkUpdates || rememberCanInstall()) return
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("Keep ReCode up to date", fontWeight = FontWeight.SemiBold)
            Text("New versions can install by themselves from GitHub while you aren't using ReCode. Android needs your permission for that once.", fontSize = 13.sp, color = LocalTones.current.muted, modifier = Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Updater.allowInstalls(ctx) }) { Text("Allow…") }
                TextButton(onClick = { asked = true; prefs.autoUpdateAsked = true }) { Text("Not now") }
            }
        }
    }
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
    val runs by Repo.runs.collectAsState()
    val vault by Repo.vault.collectAsState()
    val working = runs.filter { it.status == "running" && s.attention.none { a -> a.kind == "waiting" && a.sessionId == it.sessionId } }
    val busy = s.live.filter { l -> l.status == "busy" && s.attention.none { it.kind == "waiting" && it.sessionId == l.sessionId } }
    val needs = s.attention.filter { it.kind == "waiting" }
    val finished = s.attention.filter { it.kind != "waiting" }
    val hero = remember(s, runs) { sessions.filter { !it.archived && s.live.none { l -> l.sessionId == it.id } && runs.none { r -> r.sessionId == it.id && r.status == "running" } && s.attention.none { a -> a.sessionId == it.id } }.maxByOrNull { it.lastUserTs ?: it.lastTs ?: 0 } }
    val recovery = s.recovery.filter { byId.containsKey(it.sessionId) }

    Refreshable {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item {
                Header("Inbox", if (vault.pairings.size > 1) null else pairing?.pc?.let { "Claude Code on $it" }) {
                    FilledTonalButton(onClick = { ui.newSession() }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New") }
                }
            }
            if (Updater.canBeAutomatic) item { AutoUpdateCard() }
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
            if (vault.pairings.size > 1) item { PcPicker(vault.pairings, pairing?.deviceId) }
            if (needs.isNotEmpty()) {
                item { SectionTitle("Needs you", Modifier.padding(horizontal = 16.dp)) }
                items(needs, key = { "a" + it.sessionId }) { a -> AttentionCard(a, byId[a.sessionId]) }
            }
            if (working.isNotEmpty() || busy.isNotEmpty()) {
                item { SectionTitle("Working", Modifier.padding(horizontal = 16.dp)) { TextButton(onClick = { ui.go(Route.Running) }) { Text("Manage") } } }
                items(working, key = { "j" + it.id }) { r -> WorkRow(byId[r.sessionId]?.title ?: r.prompt, baseName(r.cwd), r.activity ?: "Working", r.startedAt) { ui.go(Route.SessionR(r.sessionId)) } }
                items(busy, key = { "l" + it.pid }) { l -> WorkRow(byId[l.sessionId]?.title ?: l.name ?: baseName(l.cwd), baseName(l.cwd), "In a terminal", l.updatedAt) { ui.go(Route.SessionR(l.sessionId)) } }
            }
            if (finished.isNotEmpty()) {
                item { SectionTitle("Finished", Modifier.padding(horizontal = 16.dp)) }
                items(finished, key = { "f" + it.sessionId }) { a -> FinishedRow(a, runs.firstOrNull { it.sessionId == a.sessionId && it.endedAt != null }) }
            }
            if (needs.isEmpty() && working.isEmpty() && busy.isEmpty() && finished.isEmpty()) item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = LocalTones.current.live); Spacer(Modifier.width(10.dp))
                    Text("Nothing needs you" + (s.live.size.takeIf { it > 0 }?.let { " · $it open on the PC" } ?: ""), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (hero != null) {
                item { SectionTitle("Where you left off", Modifier.padding(horizontal = 16.dp)) }
                item { HeroCard(hero) }
            }
            val projects = s.projects.filter { it.exists && (it.sessions > 0 || it.created) }.sortedByDescending { it.lastTs }.take(10)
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
            if (sessions.isEmpty()) item { if (s.sessions.any { !it.archived }) Empty("No sessions to show", "The ones there are have been hidden, or are in folders hidden in ReCode's settings on the PC.") else Empty("No Claude Code sessions yet", "Start one with New, or from a project.") }
        }
    }
}

@Composable
private fun PcPicker(all: List<Pairing>, shown: String?) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        all.forEach { p -> FilterChip(p.deviceId == shown, { Repo.switchTo(p.deviceId) }, { Text(p.pc) }, leadingIcon = { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(14.dp)) }) }
    }
}

@Composable
private fun WorkRow(title: String, place: String, doing: String, since: Long?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalTones.current.busy)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(place, doing).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.5.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(ago(since), fontSize = 12.sp, color = LocalTones.current.muted)
    }
}

@Composable
private fun FinishedRow(a: Attention, r: Run?) {
    val ui = LocalUi.current
    val bad = a.waitingFor != null || r?.status == "failed"
    Row(Modifier.fillMaxWidth().clickable { ui.ack(a.sessionId); ui.go(Route.SessionR(a.sessionId)) }.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (bad) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle, null, Modifier.size(18.dp), tint = if (bad) MaterialTheme.colorScheme.error else LocalTones.current.live)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val said = if (bad) r?.error ?: a.waitingFor else r?.text?.trim()?.replace(Regex("\\s+"), " ")
            if (!said.isNullOrBlank()) Text(said, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${baseName(a.cwd)} · ${ago(a.since)}", fontSize = 12.5.sp, color = LocalTones.current.muted)
        }
        IconButton(onClick = { ui.ack(a.sessionId) }) { Icon(Icons.Filled.Done, "Mark as seen", Modifier.size(20.dp), tint = LocalTones.current.muted) }
    }
}

@Composable
fun AttentionCard(a: Attention, s: Session?) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val ask = a.approval
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), onClick = { if (ask != null) ui.go(Route.Approval(ask.id)) else ui.go(Route.SessionR(a.sessionId)) }) {
        Column(Modifier.padding(14.dp)) {
            Text(a.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${baseName(a.cwd)} · ${ago(a.since)}", fontSize = 12.5.sp, color = LocalTones.current.muted)
            if (ask != null) AskBody(ask, a.approvals)
            else {
                Row(Modifier.padding(top = 8.dp)) { StatusPill(Status.Waiting, a.waitingFor) }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val url = linkOf(s, ui.liveOf(a.sessionId))
                    if (url != null) Button(onClick = { ui.ack(a.sessionId); openRemote(ctx, url) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Claude") }
                    if (a.pid > 0) OutlinedButton(onClick = { ui.showOnPc(a.sessionId) }) { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Show on PC") }
                }
            }
        }
    }
}

// What Claude asks for, with the way to answer. Allowing always goes through the full request.
@Composable
fun AskBody(ask: Ask, count: Int = 1) {
    val ui = LocalUi.current
    Column {
        Text(when (ask.kind) { "question" -> "Asks you"; "plan" -> "Wants you to approve a plan"; else -> "Wants to use ${ask.tool}" }, fontSize = 13.sp, color = LocalTones.current.wait, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        if (ask.kind == "tool") Mono(ask.summary, maxLines = 4) else Text(ask.summary, fontSize = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { ui.go(Route.Approval(ask.id)) }) { Text(when (ask.kind) { "question" -> "Answer"; "plan" -> "Read plan"; else -> "Review and allow" }) }
            if (ask.kind == "tool") OutlinedButton(onClick = { ui.deny(ask) }) { Text("Deny") }
            if (count > 1) Text("+${count - 1} more", fontSize = 13.sp, color = LocalTones.current.muted)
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
            val policy by Repo.policy.collectAsState()
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (policy.approve) Button(onClick = { ui.go(Route.SessionR(s.id)) }) { Text("Reply") }
                if (policy.approve) OutlinedButton(onClick = { ui.resume(s) }, enabled = !ui.busy) { Text("Resume on PC") }
                else Button(onClick = { ui.resume(s) }, enabled = !ui.busy) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Resume") }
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
