package dev.marionette.ui.home

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

data class Place(val latitude: Double, val longitude: Double) {
    fun fits(offsetMillis: Int): Boolean {
        val gap = abs(longitude - offsetMillis / 3_600_000.0 * DEGREES_PER_HOUR) % 360
        return minOf(gap, 360 - gap) <= MAX_ZONE_HOURS * DEGREES_PER_HOUR
    }

    companion object {
        private const val DEFAULT_LATITUDE = 40.0
        private const val DEGREES_PER_HOUR = 15
        private const val MAX_ZONE_HOURS = 3.5

        fun guess(offsetMillis: Int) = Place(DEFAULT_LATITUDE, offsetMillis / 3_600_000.0 * DEGREES_PER_HOUR)
    }
}

data class SkyBody(val progress: Float, val height: Float, val presence: Float)

data class Sky(val sun: SkyBody?, val moon: SkyBody?, val moonPhase: Float, val southern: Boolean)

object SkyClock {
    private const val DAY_MILLIS = 86_400_000.0
    private const val EPOCH_JULIAN = 2440587.5
    private const val J2000 = 2451545.0
    private const val NEW_MOON_JULIAN = 2451550.09766
    private const val LUNAR_MONTH = 29.530588853
    private const val HORIZON = -0.833
    private const val TWILIGHT_DAYS = 0.5 / 24

    class SunTimes(val noon: Double, val halfDay: Double)

    fun at(millis: Long, place: Place): Sky {
        val now = millis / DAY_MILLIS + EPOCH_JULIAN
        val sun = sunTimes(now, place)
        val dayStart = sun.noon - sun.halfDay
        val dayEnd = sun.noon + sun.halfDay
        val day = body(now, dayStart, dayEnd, sun.halfDay > 0, 0.2f)
        val night = if (now < sun.noon) body(now, dayEnd - 1, dayStart, sun.halfDay < 0.5, 0.25f) else body(now, dayEnd, dayStart + 1, sun.halfDay < 0.5, 0.25f)
        return Sky(day, night, moonPhase(millis), place.latitude < 0)
    }

    fun moonPhase(millis: Long): Float {
        val cycles = (millis / DAY_MILLIS + EPOCH_JULIAN - NEW_MOON_JULIAN) / LUNAR_MONTH
        return (cycles - floor(cycles)).toFloat()
    }

    internal fun sunTimes(julian: Double, place: Place): SunTimes {
        val cycle = Math.round(julian - J2000 - 0.0009 + place.longitude / 360).toDouble()
        val meanNoon = cycle + 0.0009 - place.longitude / 360
        val anomaly = radians(357.5291 + 0.98560028 * meanNoon)
        val center = 1.9148 * sin(anomaly) + 0.02 * sin(2 * anomaly) + 0.0003 * sin(3 * anomaly)
        val ecliptic = anomaly + radians(center + 180 + 102.9372)
        val noon = J2000 + meanNoon + 0.0053 * sin(anomaly) - 0.0069 * sin(2 * ecliptic)
        val declination = asin(sin(ecliptic) * sin(radians(23.4397)))
        val latitude = radians(place.latitude.coerceIn(-89.0, 89.0))
        val hourAngle = (sin(radians(HORIZON)) - sin(latitude) * sin(declination)) / (cos(latitude) * cos(declination))
        return SunTimes(noon, acos(hourAngle.coerceIn(-1.0, 1.0)) / (2 * PI))
    }

    private fun body(now: Double, rise: Double, set: Double, exists: Boolean, fade: Float): SkyBody? {
        if (!exists) return null
        val start = rise - TWILIGHT_DAYS
        val progress = ((now - start) / (set + TWILIGHT_DAYS - start)).toFloat()
        if (progress <= 0f || progress >= 1f) return null
        val height = sin(PI * progress).toFloat()
        return SkyBody(progress, height, smooth(height, 0f, fade))
    }

    internal fun smooth(x: Float, from: Float, to: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun radians(degrees: Double) = degrees * PI / 180
}
