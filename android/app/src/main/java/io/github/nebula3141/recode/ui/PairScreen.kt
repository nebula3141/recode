package io.github.nebula3141.recode.ui

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import io.github.nebula3141.recode.Api
import io.github.nebula3141.recode.PairLink
import io.github.nebula3141.recode.Repo
import io.github.nebula3141.recode.parsePairLink
import kotlinx.coroutines.launch

@Composable
fun PairScreen(onBack: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<PairLink?>(null) }
    var pasting by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val scanner = androidx.activity.compose.rememberLauncherForActivityResult(ScanContract()) { r ->
        val text = r.contents ?: return@rememberLauncherForActivityResult
        val l = parsePairLink(text)
        if (l == null) error = "That QR code isn't a ReCode pairing code." else link = l
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (onBack == null) {
            Spacer(Modifier.height(24.dp))
            Text(">_", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text("ReCode", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text("Your Claude Code sessions, from your phone. Pair this phone with ReCode on your PC to get started.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Add a PC", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("ReCode shows one PC at a time. Switch from the inbox or in Settings.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val removed by Repo.removed.collectAsState()
        removed?.let { msg ->
            Panel {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Filled.LinkOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(msg, fontSize = 14.sp)
                }
            }
        }

        Panel {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("On your PC", fontWeight = FontWeight.SemiBold)
                Step(1, "Open ReCode and go to Settings → Phone access.")
                Step(2, "Turn on \"Let paired phones connect\", then click Pair a phone.")
                Step(3, "Scan the QR code it shows.")
            }
        }

        Button(
            onClick = {
                error = null
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the pairing code shown in ReCode on your PC").setBeepEnabled(false).setOrientationLocked(false))
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Icon(Icons.Filled.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("Scan pairing code") }
        TextButton(onClick = { pasting = !pasting }, modifier = Modifier.fillMaxWidth()) { Text(if (pasting) "Hide" else "No camera? Paste the pairing link") }
        if (pasting) {
            OutlinedTextField(pasted, { pasted = it }, label = { Text("recode://pair?…") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            Button(onClick = { val l = parsePairLink(pasted); if (l == null) error = "That isn't a ReCode pairing link." else link = l }, enabled = pasted.isNotBlank()) { Text("Continue") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 8.dp)) {
            Icon(Icons.Filled.Shield, null, Modifier.size(18.dp).padding(top = 2.dp), tint = LocalTones.current.live)
            Spacer(Modifier.width(10.dp))
            Text(
                "The connection is encrypted end to end and locked to your PC's key from the QR code. It only works over your Wi-Fi or Tailscale, never the open internet. Your PC can remove this phone at any time.",
                fontSize = 12.5.sp, color = LocalTones.current.muted,
            )
        }
    }

    link?.let { l ->
        AlertDialog(
            onDismissRequest = { if (!working) link = null },
            title = { Text("Pair with ${l.pc}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This phone will be able to see your Claude Code sessions on this PC and start or resume them. Approving and replying stay off until you allow them on the PC.")
                    Text("Addresses: ${l.hosts.joinToString(", ")} · port ${l.port}", fontSize = 12.sp, color = LocalTones.current.muted)
                    if (working) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Pairing…") }
                }
            },
            confirmButton = {
                Button(enabled = !working, onClick = {
                    working = true; error = null
                    scope.launch {
                        try {
                            val name = Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
                            val p = Api.pair(l, name, "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                            Repo.paired(p)
                            toast(ctx, "Paired with ${p.pc}")
                        } catch (e: Exception) {
                            error = e.message ?: "Pairing failed"
                        } finally { working = false; link = null }
                    }
                }) { Text("Pair") }
            },
            dismissButton = { TextButton(enabled = !working, onClick = { link = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row {
        Text("$n.", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(22.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
