package dev.marionette.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import dev.marionette.agent.AttachmentReader
import dev.marionette.agent.AttachmentType
import dev.marionette.agent.Attachments
import dev.marionette.agent.PendingAttachment
import kotlinx.coroutines.launch

class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val items = buildList {
                val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
                    .filter { it.isNotBlank() }.distinct().joinToString("\n")
                if (text.isNotBlank()) add(PendingAttachment(AttachmentType.TEXT, source() ?: text.lineSequence().first().take(40), text = text))
                streams().forEach { addAll(AttachmentReader.read(this@ShareActivity, it, intent.type?.takeUnless { type -> type.endsWith("/*") })) }
            }
            Attachments.add(items)
            if (items.isNotEmpty()) {
                startActivity(
                    Intent(this@ShareActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(AppRequests.EXTRA_OPEN, OpenTarget.KEYBOARD.name),
                )
            }
            finish()
        }
    }

    private fun streams(): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }

    private fun source(): String? = referrer?.host?.let { host ->
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(host, 0)).toString() }.getOrNull()
    }
}
