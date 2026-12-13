package dev.marionette.tools

import dev.marionette.core.parseObject
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
data class MessageDraft(val kind: String = "message", val to: String? = null, val variants: List<DraftVariant>)

@Serializable
data class DraftVariant(val label: String = "", val subject: String? = null, val body: String)

@Serializable
data class Places(val title: String? = null, val places: List<Place>)

@Serializable
data class Place(
    val name: String,
    val address: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val note: String? = null,
    val rating: Double? = null,
    val phone: String? = null,
)

@Serializable
data class Steps(val title: String? = null, val steps: List<StepItem>)

@Serializable
data class StepItem(val title: String, val detail: String? = null)

@Serializable
data class Recipe(
    val title: String,
    val servings: Int = 0,
    val ingredients: List<Ingredient>,
    val steps: List<RecipeStep>,
    val notes: String? = null,
) {
    companion object {
        const val MAX_SERVINGS = 1000
    }
}

@Serializable
data class Ingredient(val name: String, val amount: Double? = null, val unit: String? = null)

@Serializable
data class RecipeStep(val text: String, @SerialName("timer_seconds") val timerSeconds: Int? = null)

@Serializable
data class Checklist(val title: String? = null, val items: List<String>, val checked: Set<Int> = emptySet())

@Serializable
data class Quiz(val title: String? = null, val mode: String = QUIZ, val questions: List<QuizQuestion>) {
    val flashcards get() = mode == FLASHCARDS

    companion object {
        const val QUIZ = "quiz"
        const val FLASHCARDS = "flashcards"
    }
}

@Serializable
data class QuizQuestion(val prompt: String, val options: List<String>, val correct: Int, val explanation: String? = null)

@Serializable
data class Translation(val text: String, val from: String? = null, val to: String, val translation: String, val pronunciation: String? = null)

@Serializable
data class Links(val links: List<LinkItem>)

@Serializable
data class LinkItem(val url: String, val title: String, val source: String? = null, val snippet: String? = null)

object Cards {
    private const val CARD = "card"
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    fun <T> decode(serializer: KSerializer<T>, args: JsonObject): Result<T> = runCatching { json.decodeFromJsonElement(serializer, args) }

    fun <T> result(serializer: KSerializer<T>, card: T): JsonObject =
        ToolResults.ok(CARD to json.encodeToJsonElement(serializer, card), "message" to "Shown in the chat. Write nothing now.")

    fun <T> parse(detail: String?, serializer: KSerializer<T>): T? {
        val card = detail?.let(::parseObject)?.get(CARD) ?: return null
        return runCatching { json.decodeFromJsonElement(serializer, card) }.getOrNull()
    }

    fun <T> update(detail: String, serializer: KSerializer<T>, card: T): String {
        val stored = parseObject(detail)
        return JsonObject(stored + (CARD to json.encodeToJsonElement(serializer, card))).toString()
    }
}

abstract class CardTool<T>(final override val name: String, private val serializer: KSerializer<T>) : Tool {
    override val readOnly = true
    override val textOnly = true
    override val category = ToolCategory.CHAT

    abstract fun clean(card: T): T

    abstract fun problem(card: T): String?

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val card = Cards.decode(serializer, args).getOrElse { return ToolResults.error("bad_arguments", it.message?.take(MAX_ERROR)) }.let(::clean)
        problem(card)?.let { return ToolResults.error("bad_arguments", it) }
        return Cards.result(serializer, card)
    }

    private companion object {
        const val MAX_ERROR = 300
    }
}

private const val CARD_RULE =
    " The turn ends with this call: nothing you write after it is shown. So write the whole answer text first, in the same response, before this call: everything the user asked for that the card does not hold (a comparison, a plan, an explanation). Do not repeat the card's content in that text."

private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

class DraftMessageTool : CardTool<MessageDraft>(NAME, MessageDraft.serializer()) {
    override val description =
        "Show a draft the user can edit, copy, share or send: an email, a text or chat message, a social post. " +
            "Use it when the user asks you to write or draft something for someone, not to send it now. Give 2 or 3 variants when the tone is open (formal, casual, short)." + CARD_RULE
    override val parameters = schema {
        string("kind", "What the draft is.", required = true, enum = listOf("email", "message", "post", "other"))
        string("to", "Recipient name, email or phone, when known.")
        objectArray("variants", "1 to 3 versions.", required = true) {
            string("label", "Short tab name, e.g. Formal.")
            string("subject", "Email subject.")
            string("body", "The full text.", required = true)
        }
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: MessageDraft) = card.copy(
        to = card.to.clean(),
        variants = card.variants.mapNotNull { v -> v.body.clean()?.let { DraftVariant(v.label.trim(), v.subject.clean(), it) } }.take(MAX_VARIANTS),
    )

