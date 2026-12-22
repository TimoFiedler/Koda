package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Test

class ScoreTest {
    @Test
    fun `ruhige Fahrt`() {
        val calm = trip(distanceMeters = 10_000.0, durationSec = 600, maxSpeedKmh = 90.0, avgSpeedKmh = 60.0, maxG = 0.2, pointCount = 100)
        // 10 km * 12 + 10 Min * 1,5 + Tempo 8 + Schnitt 12 + ohne Bremsen 60 + flüssig 25
        assertEquals(120 + 15 + 8 + 12 + 60 + 25, calm.calculateSportScore())
        assertEquals(100, calm.calculateEcoScore())
        assertEquals(100, calm.calculateEfficiencyScore())
        assertEquals("Sehr sanft", calm.getDrivingStyle())
    }

    @Test
    fun `sportliche Fahrt`() {
        val events = List(3) { event("HARD_BRAKE") } + event("SHARP_CORNER") + event("ACCEL") + event("SPEED")
        val sporty = trip(
            distanceMeters = 1_000.0, durationSec = 60, maxSpeedKmh = 181.0, avgSpeedKmh = 121.0, maxG = 1.1,
            maxAccel = 4.5, maxBrake = 4.5, isAuto = true, events = events
        )
        assertEquals(12 + 1 + 90 + 60 + 70 + 35 + 20 - 9 + 8 + 12 + 6 + 4 + 8, sporty.calculateSportScore())
        assertEquals(100 - 25 - 20 - 5, sporty.copy(maxBrake = 2.5, maxSpeedKmh = 100.0, avgSpeedKmh = 80.0).calculateEcoScore())
        assertEquals("Sehr sportlich", sporty.getDrivingStyle())
    }

    @Test
    fun `Punktzahlen bleiben in ihren Grenzen`() {
        val worst = trip(distanceMeters = 0.0, durationSec = 0, maxSpeedKmh = 0.0, avgSpeedKmh = 0.0, events = List(30) { event("HARD_BRAKE") })
        assertEquals(0, worst.calculateSportScore())
        val harsh = trip(maxG = 2.0, maxAccel = 9.0, maxBrake = 9.0, maxSpeedKmh = 250.0, avgSpeedKmh = 150.0, events = List(30) { event("BRAKE") })
        assertEquals(0, harsh.calculateEcoScore())
    }

    @Test
    fun `withScores füllt alle Felder`() {
        val scored = trip(pointCount = 100).withScores()
        assertEquals(scored.calculateSportScore(), scored.score)
        assertEquals(scored.score, scored.sportScore)
        assertEquals(100, scored.ecoScore)
        assertEquals("Geuebt", scored.getLevel())
    }

    @Test
    fun `Erfolge zählen Fahrten und Strecke`() {
        val achievements = AchievementsHelper.getAchievements(List(10) { trip(id = it.toLong(), distanceMeters = 10_000.0) }).associateBy { it.id }
        assertEquals(true, achievements.getValue("explorer_10").unlocked)
        assertEquals(true, achievements.getValue("distance_100").unlocked)
        assertEquals(false, achievements.getValue("distance_500").unlocked)
    }
}
