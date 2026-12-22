package io.github.nebula3141.recode

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

// The key that says "yes" for this phone, one per paired PC. It lives in the Android Keystore,
// can't be exported, and works for one signature right after a fingerprint, face or screen
// lock. The PC runs an approved command only with a signature over exactly what was shown,
// so the phone's access key alone, even if copied, can't approve anything.
object ApproveKey {
    private fun alias(deviceId: String) = "recode-approve-$deviceId"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun hasScreenLock(ctx: Context) = ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure

    // The public key (SPKI, DER), or null when there is no key for this PC.
    fun publicKey(deviceId: String): ByteArray? = try { store().getCertificate(alias(deviceId))?.publicKey?.encoded } catch (_: Exception) { null }

    fun fingerprint(spki: ByteArray) = hex(spki)

    fun create(deviceId: String): ByteArray {
        val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        gen.initialize(
            KeyGenParameterSpec.Builder(alias(deviceId), KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                .build()
        )
        return gen.generateKeyPair().public.encoded
    }

    // Unusable until BiometricPrompt unlocks it.
    fun signature(deviceId: String): Signature {
        val key = store().getKey(alias(deviceId), null) as? PrivateKey ?: throw IllegalStateException("This phone's approval key is gone. Unpair and pair again.")
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    fun delete(deviceId: String) { try { store().deleteEntry(alias(deviceId)) } catch (_: Exception) { } }

    // Must match signedText() in lib/remote.js.
    fun text(id: String, digest: String, decision: String, answers: String?) = "recode-approve-v1\n$id\n$digest\n$decision\n${hex((answers ?: "").toByteArray(Charsets.UTF_8))}"

    fun sign(s: Signature, text: String): String { s.update(text.toByteArray(Charsets.UTF_8)); return Base64.encodeToString(s.sign(), Base64.NO_WRAP) }

    private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
