package dev.marionette.agent

import android.content.Context
import dev.marionette.BuildConfig
import dev.marionette.core.AppJson
import dev.marionette.core.Logger
import dev.marionette.labs.Labs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

class TraceWriter(context: Context) {
    val directory = File(context.filesDir, "traces").apply { mkdirs() }

    suspend fun write(turnId: Long, trace: JsonObject) = withContext(Dispatchers.IO) {
        val text = AppJson.encodeToString(JsonObject.serializer(), trace)
        if (BuildConfig.DEBUG) Logger.i("TRACE $text")
        File(directory, "turn-$turnId.json").writeText(text)
        Labs.trace(turnId, text)
        directory.listFiles()?.sortedByDescending { it.name }?.drop(MAX_TRACES)?.forEach { it.delete() }
    }


    companion object {
        private const val MAX_TRACES = 50
    }
}
