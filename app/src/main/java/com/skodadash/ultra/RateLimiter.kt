package com.skodadash.ultra

import android.content.Context

/**
 * Gleitendes Fenster: höchstens 20 Anfragen pro Stunde. Der Platz wird vor der Anfrage belegt, denn der
 * Server zählt auch fehlgeschlagene. Nur wenn die Anfrage ihn nie erreicht hat, wird er zurückgegeben.
 */
class RateLimiter(private val store: KeyValueStore, private val clock: () -> Long = System::currentTimeMillis) {

    /** Belegt einen Platz. Liefert dessen Zeitstempel oder null, wenn das Limit erreicht ist. */
    @Synchronized
    fun tryAcquire(): Long? {
        if (remaining() == 0) return null
        val now = clock()
        save(recent() + now)
        return now
    }

    @Synchronized
    fun release(slot: Long) = save(recent() - slot)

    /** Der Server meldet selbst ein erreichtes Limit (429). */
    @Synchronized
    fun blockFor(millis: Long) = store.putString(KEY_BLOCKED_UNTIL, (clock() + millis.coerceIn(0, WINDOW_MS)).toString())

    @Synchronized
    fun remaining(): Int = if (blockedUntil() > clock()) 0 else (MAX_REQUESTS_PER_HOUR - recent().size).coerceAtLeast(0)

    /** Zeitpunkt, ab dem wieder eine Anfrage möglich ist. */
    @Synchronized
    fun nextFreeAt(): Long {
        val times = recent()
        val windowFree = if (times.size >= MAX_REQUESTS_PER_HOUR) times.min() + WINDOW_MS else clock()
        return maxOf(windowFree, blockedUntil())
    }

    fun statusText(): String {
        val remaining = remaining()
        if (remaining > 0) return "$remaining von $MAX_REQUESTS_PER_HOUR Anfragen übrig"
        val minutes = (nextFreeAt() - clock() + 59_999) / 60_000
        return "Limit erreicht - Reset in $minutes Min"
    }

    private fun blockedUntil(): Long {
        val until = store.getString(KEY_BLOCKED_UNTIL)?.toLongOrNull() ?: 0
        // Weiter als ein Fenster in der Zukunft geht nur, wenn die Uhr verstellt wurde
        return if (until - clock() > WINDOW_MS) 0 else until
    }

    private fun recent(): List<Long> {
        val now = clock()
        return store.getString(KEY_REQUESTS).orEmpty().split(",").mapNotNull { it.toLongOrNull() }
            .filter { it in (now - WINDOW_MS + 1)..now }
    }

    private fun save(times: List<Long>) = store.putString(KEY_REQUESTS, times.joinToString(","))

    companion object {
        const val MAX_REQUESTS_PER_HOUR = 20
        const val WINDOW_MS = 60 * 60 * 1000L
        private const val KEY_REQUESTS = "requests"
        private const val KEY_BLOCKED_UNTIL = "blocked_until"

        @Volatile
        private var instance: RateLimiter? = null

        /** Eine gemeinsame Instanz, sonst schützt @Synchronized nicht vor gleichzeitigem Zählen. */
        fun get(context: Context): RateLimiter = instance ?: synchronized(this) {
            instance ?: RateLimiter(
                PrefsStore(context.applicationContext.getSharedPreferences("rate_limit", Context.MODE_PRIVATE))
            ).also { instance = it }
        }
    }
}
