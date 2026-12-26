package io.github.nebula3141.recode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.ApiError
import io.github.nebula3141.recode.ApproveKey
import io.github.nebula3141.recode.Approver
import io.github.nebula3141.recode.AskDetail
import io.github.nebula3141.recode.AskPart
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.MainActivity
import io.github.nebula3141.recode.Repo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// One request from Claude, shown in full. Allowing it asks for a fingerprint or the screen
// lock, and signs exactly what is on this screen; the PC refuses anything else.
@Composable
fun ApprovalScreen(id: String, activity: MainActivity) {
    val ui = LocalUi.current
    val asks by Repo.asks.collectAsState()
    val conn by Repo.conn.collectAsState()
    val approver by Repo.approver.collectAsState()
    var d by remember { mutableStateOf<AskDetail?>(null) }
    var gone by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var why by rememberSaveable { mutableStateOf("") }
    val picks = remember { mutableStateMapOf<Int, Set<String>>() }
    val own = remember { mutableStateMapOf<Int, String>() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tries by remember { mutableIntStateOf(0) }
    val online = conn is Conn.Online

    DisposableEffect(Unit) { activity.hideOverlays(true); onDispose { activity.hideOverlays(false) } }
    LaunchedEffect(online, tries) {
        if (online && d == null) try { error = null; d = Repo.askDetail(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404 || e.status == 410) gone = true else error = e.message } catch (e: Exception) { error = e.message }
    }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    // Answered on the PC while this was open.
    LaunchedEffect(asks, d) { if (d != null && online && !working) { delay(700); if (Repo.asks.value.none { it.id == id }) gone = true } }

    val a = d
    val expired = a != null && a.expiresAt in 1 until now
    fun next() { val more = Repo.asks.value.firstOrNull { it.id != id }; ui.back(); if (more != null) ui.go(Route.Approval(more.id)) }

    fun allow() {
        val x = a ?: return
        var answers: String? = null
        if (x.kind == "question") {
            val m = x.questions.mapIndexed { i, q -> q.question to (own[i]?.trim()?.ifEmpty { null } ?: q.options.map { it.label }.filter { it in picks[i].orEmpty() }.joinToString(", ")) }
            if (m.any { it.second.isEmpty() }) { error = "Answer every question first"; return }
            answers = JsonObject(m.associate { it.first to JsonPrimitive(it.second) }).toString()
        }
        error = null; working = true
        activity.signApproval(
            when (x.kind) { "question" -> "Send this answer"; "plan" -> "Approve this plan"; else -> "Allow ${x.tool}" },
            if (x.kind == "tool") x.summary else x.title ?: "",
            ApproveKey.text(x.id, x.digest, "allow", answers),
            onSigned = { sig ->
                Repo.scope.launch {
                    try { ui.answered(id) { Repo.answer(id, "allow", x.digest, answers = answers, signature = sig) }; toast(activity, when (x.kind) { "question" -> "Answer sent"; "plan" -> "Plan approved"; else -> "Allowed" } + if (Repo.asks.value.any { it.id != id }) ". Next request:" else ""); next() }
                    catch (e: ApiError) { if (e.status == 410 || e.status == 404) gone = true else error = e.message }
                    catch (e: Exception) { error = e.message ?: "Couldn't send it" } finally { working = false }
                }
            },
            onError = { working = false; error = it.ifEmpty { null } },
        )
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        val s = a?.sessionId?.let { ui.session(it) }
        Header(
            when (a?.kind) { null -> "Request"; "question" -> "Claude has a question"; "plan" -> "Claude's plan"; else -> "Allow ${a.tool}?" },
            a?.let { listOfNotNull(it.title ?: s?.title, baseName(it.cwd).ifBlank { null }).distinct().joinToString(" · ") }, back = { ui.back() },
        )
        if (gone || expired) {
            Empty(if (gone) "Already answered" else "This request expired", if (gone) "It was answered on the PC or in the Claude app, or the session ended. There is nothing left to do here." else "Claude Code is asking on the PC instead.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { OutlinedButton(onClick = { next() }) { Text("Back") } }
            return@Column
        }
        if (a == null) {
            if (error != null) {
                Empty("Couldn't load the request", error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { OutlinedButton(onClick = { Repo.retryNow(); tries++ }) { Text("Try again") } }
            } else if (!online) Loading() else Row(Modifier.fillMaxWidth().padding(40.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
            return@Column
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            if (a.hidden > 0) item { Notice("This request contains ${a.hidden} invisible ${if (a.hidden == 1) "character" else "characters"}, shown as ⟨U+…⟩. That can disguise what it does, so read it closely.") }
            if (a.truncated) item { Notice("This request is too long to show in full here, so it can only be allowed on the PC.") }
            a.questions.forEachIndexed { i, q ->
                item(key = "q$i") {
                    Column(Modifier.padding(bottom = 18.dp)) {
                        Text(q.question, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                        q.options.forEach { o ->
                            val on = own[i].isNullOrBlank() && o.label in picks[i].orEmpty()
                            fun flip() { own.remove(i); val cur = picks[i].orEmpty(); picks[i] = if (!q.multiSelect) setOf(o.label) else if (o.label in cur) cur - o.label else cur + o.label }
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { flip() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (q.multiSelect) Checkbox(on, { flip() }) else RadioButton(on, { flip() })
                                Column(Modifier.weight(1f)) { Text(o.label, fontWeight = FontWeight.Medium); if (!o.description.isNullOrBlank()) Text(o.description, fontSize = 13.sp, color = LocalTones.current.muted) }
                            }
                        }
                        OutlinedTextField(own[i] ?: "", { own[i] = it }, Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = { Text("Or type your own answer") }, maxLines = 4)
                    }
                }
            }
            a.parts.forEach { p -> part(p) }
            item {
                TextButton(onClick = { if (ui.stack.getOrNull(ui.stack.size - 2) == Route.SessionR(a.sessionId)) ui.back() else ui.go(Route.SessionR(a.sessionId)) }, contentPadding = PaddingValues(0.dp)) { Text("See the conversation") }
            }
            if (a.kind != "question") item {
                OutlinedTextField(why, { why = it }, Modifier.fillMaxWidth().padding(top = 16.dp), label = { Text(if (a.kind == "plan") "What should change? (optional)" else "If you deny it, tell Claude why (optional)") }, maxLines = 4)
            }
        }

        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val block = when (approver) {
                Approver.Ready -> null
                Approver.NoScreenLock -> "Set up a screen lock on this phone to allow requests from here."
                Approver.KeyChanged -> "This phone's approval key has changed. Unpair in Settings and pair again to allow requests from here."
                Approver.Off -> "Approving from phones is off. Turn it on in ReCode on the PC: Settings → Phone access."
                Approver.Unknown -> if (online) "Setting up approvals…" else "Waiting for the PC…"
            }
            (error ?: block)?.let { Text(it, fontSize = 13.sp, color = if (error != null) MaterialTheme.colorScheme.error else LocalTones.current.muted) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { working = true; error = null; Repo.scope.launch { try { ui.answered(id) { Repo.answer(id, "deny", a.digest, why) }; toast(activity, if (a.kind == "tool") "Denied" else "Sent"); next() } catch (e: ApiError) { if (e.status == 410 || e.status == 404) gone = true else error = e.message } catch (e: Exception) { error = e.message } finally { working = false } } }, enabled = !working && online, modifier = Modifier.weight(1f)) {
                    Text(when (a.kind) { "question" -> "Skip"; "plan" -> "Keep planning"; else -> "Deny" })
                }
                Button(onClick = { allow() }, enabled = !working && online && block == null && !a.truncated, modifier = Modifier.weight(1f)) {
                    if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    else { Icon(Icons.Filled.Fingerprint, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(when (a.kind) { "question" -> "Send answer"; "plan" -> "Approve plan"; else -> "Allow once" }) }
                }
            }
            val left = (a.expiresAt - now) / 60_000
            if (a.expiresAt > 0) Text((if (a.kind == "tool") "Allows this one request only. " else "") + if (left < 1) "Expires in under a minute." else "Expires in $left min.", fontSize = 12.sp, color = LocalTones.current.muted)
        }
    }
}

@Composable
private fun Notice(text: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(8.dp)).background(LocalTones.current.waitSoft).padding(12.dp)) {
        Icon(Icons.Filled.Warning, null, Modifier.size(18.dp), tint = LocalTones.current.wait); Spacer(Modifier.width(10.dp)); Text(text, fontSize = 13.5.sp)
    }
}

// Long content is laid out line by line, so all of it can be scrolled through.
private fun androidx.compose.foundation.lazy.LazyListScope.part(p: AskPart) {
    if (p.label.isNotBlank()) item { Text(p.label, fontSize = 12.sp, color = LocalTones.current.muted, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
    when (p.style) {
        "markdown" -> item { Markdownish(p.text) }
        "text" -> item { SelectionContainer { Text(p.text, fontSize = 14.sp) } }
        "path" -> item { Mono(p.text) }
        else -> items(p.text.split("\n")) { l ->
            if (p.style == "diff") DiffLine(l)
            else Text(l.ifEmpty { " " }, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.fillMaxWidth().background(LocalTones.current.surface2).padding(horizontal = 10.dp, vertical = 1.dp))
        }
    }
}
