package com.skodadash.ultra

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Kein echter Netzwerkzugriff: Die Antworten kommen aus einem Ersatz für die Verbindung. */
class SkodaApiTest {
    private var now = 1_700_000_000_000L
    private val limiter = RateLimiter(MapStore()) { now }
    private val okBody = """{"vehicle":{"name":"Test","odometer":{"mileageInKm":10}}}"""

    private fun api(answer: () -> HttpResponse) = SkodaApi(limiter) { _, _ -> answer() }
    private fun failure(answer: () -> HttpResponse) =
        assertThrows(ApiException::class.java) { api(answer).fetchVehicle("test-key", "TESTVIN") }

    @Test
    fun `Schlüssel und FIN landen in der Anfrage`() {
        var request = ""
        val data = SkodaApi(limiter) { url, key -> request = "$key $url"; HttpResponse(200, okBody) }.fetchVehicle("test-key", "TEST/VIN")
        assertEquals("Test", data.name)
        assertEquals("test-key https://public.api.connect.skoda-auto.cz/api/v1/vehicles/TEST%2FVIN", request)
    }

    @Test
    fun `auch fehlgeschlagene Anfragen zählen`() {
        failure { HttpResponse(500, "") }
        failure { HttpResponse(401, "") }
        failure { throw SocketTimeoutException() }
        failure { HttpResponse(200, "kein json") }
        assertEquals(16, limiter.remaining())
    }

    @Test
    fun `ohne Netz wird kein Platz verbraucht`() {
        assertEquals("Keine Verbindung zum Skoda-Server", failure { throw UnknownHostException() }.message)
        assertEquals(20, limiter.remaining())
    }

    @Test
    fun `Fehlercodes haben eigene Texte und verraten nichts aus der Antwort`() {
        assertTrue("API-Key" in failure { HttpResponse(401, "geheim") }.message!!)
        assertTrue("API-Key" in failure { HttpResponse(403, "geheim") }.message!!)
        assertTrue("FIN" in failure { HttpResponse(404, "geheim") }.message!!)
        assertTrue("Server" in failure { HttpResponse(503, "geheim") }.message!!)
        val other = failure { HttpResponse(418, "geheim") }.message!!
        assertEquals("API Fehler 418", other)
    }

    @Test
    fun `429 sperrt bis zum genannten Zeitpunkt`() {
        failure { HttpResponse(429, "", retryAfterSec = 1800) }
        var called = false
        val blocked = failure { called = true; HttpResponse(200, okBody) }
        assertFalse("Während der Sperre darf keine Anfrage rausgehen", called)
        assertEquals("Limit erreicht - Reset in 30 Min", blocked.message)
        now += 1_800_000
        assertNotNull(api { HttpResponse(200, okBody) }.fetchVehicle("k", "v"))
    }

    private var fetches = 0
    private val cache = VehicleCache(MapStore())
    private fun repository(answer: () -> VehicleData = { VehicleData("Test", rangeKm = 100.0) }) =
        VehicleRepository(cache, { now }, Dispatchers.Unconfined) { fetches++; answer() }

    @Test
    fun `Dashboard öffnen ruft nur bei alten Daten ab`() = runTest {
        repeat(10) { repository().refresh(force = false) }
        assertEquals(1, fetches)
        now += VehicleRepository.MAX_AGE_MS
        repository().refresh(force = false)
        assertEquals(2, fetches)
    }

    @Test
    fun `Aktualisieren von Hand ruft immer ab`() = runTest {
        repeat(3) { repository().refresh(force = true) }
        assertEquals(3, fetches)
    }

    @Test
    fun `nach einem Fehler wird nicht bei jedem Öffnen neu versucht`() = runTest {
        val failing = repository { throw ApiException("weg", IOException()) }
        runCatching { failing.refresh(force = false) }
        assertNull(failing.refresh(force = false))
        assertEquals(1, fetches)
        now += VehicleRepository.RETRY_PAUSE_MS
        runCatching { failing.refresh(force = false) }
        assertEquals(2, fetches)
    }

    @Test
    fun `Fehler lässt die letzten Daten stehen`() = runTest {
        repository().refresh(force = true)
        runCatching { repository { throw ApiException("weg") }.refresh(force = true) }
        assertEquals(100.0, repository().cached()!!.data.rangeKm!!, 0.0)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `Drehen während des Abrufs verliert die Antwort nicht`() = runTest {
        val answer = CompletableDeferred<VehicleData>()
        val repository = VehicleRepository(cache, { now }, Dispatchers.Unconfined) { answer.await() }
        val oldScreen = launch { repository.refresh(force = false) }
        testScheduler.runCurrent()
        assertTrue(repository.isBusy)
        oldScreen.cancel()
        answer.complete(VehicleData("Test", rangeKm = 77.0))
        oldScreen.join()
        assertEquals(77.0, repository.cached()!!.data.rangeKm!!, 0.0)
    }
}
