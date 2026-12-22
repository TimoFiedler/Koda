package com.skodadash.ultra

import org.json.JSONException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

data class HttpResponse(val code: Int, val body: String, val retryAfterSec: Long? = null)

fun interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String, apiKey: String): HttpResponse
}

/** Fehler mit einem Text, der direkt angezeigt werden kann. */
class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

class SkodaApi(private val limiter: RateLimiter, private val transport: HttpTransport = UrlConnectionTransport) {

    /** Blockiert bis zur Antwort, also nicht im Hauptthread aufrufen. */
    @Throws(ApiException::class)
    fun fetchVehicle(apiKey: String, vin: String): VehicleData {
        val slot = limiter.tryAcquire() ?: throw ApiException(limiter.statusText())
        val response = try {
            transport.get("$BASE_URL/${URLEncoder.encode(vin, "UTF-8")}", apiKey)
        } catch (e: IOException) {
            // Bei einer Zeitüberschreitung kann die Anfrage angekommen sein, der Platz bleibt dann belegt
            val neverSent = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException
            if (neverSent) limiter.release(slot)
            throw ApiException(if (neverSent) "Keine Verbindung zum Skoda-Server" else "Skoda-Server antwortet nicht", e)
        }
        if (response.code == 429) limiter.blockFor((response.retryAfterSec ?: DEFAULT_BLOCK_SEC) * 1000)
        if (response.code != 200) throw ApiException(errorText(response.code))
        return try {
            VehicleParser.parse(response.body)
        } catch (e: JSONException) {
            throw ApiException("Antwort vom Skoda-Server ist nicht lesbar", e)
        }
    }

    companion object {
        private const val BASE_URL = "https://public.api.connect.skoda-auto.cz/api/v1/vehicles"
        private const val DEFAULT_BLOCK_SEC = 10 * 60L

        fun errorText(code: Int): String = when (code) {
            401, 403 -> "API-Key ungültig oder abgelaufen ($code). In der MySkoda App neuen Key erstellen!"
            404 -> "Fahrzeug nicht gefunden (404). Bitte FIN prüfen."
            429 -> "Zu viele Anfragen (429). Max. ${RateLimiter.MAX_REQUESTS_PER_HOUR} pro Stunde, bitte warten."
            in 500..599 -> "Skoda-Server hat gerade ein Problem ($code). Später erneut versuchen."
            else -> "API Fehler $code"
        }
    }
}

object UrlConnectionTransport : HttpTransport {
    override fun get(url: String, apiKey: String): HttpResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("X-API-Key", apiKey)
            conn.setRequestProperty("Accept", "application/json")
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return HttpResponse(code, body, conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
        } finally {
            conn.disconnect()
        }
    }
}
