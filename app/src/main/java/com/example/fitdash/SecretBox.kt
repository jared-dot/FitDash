package com.example.fitdash

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keys for food databases, encrypted with a key that never leaves this phone's Android Keystore, in a file that backups skip. This does what
 * EncryptedSharedPreferences did before Google deprecated it. If the phone loses its keystore, a value reads as blank and can be typed again.
 */
object SecretBox {
    private const val NAME = "fitdash_secrets"
    private val known = HashMap<String, String>()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    @Synchronized fun get(c: Context, name: String): String = known.getOrPut(name) {
        val saved = secrets(c).getString("box_$name", null) ?: return@getOrPut ""
        runCatching {
            val (iv, data) = saved.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
            String(Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)); doFinal(data) })
        }.getOrDefault("")
    }

    /** False when the phone couldn't encrypt it. It's never stored in the clear. */
    @Synchronized fun put(c: Context, name: String, value: String): Boolean {
        val text = value.trim()
        known[name] = text
        if (text.isEmpty()) { secrets(c).edit().remove("box_$name").apply(); return true }
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val data = cipher.doFinal(text.toByteArray())
            secrets(c).edit().putString("box_$name", Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        }.isSuccess
    }
}
