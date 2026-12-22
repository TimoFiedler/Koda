package com.skodadash.ultra

import java.util.*

object StatsHelper {

    fun getDrivingBehavior(trip: TripData): Map<String, String> {
        val brakeCount = trip.events.count { it.type.contains("BRAKE") }
        val accelCount = trip.events.count { it.type.contains("ACCEL") }
        val cornerCount = trip.events.count { it.type.contains("CORNER") }
        val distanceKm = trip.distanceMeters / 1000.0

        val brakesPerKm = if (distanceKm > 0) brakeCount / distanceKm else 0.0
        val accelsPerKm = if (distanceKm > 0) accelCount / distanceKm else 0.0

        return mapOf(
            "Bremsen" to when {
                brakesPerKm == 0.0 -> "keine"
                brakesPerKm < 0.5 -> "Sehr gut, ${TripFormat.decimal(brakesPerKm, 1)} pro km"
                brakesPerKm < 1.5 -> "Gut, ${TripFormat.decimal(brakesPerKm, 1)} pro km"
                brakesPerKm < 3.0 -> "Normal, ${TripFormat.decimal(brakesPerKm, 1)} pro km"
                else -> "Häufig, ${TripFormat.decimal(brakesPerKm, 1)} pro km"
            },
            "Beschleunigung" to when {
                accelsPerKm < 0.5 -> "Sanft, ${TripFormat.decimal(accelsPerKm, 1)} pro km"
                accelsPerKm < 1.5 -> "Dynamisch, ${TripFormat.decimal(accelsPerKm, 1)} pro km"
                accelsPerKm < 3.0 -> "Sportlich, ${TripFormat.decimal(accelsPerKm, 1)} pro km"
                else -> "Sehr sportlich, ${TripFormat.decimal(accelsPerKm, 1)} pro km"
            },
            "Kurven" to when {
                cornerCount == 0 -> "Gerade Strecke"
                cornerCount < 5 -> "Wenig Kurven, $cornerCount"
                cornerCount < 15 -> "Kurvig, $cornerCount"
                else -> "Sehr kurvig, $cornerCount"
            },
            "G-Kraft" to when {
                trip.maxG < 0.4 -> "Sehr sanft, ${TripFormat.decimal(trip.maxG, 2)} G"
                trip.maxG < 0.7 -> "Normal, ${TripFormat.decimal(trip.maxG, 2)} G"
                trip.maxG < 1.0 -> "Dynamisch, ${TripFormat.decimal(trip.maxG, 2)} G"
                else -> "Extrem, ${TripFormat.decimal(trip.maxG, 2)} G"
            }
        )
    }

    fun suggestTripName(trip: TripData): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = trip.startTime }
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)

        val time = when {
            dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY -> "Wochenendfahrt"
            hour in 5..9 -> "Morgenfahrt"
            hour in 10..11 -> "Vormittagsfahrt"
            hour in 12..13 -> "Mittagsfahrt"
            hour in 14..17 -> "Nachmittagsfahrt"
            hour in 18..20 -> "Abendfahrt"
            else -> "Nachtfahrt"
        }
        val km = trip.distanceMeters / 1000.0
        val length = when {
            km < 5 -> "Kurzstrecke"
            km < 20 -> "Stadt"
            km < 50 -> "Überland"
            km < 150 -> "Langstrecke"
            else -> "Roadtrip"
        }
        return "$time, $length"
    }
}
