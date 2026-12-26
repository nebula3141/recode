@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.nebula3141.recode.ui

import android.text.format.DateFormat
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Queue
import io.github.nebula3141.recode.QueueTask
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.RunRequest
import io.github.nebula3141.recode.TaskWhen
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@Composable
fun TasksScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val policy by Repo.policy.collectAsState()
    val features by Repo.features.collectAsState()
    val brief by Repo.queue.collectAsState()
    var q by remember { mutableStateOf<Queue?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }
    if (st == null) return Loading()
    if (!policy.approve || "queue" !in features) {
        Column { Header("Tasks"); Empty("Tasks are off", if ("queue" !in features) "Update ReCode on the PC to queue tasks from here." else "Turn on “Phones can approve and reply” in ReCode on the PC: Settings → Phone access.") }
        return
    }
    LaunchedEffect(brief, again) { attempt { Repo.call { get("/api/queue", Queue.serializer()) } }.onSuccess { q = it; err = null }.onFailure { err = it.message } }
    val reload = { again++; Unit }
    val open = q?.tasks.orEmpty().filter { it.endedAt == null }
    val done = q?.tasks.orEmpty().filter { it.endedAt != null }.sortedByDescending { it.endedAt }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header("Tasks", "Run one after another on the PC") {
                FilledTonalButton(onClick = { ui.task = TaskDraft() }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add") }
            }
        }
        if (q == null) item { if (err != null) Empty("Couldn't load tasks", err) else Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() } }
        else {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (q!!.paused) q!!.pauseReason?.let { "Paused: $it" } ?: "Paused" else "The PC has to be on. A task that fails pauses the rest.", fontSize = 13.sp, color = if (q!!.paused) LocalTones.current.wait else LocalTones.current.muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { ui.pauseTasks(!q!!.paused, reload) }) { Text(if (q!!.paused) "Resume" else "Pause") }
                }
            }
            if (open.isEmpty()) item { Empty("No tasks waiting", "Add one now, or schedule it for tonight.") }
            items(open, key = { it.id }) { TaskCard(it, open.indexOf(it), open.size, reload) }
            if (done.isNotEmpty()) item { SectionTitle("Finished", Modifier.padding(horizontal = 16.dp)) }
            items(done, key = { it.id }) { TaskCard(it, 0, 0, reload) }
        }
    }
}

private fun whenText(t: QueueTask, title: (String) -> String?): String = when (t.whenTo.kind) {
    "at" -> "At " + (t.whenTo.at?.let { fmtDateTime(it) } ?: "?")
    "after" -> "After “${t.whenTo.sessionId?.let(title) ?: "another session"}” finishes"
    else -> "Next"
}

@Composable
private fun TaskCard(t: QueueTask, i: Int, n: Int, reload: () -> Unit) {
    val ui = LocalUi.current
    var menu by remember { mutableStateOf(false) }
    val target = t.ranIn ?: t.sessionId
    val tones = LocalTones.current
    Panel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), onClick = target?.let { id -> { ui.go(Route.SessionR(id)) } }) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f)) {
                val (label, color) = when (t.status) {
                    "queued" -> (t.note ?: whenText(t) { ui.session(it)?.title }) to tones.muted
                    "running" -> "Running" to tones.busy
                    "done" -> "Done ${ago(t.endedAt)}" to tones.live
                    "missed" -> "Missed" to tones.wait
                    "interrupted" -> "Interrupted" to tones.wait
                    "stopped" -> "Stopped" to tones.muted
                    else -> "Failed" to MaterialTheme.colorScheme.error
                }
                Text(label, fontSize = 12.5.sp, color = color, fontWeight = FontWeight.Medium)
                Text(t.text, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Text(listOfNotNull(t.sessionId?.let { ui.session(it)?.title } ?: "New session", baseName(t.cwd).ifBlank { null }).joinToString(" · "), fontSize = 12.5.sp, color = tones.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                (t.error ?: t.result)?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 13.sp, color = if (t.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp)) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Task actions", tint = tones.muted) }
                DropdownMenu(menu, { menu = false }) {
                    fun act(a: String) { menu = false; ui.taskAction(t.id, a, reload) }
                    if (t.status == "queued") {
                        DropdownMenuItem({ Text("Run next") }, { act("run") })
                        if (i > 0) DropdownMenuItem({ Text("Move up") }, { act("up") })
                        if (i < n - 1) DropdownMenuItem({ Text("Move down") }, { act("down") })
                    }
                    if (t.status == "running") DropdownMenuItem({ Text("Stop") }, { act("stop") })
                    else {
                        if (t.endedAt != null) DropdownMenuItem({ Text("Run again") }, { act("retry") })
                        DropdownMenuItem({ Text("Remove") }, { act("remove") })
                    }
                }
            }
        }
    }
}

// Pick a project folder Claude Code has been used in.
@Composable
fun ProjectChips(value: String?, onPick: (String) -> Unit) {
    val st by Repo.state.collectAsState()
    val projects = remember(st) { st?.projects.orEmpty().filter { it.exists && (it.sessions > 0 || it.created) }.sortedByDescending { it.lastTs } }
    val ui = LocalUi.current
    var open by remember { mutableStateOf(false) }
    val near = projects.take(4).let { l -> if (value != null && l.none { it.path == value }) l + projects.filter { it.path == value } else l }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (value != null && near.none { it.path == value }) FilterChip(true, { onPick(value) }, { Text(baseName(value)) })
        near.forEach { p -> FilterChip(p.path == value, { onPick(p.path) }, { Text(p.name) }) }
        if (projects.size > 4) Box {
            FilterChip(false, { open = true }, { Text("More…") })
            DropdownMenu(open, { open = false }) { projects.drop(4).forEach { p -> DropdownMenuItem({ Text(p.name) }, { onPick(p.path); open = false }) } }
        }
        FilterChip(false, { ui.browse = Browse(value, onPick = onPick) }, { Text("Browse…") })
    }
}

