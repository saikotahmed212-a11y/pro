package com.example.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SecureCredentialVault(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val random = SecureRandom()

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        LogSanitizer.registerSensitiveValue(plainText)
        return runCatching {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "$PREFIX_V1:$ivB64:$ctB64"
        }.getOrElse {
            ""
        }
    }

    fun decrypt(payload: String): String {
        if (payload.isEmpty()) return ""
        if (!payload.startsWith("$PREFIX_V1:")) return ""
        return runCatching {
            val parts = payload.split(":", limit = 3)
            if (parts.size != 3) return ""
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val decoded = String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
            LogSanitizer.registerSensitiveValue(decoded)
            decoded
        }.getOrElse {
            ""
        }
    }

    fun putSecret(alias: String, plainText: String) {
        if (plainText.isEmpty()) {
            prefs.edit().remove(alias).apply()
            return
        }
        val encrypted = encrypt(plainText)
        if (encrypted.isNotEmpty()) {
            prefs.edit().putString(alias, encrypted).apply()
        }
    }

    fun getSecret(alias: String): String {
        val stored = prefs.getString(alias, null).orEmpty()
        return decrypt(stored)
    }

    fun clearAll() {
        prefs.edit().clear().apply()
        LogSanitizer.clearDynamicSecrets()
    }

    fun isKeystoreHardwareBacked(): Boolean {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            ks.containsAlias(KEY_ALIAS)
        }.getOrDefault(false)
    }

    private fun getOrCreateKey(): SecretKey {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
                ks.load(null)
                val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
                if (existing != null) return existing
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGen.init(spec)
                return keyGen.generateKey()
            }
        }
        val fallbackB64 = prefs.getString(FALLBACK_KEY_PREF, null)
        val raw = if (!fallbackB64.isNullOrEmpty()) {
            Base64.decode(fallbackB64, Base64.NO_WRAP)
        } else {
            ByteArray(32).also {
                random.nextBytes(it)
                prefs.edit().putString(FALLBACK_KEY_PREF, Base64.encodeToString(it, Base64.NO_WRAP)).apply()
            }
        }
        return SecretKeySpec(raw, "AES")
    }

    companion object {
        private const val PREFS_NAME = "autopilot_secure_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "autopilot_aes256_gcm_v7"
        private const val FALLBACK_KEY_PREF = "fallback_wrapped_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_V1 = "v1"
    }
}
