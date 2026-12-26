package io.github.nebula3141.recode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.ApiError
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.Entry
import io.github.nebula3141.recode.Live
import io.github.nebula3141.recode.linkOf
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Run
import io.github.nebula3141.recode.Session
import io.github.nebula3141.recode.SessionDetail
import io.github.nebula3141.recode.Transcript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun SessionScreen(id: String) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st by Repo.state.collectAsState()
    val runs by Repo.runs.collectAsState()
    val asks by Repo.asks.collectAsState()
    val features by Repo.features.collectAsState()
    val run = runs.firstOrNull { it.sessionId == id }
    // A session just started in the background is here before its transcript is.
    val s = st?.let { x -> x.sessions.firstOrNull { it.id == id } ?: x.earlier.firstOrNull { it.id == id } } ?: run?.let { Session(id = id, title = it.prompt.lineSequence().first().take(80), cwd = it.cwd) }
    val live = st?.live?.firstOrNull { it.sessionId == id }
    var tab by rememberSaveable(id) { mutableStateOf(0) }
    var detail by remember(id) { mutableStateOf<SessionDetail?>(null) }
    var transcript by remember(id) { mutableStateOf<Transcript?>(null) }
    var all by remember(id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<String?>(null) } // "alias" | "note" | "tags"
    var confirmStop by remember { mutableStateOf<Live?>(null) }
    val rev = st?.meta?.rev

    LaunchedEffect(id, rev, tab) { if (tab == 2) attempt { Repo.call { get("/api/session/$id", SessionDetail.serializer()) } }.onSuccess { detail = it } }
    val conn by Repo.conn.collectAsState()
    var problem by remember(id) { mutableStateOf<String?>(null) }
    var tries by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, rev, all, run?.status, conn is Conn.Online, tries) {
        problem = null
        attempt { Repo.call { get("/api/session/$id/transcript" + if (all) "" else "?limit=400", Transcript.serializer()) } }.onSuccess { transcript = it }.onFailure { if (transcript == null) { if (run != null && it is ApiError) transcript = Transcript() /* not written yet */ else problem = it.message ?: "Something went wrong" } }
    }

    if (s == null) {
        Column(Modifier.fillMaxSize()) {
            Header("Session", back = { ui.back() })
            if (st == null) Loading() else Empty("Session not found", "It may have been cleaned up on the PC.")
        }
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { ui.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(s.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(baseName(s.cwd), s.gitBranch, live?.let { "open on the PC" } ?: run?.takeIf { it.status == "running" }?.let { "working" }).joinToString(" · "), fontSize = 12.5.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    if (live != null) {
                        linkOf(s, live)?.let { url -> DropdownMenuItem({ Text("Open in Claude") }, { menu = false; ui.ack(s.id); openRemote(ctx, url) }) }
                        DropdownMenuItem({ Text("Show on PC") }, { menu = false; ui.showOnPc(s.id) })
                        if ("restart" in features) DropdownMenuItem({ Text("Reconnect") }, { menu = false; ui.reconnect = s }, enabled = !ui.busy)
                        DropdownMenuItem({ Text("Stop") }, { menu = false; confirmStop = live })
                    } else if (!s.archived) {
                        DropdownMenuItem({ Text("Resume on the PC") }, { menu = false; ui.resume(s) }, enabled = !ui.busy && run?.status != "running")
                        DropdownMenuItem({ Text("Resume with options…") }, { menu = false; ui.options(s) }, enabled = run?.status != "running")
                        DropdownMenuItem({ Text("Fork…") }, { menu = false; ui.options(s, fork = true) })
                    }
                    DropdownMenuItem({ Text("New session here") }, { menu = false; ui.newSession(s.cwd) })
                    HorizontalDivider()
                    DropdownMenuItem({ Text(if (s.pinned) "Unpin" else "Pin") }, { menu = false; ui.pin(s) })
                    DropdownMenuItem({ Text("Rename") }, { menu = false; edit = "alias" })
                    DropdownMenuItem({ Text("Note") }, { menu = false; edit = "note" })
                    DropdownMenuItem({ Text("Tags") }, { menu = false; edit = "tags" })
                    DropdownMenuItem({ Text(if (s.hidden) "Show in lists" else "Hide from lists") }, { menu = false; ui.hide(s) })
                }
            }
        }
        val tabs = listOf("Chat", if ("changes" in features) "Changes" else "Files", "Details")
        PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background, divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }) {
            tabs.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }, unselectedContentColor = LocalTones.current.muted) }
        }
        when (tab) {
            0 -> {
                Box(Modifier.weight(1f)) {
                    val p = problem
                    if (transcript == null && p != null) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Empty("Couldn't load the conversation", p)
                        OutlinedButton(onClick = { Repo.retryNow(); tries++ }) { Text("Try again") }
                    } else Conversation(transcript, run, all) { all = true }
                }
                asks.firstOrNull { it.sessionId == id }?.let { ask ->
                    Column(Modifier.fillMaxWidth().background(LocalTones.current.waitSoft).padding(horizontal = 16.dp, vertical = 8.dp)) { AskBody(ask, asks.count { it.sessionId == id }) }
                }
                Composer(s, live, run)
            }
            1 -> if ("changes" in features) ChangesTab(id, rev) else { LaunchedEffect(id) { attempt { Repo.call { get("/api/session/$id", SessionDetail.serializer()) } }.onSuccess { detail = it } }; FileList(detail) }
            else -> Details(s, detail)
        }
    }

    edit?.let { field ->
        var text by remember(field) { mutableStateOf(when (field) { "alias" -> s.alias.ifBlank { s.title }; "note" -> s.note; else -> s.tags.joinToString(", ") }) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(when (field) { "alias" -> "Rename session"; "note" -> "Note"; else -> "Tags" }) },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = field != "note", minLines = if (field == "note") 4 else 1, supportingText = { if (field == "tags") Text("Comma-separated") else if (field == "alias") Text("Leave empty to use Claude's title") }) },
            confirmButton = {
                TextButton(onClick = {
                    val patch = buildJsonObject {
                        when (field) {
                            "alias" -> put("alias", if (text.trim() == s.title && s.alias.isBlank()) "" else text.trim())
                            "note" -> put("note", text)
                            else -> put("tags", JsonArray(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) }))
                        }
                    }
                    ui.setMeta(s.id, patch, "Saved"); edit = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancel") } },
        )
    }
    confirmStop?.let { l -> StopDialog(l, s.title, onDismiss = { confirmStop = null }) { ui.stop(l.pid); confirmStop = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(s: Session, d: SessionDetail?) {
    var prompts by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        s.awaySummary?.takeIf { it.isNotBlank() }?.let { recap ->
            item {
                Panel {
                    Column(Modifier.padding(14.dp)) {
                        Text("Where it left off", fontSize = 12.sp, color = LocalTones.current.muted)
                        SelectionContainer { Text(recap, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                Spacer(Modifier.size(12.dp))
            }
        }
        item {
            val stats = listOfNotNull(
                "Active" to dur(s.activeMs), "Prompts" to "${s.prompts}", "Tool calls" to "${s.toolUses}",
                "Tokens" to num(s.tokens.total), s.model?.let { "Model" to it.removePrefix("claude-") },
                if (s.linesAdded + s.linesRemoved > 0) "Lines" to "+${s.linesAdded} −${s.linesRemoved}" else null,
                if (s.compactions > 0) "Compactions" to "${s.compactions}" else null,
                if (s.subagents > 0) "Subagents" to "${s.subagents}" else null,
                d?.costUSD?.takeIf { it > 0 }?.let { "Cost" to String.format(java.util.Locale.US, "$%.2f", it) },
                "Started" to (s.firstTs?.let { fmtDateTime(it) } ?: "—"), "Last" to (s.lastTs?.let { fmtDateTime(it) } ?: "—"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                stats.forEach { (k, v) ->
                    Column(Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(k, fontSize = 11.5.sp, color = LocalTones.current.muted)
                        Text(v, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
            }
        }
        if (s.note.isNotBlank()) item { SectionTitle("Note"); Text(s.note) }
        if (s.tags.isNotEmpty()) item { SectionTitle("Tags"); Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { s.tags.forEach { Chip("#$it") } } }
        if (s.firstPrompt.isNotBlank()) item { SectionTitle("First prompt"); SelectionContainer { Text(s.firstPrompt, fontSize = 14.sp) } }
        if (s.lastPrompt.isNotBlank() && s.lastPrompt != s.firstPrompt) item { SectionTitle("Last prompt"); SelectionContainer { Text(s.lastPrompt, fontSize = 14.sp) } }
        d?.tools?.takeIf { it.isNotEmpty() }?.let { tools ->
            item { SectionTitle("Tools used"); Text(tools.entries.sortedByDescending { it.value }.take(12).joinToString(" · ") { "${it.key} ${it.value}" }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val list = d?.prompts.orEmpty().filter { it.c == 0 }
        if (list.isNotEmpty()) {
            item { SectionTitle("Your prompts (${list.size})") { TextButton(onClick = { prompts = !prompts }) { Text(if (prompts) "Hide" else "Show") } } }
            if (prompts) items(list) { p ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    SelectionContainer { Text(p.t, fontSize = 14.sp) }
                    p.ts?.let { Text(fmtDateTime(it), fontSize = 12.sp, color = LocalTones.current.muted) }
                }
            }
        }
        item { SectionTitle("Folder"); Mono(s.cwd ?: "—") }
        item { SectionTitle("Session id"); Mono(s.id) }
    }
}

// The transcript, then what a background run has said that isn't in it yet.
@Composable
private fun Conversation(t: Transcript?, run: Run?, all: Boolean, loadAll: () -> Unit) {
    if (t == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    val recent = run?.takeIf { it.status == "running" || System.currentTimeMillis() - (it.endedAt ?: 0) < 15_000 || (it.status == "failed" && t.entries.none { e -> (e.ts ?: 0) > (run.endedAt ?: 0) }) }
    if (t.entries.isEmpty() && recent == null) { Empty("No conversation", "The transcript isn't available, or it has no messages yet."); return }
    var tools by rememberSaveable { mutableStateOf(true) }
    // Entries are known by their place in the whole conversation, so loading earlier ones or
    // getting new ones doesn't move what is on screen.
    val base = t.total - t.entries.size
    val shown = remember(t, tools) { t.entries.mapIndexed { i, e -> (base + i) to e }.filter { tools || it.second.k != "tool" } }
    val tail = t.entries.takeLast(12)
    val prompt = recent?.takeIf { r -> tail.none { it.k == "user" && (it.ts ?: 0) >= r.startedAt - 2000 } }?.prompt
    val said = recent?.text?.trim()?.takeIf { x -> x.isNotEmpty() && tail.none { it.k == "assistant" && it.text?.trim()?.endsWith(x) == true } }

    val state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, shown.size))
    val atEnd by remember { derivedStateOf { val l = state.layoutInfo; (l.visibleItemsInfo.lastOrNull()?.index ?: 0) >= l.totalItemsCount - 2 } }
    // Follow new text while the end is in view; scrolling up stops that.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress) follow = false else if (atEnd) follow = true }
    LaunchedEffect(shown.size, said?.length, recent?.activity, prompt) { if (follow && state.layoutInfo.totalItemsCount > 0) state.scrollToItem(state.layoutInfo.totalItemsCount - 1) }

    var firstBase by remember { mutableIntStateOf(base) }
    LaunchedEffect(base) {
        if (base < firstBase && state.firstVisibleItemIndex == 0) state.scrollToItem(shown.indexOfFirst { it.first >= firstBase } + 1)
        firstBase = base
    }

    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!all && t.total > t.entries.size) TextButton(onClick = loadAll) { Text("Load all ${t.total} entries") }
                Spacer(Modifier.weight(1f))
                if (t.entries.any { it.k == "tool" }) TextButton(onClick = { tools = !tools }) { Text(if (tools) "Hide tool calls" else "Show tool calls") }
            }
        }
        items(shown, key = { it.first }) { (_, e) -> EntryView(e) }
        if (!prompt.isNullOrBlank()) item { EntryView(Entry(k = "user", text = prompt)) }
        if (said != null) item { EntryView(Entry(k = "assistant", text = said)) }
        if (recent?.status == "running") item {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalTones.current.busy); Spacer(Modifier.width(10.dp))
                Text(recent.activity ?: "Working", fontSize = 13.sp, color = LocalTones.current.muted)
            }
        }
        if (recent?.status == "failed") item { EntryView(Entry(k = "error", text = recent.error ?: "The run failed on the PC")) }
        item { Spacer(Modifier.size(1.dp)) }
    }
}

@Composable
private fun EntryView(e: Entry) {
    val tones = LocalTones.current
    when (e.k) {
        "user" -> Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(0.12f))
            Column(Modifier.weight(0.88f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(12.dp)) {
                SelectionContainer { Text(e.text ?: "", fontSize = 14.sp) }
                e.ts?.let { Text(fmtTime(it), fontSize = 11.sp, color = tones.muted, modifier = Modifier.align(Alignment.End)) }
            }
        }
        "assistant" -> Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) { Markdownish(e.text ?: "") }
        "tool" -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(tones.surface2).padding(10.dp)) {
            var open by remember { mutableStateOf(false) }
            Row(Modifier.clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text(e.name ?: "Tool", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = if (e.err) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(8.dp))
                Text(e.summary?.lineSequence()?.firstOrNull() ?: "", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = tones.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (open) {
                if (!e.summary.isNullOrBlank()) SelectionContainer { Text(e.summary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                if (!e.result.isNullOrBlank()) SelectionContainer { Text(e.result, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = tones.muted, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        "recap" -> Panel { Column(Modifier.padding(12.dp)) { Text("Recap", fontSize = 12.sp, color = tones.muted); Text(e.text ?: "", fontSize = 14.sp) } }
        "error" -> Text(e.text ?: "Error", color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
        else -> Text(e.text ?: "", color = tones.muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

// Light markdown: fenced code blocks in monospace, the rest as text.
@Composable
fun Markdownish(text: String) {
    val parts = text.split("```")
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            parts.forEachIndexed { i, p ->
                if (i % 2 == 1) Mono(p.substringAfter('\n', p).trimEnd())
                else if (p.isNotBlank()) Text(p.trim().replace(Regex("\\*\\*(.+?)\\*\\*"), "$1").replace(Regex("(?m)^#{1,6} "), ""), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun FileList(d: SessionDetail?) {
    if (d == null) return
    if (d.files.isEmpty()) { Empty("No files edited", "Files Claude writes or edits in this session show up here."); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(d.files) { f ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(baseName(f), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(f, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = LocalTones.current.muted)
            }
        }
    }
}
