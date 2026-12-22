package com.skodadash.ultra

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

    /** Ein Abruf läuft gerade, eventuell noch von der Ansicht vor dem Drehen. */
    val isBusy: Boolean get() = mutex.isLocked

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
        // Wer die Ansicht verlässt oder das Handy dreht, soll die schon gezählte Anfrage nicht verlieren
        withContext(NonCancellable + dispatcher) {
            VehicleSnapshot(fetch(), clock()).also(cache::save)
        }
    }

    companion object {
        const val MAX_AGE_MS = 15 * 60_000L
        const val RETRY_PAUSE_MS = 5 * 60_000L

        /** Tests setzen hier einen Ersatz ein, damit nie eine echte Anfrage rausgeht. */
        @androidx.annotation.VisibleForTesting
        var transport: HttpTransport = UrlConnectionTransport

        @Volatile
        private var instance: VehicleRepository? = null

        fun get(context: Context): VehicleRepository = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: VehicleRepository(VehicleCache.get(app)) {
                val settings = SettingsRepository(app)
                SkodaApi(RateLimiter.get(app), transport).fetchVehicle(settings.getApiKey(), settings.getVin())
            }.also { instance = it }
        }
    }
}
