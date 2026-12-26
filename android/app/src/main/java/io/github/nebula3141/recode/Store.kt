package io.github.nebula3141.recode

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// One paired PC: where to reach it, which key it must present, and this phone's key for it.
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

// Every PC this phone is paired with, and the one being shown.
@Serializable
data class Vault(val pairings: List<Pairing> = emptyList(), val active: String? = null) {
    val current get() = pairings.firstOrNull { it.deviceId == active } ?: pairings.firstOrNull()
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

    fun load(ctx: Context): Vault {
        val blob = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return Vault()
        return try {
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            parseVault(String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8))
        } catch (_: Exception) {
            Vault() // key gone (e.g. lock screen removed on some phones): pair again
        }
    }

    // Up to 1.0.0-rc.4 a single pairing was stored on its own.
    fun parseVault(json: String): Vault {
        val o = JsonCfg.parseToJsonElement(json).jsonObject
        if ("pairings" in o) return JsonCfg.decodeFromJsonElement(Vault.serializer(), o)
        val p = JsonCfg.decodeFromJsonElement(Pairing.serializer(), o)
        return Vault(listOf(p), p.deviceId)
    }

    fun save(ctx: Context, v: Vault) {
        if (v.pairings.isEmpty()) { clear(ctx); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(JsonCfg.encodeToString(Vault.serializer(), v).toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, blob).commit()
    }

    private fun clear(ctx: Context) {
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
    // Session titles on the home-screen widget: off, since anyone holding the phone can read it.
    var widgetTitles: Boolean
        get() = p.getBoolean("widgetTitles", false)
        set(v) { p.edit().putBoolean("widgetTitles", v).apply() }
    var checkUpdates: Boolean
        get() = p.getBoolean("checkUpdates", true)
        set(v) { p.edit().putBoolean("checkUpdates", v).apply() }
    // Install new versions without being asked, while ReCode isn't being used.
    var autoUpdate: Boolean
        get() = p.getBoolean("autoUpdate", true)
        set(v) { p.edit().putBoolean("autoUpdate", v).apply() }
    // The card on the home screen that offers automatic updates was dismissed.
    var autoUpdateAsked: Boolean
        get() = p.getBoolean("autoUpdateAsked", false)
        set(v) { p.edit().putBoolean("autoUpdateAsked", v).apply() }
    // Versions already announced, being installed, and that Android wants a tap for.
    var updateTold: String
        get() = p.getString("updateTold", "") ?: ""
        set(v) { p.edit().putString("updateTold", v).apply() }
    var updatingTo: String
        get() = p.getString("updatingTo", "") ?: ""
        set(v) { p.edit().putString("updatingTo", v).commit() } // the install ends this process
    var updateNeedsTap: String
        get() = p.getString("updateNeedsTap", "") ?: ""
        set(v) { p.edit().putString("updateNeedsTap", v).apply() }
    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) { p.edit().putLong("lastUpdateCheck", v).apply() }
    // Tell me when a day's estimated cost passes this many dollars; 0 = off.
    var costAlert: Int
        get() = p.getInt("costAlert", 0)
        set(v) { p.edit().putInt("costAlert", v).apply() }
    var costAlerted: String
        get() = p.getString("costAlerted", "") ?: ""
        set(v) { p.edit().putString("costAlerted", v).apply() }
    var replyMode: String
        get() = p.getString("replyMode", "default") ?: "default"
        set(v) { p.edit().putString("replyMode", v).apply() }
    // What the widget and tile show while there is no connection.
    var glance: String
        get() = p.getString("glance", "") ?: ""
        set(v) { p.edit().putString("glance", v).apply() }
}
