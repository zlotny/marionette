package dev.marionette.tools

import android.content.res.Resources
import dev.marionette.R
import dev.marionette.agent.AgentInbox
import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.string
import kotlinx.serialization.json.JsonObject

enum class AttachmentKind { LINK, IMAGE, CODE, TEXT }

data class Attachment(val kind: AttachmentKind, val content: String, val title: String? = null, val language: String? = null) {
    companion object {
        fun parse(detail: String?): Attachment? {
            val json = detail?.let(::parseObject)?.get("attachment").obj() ?: return null
            val kind = AttachmentKind.entries.firstOrNull { it.name.equals(json.string("kind"), ignoreCase = true) } ?: return null
            val content = json.string("content")?.takeIf { it.isNotBlank() } ?: return null
            return Attachment(kind, content, json.string("title"), json.string("language"))
        }
    }
}

class ShowInChatTool : Tool {
    override val name = NAME
    override val readOnly = true
    override val category = ToolCategory.APPS
    override val description =
        "Leave a link, an image, code or text in the chat for the user to look at later. Nothing is read aloud. " +
            "Use it for what does not work spoken: URLs, images, code, long lists, exact addresses or numbers. " +
            "Write the short sentence that it is in the chat next to the call, without reading it out."
    override val parameters = schema {
        string("kind", "What to show.", required = true, enum = AttachmentKind.entries.map { it.name.lowercase() })
        string("content", "The http(s) URL for link and image, or the text or code.", required = true)
        string("title", "Short label shown above it.")
        string("language", "Language of the code, e.g. kotlin.")
    }

    override fun summary(args: JsonObject) = args.string("title") ?: args.string("kind").orEmpty()

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val kind = AttachmentKind.entries.firstOrNull { it.name.equals(args.string("kind"), ignoreCase = true) }
            ?: return ToolResults.error("bad_arguments", "kind must be link, image, code or text.")
        val content = args.string("content")?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolResults.error("bad_arguments", "content is required.")
        if (kind in setOf(AttachmentKind.LINK, AttachmentKind.IMAGE) && !content.matches(Regex("(?i)https?://\\S+"))) {
            return ToolResults.error("bad_arguments", "content must be an http(s) URL for ${kind.name.lowercase()}.")
        }
        val attachment = mapOf(
            "kind" to kind.name.lowercase(),
            "content" to content,
            "title" to args.string("title")?.trim()?.takeIf { it.isNotEmpty() },
            "language" to args.string("language")?.trim()?.takeIf { it.isNotEmpty() },
        ).filterValues { it != null }
        return ToolResults.ok("attachment" to attachment, "message" to "Shown in the chat.")
    }

    companion object {
        const val NAME = "show_in_chat"
    }
}

class NewConversationTool : Tool {
    override val name = NAME
    override val readOnly = true
    override val category = ToolCategory.CHAT
    override val description =
        "Start a new conversation: the user's next request goes to a new chat with none of the earlier messages. " +
            "Use it only when the user asks for it, for example: forget everything before, reset the context, start a new conversation, change of topic from zero. " +
            "If the same message also asks for something else, do that first and call this tool last."
    override val parameters = schema {}

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String = res.getString(R.string.spoken_new_conversation)

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject =
        ToolResults.ok("message" to "The next request starts a new conversation.")

    companion object {
        const val NAME = "new_conversation"
    }
}

class EndConversationTool : Tool {
    override val name = NAME
    override val readOnly = true
    override val voiceOnly = true
    override val category = ToolCategory.CHAT
    override val description =
        "End the voice conversation: after this turn the app does not listen for another request. Without this call it listens again after each reply. " +
            "The chat is kept and the user can call you again at any time. " +
            "Use it when the user drops the request or wants no more talk (never mind, leave it, that is all, be quiet, leave me alone), also when the transcript garbles those words, " +
            "and when the user gives a task and wants no more questions or talk after it: do the task first, then call this tool, alone or in the same response as the last action. " +
            "Text written in the same response is spoken before the app closes. When the user only wants you to stop, write no text. " +
            "The app closes when every tool of the response has finished, so start long work in the background. " +
            "A finished task is not a reason to call it."
    override val parameters = schema {}

    override fun endsConversation(args: JsonObject, result: JsonObject) = result.isDone()

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String = ""

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject =
        ToolResults.ok(
            "message" to "The app stops listening after this turn.",
            "background_work" to BACKGROUND_NOTE.takeIf { ctx.settings.provider.isAgent && ctx.settings.liveProgress },
        )

    companion object {
        const val NAME = "end_conversation"
        private const val BACKGROUND_NOTE =
            "Work left running in the background goes on. The reply you write when it ends reaches the user as a notification of this chat. " +
                "Start that reply with ${AgentInbox.VOICE_TAG} when the user asked to be told out loud, or with ${AgentInbox.CHAT_TAG} to leave it in the chat with no notification."
    }
}