    override fun problem(card: MessageDraft) = if (card.variants.isEmpty()) "Give at least one variant with a body." else null

    companion object {
        const val NAME = "draft_message"
        private const val MAX_VARIANTS = 3
    }
}

class ShowPlacesTool : CardTool<Places>(NAME, Places.serializer()) {
    override val description =
        "Show places as cards the user can tap to navigate, call or open in the map: restaurants, shops, sights, stops of a plan. " +
            "Use it after find_places or a web search when you recommend 2 or more places." + CARD_RULE
    override val parameters = schema {
        string("title", "Short heading.")
        objectArray("places", "1 to 8 places.", required = true) {
            string("name", "Place name.", required = true)
            string("address", "Street address.")
            number("latitude", "Latitude.")
            number("longitude", "Longitude.")
            string("note", "Why it fits, hours or price, one line.")
            number("rating", "Rating out of 5.")
            string("phone", "Phone number.")
        }
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Places) = card.copy(
        title = card.title.clean(),
        places = card.places.mapNotNull { p ->
            p.name.clean()?.let { p.copy(name = it, address = p.address.clean(), note = p.note.clean(), phone = p.phone.clean(), rating = p.rating?.takeIf { r -> r in 0.0..5.0 }) }
        }.take(MAX_PLACES),
    )

    override fun problem(card: Places) = if (card.places.isEmpty()) "Give at least one place." else null

    companion object {
        const val NAME = "show_places"
        private const val MAX_PLACES = 8
    }
}

class ShowStepsTool : CardTool<Steps>(NAME, Steps.serializer()) {
    override val description =
        "Show instructions as steps the user can follow one at a time: how-tos, setup guides, phone settings the user must change by hand, repairs." + CARD_RULE
    override val parameters = schema {
        string("title", "Short heading.")
        objectArray("steps", "2 to 12 steps in order.", required = true) {
            string("title", "The action, short.", required = true)
            string("detail", "Extra detail for the step.")
        }
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Steps) = card.copy(
        title = card.title.clean(),
        steps = card.steps.mapNotNull { s -> s.title.clean()?.let { StepItem(it, s.detail.clean()) } }.take(MAX_STEPS),
    )

    override fun problem(card: Steps) = if (card.steps.size < 2) "Give at least 2 steps." else null

    companion object {
        const val NAME = "show_steps"
        private const val MAX_STEPS = 12
    }
}

class ShowRecipeTool : CardTool<Recipe>(NAME, Recipe.serializer()) {
    override val description =
        "Show a recipe card with a servings control that scales the amounts, and steps with one-tap timers. Use it whenever you give a recipe." + CARD_RULE
    override val parameters = schema {
        string("title", "Dish name.", required = true)
        integer("servings", "Servings the amounts are for.")
        objectArray("ingredients", "Ingredients.", required = true) {
            string("name", "Ingredient, e.g. eggs.", required = true)
            number("amount", "Quantity for the servings, leave out for to taste.")
            string("unit", "Unit, e.g. g, ml, tbsp. Leave out for a count.")
        }
        objectArray("steps", "Steps in order.", required = true) {
            string("text", "What to do.", required = true)
            integer("timer_seconds", "Waiting or cooking time of this step, for a timer button.")
        }
        string("notes", "Tips or variations, short.")
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Recipe) = card.copy(
        title = card.title.trim(),
        servings = card.servings.coerceIn(0, Recipe.MAX_SERVINGS),
        ingredients = card.ingredients.mapNotNull { i -> i.name.clean()?.let { Ingredient(it, i.amount?.takeIf { a -> a > 0 }, i.unit.clean()) } },
        steps = card.steps.mapNotNull { s -> s.text.clean()?.let { RecipeStep(it, s.timerSeconds?.takeIf { t -> t > 0 }) } },
        notes = card.notes.clean(),
    )

    override fun problem(card: Recipe) = when {
        card.title.isEmpty() -> "title is required."
        card.ingredients.isEmpty() || card.steps.isEmpty() -> "Give ingredients and steps."
        else -> null
    }

    companion object {
        const val NAME = "show_recipe"
    }
}

class ShowChecklistTool : CardTool<Checklist>(NAME, Checklist.serializer()) {
    override val description =
        "Show a list the user can tick off and keep in the chat: shopping, packing, to-dos, preparation." + CARD_RULE
    override val parameters = schema {
        string("title", "Short heading.")
        stringArray("items", "Items, short.", required = true)
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Checklist) = Checklist(card.title.clean(), card.items.mapNotNull { it.clean() }.distinct().take(MAX_ITEMS))

