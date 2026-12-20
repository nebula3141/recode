package io.github.nebula3141.recode.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nebula3141.recode.Conn
import io.github.nebula3141.recode.MainActivity
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.WatchService
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(activity: MainActivity) {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = Repo.prefs
    val pairing by Repo.pairing.collectAsState()
    val conn by Repo.conn.collectAsState()
    val st by Repo.state.collectAsState()
    var notify by remember { mutableStateOf(prefs.notify) }
    var finished by remember { mutableStateOf(prefs.notifyFinished) }
    var lock by remember { mutableStateOf(prefs.appLock) }
    var secure by remember { mutableStateOf(prefs.secureScreen) }
    var openClaude by remember { mutableStateOf(prefs.openInClaudeAfterLaunch) }
    var confirmUnpair by remember { mutableStateOf(false) }
    val tones = LocalTones.current

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notify = ok; prefs.notify = ok; WatchService.sync(ctx)
        if (!ok) toast(ctx, "Notifications are blocked for ReCode in Android settings")
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Header("Settings", back = { ui.back() })
        pairing?.let { p ->
            Panel(Modifier.padding(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Paired PC", fontSize = 12.sp, color = tones.muted)
                    Text(p.pc, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    val c = conn
                    Text(
                        when (c) {
                            is Conn.Online -> "Connected via ${c.host} · ReCode ${c.hello.version}"
                            Conn.Connecting -> "Connecting…"
                            is Conn.Offline -> "Not connected: ${c.message}"
                            Conn.Unpaired -> "Not paired"
                        },
                        fontSize = 13.sp, color = if (c is Conn.Online) tones.live else tones.muted,
                    )
                    Text("Addresses: ${p.hosts.joinToString(", ")} · port ${p.port}", fontSize = 12.sp, color = tones.muted)
                    st?.meta?.claudeVersion?.let { Text("Claude Code $it", fontSize = 12.sp, color = tones.muted) }
                    Text("Key fingerprint: ${p.pin.take(16)}…", fontSize = 12.sp, color = tones.muted)
                }
            }
        }

        SectionTitle("Notifications", Modifier.padding(horizontal = 16.dp))
        Toggle("Notify me when Claude needs me", "Keeps a connection to your PC in the background, with a small ongoing notification.", notify) { on ->
            if (on && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { notify = on; prefs.notify = on; WatchService.sync(ctx) }
        }
        Toggle("Also when a session finishes", "Not just when it's blocked on a question or permission.", finished, enabled = notify) { finished = it; prefs.notifyFinished = it }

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

        SectionTitle("PC", Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { ui.rebuild() }) { Text("Rebuild index") }
            OutlinedButton(onClick = { confirmUnpair = true }) { Text("Unpair this phone", color = MaterialTheme.colorScheme.error) }
        }

        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Shield, null, Modifier.size(18.dp), tint = tones.live)
            Spacer(Modifier.width(10.dp))
            Text(
                "The connection is TLS 1.3, locked to your PC's key from the QR code, so nothing in between can read it or pretend to be your PC. This phone's key is encrypted by the Android Keystore and never backed up. It works only over your Wi-Fi or Tailscale. Some things stay PC-only: raw command-line flags, changing which programs ReCode runs, updates, and (unless you allow it on the PC) sessions that skip permission prompts. Everything a phone changes is logged on the PC.",
                fontSize = 12.5.sp, color = tones.muted,
            )
        }
        Text("ReCode for Android ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}", fontSize = 12.sp, color = tones.muted, modifier = Modifier.padding(horizontal = 16.dp))
    }

    if (confirmUnpair) AlertDialog(
        onDismissRequest = { confirmUnpair = false },
        title = { Text("Unpair this phone?") },
        text = { Text("The PC forgets this phone's key and this phone forgets the PC. To use ReCode here again, pair it again from the PC.") },
        confirmButton = { TextButton(onClick = { confirmUnpair = false; scope.launch { Repo.unpair(); toast(ctx, "Unpaired") } }) { Text("Unpair", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text("Cancel") } },
    )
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
