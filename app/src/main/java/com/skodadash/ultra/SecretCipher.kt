package com.skodadash.ultra

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    @Throws(GeneralSecurityException::class)
    fun encrypt(plain: String): String

    @Throws(GeneralSecurityException::class)
    fun decrypt(encrypted: String): String
}

/**
 * AES-GCM mit einem Schlüssel aus dem Android Keystore. Der Schlüssel verlässt das Gerät nie, eine
 * Kopie der Einstellungsdatei ist deshalb wertlos.
 */
object KeystoreCipher : SecretCipher {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "skodadash_settings"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    override fun encrypt(plain: String): String = guarded {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    override fun decrypt(encrypted: String): String = guarded {
        val bytes = try {
            Base64.decode(encrypted, Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Kein gültiges Base64", e)
        }
        if (bytes.size <= IV_BYTES) throw GeneralSecurityException("Daten zu kurz")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    }

    /** Defekte Keystores melden sich je nach Hersteller mit ganz anderen Ausnahmen. */
    private inline fun guarded(block: () -> String): String = try {
        block()
    } catch (e: ProviderException) {
        throw GeneralSecurityException("Keystore-Fehler", e)
    } catch (e: IOException) {
        throw GeneralSecurityException("Keystore nicht lesbar", e)
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }
}
