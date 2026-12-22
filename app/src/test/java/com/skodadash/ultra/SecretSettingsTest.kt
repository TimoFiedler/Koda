package com.skodadash.ultra

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException

@OptIn(ExperimentalCoroutinesApi::class)
class SecretSettingsTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** Ersatz für den Keystore, der nur auf einem Gerät existiert. */
    private class FakeCipher : SecretCipher {
        var broken = false
        override fun encrypt(plain: String): String = if (broken) throw GeneralSecurityException() else "x" + plain.reversed()
        override fun decrypt(encrypted: String): String = if (broken) throw GeneralSecurityException() else encrypted.drop(1).reversed()
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val storeJob = Job()
    private val file by lazy { File(temp.root, "settings.preferences_pb") }
    private val store by lazy { PreferenceDataStoreFactory.create(scope = CoroutineScope(dispatcher + storeJob)) { file } }
    private val cipher = FakeCipher()
    private val secrets by lazy { SecretSettings(store, cipher) }
    private val plain = stringPreferencesKey("api_key")

    @After
    fun close() = storeJob.cancel()

    private fun fileText() = file.readBytes().decodeToString()

    @Test
    fun `Wert wird verschlüsselt gespeichert`() = scope.runTest {
        secrets.write("api_key", "test-schluessel")
        assertEquals("test-schluessel", secrets.read("api_key"))
        assertFalse("test-schluessel" in fileText())
    }

    @Test
    fun `Klartext aus Version 6_2 wird übernommen und entfernt`() = scope.runTest {
        val other = stringPreferencesKey("car_model")
        store.edit { it[plain] = "test-schluessel"; it[other] = "SCALA" }
        assertTrue("test-schluessel" in fileText())

        assertEquals("test-schluessel", secrets.read("api_key"))

        assertFalse("Klartext darf nicht liegen bleiben", "test-schluessel" in fileText())
        assertEquals("test-schluessel", secrets.read("api_key"))
        assertEquals("Andere Einstellungen bleiben", "SCALA", store.data.first()[other])
    }

    @Test
    fun `scheitert die Verschlüsselung, geht der alte Wert nicht verloren`() = scope.runTest {
        store.edit { it[plain] = "test-schluessel" }
        cipher.broken = true
        assertEquals("test-schluessel", secrets.read("api_key"))
        cipher.broken = false
        assertEquals("test-schluessel", secrets.read("api_key"))
        assertNull(store.data.first()[plain])
    }

    @Test
    fun `neuer Wert wird nie als Klartext geschrieben`() = scope.runTest {
        cipher.broken = true
        assertTrue(runCatching { secrets.write("api_key", "neu-geheim") }.exceptionOrNull() is GeneralSecurityException)
        assertFalse(file.exists() && "neu-geheim" in fileText())
    }

    @Test
    fun `verlorener Schlüssel führt zur Neuanmeldung statt zum Absturz`() = scope.runTest {
        secrets.write("api_key", "abc")
        cipher.broken = true
        assertEquals("", secrets.read("api_key"))
    }
}
