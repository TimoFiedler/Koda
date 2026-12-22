package com.skodadash.ultra

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.security.GeneralSecurityException

/**
 * Liest und schreibt vertrauliche Einstellungen verschlüsselt. Werte aus Version 6.2 liegen noch im
 * Klartext unter dem alten Namen und werden beim ersten Lesen umgewandelt.
 */
class SecretSettings(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
    private val logError: (String, Throwable) -> Unit = { _, _ -> }
) {
    private fun plainKey(name: String) = stringPreferencesKey(name)
    private fun encryptedKey(name: String) = stringPreferencesKey("${name}_encrypted")

    suspend fun read(name: String): String {
        val values = store.data.first()
        values[plainKey(name)]?.let { plain -> return migrate(name, plain) }
        val encrypted = values[encryptedKey(name)] ?: return ""
        return try {
            cipher.decrypt(encrypted)
        } catch (e: GeneralSecurityException) {
            // Der Schlüssel im Keystore ist weg, der Wert muss neu eingegeben werden
            logError("$name ist nicht mehr entschlüsselbar", e)
            ""
        }
    }

    /** @throws GeneralSecurityException wenn nicht verschlüsselt werden kann. Klartext wird nie geschrieben. */
    suspend fun write(name: String, value: String) {
        val encrypted = cipher.encrypt(value)
        store.edit {
            it[encryptedKey(name)] = encrypted
            it.remove(plainKey(name))
        }
    }

    suspend fun remove(name: String) {
        store.edit {
            it.remove(encryptedKey(name))
            it.remove(plainKey(name))
        }
    }

    private suspend fun migrate(name: String, plain: String): String {
        try {
            // Klartext erst entfernen, wenn der neue Wert nachweislich wieder lesbar ist
            val encrypted = cipher.encrypt(plain)
            if (cipher.decrypt(encrypted) != plain) throw GeneralSecurityException("Gegenprobe fehlgeschlagen")
            store.edit {
                // Hat inzwischen jemand einen neuen Wert gespeichert, gilt der
                if (it[plainKey(name)] == plain) {
                    it[encryptedKey(name)] = encrypted
                    it.remove(plainKey(name))
                }
            }
        } catch (e: GeneralSecurityException) {
            logError("$name konnte noch nicht verschlüsselt werden", e)
        }
        return plain
    }
}
