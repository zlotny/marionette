package dev.marionette.audio

import android.media.AudioManager

object CallModes {
    val PHONE = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_CALL_SCREENING)
    val ANY = PHONE + AudioManager.MODE_IN_COMMUNICATION
    const val POLL_MILLIS = 1_000L
}
