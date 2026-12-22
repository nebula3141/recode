package io.github.nebula3141.recode.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.LimitUse
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Usage

@Composable
fun UsageScreen() {
    val ui = LocalUi.current
    val conn by Repo.conn.collectAsState()
    val st by Repo.state.collectAsState()
    val features by Repo.features.collectAsState()
    var range by rememberSaveable { mutableStateOf(30) }
    var u by remember { mutableStateOf<Usage?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var picked by remember(range) { mutableStateOf<Int?>(null) }
    val muted = LocalTones.current.muted
    LaunchedEffect(range, conn is Conn.Online, st?.meta?.rev) {
        if (conn is Conn.Online && "usage" in features) runCatching { Repo.call { get("/api/usage?days=$range", Usage.serializer()) } }.onSuccess { u = it; err = null }.onFailure { err = it.message }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Header("Usage and cost", "Estimated at API prices", back = { ui.back() }) }
        val d = u
        if (conn is Conn.Online && "usage" !in features) { item { Empty("Not available yet", "Update ReCode on the PC to see usage here.") }; return@LazyColumn }
        if (d == null) { item { if (err != null) Empty("Couldn't load usage", err) else Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }; return@LazyColumn }
        item { Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (r in listOf(7, 30, 90)) FilterChip(range == r, { range = r }, { Text("$r days") }) } }
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Today", money(d.today.cost), Modifier.weight(1f))
                Stat("$range days", money(d.total.cost), Modifier.weight(1f))
                Stat("Output tokens", num(d.total.out), Modifier.weight(1f))
            }
        }
        val lim = d.limits
        if (lim != null) item {
            @Composable fun one(l: String, x: LimitUse?) { if (x != null && (x.resetsAt == null || x.resetsAt * 1000 > System.currentTimeMillis())) Meter(l + (x.resetsAt?.let { ", resets ${fmtDateTime(it * 1000)}" } ?: ""), "${Math.round(x.utilization * 100)}% used", x.utilization.toFloat()) }
            SectionTitle("Plan limits, seen ${ago(lim.at)}", Modifier.padding(horizontal = 16.dp))
            one("5-hour", lim.fiveHour); one("Weekly", lim.sevenDay)
        }
        if (d.days.isNotEmpty()) {
            item { SectionTitle("Cost per day", Modifier.padding(horizontal = 16.dp)) }
            item { Bars(d.days.map { it.cost.toFloat() }, Modifier.padding(horizontal = 16.dp).height(130.dp), picked) { picked = it } }
            item {
                val x = picked?.let { d.days.getOrNull(it) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    if (x != null) Text("${x.day}: ${money(x.cost)} · ${num(x.out)} output tokens", fontSize = 13.sp)
                    else { Text(d.days.first().day, fontSize = 11.sp, color = muted, modifier = Modifier.weight(1f)); Text(d.days.last().day, fontSize = 11.sp, color = muted) }
                }
            }
        }
        if (d.models.isNotEmpty()) {
            item { SectionTitle("By model", Modifier.padding(horizontal = 16.dp)) }
            val top = d.models.maxOf { it.cost }.coerceAtLeast(0.0001)
            items(d.models.take(8)) { m -> Meter(m.model.removePrefix("claude-"), money(m.cost) + " · " + num(m.tokens), (m.cost / top).toFloat()) }
        }
        if (d.projects.isNotEmpty()) {
            item { SectionTitle("By project", Modifier.padding(horizontal = 16.dp)) }
            val top = d.projects.maxOf { it.cost }.coerceAtLeast(0.0001)
            items(d.projects.take(10)) { p -> Meter(p.name.ifBlank { baseName(p.path) }, money(p.cost), (p.cost / top).toFloat()) }
        }
        item {
            Text("Claude plans aren't billed per token, so this is what the same work would cost through the API. Prices from Anthropic's pricing page, ${d.pricedOn}. Includes subagents; leaves out web search fees and deleted transcripts." + (if (d.unknown.isNotEmpty()) " No price known for ${d.unknown.joinToString(", ")}." else ""), fontSize = 12.sp, color = muted, modifier = Modifier.padding(16.dp))
        }
    }
}
