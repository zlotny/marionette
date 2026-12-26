package dev.marionette.tools

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import android.os.Build
import dev.marionette.R
import dev.marionette.agent.DeviceSnapshotProvider
import dev.marionette.core.jsonOf
import dev.marionette.core.string
import dev.marionette.launch.LaunchStatus
import dev.marionette.launch.Launcher
import dev.marionette.media.PlaybackHold
import dev.marionette.settings.AppSettings
import dev.marionette.llm.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class ToolCategory { NAVIGATION, PLACES, TIME, COMMUNICATION, NOTIFICATIONS, MEDIA, CALENDAR, DEVICE, APPS, SCREEN, CHAT }

class ToolContext(
    val context: Context,
    val device: DeviceSnapshotProvider,
    val launcher: Launcher,
    val settings: AppSettings,
    val playback: PlaybackHold,
) {
    @Volatile var dismissedKeyguard = false
}

interface Tool {
    val name: String
    val description: String
    val parameters: JsonObject
    val category: ToolCategory
    val requiresConfirmation: Boolean get() = false
    val readOnly: Boolean get() = false
    val textOnly: Boolean get() = false
    val voiceOnly: Boolean get() = false
    val permissions: List<String> get() = emptyList()

    suspend fun resolve(args: JsonObject, ctx: ToolContext): Resolution = Resolution.Ready(args)

    fun needsConfirmation(args: JsonObject): Boolean = requiresConfirmation

    fun confirmationPrompt(args: JsonObject, res: Resources): String? = null

    fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? = null

    fun spokenAll(calls: List<Pair<JsonObject, JsonObject>>, res: Resources): String? =
        calls.map { (args, result) -> spoken(args, result, res) ?: return null }.joinToString(" ")

    fun summary(args: JsonObject): String = ""

    fun silencesTurn(args: JsonObject, result: JsonObject): Boolean = false

    fun endsConversation(args: JsonObject, result: JsonObject): Boolean = false

    fun endsTurn(args: JsonObject, result: JsonObject): Boolean = false

    val endsTurnOnlyWithText: Boolean get() = false

    suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject

    fun spec() = ToolSpec(name, description, parameters)
}

sealed interface Resolution {
    data class Ready(val args: JsonObject) : Resolution
    data class Failed(val result: JsonObject) : Resolution
}

object ToolResults {
    const val IMAGE_JPEG = "image_jpeg"

    fun ok(vararg pairs: Pair<String, Any?>) = jsonOf("ok" to true, *pairs.filter { it.second != null }.toTypedArray())

    fun error(code: String, message: String? = null) = jsonOf("ok" to false, "error" to code, *listOfNotNull(message?.let { "message" to it }).toTypedArray())

    fun needsUnlock() = error("needs_unlock", "The phone is locked. Ask the user to unlock it.")

    fun missingPermission(permission: String) = error("missing_permission", "Permission $permission is not granted. Ask the user to grant it in Marionette settings.")
}

fun launchResult(status: LaunchStatus, what: String, vararg extra: Pair<String, Any?>): JsonObject = when (status) {
    LaunchStatus.STARTED -> ToolResults.ok("status" to "opened", *extra)
    LaunchStatus.WAITING_FOR_UNLOCK -> ToolResults.ok(
        "status" to "waiting_for_unlock",
        "message" to "$what opens as soon as the user unlocks the phone. Tell the user to unlock it.",
        *extra,
    )
    LaunchStatus.FAILED -> ToolResults.error("launch_failed", "$what could not be opened.")
}

fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull { string(it)?.takeIf(String::isNotBlank) }

fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.content?.toBigDecimalOrNull()?.toLong()

fun PendingIntent.sendAllowingStart(context: Context) {
    val options = when {
        Build.VERSION.SDK_INT >= 36 -> ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
        Build.VERSION.SDK_INT >= 34 -> @Suppress("DEPRECATION") ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        else -> null
    }
    send(context, 0, null, null, null, null, options)
}

fun Context.appLabel(pkg: String): String =
    runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

fun JsonObject.isError(): Boolean = this["ok"]?.toString() == "false"

fun JsonObject.isDone(vararg pending: String): Boolean = !isError() && string("status").let { it != "waiting_for_unlock" && it !in pending }

fun JsonObject.imageJpeg(): String? = string(ToolResults.IMAGE_JPEG)

fun JsonObject.withoutImage(): JsonObject = if (containsKey(ToolResults.IMAGE_JPEG)) JsonObject(this - ToolResults.IMAGE_JPEG) else this

fun humanTime(value: String?, locale: java.util.Locale = java.util.Locale.getDefault(), long: Boolean = false): String? {
    val text = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    fun pattern(skeleton: String) = java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    runCatching { return java.time.LocalDateTime.parse(text.take(16)).format(pattern(if (long) "EEEEdMMMMjjmm" else "EEEdMMMjjmm")) }
    runCatching { return java.time.LocalDate.parse(text.take(10)).format(pattern(if (long) "EEEEdMMMM" else "EEEdMMM")) }
    return text
}

fun Resources.spokenLocale(): java.util.Locale = configuration.locales[0]

fun Resources.days(codes: List<String>): String? {
    val order = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    val picked = order.indices.filter { order[it] in codes.map(String::lowercase) }
    if (picked.isEmpty()) return null
    if (picked.size == 7) return getString(R.string.spoken_every_day)
    fun name(index: Int) = java.time.DayOfWeek.of(index + 1).getDisplayName(java.time.format.TextStyle.FULL, spokenLocale())
    val start = picked.firstOrNull { (it + 6) % 7 !in picked }
    if (start != null && picked.size >= 3) {
        val run = generateSequence(start) { (it + 1) % 7 }.takeWhile { it in picked }.take(7).toList()
        if (run.size == picked.size) return getString(R.string.spoken_day_range, name(run.first()), name(run.last()))
    }
    val names = picked.map(::name)
    return if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + getString(R.string.spoken_and) + names.last()
}

fun Resources.duration(seconds: Int): String {
    val parts = listOfNotNull(
        (seconds / 3600).takeIf { it > 0 }?.let { getQuantityString(R.plurals.spoken_hours, it, it) },
        (seconds % 3600 / 60).takeIf { it > 0 }?.let { getQuantityString(R.plurals.spoken_minutes, it, it) },
        (seconds % 60).takeIf { it > 0 }?.let { getQuantityString(R.plurals.spoken_seconds, it, it) },
    )
    return if (parts.size < 2) parts.firstOrNull().orEmpty() else parts.dropLast(1).joinToString(", ") + getString(R.string.spoken_and) + parts.last()
}
