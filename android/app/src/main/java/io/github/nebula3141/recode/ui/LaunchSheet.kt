@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.nebula3141.recode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import io.github.nebula3141.recode.CommandPreview
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.DirCompletion
import io.github.nebula3141.recode.DirItem
import io.github.nebula3141.recode.JsonCfg
import io.github.nebula3141.recode.LaunchOpts
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.RunRequest
import kotlinx.coroutines.delay

private val MODELS = listOf("", "opus", "sonnet", "haiku", "fable", "opusplan", "claude-opus-5-6", "claude-sonnet-5-6", "claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-2")
private val PERMISSION_MODES = listOf("" to "Default (from settings)", "default" to "Ask for permission", "acceptEdits" to "Accept edits", "plan" to "Plan mode", "auto" to "Auto", "dontAsk" to "Don't ask", "bypassPermissions" to "Bypass permissions (dangerous)")
private val EFFORTS = listOf("" to "Default", "low" to "Low", "medium" to "Medium", "high" to "High", "xhigh" to "Extra high", "max" to "Max")

@Composable
fun LaunchSheet(init: LaunchOpts) {
    val ui = LocalUi.current
    val conn by Repo.conn.collectAsState()
    val st by Repo.state.collectAsState()
    val elevatedOk = (conn as? Conn.Online)?.hello?.policy?.elevated ?: st?.settings?.remoteElevated ?: false
    var o by remember(init) { mutableStateOf(init) }
    var dirs by remember(init) { mutableStateOf(init.addDirs?.joinToString("\n") ?: "") }
    var preview by remember { mutableStateOf<String?>(null) }
    var previewErr by remember { mutableStateOf<String?>(null) }
    var savePreset by remember { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val final = o.copy(addDirs = dirs.lines().map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { null }, name = o.name?.ifBlank { null }, prompt = o.prompt?.ifBlank { null }, model = o.model?.ifBlank { null })
    val isSession = init.sessionId != null
    val policy by Repo.policy.collectAsState()
    // Without a terminal: Claude answers in the background and the chat stays in ReCode.
    val canChat = policy.approve && !isSession && o.mode == "new"
    var chat by remember(init) { mutableStateOf(true) }
    val inChat = canChat && chat

    LaunchedEffect(final) {
        delay(300)
        if (final.cwd.isNullOrBlank() && final.mode != "resume" && final.mode != "fork") { preview = null; previewErr = null; return@LaunchedEffect }
        runCatching { Repo.call { post("/api/command", JsonCfg.encodeToJsonElement(LaunchOpts.serializer(), final), CommandPreview.serializer()) } }
            .onSuccess { preview = it.command; previewErr = null }.onFailure { previewErr = it.message; preview = null }
    }

    ModalBottomSheet(onDismissRequest = { ui.launchInit = null }, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                when (o.mode) { "resume" -> "Resume session"; "fork" -> "Fork session"; "continue" -> "Continue last session"; else -> "New session" },
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            )
            if (isSession) Text(init.title ?: "", color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isSession) {
                    FilterChip(o.mode == "resume", { o = o.copy(mode = "resume") }, { Text("Resume") })
                    FilterChip(o.mode == "fork", { o = o.copy(mode = "fork") }, { Text("Fork (new copy)") })
                } else {
                    FilterChip(o.mode == "new", { o = o.copy(mode = "new") }, { Text("New") })
                    FilterChip(o.mode == "continue", { o = o.copy(mode = "continue") }, { Text("Continue last in folder") })
                }
            }

            if (canChat) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(chat, { chat = true }, { Text("Chat here") })
                    FilterChip(!chat, { chat = false }, { Text("Open on the PC") })
                }
                if (chat) Text("Claude works in the background on the PC, and you read and reply here.", fontSize = 12.5.sp, color = LocalTones.current.muted)
            }

            if (!isSession) FolderField(o.cwd ?: "") { o = o.copy(cwd = it) }

            OutlinedTextField(o.prompt ?: "", { o = o.copy(prompt = it) }, Modifier.fillMaxWidth(), label = { Text(if (inChat) "What should Claude do?" else "Message to send (optional)") }, minLines = 2, maxLines = 8)
            OutlinedTextField(o.name ?: "", { o = o.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Session name (optional)") }, singleLine = true)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker("Model", o.model ?: "", MODELS.map { it to it.ifBlank { "Claude Code default" } }, Modifier.weight(1f), freeText = true) { o = o.copy(model = it) }
                Picker("Effort", o.effort ?: "", EFFORTS, Modifier.weight(1f)) { o = o.copy(effort = it.ifBlank { null }) }
            }
            Picker("Permission mode", o.permissionMode ?: "", PERMISSION_MODES.map { (v, l) -> v to (if (v in ELEVATED && !elevatedOk) "$l — PC only" else l) }, Modifier.fillMaxWidth(), disabled = if (elevatedOk) emptySet() else ELEVATED) {
                o = o.copy(permissionMode = it.ifBlank { null })
            }

            if (!inChat) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Remote Control", fontWeight = FontWeight.Medium)
                    Text("Chat with this session from the Claude app on this phone", fontSize = 12.5.sp, color = LocalTones.current.muted)
                }
                Switch(o.remoteControl == true, { o = o.copy(remoteControl = it) })
            }
            if (!inChat) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Open on the PC in", fontSize = 13.sp, color = LocalTones.current.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(o.target != "desktop", { o = o.copy(target = null) }, { Text("Terminal") })
                    FilterChip(o.target == "desktop", { o = o.copy(target = "desktop") }, { Text("Claude desktop app") })
                }
            }
            if (!inChat) OutlinedTextField(dirs, { dirs = it }, Modifier.fillMaxWidth(), label = { Text("Extra folders Claude may use (one per line)") }, minLines = 1, maxLines = 4)

            if (!inChat) when {
                previewErr != null -> Text(previewErr!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                preview != null -> Column { Text("Runs on the PC", fontSize = 12.sp, color = LocalTones.current.muted); Mono(preview!!) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (inChat) Button(onClick = {
                    ui.send(RunRequest(final.prompt!!.trim(), cwd = final.cwd, model = final.model, permissionMode = final.permissionMode, effort = final.effort, name = final.name), null) { r -> ui.launchInit = null; ui.go(Route.SessionR(r.sessionId)) }
                }, enabled = ui.sending == null && !final.prompt.isNullOrBlank() && !final.cwd.isNullOrBlank()) { Text(if (ui.sending != null) "Starting…" else "Start") }
                else Button(onClick = { ui.launch(final) }, enabled = !ui.busy && previewErr == null && (isSession || !final.cwd.isNullOrBlank())) {
                    if (ui.busy) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)) }
                    Text(when (o.mode) { "resume" -> "Resume"; "fork" -> "Fork"; else -> "Start" })
                }
                if (!isSession) OutlinedButton(onClick = { savePreset = true }, enabled = !final.cwd.isNullOrBlank()) { Text("Save as preset") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { ui.launchInit = null }) { Text("Cancel") }
            }
            Text("Extra command-line flags can only be set on the PC. Modes that skip permission prompts have to be allowed for phones in ReCode on the PC (Settings → Phone access).", fontSize = 12.sp, color = LocalTones.current.muted, modifier = Modifier.padding(bottom = 16.dp))
        }
    }

    if (savePreset) {
        var label by remember { mutableStateOf(final.title ?: baseName(final.cwd)) }
        AlertDialog(
            onDismissRequest = { savePreset = false },
            title = { Text("Save as preset") },
            text = { OutlinedTextField(label, { label = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { ui.savePreset(label.ifBlank { "Preset" }, final.copy(title = null)); savePreset = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { savePreset = false }) { Text("Cancel") } },
        )
    }
}

// Folder box with the PC's autocomplete: known projects first, then real folders as you type.
@Composable
private fun FolderField(value: String, onChange: (String) -> Unit) {
    var items by remember { mutableStateOf<List<DirItem>>(emptyList()) }
    var focusedTyping by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        delay(200)
        items = runCatching { Repo.call { get("/api/complete-dir?q=" + java.net.URLEncoder.encode(value, "UTF-8"), DirCompletion.serializer()) }.items }.getOrDefault(emptyList())
    }
    Column {
        OutlinedTextField(value, { onChange(it); focusedTyping = true }, Modifier.fillMaxWidth(), label = { Text("Folder on the PC") }, singleLine = true, leadingIcon = { Icon(Icons.Filled.Folder, null) })
        val show = items.filter { !it.path.equals(value, true) }.take(if (focusedTyping || value.isBlank()) 6 else 0)
        show.forEach { d ->
            Row(Modifier.fillMaxWidth().clickable { onChange(d.path); focusedTyping = false }.padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.name.ifBlank { baseName(d.path) }, fontSize = 14.sp, fontWeight = if (d.kind == "project") FontWeight.Medium else FontWeight.Normal)
                    Text(d.path + if (d.sessions > 0) " · ${d.sessions} sessions" else "", fontSize = 11.5.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onChange(d.path.trimEnd('\\', '/') + "\\"); focusedTyping = true }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open folder") }
            }
        }
    }
}

