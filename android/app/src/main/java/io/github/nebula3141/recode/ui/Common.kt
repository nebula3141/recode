package io.github.nebula3141.recode.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Live
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Session
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------- formatting (same rules as public/util.js) ----------

const val MIN = 60_000L
const val HOUR = 3_600_000L
const val DAY = 86_400_000L

fun ago(t: Long?, now: Long = System.currentTimeMillis()): String {
    if (t == null || t == 0L) return "—"
    val d = now - t
    return when {
        d < 45_000 -> "just now"
        d < HOUR -> "${Math.round(d.toDouble() / MIN)}m ago"
        d < DAY -> "${Math.round(d.toDouble() / HOUR)}h ago"
        d < 7 * DAY -> "${Math.round(d.toDouble() / DAY)}d ago"
        else -> fmtDate(t)
    }
}

fun fmtDate(t: Long): String {
    val c = Calendar.getInstance(); val y = c.get(Calendar.YEAR); c.timeInMillis = t
    return SimpleDateFormat(if (c.get(Calendar.YEAR) == y) "MMM d" else "MMM d, yyyy", Locale.getDefault()).format(Date(t))
}

fun fmtTime(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
fun fmtDateTime(t: Long): String = fmtDate(t) + ", " + fmtTime(t)

fun dur(ms: Long): String {
    if (ms < MIN) return "<1m"
    val h = ms / HOUR; val m = (ms % HOUR) / MIN
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

fun num(n: Long): String = when {
    n >= 1_000_000_000 -> String.format(Locale.US, "%.1fB", n / 1e9)
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1e6)
    n >= 10_000 -> "${n / 1000}k"
    n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1e3)
    else -> n.toString()
}

fun baseName(p: String?): String = p?.trimEnd('\\', '/')?.substringAfterLast('\\')?.substringAfterLast('/')?.ifBlank { p } ?: ""

fun dayKey(t: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t))

fun dayLabel(t: Long): String {
    val today = dayKey(System.currentTimeMillis()); val k = dayKey(t)
    return when (k) {
        today -> "Today"
        dayKey(System.currentTimeMillis() - DAY) -> "Yesterday"
        else -> SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date(t))
    }
}

fun projectKey(p: String?) = p?.trimEnd('\\', '/')?.lowercase() ?: ""

// ---------- status ----------

enum class Status(val label: String) { Busy("Working"), Waiting("Needs you"), Idle("Idle"), Resumable("Resumable"), Archived("Archived") }

fun statusOf(s: Session, l: Live?, working: Boolean = false): Status = when {
    l == null && working -> Status.Busy
    l != null -> when (l.status) { "busy" -> Status.Busy; "waiting" -> Status.Waiting; else -> Status.Idle }
    s.archived -> Status.Archived
    else -> Status.Resumable
}

fun liveStatus(l: Live): Status = when (l.status) { "busy" -> Status.Busy; "waiting" -> Status.Waiting; else -> Status.Idle }

@Composable
fun statusColors(st: Status): Pair<Color, Color> {
    val t = LocalTones.current
    return when (st) {
        Status.Busy -> t.busy to t.busySoft
        Status.Waiting -> t.wait to t.waitSoft
        Status.Idle -> t.live to t.liveSoft
        else -> t.muted to Color.Transparent
    }
}

