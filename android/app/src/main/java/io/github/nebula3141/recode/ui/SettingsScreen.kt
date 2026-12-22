package io.github.nebula3141.recode.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import io.github.nebula3141.recode.Approver
import io.github.nebula3141.recode.BuildConfig
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.Glances
import io.github.nebula3141.recode.MainActivity
import io.github.nebula3141.recode.Notifier
import io.github.nebula3141.recode.Pairing
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.Updater
import io.github.nebula3141.recode.WatchService
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(activity: MainActivity) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val prefs = Repo.prefs
    val pairing by Repo.pairing.collectAsState()
    val conn by Repo.conn.collectAsState()
    val st by Repo.state.collectAsState()
    var notify by remember { mutableStateOf(prefs.notify) }
    var finished by remember { mutableStateOf(prefs.notifyFinished) }
    var lock by remember { mutableStateOf(prefs.appLock) }
    var secure by remember { mutableStateOf(prefs.secureScreen) }
    var openClaude by remember { mutableStateOf(prefs.openInClaudeAfterLaunch) }
    var titles by remember { mutableStateOf(prefs.widgetTitles) }
    var updates by remember { mutableStateOf(prefs.checkUpdates) }
    var cost by remember { mutableStateOf(prefs.costAlert) }
    var costMenu by remember { mutableStateOf(false) }
    var confirmUnpair by remember { mutableStateOf<Pairing?>(null) }
    val vault by Repo.vault.collectAsState()
    val approver by Repo.approver.collectAsState()
    val features by Repo.features.collectAsState()
    val tones = LocalTones.current

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notify = ok; prefs.notify = ok; WatchService.sync(ctx)
        if (!ok) toast(ctx, "Notifications are blocked for ReCode in Android settings")
    }

    val askInfo = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) toast(ctx, "Notifications are blocked for ReCode in Android settings") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Header("Settings", back = { ui.back() })
        SectionTitle(if (vault.pairings.size == 1) "Paired PC" else "Paired PCs", Modifier.padding(horizontal = 16.dp))
        vault.pairings.forEach { p ->
            val on = p.deviceId == pairing?.deviceId
            Panel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), onClick = if (on) null else ({ Repo.switchTo(p.deviceId) })) {
                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(p.pc, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        val c = conn
                        Text(
                            if (!on) "Tap to switch to this PC" else when (c) {
                                is Conn.Online -> "Connected via ${c.host} · ReCode ${c.hello.version}"
                                Conn.Connecting -> "Connecting…"
                                is Conn.Offline -> "Not connected: ${c.message}"
                                Conn.Unpaired -> "Not paired"
                            },
                            fontSize = 13.sp, color = if (on && c is Conn.Online) tones.live else tones.muted,
                        )
                        if (on) {
                            Text("Addresses: ${p.hosts.joinToString(", ")} · port ${p.port}", fontSize = 12.sp, color = tones.muted)
                            Text("Key fingerprint: ${p.pin.take(16)}…", fontSize = 12.sp, color = tones.muted)
                            Text(when (approver) {
                                Approver.Ready -> "Approving and replying: on"
                                Approver.Off -> if (conn is Conn.Online && "approve" !in features) "Update ReCode on the PC to approve and reply from here." else "Approving and replying: off. Turn it on in ReCode on the PC, under Settings → Phone access."
                                Approver.NoScreenLock -> "To approve requests, set up a screen lock on this phone."
                                Approver.KeyChanged -> "This phone's approval key has changed. Unpair and pair again to approve requests."
                                Approver.Unknown -> "Approving and replying: checking…"
                            }, fontSize = 12.sp, color = if (approver == Approver.Ready) tones.live else tones.muted)
                        }
                    }
                    IconButton(onClick = { confirmUnpair = p }) { Icon(Icons.Filled.LinkOff, "Unpair ${p.pc}", tint = tones.muted) }
                }
            }
        }
        TextButton(onClick = { ui.go(Route.AddPc) }, modifier = Modifier.padding(horizontal = 8.dp)) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add a PC") }

        SectionTitle("Notifications", Modifier.padding(horizontal = 16.dp))
        Toggle("Notify me when Claude needs me", "Keeps a connection to ${pairing?.pc ?: "your PC"} in the background, with a small ongoing notification." + if (vault.pairings.size > 1) " Only the PC being shown is watched." else "", notify) { on ->
            if (on && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { notify = on; prefs.notify = on; WatchService.sync(ctx) }
        }
        Toggle("Also when a session finishes", "Not just when it's blocked on a question or permission.", finished, enabled = notify) { finished = it; prefs.notifyFinished = it }

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Daily cost alert", fontWeight = FontWeight.Medium)
                Text("When a day's estimated cost at API prices passes this. Checked every 15 minutes while connected.", fontSize = 12.5.sp, color = tones.muted)
            }
            Box {
                TextButton(onClick = { costMenu = true }) { Text(if (cost == 0) "Off" else "$$cost") }
                DropdownMenu(costMenu, { costMenu = false }) { for (v in listOf(0, 5, 10, 25, 50, 100, 200)) DropdownMenuItem({ Text(if (v == 0) "Off" else "$$v") }, {
                    costMenu = false; cost = v; prefs.costAlert = v; Repo.recheckCost()
                    if (v > 0 && !Notifier.allowed(ctx)) askInfo.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) }
            }
        }
        Toggle("Show session titles on the widget", "Off by default: anyone who sees your home screen can read them.", titles) { titles = it; prefs.widgetTitles = it; Glances.changed(ctx) }

        SectionTitle("Security", Modifier.padding(horizontal = 16.dp))
        val canLock = remember { activity.lockAvailable() }
        Toggle("Require unlock to open ReCode", if (canLock) "Fingerprint, face or your screen lock, on start and after 2 minutes away." else "Set up a screen lock on this phone to use this.", lock && canLock, enabled = canLock) { lock = it; prefs.appLock = it }
        Toggle("Hide content from screenshots and recent apps", "Keeps transcripts out of screenshots, screen recordings and the app switcher.", secure) { secure = it; prefs.secureScreen = it; activity.applySecureScreen() }

        SectionTitle("Sessions", Modifier.padding(horizontal = 16.dp))
        Toggle("Open the Claude app after starting a session", "When Remote Control is on and the session's link is ready.", openClaude) { openClaude = it; prefs.openInClaudeAfterLaunch = it }

        val presets = st?.presets.orEmpty()
        if (presets.isNotEmpty()) {
            SectionTitle("Presets", Modifier.padding(horizontal = 16.dp))
            presets.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label, modifier = Modifier.weight(1f))
                    IconButton(onClick = { ui.deletePreset(p.id) }) { Icon(Icons.Filled.Delete, "Delete preset", tint = tones.muted) }
                }
            }
        }

        SectionTitle("Updates", Modifier.padding(horizontal = 16.dp))
        UpdatePanel()
        Toggle("Check for new versions", "Asks GitHub once a day when ReCode opens. Nothing about you or your PC is sent.", updates) { updates = it; prefs.checkUpdates = it }

        SectionTitle("PC", Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp)) { OutlinedButton(onClick = { ui.rebuild() }) { Text("Rebuild index") } }

        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Shield, null, Modifier.size(18.dp), tint = tones.live)
            Spacer(Modifier.width(10.dp))
            Text(
                "The connection is TLS 1.3, locked to your PC's key from the QR code, so nothing in between can read it or pretend to be your PC. This phone's key is encrypted by the Android Keystore and never backed up. It works only over your Wi-Fi or Tailscale. Allowing a request is signed by a second key that only works right after your fingerprint or screen lock, for exactly the request on screen. Some things stay PC-only: raw command-line flags, changing which programs ReCode runs, updates, and (unless you allow it on the PC) sessions that skip permission prompts. Everything a phone changes is logged on the PC.",
                fontSize = 12.5.sp, color = tones.muted,
            )
        }
        Text("ReCode for Android ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = tones.muted, modifier = Modifier.padding(horizontal = 16.dp))
    }

    confirmUnpair?.let { p -> AlertDialog(
        onDismissRequest = { confirmUnpair = null },
        title = { Text("Unpair ${p.pc}?") },
        text = { Text("The PC forgets this phone's key and this phone forgets the PC. To use ReCode here again, pair it again from the PC.") },
        confirmButton = { TextButton(onClick = { confirmUnpair = null; Repo.scope.launch { Repo.unpair(p); toast(ctx, "Unpaired ${p.pc}") } }) { Text("Unpair", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmUnpair = null }) { Text("Cancel") } },
    ) }
}