@Composable
fun TaskSheet(d: TaskDraft) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st by Repo.state.collectAsState()
    val runs by Repo.runs.collectAsState()
    var text by remember(d) { mutableStateOf(d.text) }
    var cwd by remember(d, st == null) { mutableStateOf(d.cwd ?: st?.projects?.filter { it.exists && it.sessions > 0 }?.maxByOrNull { it.lastTs }?.path) }
    var kind by remember(d) { mutableStateOf("next") }
    var at by remember(d) { mutableLongStateOf(tonight()) }
    var after by remember(d) { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(Repo.prefs.replyMode) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val busy = (st?.live.orEmpty().filter { it.status != "idle" }.map { it.sessionId } + runs.filter { it.status == "running" }.map { it.sessionId }).distinct().filter { it != d.sessionId }

    ModalBottomSheet(onDismissRequest = { ui.task = null }, sheetState = rememberKeepingSheetState(text != d.text), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add a task", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (d.sessionId != null) Text("In “${d.title ?: ui.session(d.sessionId)?.title ?: "this session"}”", color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("What should Claude do?") }, minLines = 3, maxLines = 10)
            if (d.sessionId == null) { Text("Project", fontSize = 13.sp, color = LocalTones.current.muted); ProjectChips(cwd) { cwd = it } }
            Text("When", fontSize = 13.sp, color = LocalTones.current.muted)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(kind == "next", { kind = "next" }, { Text("Next") })
                FilterChip(kind == "at", { kind = "at" }, { Text("At a time") })
                FilterChip(kind == "after", { kind = "after"; if (after == null) after = busy.firstOrNull() }, { Text("After a session") }, enabled = busy.isNotEmpty())
            }
            if (kind == "at") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDate = true }) { Text(dayLabel(at)) }
                OutlinedButton(onClick = { pickTime = true }) { Text(fmtTime(at)) }
            }
            if (kind == "after") Column { busy.forEach { id -> Row(Modifier.fillMaxWidth().clickable { after = id }, verticalAlignment = Alignment.CenterVertically) { androidx.compose.material3.RadioButton(after == id, { after = id }); Text(ui.session(id)?.title ?: "Session ${id.take(8)}", maxLines = 1, overflow = TextOverflow.Ellipsis) } } }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Claude may", fontSize = 13.sp, color = LocalTones.current.muted); ModeMenu(mode) { mode = it } }
            if (mode == "default") Text("If Claude needs permission, the task waits until you answer.", fontSize = 12.5.sp, color = LocalTones.current.muted)
            if (d.sessionId != null && ui.pictures[d.sessionId].orEmpty().isNotEmpty()) Text("Tasks can't include pictures. The ones you attached stay with your reply.", fontSize = 12.5.sp, color = LocalTones.current.wait)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (kind == "at" && at <= System.currentTimeMillis()) { toast(ctx, "Pick a time in the future"); return@Button }
                    val w = when (kind) { "at" -> TaskWhen("at", at = at); "after" -> TaskWhen("after", sessionId = after); else -> null }
                    ui.addTask(RunRequest(text.trim(), sessionId = d.sessionId, cwd = if (d.sessionId == null) cwd else null, permissionMode = mode, whenTo = w)) { if (d.sessionId != null && ui.drafts[d.sessionId] == d.text) ui.drafts.remove(d.sessionId); ui.task = null; if (ui.route != Route.Tasks) ui.tab(Route.Tasks) }
                }, enabled = !ui.busy && text.isNotBlank() && (d.sessionId != null || cwd != null) && (kind != "after" || after != null)) { Text("Add task") }
                TextButton(onClick = { ui.task = null }) { Text("Cancel") }
            }
        }
    }
    val zone = ZoneId.systemDefault()
    val cur = Instant.ofEpochMilli(at).atZone(zone)
    if (pickDate) {
        val p = rememberDatePickerState(initialSelectedDateMillis = cur.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = { TextButton(onClick = { p.selectedDateMillis?.let { at = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().atTime(cur.toLocalTime()).atZone(zone).toInstant().toEpochMilli() }; pickDate = false }) { Text("OK") } }) { DatePicker(p) }
    }
    if (pickTime) {
        val p = rememberTimePickerState(cur.hour, cur.minute, DateFormat.is24HourFormat(ctx))
        AlertDialog(onDismissRequest = { pickTime = false }, text = { TimePicker(p) }, confirmButton = { TextButton(onClick = { at = cur.toLocalDate().atTime(p.hour, p.minute).atZone(zone).toInstant().toEpochMilli(); pickTime = false }) { Text("OK") } })
    }
}

// 22:00 today, or an hour from now when that has passed.
private fun tonight(): Long {
    val t = LocalDate.now().atTime(LocalTime.of(22, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return if (t > System.currentTimeMillis()) t else System.currentTimeMillis() + HOUR
}
