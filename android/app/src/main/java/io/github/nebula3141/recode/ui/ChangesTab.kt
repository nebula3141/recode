package io.github.nebula3141.recode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.FileDiff
import io.github.nebula3141.recode.GitStatus
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.SessionChanges
import java.net.URLEncoder

private sealed interface Loaded {
    data object Wait : Loaded
    data class Ok(val d: FileDiff) : Loaded
    data class Bad(val message: String) : Loaded
}

// What Claude edited in this session, and what is uncommitted in the project. Read-only.
@Composable
fun ChangesTab(id: String, rev: Long?) {
    var edits by remember { mutableStateOf<SessionChanges?>(null) }
    var git by remember { mutableStateOf<GitStatus?>(null) }
    var editsErr by remember { mutableStateOf<String?>(null) }
    var gitErr by remember { mutableStateOf<String?>(null) }
    val open = remember { mutableStateMapOf<String, Loaded>() } // "diff|path" or "git-diff|path"
    val at = remember { mutableMapOf<String, Long?>() } // the state of the session each was loaded at
    LaunchedEffect(rev) {
        attempt { Repo.call { get("/api/session/$id/changes", SessionChanges.serializer()) } }.onSuccess { edits = it; editsErr = null }.onFailure { editsErr = it.message }
        attempt { Repo.call { get("/api/session/$id/git", GitStatus.serializer()) } }.onSuccess { git = it; gitErr = null }.onFailure { gitErr = it.message }
    }
    // Diffs on screen are fetched again when the session moves on.
    LaunchedEffect(open.keys.toSet(), rev) {
        // The one just opened comes first; ones that are up to date are left alone.
        for (k in open.keys.sortedByDescending { open[it] == Loaded.Wait }) {
            if (open[k] is Loaded.Ok && at[k] == rev) continue
            val (route, path) = k.split("|", limit = 2)
            val got = attempt { Repo.call { get("/api/session/$id/$route?file=" + URLEncoder.encode(path, "UTF-8"), FileDiff.serializer()) } }.fold({ Loaded.Ok(it) }, { Loaded.Bad(it.message ?: "Couldn't load it") })
            if (k in open) { open[k] = got; at[k] = rev }
        }
    }
    fun flip(k: String) { if (k in open) open.remove(k) else open[k] = Loaded.Wait }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SectionTitle("Edited by Claude", Modifier.padding(horizontal = 16.dp)) }
        val e = edits
        if (e == null) item { Muted(editsErr ?: "Loading…") }
        else if (e.files.isEmpty()) item { Muted("No file edits in this session. Changes made by commands show under Git.") }
        else e.files.forEach { f ->
            val k = "diff|${f.path}"
            item(key = k) { FileRow(f.name.ifBlank { f.path }, if (f.created) "new" else null, k in open, { PlusMinus(f.adds, f.dels) }) { flip(k) } }
            open[k]?.let { diff(k, it) }
        }
        item { SectionTitle("Git" + (git?.branch?.let { " · $it" } ?: ""), Modifier.padding(horizontal = 16.dp)) }
        val g = git
        when {
            g == null -> item { Muted(gitErr ?: "Loading…") }
            !g.repo -> item { Muted("This folder isn't a Git repository.") }
            else -> {
                val sync = listOfNotNull(if (g.ahead > 0) "${g.ahead} to push" else null, if (g.behind > 0) "${g.behind} to pull" else null).joinToString(" · ")
                if (sync.isNotEmpty()) item { Muted(sync) }
                if (g.files.isEmpty()) item { Muted("Everything is committed.") }
                g.files.forEach { f ->
                    val k = "git-diff|${f.path}"
                    item(key = k) { FileRow((f.from?.let { "$it → " } ?: "") + f.path, f.state + if (f.staged) ", staged" else "", k in open, {}) { flip(k) } }
                    open[k]?.let { diff(k, it) }
                }
                if (g.more > 0) item { Muted("And ${g.more} more files.") }
            }
        }
    }
}

private fun LazyListScope.diff(key: String, l: Loaded) {
    when (l) {
        Loaded.Wait -> item(key = "$key.wait") { Muted("Loading…") }
        is Loaded.Bad -> item(key = "$key.bad") { Muted(l.message) }
        is Loaded.Ok -> {
            if (l.d.hidden) item(key = "$key.hidden") { Muted("This file may hold passwords or keys, so its contents are only shown on the PC.") }
            l.d.note?.let { n -> item(key = "$key.note") { Muted(n) } }
            items(l.d.lines) { DiffLine(it) }
            if (l.d.truncated) item(key = "$key.cut") { Muted("Cut here. See the rest on the PC.") }
        }
    }
}

@Composable
private fun Muted(text: String) = Text(text, fontSize = 13.sp, color = LocalTones.current.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))

@Composable
private fun FileRow(path: String, state: String?, open: Boolean, trailing: @Composable () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(baseName(path), fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val dir = path.replace('\\', '/').substringBeforeLast('/', "")
            Text(listOfNotNull(dir.ifEmpty { null }, state).joinToString(" · "), fontSize = 12.sp, color = LocalTones.current.muted, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
        trailing()
        Spacer(Modifier.width(8.dp))
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide diff" else "Show diff", tint = LocalTones.current.muted)
    }
}