@Composable
private fun UpdatePanel() {
    val ctx = LocalContext.current
    val s by Updater.status.collectAsState()
    val tones = LocalTones.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        when (val x = s) {
            Updater.Status.Idle, Updater.Status.Current -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (x == Updater.Status.Current) "This is the newest version." else "ReCode ${BuildConfig.VERSION_NAME}", Modifier.weight(1f))
                TextButton(onClick = { Repo.scope.launch { Updater.check(ctx) } }) { Text("Check now") }
            }
            Updater.Status.Checking -> Text("Checking…", color = tones.muted)
            is Updater.Status.Available -> {
                Text("ReCode ${x.version} is out", fontWeight = FontWeight.SemiBold)
                if (x.notes.isNotBlank()) Text(x.notes, fontSize = 13.sp, color = tones.muted, maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 6.dp))
                if (Updater.canInstall(ctx)) Button(onClick = { Repo.scope.launch { Updater.downloadAndInstall(ctx) } }) { Text("Download and install") }
                else {
                    Text("Android asks you to allow ReCode to install its own updates first.", fontSize = 13.sp, color = tones.muted, modifier = Modifier.padding(bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { Updater.allowInstalls(ctx) }) { Text("Allow…") }
                        OutlinedButton(onClick = { Repo.scope.launch { if (Updater.canInstall(ctx)) Updater.downloadAndInstall(ctx) else toast(ctx, "Not allowed yet") } }) { Text("Then install") }
                    }
                }
            }
            is Updater.Status.Downloading -> { Text("Downloading ${x.version}… ${x.percent}%"); LinearProgressIndicator({ x.percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
            is Updater.Status.Installing -> Text("Checked. Android will ask you to confirm…")
            is Updater.Status.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(x.message, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { Repo.scope.launch { Updater.check(ctx) } }) { Text("Try again") }
            }
        }
    }
}

@Composable
private fun Toggle(title: String, sub: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium, color = if (enabled) MaterialTheme.colorScheme.onSurface else LocalTones.current.muted)
            Text(sub, fontSize = 12.5.sp, color = LocalTones.current.muted)
        }
        Switch(value, onChange, enabled = enabled)
    }
}