@Composable
fun StatusPill(st: Status, extra: String? = null) {
    if (st == Status.Resumable) return
    val (fg, bg) = statusColors(st)
    Row(
        Modifier.clip(RoundedCornerShape(11.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
        Spacer(Modifier.width(6.dp))
        Text(st.label + (extra?.let { " · $it" } ?: ""), color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Chip(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text, fontSize = 11.5.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), fontSize = 11.5.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold, color = LocalTones.current.muted, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    val border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Card(onClick = onClick, modifier = modifier.fillMaxWidth(), colors = colors, border = border, shape = RoundedCornerShape(10.dp)) { content() }
    else Card(modifier = modifier.fillMaxWidth(), colors = colors, border = border, shape = RoundedCornerShape(10.dp)) { content() }
}

@Composable
fun Empty(title: String, body: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontWeight = FontWeight.SemiBold)
        if (body != null) Text(body, color = LocalTones.current.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun SessionRow(s: Session, live: Live?, onClick: () -> Unit, snippet: String? = null, showDate: Boolean = false) {
    val runs by Repo.runs.collectAsState()
    val st = statusOf(s, live, runs.any { it.sessionId == s.id && it.status == "running" })
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.pinned) { Icon(Icons.Filled.PushPin, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp)) }
                Text(s.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            val sub = listOfNotNull(baseName(s.cwd).ifBlank { null }, s.gitBranch, if (s.prompts > 0) "${s.prompts} ${if (s.prompts == 1) "prompt" else "prompts"}" else null).joinToString(" · ")
            Text(sub, fontSize = 12.5.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = snippet ?: s.lastPrompt.takeIf { it.isNotBlank() }
            if (line != null) Text(line.replace(Regex("\\s+"), " "), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            if (st != Status.Resumable || s.tags.isNotEmpty()) Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusPill(st, if (st == Status.Waiting) live?.waitingFor else null)
                s.tags.take(3).forEach { Chip("#$it") }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(if (showDate) s.lastTs?.let { fmtDate(it) } ?: "" else ago(s.lastTs), fontSize = 12.sp, color = LocalTones.current.muted)
    }
}

@Composable
fun Mono(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(LocalTones.current.surface2).padding(8.dp),
    )
}

val PagePadding = PaddingValues(horizontal = 16.dp)

// ---------- diffs ----------

// Lines as the PC sends them: "+added", "-removed", " same", "@@ place @@".
@Composable
fun DiffLine(l: String, modifier: Modifier = Modifier) {
    val t = LocalTones.current
    val (bg, fg) = when {
        l.startsWith("@@") -> Color.Transparent to t.muted
        l.startsWith("+") -> t.liveSoft to MaterialTheme.colorScheme.onSurface
        l.startsWith("-") -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onSurface
        else -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(l.ifEmpty { " " }.replace("\t", "    "), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = fg, modifier = modifier.fillMaxWidth().background(bg).padding(horizontal = 10.dp))
}

@Composable
fun PlusMinus(adds: Int, dels: Int) {
    Row {
        if (adds > 0) Text("+$adds", color = LocalTones.current.live, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        if (adds > 0 && dels > 0) Spacer(Modifier.width(6.dp))
        if (dels > 0) Text("−$dels", color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

fun money(v: Double): String = if (v > 0 && v < 0.01) "<$0.01" else String.format(Locale.US, if (v >= 100) "$%,.0f" else "$%.2f", v)

// What Claude may do without asking, for replies and tasks.
val REPLY_MODES = listOf("default" to "Ask before acting", "acceptEdits" to "Accept file edits", "plan" to "Plan only")

// ---------- leaving the app ----------

const val CLAUDE_PACKAGE = "com.anthropic.claude"

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()

// A Remote Control link (https://claude.ai/code/session_...): opens in the Claude app when
// it's installed, otherwise in the browser. Only claude.ai links are opened.
fun openRemote(ctx: Context, url: String) {
    val u = Uri.parse(url)
    if (u.scheme != "https" || u.host != "claude.ai") { toast(ctx, "Not a claude.ai link"); return }
    val withApp = Intent(Intent.ACTION_VIEW, u).setPackage(CLAUDE_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { ctx.startActivity(withApp); return } catch (_: ActivityNotFoundException) { }
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { toast(ctx, "No app can open this link") }
}

fun openClaudeApp(ctx: Context) {
    val i = ctx.packageManager.getLaunchIntentForPackage(CLAUDE_PACKAGE)
    if (i != null) { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$CLAUDE_PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: ActivityNotFoundException) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$CLAUDE_PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: ActivityNotFoundException) { toast(ctx, "The Claude app isn't installed") }
    }
}
