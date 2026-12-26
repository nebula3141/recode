package io.github.nebula3141.recode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.Folders
import io.github.nebula3141.recode.Repo
import java.net.URLEncoder

// The place of a folder inside the projects folder ("Work/Apps"), or null when it's elsewhere.
fun placeIn(base: String, full: String?): String? {
    val b = base.trimEnd('\\', '/').replace('/', '\\'); val f = full?.trimEnd('\\', '/')?.replace('/', '\\') ?: return null
    if (b.isEmpty()) return null
    if (f.equals(b, true)) return ""
    return if (f.startsWith("$b\\", true)) f.substring(b.length + 1).replace('\\', '/') else null
}

// Same rules as lib/newproject.js on the PC, which has the last word.
private fun nameProblem(n: String): String? = when {
    n.any { it in "\\/:*?\"<>|" } -> "A name can't contain \\ / : * ? \" < > |"
    n.startsWith(".") || n.startsWith("-") || n.startsWith("~") -> "A name can't start with \".\", \"-\" or \"~\""
    n.endsWith(".") -> "A name can't end with a dot"
    n.length > 80 -> "80 characters at most"
    else -> null
}

// Moves through the projects folder chosen on the PC, and makes new folders at any level of it.
@Composable
fun FolderBrowser(b: Browse) {
    val ui = LocalUi.current
    val st by Repo.state.collectAsState()
    val conn by Repo.conn.collectAsState()
    val features by Repo.features.collectAsState()
    val base = st?.settings?.projectsDir.orEmpty()
    val online = conn is Conn.Online
    var path by remember { mutableStateOf(placeIn(base, b.from) ?: "") }
    var here by remember { mutableStateOf<Folders?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf(b.create) }
    val stop = when {
        here != null -> null
        online && "projects" !in features -> "Update ReCode on the PC to browse folders from here."
        st != null && base.isBlank() -> "First choose your projects folder in ReCode on the PC: Settings → Phone access → Projects folder. Only that folder and what's inside it can be browsed from here."
        else -> null
    }
    val shown = here?.takeIf { it.path == path }
    fun go(p: String) { path = p; error = null }
    fun up() { if (path.isEmpty()) ui.browse = null else go(path.substringBeforeLast('/', "")) }

    LaunchedEffect(path, online, tries, base) {
        if (!online || base.isBlank() || "projects" !in features) return@LaunchedEffect
        error = null
        attempt { Repo.call { get("/api/folders?path=" + URLEncoder.encode(path, "UTF-8"), Folders.serializer()) } }.onSuccess { here = it }.onFailure { error = it.message ?: "Couldn't open the folder" }
    }

    // Back goes up one folder first, then closes.
    Dialog(onDismissRequest = { if (!ui.busy) up() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { ui.browse = null }) { Icon(Icons.Filled.Close, "Close") }
                    Text("Projects folder", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                if (stop != null) { Empty("Not available yet", stop); return@Column }
                Crumbs(base, path) { go(it) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val e = error
                    when {
                        e != null -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Empty("Couldn't open this folder", e)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { Repo.retryNow(); tries++ }) { Text("Try again") }
                                if (path.isNotEmpty()) OutlinedButton(onClick = { up() }) { Text("Go up") }
                            }
                        }
                        shown == null && !online -> Empty("Not connected", "The folders show up here once the phone reaches your PC.")
                        shown == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        else -> LazyColumn(Modifier.fillMaxSize()) {
                            if (shown.items.isEmpty()) item { Empty("No folders in here", "Make a new one, or use this folder.") }
                            items(shown.items, key = { it.name }) { f ->
                                Row(Modifier.fillMaxWidth().clickable { go(if (path.isEmpty()) f.name else "$path/${f.name}") }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Folder, null, tint = if (f.sessions > 0) MaterialTheme.colorScheme.primary else LocalTones.current.muted)
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = listOfNotNull(if (f.sessions > 0) "${f.sessions} ${if (f.sessions == 1) "session" else "sessions"}" else null, if (f.git) "git" else null).joinToString(" · ")
                                        if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = LocalTones.current.muted)
                                    }
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = LocalTones.current.muted)
                                }
                            }
                            if (shown.more > 0) item { Text("And ${shown.more} more. Type the path in the New session screen to reach those.", fontSize = 13.sp, color = LocalTones.current.muted, modifier = Modifier.padding(16.dp)) }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (shown != null && !shown.known) Text("Claude Code hasn't been used in this folder yet. The first session here has to be opened on the PC, where you confirm that you trust it.", fontSize = 12.5.sp, color = LocalTones.current.muted, modifier = Modifier.padding(bottom = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { naming = true }, enabled = shown != null && online) { Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New folder") }
                        Button(onClick = { shown?.let { s -> ui.browse = null; b.onPick(s.full) } }, enabled = shown != null, modifier = Modifier.weight(1f)) { Text(b.action, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
        if (naming && stop == null) NameDialog(base, path, title = if (b.create) "New project" else "New folder", onClose = { naming = false }) { full, name ->
            naming = false
            // "New project" goes straight on to the session; otherwise the new folder opens.
            if (b.create) { ui.browse = null; b.onPick(full) } else go(if (path.isEmpty()) name else "$path/$name")
        }
    }
}

@Composable
private fun Crumbs(base: String, path: String, onGo: (String) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onGo("") }) { Text(base.trimEnd('\\', '/')) }
        val parts = path.split('/').filter { it.isNotEmpty() }
        parts.forEachIndexed { i, n ->
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = LocalTones.current.muted)
            TextButton(onClick = { onGo(parts.take(i + 1).joinToString("/")) }) { Text(n) }
        }
    }
}

@Composable
private fun NameDialog(base: String, path: String, title: String, onClose: () -> Unit, onMade: (String, String) -> Unit) {
    val ui = LocalUi.current
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val n = name.trim()
    val wrong = nameProblem(n)
    val problem = wrong ?: error
    AlertDialog(
        onDismissRequest = { if (!ui.busy && name.isBlank()) onClose() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, enabled = !ui.busy, isError = problem != null, supportingText = problem?.let { p -> { Text(p) } })
                Text("Makes this folder on the PC:", fontSize = 12.5.sp, color = LocalTones.current.muted)
                Mono(listOf(base.trimEnd('\\', '/'), path.replace('/', '\\'), if (wrong == null) n else "").filter { it.isNotEmpty() }.joinToString("\\"))
                if (title == "New project" && path.isEmpty()) Text("To put it in a subfolder, choose Browse and make it there.", fontSize = 12.5.sp, color = LocalTones.current.muted)
            }
        },
        confirmButton = { TextButton(onClick = { ui.createFolder(path, n, { error = it }) { full -> onMade(full, n) } }, enabled = !ui.busy && n.isNotEmpty() && problem == null) { Text(if (ui.busy) "Creating…" else "Create") } },
        dismissButton = { TextButton(onClick = onClose, enabled = !ui.busy) { Text(if (title == "New project" && path.isEmpty()) "Browse" else "Cancel") } },
    )
}
