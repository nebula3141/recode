package io.github.nebula3141.recode.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Session
import java.util.Calendar

private fun startOfDay(t: Long): Long = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

// Active time of a session between two instants (each burst counts at least a minute, like the PC).
fun activeIn(s: Session, from: Long, to: Long): Long {
    var t = 0L
    for (seg in s.segments) {
        if (seg.size < 2) continue
        val a = seg[0]; val b = maxOf(seg[1], seg[0] + MIN)
        val lo = maxOf(a, from); val hi = minOf(b, to)
        if (hi > lo) t += hi - lo
    }
    return t
}

// ---------- Timeline ----------

@Composable
fun TimelineScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val s = st ?: return Loading()
    var day by rememberSaveable { mutableStateOf(startOfDay(System.currentTimeMillis())) }
    val tones = LocalTones.current
    val counts = remember(s) { (s.activity.histDays.keys + s.activity.days.keys).associateWith { k -> maxOf(s.activity.days[k] ?: 0, s.activity.histDays[k] ?: 0) } }
    val max = remember(counts) { counts.values.maxOrNull()?.coerceAtLeast(1) ?: 1 }
    val today = startOfDay(System.currentTimeMillis())
    val weeks = 53
    val firstDay = remember(today) { Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -(weeks - 1) * 7 - (get(Calendar.DAY_OF_WEEK) - 1)) }.timeInMillis }
    val daySessions = remember(s, day) { s.sessions.map { it to activeIn(it, day, day + DAY) }.filter { it.second > 0 }.sortedBy { (x, _) -> x.segments.firstOrNull { it.size > 1 && it[1] >= day }?.get(0) ?: 0 } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Timeline", "${counts.values.sum()} prompts in the last year", back = { ui.back() }) }
        item {
            val cell = 13.dp; val gap = 3.dp
            Box(Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Canvas(
                    Modifier.width((cell + gap) * weeks).height((cell + gap) * 7).pointerInput(firstDay) {
                        detectTapGestures { p ->
                            val w = (p.x / (cell + gap).toPx()).toInt(); val d = (p.y / (cell + gap).toPx()).toInt()
                            val t = Calendar.getInstance().apply { timeInMillis = firstDay; add(Calendar.DAY_OF_YEAR, w * 7 + d) }.timeInMillis
                            if (t <= today) day = t
                        }
                    }
                ) {
                    val c = cell.toPx(); val g = gap.toPx()
                    val cal = Calendar.getInstance().apply { timeInMillis = firstDay }
                    for (w in 0 until weeks) for (d in 0 until 7) {
                        val t = cal.timeInMillis
                        if (t <= today) {
                            val n = counts[dayKey(t)] ?: 0
                            val lvl = if (n == 0) 0 else 1 + minOf(3, (n * 4 - 1) / max)
                            drawRoundRect(tones.heat[lvl], Offset(w * (c + g), d * (c + g)), Size(c, c), CornerRadius(2.5f * density))
                            if (t == day) drawRoundRect(androidx.compose.ui.graphics.Color.White, Offset(w * (c + g), d * (c + g)), Size(c, c), CornerRadius(2.5f * density), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f * density))
                        }
                        cal.add(Calendar.DAY_OF_YEAR, 1)
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { day = startOfDay(day - DAY + 2 * HOUR) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(dayLabel(day), fontWeight = FontWeight.SemiBold)
                    Text("${counts[dayKey(day)] ?: 0} prompts · ${dur(daySessions.sumOf { it.second })} active", fontSize = 12.5.sp, color = tones.muted)
                }
                IconButton(onClick = { if (day < today) day = startOfDay(day + DAY + 2 * HOUR) }, enabled = day < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
            }
        }
        item { DayBar(daySessions.map { it.first }, day) }
        if (daySessions.isEmpty()) item { Empty("Nothing that day") }
        items(daySessions, key = { it.first.id }) { (x, ms) ->
            SessionRow(x.copy(lastPrompt = "${dur(ms)} active that day"), ui.liveOf(x.id), onClick = { ui.go(Route.SessionR(x.id)) })
        }
    }
}

// When each session was active during the day: a 24-hour strip per session.
@Composable
private fun DayBar(list: List<Session>, day: Long) {
    if (list.isEmpty()) return
    val tones = LocalTones.current
    val bar = MaterialTheme.colorScheme.primary
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Canvas(Modifier.fillMaxWidth().height((list.size.coerceAtMost(12) * 10 + 4).dp)) {
            val w = size.width
            for (h in 0..24 step 6) drawLine(tones.line, Offset(w * h / 24f, 0f), Offset(w * h / 24f, size.height), 1f)
            list.take(12).forEachIndexed { i, s ->
                for (seg in s.segments) {
                    if (seg.size < 2) continue
                    val a = maxOf(seg[0], day); val b = minOf(maxOf(seg[1], seg[0] + MIN), day + DAY)
                    if (b <= a) continue
                    val x0 = w * (a - day) / DAY.toFloat(); val x1 = maxOf(x0 + 2f, w * (b - day) / DAY.toFloat())
                    drawRoundRect(bar, Offset(x0, i * 10.dp.toPx() + 2f), Size(x1 - x0, 7.dp.toPx()), CornerRadius(2f))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) { for (h in listOf("0:00", "6:00", "12:00", "18:00", "24:00")) Text(h, fontSize = 10.sp, color = tones.muted, modifier = Modifier.weight(1f)) }
    }
}

// ---------- Insights ----------

@Composable
fun InsightsScreen() {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val s = st ?: return Loading()
    var range by rememberSaveable { mutableStateOf(30) }
    val tones = LocalTones.current
    val today = startOfDay(System.currentTimeMillis())
    val from = today - (range - 1) * DAY
    val perDay = remember(s, range) { (0 until range).map { i -> val d = from + i * DAY; d to s.sessions.sumOf { activeIn(it, d, d + DAY) } } }
    val total = perDay.sumOf { it.second }
    val inRange = remember(s, range) { s.sessions.filter { activeIn(it, from, today + DAY) > 0 } }
    val byProject = remember(inRange) { inRange.groupBy { baseName(it.cwd) }.mapValues { (_, l) -> l.sumOf { activeIn(it, from, today + DAY) } }.entries.sortedByDescending { it.value }.take(8) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Insights", back = { ui.back() }) }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in listOf(7, 30, 90)) FilterChip(range == r, { range = r }, { Text("$r days") })
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Active", dur(total), Modifier.weight(1f))
                Stat("Sessions", "${inRange.size}", Modifier.weight(1f))
                Stat("Per active day", dur(if (perDay.count { it.second > 0 } > 0) total / perDay.count { it.second > 0 } else 0), Modifier.weight(1f))
            }
        }
        item { SectionTitle("Active hours per day", Modifier.padding(horizontal = 16.dp)) }
        item { Bars(perDay.map { it.second.toFloat() }, Modifier.padding(horizontal = 16.dp).height(120.dp)) }
        item { SectionTitle("When you work", Modifier.padding(horizontal = 16.dp)) }
        item {
            Bars(s.activity.hours.map { it.toFloat() }.ifEmpty { List(24) { 0f } }, Modifier.padding(horizontal = 16.dp).height(90.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { for (h in listOf("0", "6", "12", "18")) Text(h, fontSize = 10.sp, color = tones.muted, modifier = Modifier.weight(1f)) }
        }
        if (byProject.isNotEmpty()) {
            item { SectionTitle("Where your time went", Modifier.padding(horizontal = 16.dp)) }
            items(byProject) { (name, ms) -> Meter(name.ifBlank { "—" }, dur(ms), ms.toFloat() / (byProject.first().value.coerceAtLeast(1))) }
        }
        val tools = s.activity.tools.entries.sortedByDescending { it.value }.take(10)
        if (tools.isNotEmpty()) {
            item { SectionTitle("Tools", Modifier.padding(horizontal = 16.dp)) }
            items(tools) { (k, v) -> Meter(k, num(v.toLong()), v.toFloat() / tools.first().value) }
        }
        val models = s.activity.models.entries.sortedByDescending { it.value }.take(6)
        if (models.isNotEmpty()) {
            item { SectionTitle("Models", Modifier.padding(horizontal = 16.dp)) }
            items(models) { (k, v) -> Meter(k.removePrefix("claude-"), num(v.toLong()), v.toFloat() / models.first().value) }
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
        Text(label, fontSize = 11.5.sp, color = LocalTones.current.muted, maxLines = 1)
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun Bars(values: List<Float>, modifier: Modifier, picked: Int? = null, onPick: ((Int) -> Unit)? = null) {
    val color = MaterialTheme.colorScheme.primary
    val grid = LocalTones.current.line
    val tap = if (onPick == null) Modifier else Modifier.pointerInput(values.size) { detectTapGestures { p -> if (values.isNotEmpty()) onPick((p.x / size.width * values.size).toInt().coerceIn(0, values.size - 1)) } }
    Canvas(modifier.fillMaxWidth().then(tap)) {
        val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1f
        val n = values.size.coerceAtLeast(1)
        val slot = size.width / n
        val bw = (slot * 0.7f).coerceAtLeast(1f)
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1f)
        values.forEachIndexed { i, v ->
            val h = size.height * v / max
            if (h > 0) drawRoundRect(if (picked == null || picked == i) color else color.copy(alpha = 0.4f), Offset(i * slot + (slot - bw) / 2, size.height - h), Size(bw, h), CornerRadius(2f))
        }
    }
}

@Composable
fun Meter(label: String, value: String, frac: Float) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row { Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(value, fontSize = 13.sp, color = LocalTones.current.muted) }
        Box(Modifier.fillMaxWidth().height(5.dp).padding(top = 1.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).height(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}
