package dev.marionette.voice

import kotlin.math.exp
import kotlin.math.log10

class VoiceMeter {
    private var floorDb = Float.NaN
    private var levelDb = SILENCE_DB

    fun push(meanSquare: Double, seconds: Float, own: Boolean) {
        if (own) {
            levelDb = SILENCE_DB
            return
        }
        levelDb = (10 * log10(meanSquare + 1e-12)).toFloat()
        floorDb = if (floorDb.isNaN() || levelDb < floorDb) levelDb else minOf(floorDb + FLOOR_RISE_DB * seconds, levelDb)
        floorDb = floorDb.coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
    }

    fun level(speech: Boolean): Float {
        if (floorDb.isNaN()) return 0f
        val over = 1 - exp(-maxOf(0f, levelDb - floorDb - MARGIN_DB) / RANGE_DB)
        return if (speech) SPEECH_LEVEL + (1 - SPEECH_LEVEL) * over else over * NOISE_SHARE
    }

    companion object {
        const val SPEECH_LEVEL = 0.25f
        private const val SILENCE_DB = -120f
        private const val MIN_FLOOR_DB = -66f
        private const val MAX_FLOOR_DB = -35f
        private const val FLOOR_RISE_DB = 1f
        private const val MARGIN_DB = 5f
        private const val RANGE_DB = 18f
        private const val NOISE_SHARE = 0.5f
    }
}
