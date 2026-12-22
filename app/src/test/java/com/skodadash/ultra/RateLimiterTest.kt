package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RateLimiterTest {
    private var now = 1_700_000_000_000L
    private val store = MapStore()
    private val limiter = RateLimiter(store) { now }

    @Test
    fun `nach 20 Anfragen ist Schluss, nach einer Stunde geht es weiter`() {
        repeat(20) {
            assertNotNull(limiter.tryAcquire())
            now += 60_000
        }
        assertEquals(0, limiter.remaining())
        assertNull(limiter.tryAcquire())
        assertEquals("Limit erreicht - Reset in 40 Min", limiter.statusText())

        now += 40 * 60_000
        assertEquals(1, limiter.remaining())
        assertNotNull(limiter.tryAcquire())
        assertNull(limiter.tryAcquire())
    }

    @Test
    fun `Zähler überlebt einen Neustart und liest das alte Format`() {
        limiter.tryAcquire()
        assertEquals(19, RateLimiter(store) { now }.remaining())
        val old = MapStore("requests" to "${now - 1000},${now - 2000},${now - RateLimiter.WINDOW_MS}")
        assertEquals(18, RateLimiter(old) { now }.remaining())
    }

    @Test
    fun `zurückgegebener Platz ist wieder frei`() {
        val slot = limiter.tryAcquire()!!
        limiter.tryAcquire()
        limiter.release(slot)
        assertEquals(19, limiter.remaining())
    }

    @Test
    fun `Sperre durch den Server`() {
        limiter.blockFor(120_000)
        assertNull(limiter.tryAcquire())
        assertEquals("Limit erreicht - Reset in 2 Min", limiter.statusText())
        now += 120_000
        assertEquals(20, limiter.remaining())
    }

    @Test
    fun `zurückgestellte Uhr sperrt nicht dauerhaft`() {
        repeat(20) { limiter.tryAcquire() }
        now -= 24 * 3_600_000L
        assertEquals(20, limiter.remaining())
    }
}
