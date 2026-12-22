package com.skodadash.ultra

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Entscheidet, ob ein Abruf nötig ist oder der Zwischenspeicher reicht. */
class VehicleRepository(
    private val cache: VehicleCache,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val fetch: suspend () -> VehicleData
) {
    private val mutex = Mutex()

    fun cached(): VehicleSnapshot? = cache.load()

    /**
     * Automatischer Abruf nur, wenn die Daten älter als 15 Minuten sind und der letzte Versuch nicht
     * gerade erst fehlgeschlagen ist. [force] ist das Aktualisieren von Hand.
     */
    fun needsRefresh(force: Boolean): Boolean {
        if (force) return true
        val now = clock()
        fun olderThan(time: Long, age: Long) = now - time >= age || time > now
        return olderThan(cache.load()?.fetchedAt ?: 0, MAX_AGE_MS) && olderThan(cache.lastAttemptAt, RETRY_PAUSE_MS)
    }

    /** @return neue Daten oder null, wenn kein Abruf nötig war */
    @Throws(ApiException::class)
    suspend fun refresh(force: Boolean): VehicleSnapshot? = mutex.withLock {
        if (!needsRefresh(force)) return null
        cache.lastAttemptAt = clock()
        val data = withContext(dispatcher) { fetch() }
        VehicleSnapshot(data, clock()).also(cache::save)
    }

    companion object {
        const val MAX_AGE_MS = 15 * 60_000L
        const val RETRY_PAUSE_MS = 5 * 60_000L
    }
}
