package io.github.nebula3141.recode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.HistoryEntry
import io.github.nebula3141.recode.History
import io.github.nebula3141.recode.Live
import io.github.nebula3141.recode.linkOf
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.SearchResults
import io.github.nebula3141.recode.Session
import kotlinx.coroutines.delay

// ---------- Running ----------

@Composable
fun LiveRow(l: Live, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(l.name ?: baseName(l.cwd).ifBlank { "Claude Code" }, fontWeight = FontWeight.Medium)
        Text("${baseName(l.cwd)} · pid ${l.pid}", fontSize = 12.5.sp, color = LocalTones.current.muted)
        Row(Modifier.padding(top = 5.dp)) { StatusPill(liveStatus(l), if (l.status == "waiting") l.waitingFor else null) }
    }
}

@Composable
fun RunningScreen() {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st by Repo.state.collectAsState()
    val s = st ?: return Loading()
    var confirmStop by remember { mutableStateOf<Live?>(null) }
    val byId = remember(s) { s.sessions.associateBy { it.id } }
    Refreshable {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Header("Running", "${s.live.size} Claude Code ${if (s.live.size == 1) "process" else "processes"} on the PC · live", back = { ui.back() }) }
            if (s.live.isEmpty()) item { Empty("Nothing running", "Sessions you start or resume show up here.") }
            items(s.live, key = { it.pid }) { l ->
                val ss = byId[l.sessionId]
                val tones = LocalTones.current
                Panel(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), onClick = { ui.go(Route.SessionR(l.sessionId)) }) {
                    Column(Modifier.padding(14.dp)) {
                        StatusPill(liveStatus(l), if (l.status == "waiting") l.waitingFor else null)
                        Text(ss?.title ?: l.name ?: "Claude Code", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(baseName(l.cwd), "pid ${l.pid}", l.startedAt?.let { "started ${ago(it)}" }).joinToString(" · "), fontSize = 12.5.sp, color = tones.muted)
                        ss?.lastPrompt?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                        if (l.extra.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Open in ${l.extra.size + 1} terminals. Only the newest works properly.", fontSize = 13.sp, color = tones.wait, modifier = Modifier.weight(1f))
                            TextButton(onClick = { ui.closeExtra(l) }) { Text("Close older") }
                        }
                        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            linkOf(ss, l)?.let { url -> OutlinedButton(onClick = { openRemote(ctx, url) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Claude") } }
                            OutlinedButton(onClick = { ui.showOnPc(l.sessionId) }) { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Show on PC") }
                            OutlinedButton(onClick = { confirmStop = l }) { Icon(Icons.Filled.Stop, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Stop") }
                        }
                    }
                }
            }
            item {
                Text(
                    "To chat with a session that is open in a terminal, it needs Remote Control. Sessions you start or resume there from this phone have it on; for others, open the session and use Reconnect, or type /remote-control in their terminal on the PC.",
                    fontSize = 12.5.sp, color = LocalTones.current.muted, modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
    confirmStop?.let { l -> StopDialog(l, byId[l.sessionId]?.title, onDismiss = { confirmStop = null }) { ui.stop(l.pid); confirmStop = null } }
}

@Composable
fun StopDialog(l: Live, title: String?, onDismiss: () -> Unit, onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stop this Claude Code process?") },
        text = { Text("${title ?: l.name ?: "This session"} (pid ${l.pid}) will be terminated on the PC immediately. Any turn in progress is cut off. The conversation stays saved and can be resumed later.") },
        confirmButton = { TextButton(onClick = onStop) { Text("Stop process", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------- Sessions ----------

private val TIME_RANGES = listOf("any" to "Any time", "today" to "Today", "week" to "7 days", "month" to "30 days")

@Composable
fun SessionsScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val s = st ?: return Loading()
    var q by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("all") }
    var time by rememberSaveable { mutableStateOf("any") }
    var project by rememberSaveable { mutableStateOf("") }
    var pinned by rememberSaveable { mutableStateOf(false) }
    var hits by remember { mutableStateOf<Map<String, String?>?>(null) }
    var projMenu by remember { mutableStateOf(false) }

    // Full-text search runs on the PC (titles, prompts, edited files, notes), like Ctrl K there.
    val conn by Repo.conn.collectAsState()
    var problem by remember { mutableStateOf<String?>(null) }
    val runs by Repo.runs.collectAsState()
    LaunchedEffect(q, conn is Conn.Online) {
        problem = null
        if (q.isBlank()) { hits = null; return@LaunchedEffect }
        delay(250)
        attempt { Repo.call { get("/api/search?q=" + java.net.URLEncoder.encode(q, "UTF-8"), SearchResults.serializer()) }.results.associate { it.id to it.snippet } }.onSuccess { hits = it }.onFailure { hits = emptyMap(); problem = it.message ?: "The PC didn't answer" }
    }

    val list = remember(s, runs, status, time, project, pinned, hits) {
        val now = System.currentTimeMillis()
        val from = when (time) { "today" -> now - (now - java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0) }.timeInMillis); "week" -> now - 7 * DAY; "month" -> now - 30 * DAY; else -> 0L }
        val liveIds = s.live.map { it.sessionId }.toSet() + runs.filter { it.status == "running" }.map { it.sessionId }
        val base = if (hits != null) (s.sessions + s.earlier).filter { hits!!.containsKey(it.id) }.distinctBy { it.id } else visibleSessions(s)
        base.filter { x ->
            (when (status) { "running" -> x.id in liveIds; "resumable" -> !x.archived && x.id !in liveIds; "archived" -> x.archived; else -> true }) &&
                (from == 0L || (x.lastTs ?: 0) >= from) && (project.isBlank() || projectKey(x.cwd) == project) && (!pinned || x.pinned)
        }.let { l -> if (hits != null) { val order = hits!!.keys.withIndex().associate { it.value to it.index }; l.sortedBy { order[it.id] ?: Int.MAX_VALUE } } else l.sortedWith(compareByDescending<Session> { it.pinned }.thenByDescending { it.lastTs ?: 0 }) }
    }
    val projects = remember(s) { s.projects.filter { it.sessions > 0 }.sortedByDescending { it.lastTs } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Sessions", "${list.size} of ${s.sessions.size}") }
        item {
            OutlinedTextField(
                q, { q = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), singleLine = true,
                placeholder = { Text("Search titles, prompts, files, notes") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            )
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((v, l) in listOf("all" to "All", "running" to "Running", "resumable" to "Resumable", "archived" to "Archived")) FilterChip(status == v, { status = v }, { Text(l) })
                FilterChip(pinned, { pinned = !pinned }, { Text("Pinned") }, leadingIcon = { Icon(Icons.Filled.PushPin, null, Modifier.size(14.dp)) })
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((v, l) in TIME_RANGES) FilterChip(time == v, { time = v }, { Text(l) })
                Box {
                    FilterChip(project.isNotBlank(), { projMenu = true }, { Text(if (project.isBlank()) "All projects" else projects.firstOrNull { it.key == project }?.name ?: "Project", maxLines = 1) })
                    DropdownMenu(projMenu, { projMenu = false }) {
                        DropdownMenuItem({ Text("All projects") }, { project = ""; projMenu = false })
                        projects.forEach { p -> DropdownMenuItem({ Text("${p.name} (${p.sessions})") }, { project = p.key; projMenu = false }) }
                    }
                }
            }
        }
        if (list.isEmpty()) item { if (problem != null) Empty("Couldn't search", "Searching happens on the PC. $problem") else Empty(if (q.isNotBlank()) "No matches" else "No sessions", if (q.isNotBlank()) "Try other words." else "Try other filters.") }
        // Pinned sessions come first, whatever their day, so they get a heading of their own.
        var lastDay: String? = null
        for (x in list) {
            val d = if (x.pinned) "pinned" else x.lastTs?.let { dayKey(it) } ?: ""
            if (hits == null && d != lastDay) { lastDay = d; item(key = "d$d") { SectionTitle(if (x.pinned) "Pinned" else x.lastTs?.let { dayLabel(it) } ?: "Unknown", Modifier.padding(horizontal = 16.dp)) } }
            item(key = x.id) { SessionRow(x, ui.liveOf(x.id), onClick = { ui.go(Route.SessionR(x.id)) }, snippet = hits?.get(x.id), showDate = hits != null) }
        }
    }
}

// ---------- Projects ----------

@Composable
fun ProjectsScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val s = st ?: return Loading()
    var q by rememberSaveable { mutableStateOf("") }
    val list = remember(s, q) { s.projects.filter { (it.sessions > 0 || it.exists) && (q.isBlank() || it.name.contains(q, true) || it.path.contains(q, true)) }.sortedByDescending { it.lastTs } }
    Refreshable {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Header("Projects", "${list.size} on the PC") { IconButton(onClick = { ui.browse = Browse(action = "Start a session here") { ui.newSession(it) } }) { Icon(Icons.Filled.FolderOpen, "Browse folders") }; FilledTonalButton(onClick = { ui.browse = Browse(create = true, action = "Start a session here") { ui.newSession(it) } }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New project") } } }
            item { OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), singleLine = true, placeholder = { Text("Filter projects") }, leadingIcon = { Icon(Icons.Filled.Search, null) }) }
            items(list, key = { it.key }) { p ->
                Panel(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (p.live > 0) StatusPill(Status.Busy, "${p.live} running")
                        }
                        Text(p.path, fontSize = 12.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(if (p.created && p.sessions == 0) "New, no sessions yet" else "${p.sessions} sessions", if (p.activeMs > 0) dur(p.activeMs) + " active" else null, if (p.lastTs > 0 && p.sessions > 0) "last ${ago(p.lastTs)}" else null, if (p.git) "git" else null, if (!p.exists) "folder missing" else null).joinToString(" · "), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { ui.newSession(p.path) }, enabled = p.exists) { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("New session") }
                            val last = p.lastSessionId?.let { ui.session(it) }
                            if (last != null) OutlinedButton(onClick = { ui.resume(last) }, enabled = p.exists && !ui.busy) { Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Resume latest") }
                        }
                    }
                }
            }
        }
    }
}

// ---------- More ----------

@Composable
fun MoreScreen() {
    val ui = LocalUi.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("More")
        for ((r, title, sub) in listOf(
            Triple(Route.Running, "Running on the PC", "Every open Claude Code process, to show or stop"),
            Triple(Route.Usage, "Usage and cost", "Tokens and estimated cost by day, model and project"),
            Triple(Route.Prompts, "Prompt history", "Every prompt you've typed, including cleaned-up sessions"),
            Triple(Route.Timeline, "Timeline", "Year heatmap and what you worked on each day"),
            Triple(Route.Insights, "Insights", "Active hours, when you work, tools and models"),
            Triple(Route.Settings, "Settings", "PCs, notifications, security, updates"),
        )) {
            Column(Modifier.fillMaxWidth().clickable { ui.go(r) }.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(title, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 13.sp, color = LocalTones.current.muted)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

// ---------- Prompt history ----------

@Composable
fun PromptsScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    var hist by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var q by rememberSaveable { mutableStateOf("") }
    var cmds by rememberSaveable { mutableStateOf(false) }
    var limit by remember { mutableStateOf(200) }
    val conn by Repo.conn.collectAsState()
    LaunchedEffect(st?.meta?.historyCount, conn is Conn.Online) {
        err = null
        attempt { Repo.call { get("/api/history", History.serializer()) } }.onSuccess { hist = it.entries.sortedByDescending { e -> e.ts ?: 0 } }.onFailure { err = it.message }
    }
    val list = remember(hist, q, cmds) { (hist ?: emptyList()).filter { (cmds || !it.t.startsWith("/")) && (q.isBlank() || it.t.contains(q, true) || (it.p ?: "").contains(q, true)) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Prompt history", hist?.let { "${list.size} prompts" }, back = { ui.back() }) }
        item { OutlinedTextField(q, { q = it; limit = 200 }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), singleLine = true, placeholder = { Text("Search prompts") }, leadingIcon = { Icon(Icons.Filled.Search, null) }) }
        item { Row(Modifier.padding(horizontal = 16.dp)) { FilterChip(cmds, { cmds = !cmds }, { Text("Include slash commands") }) } }
        if (hist == null) item { if (err != null) Empty("Couldn't load history", err) else Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() } }
        else if (list.isEmpty()) item { if (q.isBlank()) Empty("No prompts yet") else Empty("No matches", "Try other words.") }
        items(list.take(limit)) { e ->
            Column(Modifier.fillMaxWidth().clickable(enabled = e.s != null) { e.s?.let { ui.go(Route.SessionR(it)) } }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(e.t, fontSize = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(baseName(e.p).ifBlank { null }, e.ts?.let { fmtDateTime(it) }).joinToString(" · "), fontSize = 12.sp, color = LocalTones.current.muted, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (list.size > limit) item { TextButton(onClick = { limit += 300 }, modifier = Modifier.fillMaxWidth()) { Text("Show more") } }
    }
}
