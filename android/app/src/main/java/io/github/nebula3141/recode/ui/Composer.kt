package io.github.nebula3141.recode.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.ImageData
import io.github.nebula3141.recode.Images
import io.github.nebula3141.recode.Live
import io.github.nebula3141.recode.linkOf
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Run
import io.github.nebula3141.recode.RunRequest
import io.github.nebula3141.recode.Session
import kotlinx.coroutines.launch

// The bottom of a chat: write a reply, or why that isn't possible here and what to do instead.
@Composable
fun Composer(s: Session, live: Live?, run: Run?) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val policy by Repo.policy.collectAsState()
    val features by Repo.features.collectAsState()
    val st by Repo.state.collectAsState()
    val running = run?.status == "running"
    when {
        s.archived -> Strip("Only the prompts of this session are left, so it can't be continued.") { OutlinedButton(onClick = { ui.newSession(s.cwd) }) { Text("New session here") } }
        // Two copies of Claude must never write to one session.
        live != null -> Strip(when {
            live.extra.isNotEmpty() -> "Open in ${live.extra.size + 1} terminals on the PC, and only the newest works properly. Reconnect closes them all and opens it once."
            linkOf(s, live) != null -> "Open in a terminal on the PC. Chat with it in the Claude app. If that says it has stopped, use Reconnect."
            "restart" in features -> "Open in a terminal on the PC without Remote Control. Reconnect to chat from here."
            else -> "Open in a terminal on the PC. Reply there, or type /remote-control in it to chat from here."
        }) {
            if (live.extra.isEmpty()) linkOf(s, live)?.let { url -> Button(onClick = { ui.ack(s.id); openRemote(ctx, url) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Open in Claude") } }
            OutlinedButton(onClick = { ui.showOnPc(s.id) }) { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Show on PC") }
            if ("restart" in features) OutlinedButton(onClick = { ui.reconnect = s }, enabled = !ui.busy) { Text("Reconnect") }
        }
        st == null -> Unit
        "reply" !in features -> Strip("Update ReCode on the PC to reply from here.") { OutlinedButton(onClick = { ui.resume(s) }, enabled = !ui.busy) { Text("Resume on the PC") } }
        !policy.approve -> Strip("To reply from here, turn on “Phones can approve and reply” in ReCode on the PC: Settings → Phone access.") { OutlinedButton(onClick = { ui.resume(s) }, enabled = !ui.busy) { Text("Resume on the PC") } }
        else -> Editor(s, run?.takeIf { running })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Strip(text: String, actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

@Composable
private fun Editor(s: Session, run: Run?) {
    val ui = LocalUi.current
    var mode by remember { mutableStateOf(Repo.prefs.replyMode) }
    val text = ui.drafts[s.id] ?: ""
    val pics = ui.pictures[s.id].orEmpty()
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)) {
        Pictures(pics) { i -> ui.pictures[s.id] = pics - i }
        Row(verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(text, { ui.drafts[s.id] = it }, Modifier.weight(1f), placeholder = { Text(if (run != null) "Claude is working…" else "Reply to Claude") }, maxLines = 6, shape = RoundedCornerShape(20.dp))
            Spacer(Modifier.width(8.dp))
            if (run != null) FilledIconButton(onClick = { ui.stopRun(run.id) }, Modifier.padding(bottom = 4.dp).size(48.dp)) { Icon(Icons.Filled.Stop, "Stop") }
            else FilledIconButton(onClick = { ui.send(RunRequest(text.trim(), sessionId = s.id, images = pics.ifEmpty { null }, permissionMode = mode), s.id) }, Modifier.padding(bottom = 4.dp).size(48.dp), enabled = (text.isNotBlank() || pics.isNotEmpty()) && ui.sending == null) {
                if (ui.sending == s.id) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            PictureButton(pics.size) { ui.pictures[s.id] = (ui.pictures[s.id].orEmpty() + it).take(Images.MAX) }
            MicButton { ui.drafts[s.id] = listOf(ui.drafts[s.id]?.trimEnd().orEmpty(), it).filter { x -> x.isNotEmpty() }.joinToString(" ") }
            IconButton(onClick = { ui.task = TaskDraft(sessionId = s.id, text = text, title = s.title) }) { Icon(Icons.Filled.Schedule, "Add to tasks", tint = LocalTones.current.muted) }
            Spacer(Modifier.weight(1f))
            ModeMenu(mode) { mode = it; Repo.prefs.replyMode = it }
        }
    }
}

@Composable
fun ModeMenu(mode: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.clip(RoundedCornerShape(16.dp)).clickable { open = true }.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(REPLY_MODES.firstOrNull { it.first == mode }?.second ?: REPLY_MODES[0].second, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Filled.ArrowDropDown, "Change what Claude may do", tint = LocalTones.current.muted)
        }
        DropdownMenu(open, { open = false }) { REPLY_MODES.forEach { (v, l) -> DropdownMenuItem({ Text(l) }, { onPick(v); open = false }) } }
    }
}

@Composable
fun Pictures(list: List<ImageData>, onRemove: (ImageData) -> Unit) {
    if (list.isEmpty()) return
    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEach { i ->
            val bmp = remember(i) { Images.preview(i)?.asImageBitmap() }
            Box {
                if (bmp != null) Image(bmp, "Attached picture", Modifier.size(60.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                Box(Modifier.align(Alignment.TopEnd).size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background).clickable { onRemove(i) }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Remove", Modifier.size(16.dp)) }
            }
        }
    }
}

// Android's own photo picker: ReCode sees only the pictures picked.
@Composable
fun PictureButton(have: Int, onPicked: (List<ImageData>) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(Images.MAX)) { uris ->
        scope.launch { val some = uris.take(Images.MAX - have); val got = some.mapNotNull { Images.load(ctx, it) }; if (got.size < some.size) toast(ctx, if (some.size == 1) "Couldn't read that picture" else "Some pictures couldn't be read") else if (some.size < uris.size) toast(ctx, "At most ${Images.MAX} pictures"); onPicked(got) }
    }
    IconButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = have < Images.MAX) { Icon(Icons.Filled.AddPhotoAlternate, "Add a picture", tint = LocalTones.current.muted) }
}

// Dictation through the phone's own speech app, so ReCode needs no microphone permission.
@Composable
fun MicButton(onText: (String) -> Unit) {
    val ctx = LocalContext.current
    val talk = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onText)
    }
    IconButton(onClick = {
        try { talk.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT, "Tell Claude what to do")) }
        catch (_: ActivityNotFoundException) { toast(ctx, "This phone has no speech input app") }
    }) { Icon(Icons.Filled.Mic, "Dictate", tint = LocalTones.current.muted) }
}
