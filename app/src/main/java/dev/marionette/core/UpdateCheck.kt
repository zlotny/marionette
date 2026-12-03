package dev.marionette.core

import android.content.Context
import dev.marionette.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

data class AppUpdate(val version: String, val url: String)

class UpdateCheck(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _available = MutableStateFlow(stored())
    val available: StateFlow<AppUpdate?> = _available.asStateFlow()
    private val _enabled = MutableStateFlow(prefs.getBoolean(ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(ENABLED, on).apply()
        _enabled.value = on
        if (!on) _available.value = null
    }

    suspend fun checkIfDue() {
        if (!_enabled.value || System.currentTimeMillis() - prefs.getLong(CHECKED_AT, 0) < CHECK_EVERY_MILLIS) return
        check()
    }

    suspend fun check() = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(LATEST_URL).header("Accept", "application/vnd.github+json").build()
            Http.client.newCall(request).await().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                val body = AppJson.parseToJsonElement(response.body.string()) as JsonObject
                val tag = body.string("tag_name").orEmpty().removePrefix("v")
                val url = body.string("html_url").orEmpty()
                prefs.edit().putLong(CHECKED_AT, System.currentTimeMillis()).putString(VERSION, tag).putString(URL, url).apply()
                _available.value = AppUpdate(tag, url).takeIf { newer(tag, BuildConfig.VERSION_NAME) }
            }
        }.onFailure { Logger.w("Update check failed", it) }
    }

    private fun stored(): AppUpdate? {
        val version = prefs.getString(VERSION, null) ?: return null
        val url = prefs.getString(URL, null) ?: return null
        return AppUpdate(version, url).takeIf { prefs.getBoolean(ENABLED, true) && newer(version, BuildConfig.VERSION_NAME) }
    }

    companion object {
        private const val PREFS = "update-check"
        private const val ENABLED = "enabled"
        private const val CHECKED_AT = "checked_at"
        private const val VERSION = "version"
        private const val URL = "url"
        private const val CHECK_EVERY_MILLIS = 24 * 3_600_000L
        private const val LATEST_URL = "https://api.github.com/repos/zlotny/marionette/releases/latest"

        fun newer(candidate: String, current: String): Boolean {
            val a = candidate.split('.', '-').mapNotNull { it.toIntOrNull() }
            val b = current.split('.', '-').mapNotNull { it.toIntOrNull() }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
