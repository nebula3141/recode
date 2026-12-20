package io.github.nebula3141.recode

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// The paired PC: where to reach it, which key it must present, and this phone's key for it.
@Serializable
data class Pairing(
    val pc: String,
    val hosts: List<String>,
    val port: Int,
    val pin: String,      // SHA-256 of the PC certificate's public key, base64
    val deviceId: String,
    val token: String,    // this phone's secret; the PC only stores its hash
    val lastHost: String? = null,
) {
    val bearer get() = "$deviceId.$token"
}

// Pairing details are encrypted with an AES-256-GCM key that lives in the Android Keystore
// (hardware-backed where the phone has it) and can't be exported. The app excludes its data
// from backups and device transfer, so the PC key never leaves this phone.
object SecureStore {
    private const val ALIAS = "recode-pairing"
    private const val PREFS = "secure"
    private const val KEY = "pairing"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    fun load(ctx: Context): Pairing? {
        val blob = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return try {
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            JsonCfg.decodeFromString(Pairing.serializer(), String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8))
        } catch (_: Exception) {
            null // key gone (e.g. lock screen removed on some phones): pair again
        }
    }

    fun save(ctx: Context, p: Pairing) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(JsonCfg.encodeToString(Pairing.serializer(), p).toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, blob).commit()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (_: Exception) { }
    }
}

// Plain preferences: nothing secret.
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    var notify: Boolean
        get() = p.getBoolean("notify", false)
        set(v) { p.edit().putBoolean("notify", v).apply() }
    var notifyFinished: Boolean
        get() = p.getBoolean("notifyFinished", true)
        set(v) { p.edit().putBoolean("notifyFinished", v).apply() }
    var appLock: Boolean
        get() = p.getBoolean("appLock", true)
        set(v) { p.edit().putBoolean("appLock", v).apply() }
    var secureScreen: Boolean
        get() = p.getBoolean("secureScreen", false)
        set(v) { p.edit().putBoolean("secureScreen", v).apply() }
    var openInClaudeAfterLaunch: Boolean
        get() = p.getBoolean("openClaude", true)
        set(v) { p.edit().putBoolean("openClaude", v).apply() }
}
