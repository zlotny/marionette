package dev.marionette.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import dev.marionette.R
import dev.marionette.agent.SharedContent
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceService

class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            .filter { it.isNotBlank() }.distinct().joinToString("\n")
        if (intent.action == Intent.ACTION_SEND && text.isNotBlank()) {
            SharedContent.offer(text, referrer?.host?.let { host -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(host, 0)).toString() }.getOrNull() ?: host })
            Toast.makeText(this, getString(R.string.share_received), Toast.LENGTH_SHORT).show()
            VoiceService.send(this, VoiceService.ACTION_TALK, TriggerSource.BUTTON)
        }
        finish()
    }
}