@Composable
private fun Picker(label: String, value: String, options: List<Pair<String, String>>, modifier: Modifier = Modifier, freeText: Boolean = false, disabled: Set<String> = emptySet(), onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = if (freeText) value else options.firstOrNull { it.first == value }?.second ?: value,
            onValueChange = { if (freeText) onPick(it) },
            readOnly = !freeText, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
            placeholder = { if (freeText) Text("Default") },
            trailingIcon = { IconButton(onClick = { open = true }) { Icon(Icons.Filled.ArrowDropDown, null) } },
        )
        if (!freeText) Box(Modifier.matchParentSize().clickable { open = true })
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, l) -> DropdownMenuItem({ Text(l) }, { onPick(v); open = false }, enabled = v !in disabled) }
        }
    }
}

// After a launch with Remote Control: wait until ReCode on the PC sees the session's claude.ai
// link in its transcript, then hand it to the Claude app.
@Composable
fun TrackingDialog(t: Tracking) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val st by Repo.state.collectAsState()
    var timedOut by remember(t) { mutableStateOf(false) }
    val found = remember(st, t) {
        st?.sessions?.filter { s -> s.remoteUrl != null && s.remoteUrl !in t.known && (s.lastTs ?: 0) >= t.at - 15_000 && (t.cwd == null || projectKey(s.cwd) == projectKey(t.cwd)) }
            ?.maxByOrNull { it.lastTs ?: 0 }
    }
    LaunchedEffect(t) { delay(60_000); timedOut = true }
    LaunchedEffect(t) { while (true) { delay(4000); runCatching { Repo.refresh() } } }
    LaunchedEffect(found) {
        val url = found?.remoteUrl ?: return@LaunchedEffect
        if (Repo.prefs.openInClaudeAfterLaunch) { openRemote(ctx, url); ui.tracking = null }
    }
    AlertDialog(
        onDismissRequest = { ui.tracking = null },
        title = { Text(if (found != null) "Ready in the Claude app" else "Starting on your PC…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t.title, fontWeight = FontWeight.Medium)
                when {
                    found != null -> Text("Remote Control is connected. Open it to chat with the session from this phone.")
                    timedOut -> Text("It's running on the PC. Its Remote Control link hasn't shown up yet (a new session gets one once it has its first message). Open the Claude app and look for it in the Code tab.")
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                        Text("Waiting for Remote Control to connect…")
                    }
                }
            }
        },
        confirmButton = {
            val url = found?.remoteUrl
            if (url != null) Button(onClick = { openRemote(ctx, url); ui.tracking = null }) { Text("Open in Claude") }
            else TextButton(onClick = { openClaudeApp(ctx); ui.tracking = null }) { Text("Open Claude app") }
        },
        dismissButton = { TextButton(onClick = { ui.tracking = null }) { Text("Close") } },
    )
}
