package io.github.nebula3141.recode

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import io.github.nebula3141.recode.ui.AppRoot
import io.github.nebula3141.recode.ui.ReCodeTheme
import io.github.nebula3141.recode.ui.toast
import kotlinx.coroutines.launch

// Where a notification, the widget or the tile wants to go.
data class OpenTarget(val session: String?, val approval: String?, val screen: String?)

class MainActivity : FragmentActivity() {
    // Locked on start and after 2 minutes away, when App lock is on and the phone has a lock screen.
    var locked by mutableStateOf(false)
        private set
    var open by mutableStateOf<OpenTarget?>(null)
    var shared by mutableStateOf<SharedIn?>(null)
    private var stoppedAt = 0L
    private var prompting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applySecureScreen()
        locked = lockAvailable() && Repo.prefs.appLock
        if (savedInstanceState == null) take(intent)
        setContent { ReCodeTheme { AppRoot(this) } }
    }

    // The theme can change while ReCode is open; the system bar icons have to follow.
    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); enableEdgeToEdge() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(i: Intent) {
        val s = i.getStringExtra(Notifier.EXTRA_SESSION); val a = i.getStringExtra(Notifier.EXTRA_APPROVAL); val w = i.getStringExtra(Notifier.EXTRA_SCREEN)
        if (s != null || a != null || w != null) open = OpenTarget(s, a, w)
        if (i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE) takeShared(i)
    }

    // Shared text and pictures are only read here. Nothing is sent until the user picks a
    // session and taps Send.
    @Suppress("DEPRECATION")
    private fun takeShared(i: Intent) {
        val text = listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { sub -> i.getStringExtra(Intent.EXTRA_TEXT)?.contains(sub) != true }, i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()).joinToString("\n").trim().take(18_000)
        val all = if (i.action == Intent.ACTION_SEND_MULTIPLE) i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty() else listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        // Only content other apps offer, never a path into this app's own files.
        val uris = all.filter { it.scheme == "content" }
        lifecycleScope.launch {
            val images = uris.take(Images.MAX).mapNotNull { Images.load(this@MainActivity, it) }
            if (uris.size > Images.MAX) toast(this@MainActivity, "Only the first ${Images.MAX} pictures are used")
            if (uris.isNotEmpty() && images.isEmpty()) toast(this@MainActivity, "Couldn't read that picture")
            if (text.isNotEmpty() || images.isNotEmpty()) shared = SharedIn(text, images)
        }
    }

    override fun onStart() {
        super.onStart()
        if (stoppedAt > 0 && SystemClock.elapsedRealtime() - stoppedAt > 2 * 60_000 && Repo.prefs.appLock && lockAvailable()) locked = true
        Repo.acquire()
        Updater.onScreen = true
        Notifier.opened(this)
        Repo.checkApprover()
        WatchService.sync(this)
        Updater.checkSometimes(this); UpdateJob.sync(this)
    }

    override fun onResume() {
        super.onResume()
        if (locked) unlock()
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = SystemClock.elapsedRealtime()
        Repo.release()
        Updater.onScreen = false; Updater.leftAt = stoppedAt
    }

    fun applySecureScreen() {
        // Keeps transcripts out of screenshots and the recent-apps preview.
        if (Repo.prefs.secureScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    // While a request is on screen, other apps can't draw over it.
    fun hideOverlays(on: Boolean) { if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(on) }

    fun lockAvailable(): Boolean =
        BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    fun unlock() {
        if (prompting) return
        if (!lockAvailable()) { locked = false; return }
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; locked = false }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
            override fun onAuthenticationFailed() {}
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock ReCode")
                .setSubtitle("ReCode can start Claude Code sessions on your PC")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build()
        )
    }

    // Signs one approval. The key only works inside this prompt, for this one signature.
    fun signApproval(title: String, detail: String, text: String, onSigned: (String) -> Unit, onError: (String) -> Unit) {
        val id = Repo.pairing.value?.deviceId ?: return onError("Not paired")
        val sig = try { ApproveKey.signature(id) } catch (e: Exception) { return onError("This phone's approval key can't be used: ${e.message ?: "unknown error"}. Unpair in Settings and pair again.") }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val s = result.cryptoObject?.signature ?: return onError("The phone didn't unlock the approval key")
                val out = try { ApproveKey.sign(s, text) } catch (e: Exception) { return onError(e.message ?: "Couldn't sign the approval") }
                onSigned(out)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(if (errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_CANCELED) "" else errString.toString())
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle(detail.take(120)).setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build(),
            BiometricPrompt.CryptoObject(sig),
        )
    }
}
