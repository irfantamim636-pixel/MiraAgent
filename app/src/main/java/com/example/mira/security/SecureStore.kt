package com.example.mira.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * All secrets are encrypted with AES-256/GCM using a non-exportable key held in AndroidKeyStore.
 * Only the IV + ciphertext are written to disk, and the preference file is excluded from backups.
 */
object SecureStore {
    const val GEMINI = "gemini_key"
    const val GROQ = "groq_key"
    const val OPENROUTER = "openrouter_key"
    const val NVIDIA = "nvidia_key"
    const val METRICOOL_TOKEN = "metricool_token"
    const val METRICOOL_USER = "metricool_user"
    const val METRICOOL_BLOG = "metricool_blog"
    const val SUPABASE_URL = "supabase_url"
    const val SUPABASE_ANON = "supabase_anon"
    const val SUPABASE_SESSION = "supabase_session"
    const val CONNECTORS = "connectors"
    const val VOICEPRINT = "voiceprint"
    private const val PIN = "pin_hash"
    private const val ALIAS = "mira_master_key"

    private lateinit var ctx: Context
    private val sp get() = ctx.getSharedPreferences("mira_secure", Context.MODE_PRIVATE)

    /** Decrypted values are cached in memory only, so screens do not hit the Keystore on every redraw. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun init(context: Context) { ctx = context.applicationContext }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    @Volatile var lastError: String = ""
        private set

    @Synchronized
    fun put(name: String, value: String) {
        cache.remove(name)
        if (value.isEmpty()) {
            sp.edit().remove(name).commit()
            lastError = ""
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        cipher.updateAAD(name.toByteArray())
        val out = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val saved = sp.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).commit()
        if (!saved) {
            lastError = "Failed to save encrypted value to device storage"
            throw IllegalStateException(lastError)
        }
        cache[name] = value
        lastError = ""
    }

    @Synchronized
    fun get(name: String): String {
        cache[name]?.let { return it }
        val stored = sp.getString(name, null) ?: return ""
        return runCatching {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            cipher.updateAAD(name.toByteArray())
            String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        }.onSuccess { cache[name] = it; lastError = "" }.onFailure { lastError = it.message ?: "Decrypt failed" }.getOrDefault("")
    }

    fun has(name: String) = get(name).isNotEmpty()

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 60_000, 256)).encoded

    fun hasPin() = has(PIN)

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        put(PIN, Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(pbkdf2(pin, salt), Base64.NO_WRAP))
    }

    private var failures = 0
    private var lockedUntil = 0L

    /** Verifies the PIN; five wrong attempts lock further attempts for 60 seconds. */
    fun checkPin(pin: String): Boolean {
        if (System.currentTimeMillis() < lockedUntil) return false
        val parts = get(PIN).split(":")
        if (parts.size != 2) return false
        val ok = java.security.MessageDigest.isEqual(
            pbkdf2(pin, Base64.decode(parts[0], Base64.NO_WRAP)), Base64.decode(parts[1], Base64.NO_WRAP)
        )
        if (ok) failures = 0 else if (++failures >= 5) { failures = 0; lockedUntil = System.currentTimeMillis() + 60_000 }
        return ok
    }
}
