package io.github.mateotomas2.numinos.launcher

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the OpenRouter key encrypted with a key that never leaves Android's keystore. */
class SecretStore(private val prefs: SharedPreferences) {

    /** A key that got damaged can't encrypt anything ever again, so then it makes another. */
    @Throws(GeneralSecurityException::class)
    fun save(secret: String) = try {
        seal(secret)
    } catch (_: GeneralSecurityException) {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
        seal(secret)
    }

    private fun seal(secret: String) {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
        val sealed = cipher.iv + cipher.doFinal(secret.toByteArray())
        prefs.edit().putString("openrouter_key", Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    /** Null when there is none, or when the phone can no longer decrypt it and you have to connect again. */
    fun read(): String? {
        val sealed = Base64.decode(prefs.getString("openrouter_key", null) ?: return null, Base64.NO_WRAP)
        return try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, sealed, 0, IV_SIZE))
            String(cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE))
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    fun clear() = prefs.edit().remove("openrouter_key").apply()

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, purposes)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val ALIAS = "openrouter"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
