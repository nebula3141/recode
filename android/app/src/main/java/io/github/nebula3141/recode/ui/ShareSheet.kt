@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.nebula3141.recode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.RunRequest
import io.github.nebula3141.recode.SharedIn

// Something shared from another app: add a message, choose where it goes, then send it.
@Composable
fun ShareSheet(shared: SharedIn, onClose: () -> Unit) {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val conn by Repo.conn.collectAsState()
    val policy by Repo.policy.collectAsState()
    val runs by Repo.runs.collectAsState()
    val pairing by Repo.pairing.collectAsState()
    var text by remember(shared) { mutableStateOf(shared.text) }
    var pics by remember(shared) { mutableStateOf(shared.images) }
    var fresh by remember(shared) { mutableStateOf(true) }
    var cwd by remember(shared, st == null) { mutableStateOf(st?.projects?.filter { it.exists && it.sessions > 0 }?.maxByOrNull { it.lastTs }?.path) }
    var session by remember(shared) { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(Repo.prefs.replyMode) }
    // Sessions open in a terminal can't take a message from here.
    val taken = st?.live.orEmpty().map { it.sessionId }.toSet() + runs.filter { it.status == "running" }.map { it.sessionId }
    val recent = remember(st, taken) { st?.let { visibleSessions(it) }.orEmpty().filter { !it.archived && it.id !in taken }.sortedByDescending { it.lastTs ?: 0 }.take(8) }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().imePadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Send to Claude Code", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            pairing?.let { Text("On ${it.pc}", fontSize = 13.sp, color = LocalTones.current.muted) }
            Pictures(pics) { pics = pics - it }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Message") }, minLines = 2, maxLines = 8)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(fresh, { fresh = true }, { Text("New session") })
                FilterChip(!fresh, { fresh = false; if (session == null) session = recent.firstOrNull()?.id }, { Text("Existing session") }, enabled = recent.isNotEmpty() && policy.approve)
            }
            if (fresh) ProjectChips(cwd) { cwd = it }
            else Column {
                recent.forEach { s ->
                    Row(Modifier.fillMaxWidth().clickable { session = s.id }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(session == s.id, { session = s.id })
                        Column { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${baseName(s.cwd)} · ${ago(s.lastTs)}", fontSize = 12.sp, color = LocalTones.current.muted) }
                    }
                }
            }
            if (policy.approve) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Claude may", fontSize = 13.sp, color = LocalTones.current.muted); ModeMenu(mode) { mode = it } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        ui.send(RunRequest(text.trim(), sessionId = session.takeIf { !fresh }, cwd = cwd.takeIf { fresh }, images = pics.ifEmpty { null }, permissionMode = mode), null) { r -> onClose(); ui.go(Route.SessionR(r.sessionId)) }
                    }, enabled = conn is Conn.Online && ui.sending == null && (text.isNotBlank() || pics.isNotEmpty()) && (if (fresh) cwd != null else session != null)) { Text(if (ui.sending != null) "Sending…" else "Send") }
                    TextButton(onClick = onClose) { Text("Cancel") }
                }
            } else {
                Text(if (conn is Conn.Online) "Pictures and replies need “Phones can approve and reply”, in ReCode on the PC: Settings → Phone access. You can still start a new session in a terminal with this text." else "Waiting for the PC…", fontSize = 13.sp, color = LocalTones.current.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onClose(); ui.launchInit = ui.defaults().copy(mode = "new", cwd = cwd, prompt = text.trim()) }, enabled = conn is Conn.Online && text.isNotBlank() && cwd != null) { Text("Start in a terminal…") }
                    TextButton(onClick = onClose) { Text("Cancel") }
                }
            }
        }
    }
}