    override fun problem(card: Checklist) = if (card.items.isEmpty()) "Give at least one item." else null

    companion object {
        const val NAME = "show_checklist"
        private const val MAX_ITEMS = 40
    }
}

class ShowQuizTool : CardTool<Quiz>(NAME, Quiz.serializer()) {
    override val description =
        "Show an interactive quiz or flashcards when the user wants to practise, study or test themselves. " +
            "Quiz: the user picks an answer and sees if it is right. Flashcards: the user flips each card to see the right option and the explanation." + CARD_RULE
    override val parameters = schema {
        string("title", "Topic.")
        string("mode", "quiz or flashcards.", enum = listOf(Quiz.QUIZ, Quiz.FLASHCARDS))
        objectArray("questions", "1 to 15 questions.", required = true) {
            string("prompt", "The question or the card front.", required = true)
            stringArray("options", "2 to 5 options. For flashcards one option, the answer, is enough.", required = true)
            integer("correct", "0-based index of the right option.", required = true)
            string("explanation", "Why it is right, one or two sentences.")
        }
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Quiz) = card.copy(
        title = card.title.clean(),
        mode = if (card.mode == Quiz.FLASHCARDS) Quiz.FLASHCARDS else Quiz.QUIZ,
        questions = card.questions.mapNotNull { q ->
            val options = q.options.mapNotNull { it.clean() }
            q.prompt.clean()?.takeIf { q.correct in options.indices && q.correct < MAX_OPTIONS }?.let { QuizQuestion(it, options.take(MAX_OPTIONS), q.correct, q.explanation.clean()) }
        }.take(MAX_QUESTIONS),
    )

    override fun problem(card: Quiz) = when {
        card.questions.isEmpty() -> "Give at least one question with options and a valid correct index."
        !card.flashcards && card.questions.any { it.options.size < 2 } -> "Quiz questions need 2 to 5 options."
        else -> null
    }

    companion object {
        const val NAME = "show_quiz"
        private const val MAX_OPTIONS = 5
        private const val MAX_QUESTIONS = 15
    }
}

class ShowTranslationTool : CardTool<Translation>(NAME, Translation.serializer()) {
    override val description =
        "Show a translation card the user can copy or play aloud in the target language. Use it whenever the user asks to translate something." + CARD_RULE
    override val parameters = schema {
        string("text", "The source text.", required = true)
        string("from", "Source language as a BCP 47 tag, e.g. es.")
        string("to", "Target language as a BCP 47 tag, e.g. en-GB.", required = true)
        string("translation", "The translation.", required = true)
        string("pronunciation", "How to say it, in the user's spelling, for non-Latin scripts or when asked.")
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Translation) = card.copy(
        text = card.text.trim(),
        from = card.from.clean(),
        to = card.to.trim(),
        translation = card.translation.trim(),
        pronunciation = card.pronunciation.clean(),
    )

    override fun problem(card: Translation) = if (card.translation.isEmpty() || card.to.isEmpty()) "translation and to are required." else null

    companion object {
        const val NAME = "show_translation"
    }
}

class ShowLinksTool : CardTool<Links>(NAME, Links.serializer()) {
    override val description =
        "Show web pages as tappable preview cards: sources, articles, products, videos, downloads. Use it after a web search when the user should open pages." + CARD_RULE
    override val parameters = schema {
        objectArray("links", "1 to 6 pages.", required = true) {
            string("url", "The http(s) URL.", required = true)
            string("title", "Page title.", required = true)
            string("source", "Site name.")
            string("snippet", "What the page offers, one line.")
        }
    }

    override fun summary(args: JsonObject) = ""

    override fun clean(card: Links) = Links(
        card.links.mapNotNull { l ->
            val url = l.url.trim().takeIf { it.matches(URL) } ?: return@mapNotNull null
            LinkItem(url, l.title.trim().ifEmpty { url }, l.source.clean(), l.snippet.clean())
        }.take(MAX_LINKS),
    )

    override fun problem(card: Links) = if (card.links.isEmpty()) "Give at least one http(s) link." else null

    companion object {
        const val NAME = "show_links"
        private const val MAX_LINKS = 6
        private val URL = Regex("(?i)https?://\\S+")
    }
}

val CARD_TOOLS = setOf(
    DraftMessageTool.NAME,
    ShowPlacesTool.NAME,
    ShowStepsTool.NAME,
    ShowRecipeTool.NAME,
    ShowChecklistTool.NAME,
    ShowQuizTool.NAME,
    ShowTranslationTool.NAME,
    ShowLinksTool.NAME,
)
