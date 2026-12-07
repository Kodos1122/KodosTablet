package com.kodos.tablet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API keys are encrypted with a non-exportable Android Keystore AES-GCM key and stored only in app-private storage. */
object Secrets {
    const val OPENAI = "openai_key"
    const val ANTHROPIC = "anthropic_key"
    private const val ALIAS = "kodos_secret_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kodos_secrets", Context.MODE_PRIVATE)

    fun put(ctx: Context, name: String, value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(value.trim().toByteArray())
        prefs(ctx).edit().putString(name, Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)).apply()
    }

    fun get(ctx: Context, name: String): String? = try {
        val (iv, ct) = (prefs(ctx).getString(name, null) ?: return null).split(":")
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))) }
        String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
    } catch (_: Exception) { null }

    fun has(ctx: Context, name: String) = prefs(ctx).contains(name)
    fun remove(ctx: Context, name: String) { prefs(ctx).edit().remove(name).apply() }
}
