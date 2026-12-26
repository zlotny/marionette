package dev.marionette.tools

import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.boolean
import dev.marionette.core.string
import dev.marionette.core.strings
import kotlinx.serialization.json.JsonObject

data class Question(val question: String, val options: List<String>, val multiple: Boolean, val other: Boolean, val rank: Boolean = false) {
    companion object {
        fun parse(detail: String?): Question? {
            val json = detail?.let(::parseObject)?.get("question").obj() ?: return null
            val text = json.string("text")?.takeIf { it.isNotBlank() } ?: return null
            val options = json.strings("options").takeIf { it.isNotEmpty() } ?: return null
            return Question(text, options, json.flag("multiple"), json.flag("other"), json.flag("rank"))
        }
    }
}

data class Suggestions(val replies: List<String>) {
    companion object {
        fun parse(detail: String?): Suggestions? =
            detail?.let(::parseObject)?.strings("replies")?.takeIf { it.isNotEmpty() }?.let(::Suggestions)
    }
}

class AskChoiceTool : Tool {
    override val name = NAME
    override val readOnly = true
    override val textOnly = true
    override val category = ToolCategory.CHAT
    override val description =
        "Ask the user a question with tappable options in the chat, when the next step depends on a choice between a few clear alternatives. " +
            "type single: the user taps one option; multiple: picks any; rank: orders all options by priority. Set other to also offer a free text answer. " +
            "The turn ends here: the user's pick comes back as their next message. Write the question only in the tool, not again in your text."
    override val parameters = schema {
        string("question", "The question, short.", required = true)
        stringArray("options", "2 to 6 short options, each one a complete answer.", required = true)
        string("type", "How the user answers. Default single.", enum = listOf("single", "multiple", "rank"))
        boolean("other", "Also offer a free text answer.")
    }

    override fun summary(args: JsonObject) = args.string("question").orEmpty()

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val question = args.string("question")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolResults.error("bad_arguments", "question is required.")
        val options = args.strings("options").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (options.size !in MIN_OPTIONS..MAX_OPTIONS) return ToolResults.error("bad_arguments", "Give $MIN_OPTIONS to $MAX_OPTIONS options.")
        val type = args.string("type") ?: if (args.flag("multiple")) "multiple" else "single"
        val rank = type == "rank"
        val shown = mapOf("text" to question, "options" to options, "multiple" to (type == "multiple"), "rank" to rank, "other" to (args.flag("other") && !rank))
        return ToolResults.ok("question" to shown, "message" to "Shown to the user. Their answer arrives as the next message. Write nothing now.")
    }

    companion object {
        const val NAME = "ask_choice"
        private const val LEGACY_NAME = "ask_user"
        val NAMES = setOf(NAME, LEGACY_NAME)
        private const val MIN_OPTIONS = 2
        private const val MAX_OPTIONS = 6
    }
}

class SuggestRepliesTool : Tool {
    override val name = NAME
    override val readOnly = true
    override val textOnly = true
    override val endsTurnOnlyWithText = true
    override val category = ToolCategory.CHAT
    override val description =
        "Show up to 4 short follow-up replies the user can tap to send, under your answer. " +
            "Call it in the same message as your final answer text, only when there are obvious next questions or actions. " +
            "Write each one as the user would say it."
    override val parameters = schema {
        stringArray("replies", "1 to 4 replies in the user's language, under 40 characters each.", required = true)
    }

    override fun summary(args: JsonObject) = ""

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val replies = args.strings("replies").map { it.trim().take(MAX_LENGTH) }.filter { it.isNotEmpty() }.distinct().take(MAX_REPLIES)
        if (replies.isEmpty()) return ToolResults.error("bad_arguments", "replies is required.")
        return ToolResults.ok("replies" to replies, "message" to "Shown under your answer. If you have not written the answer text yet, write it now.")
    }

    companion object {
        const val NAME = "suggest_replies"
        private const val MAX_REPLIES = 4
        private const val MAX_LENGTH = 60
    }
}

val TEXT_INLINE_TOOLS = setOf(AskChoiceTool.NAME, SuggestRepliesTool.NAME) + CARD_TOOLS
val INLINE_TOOLS = TEXT_INLINE_TOOLS + ShowInChatTool.NAME

private fun JsonObject.flag(key: String): Boolean = boolean(key) == true
