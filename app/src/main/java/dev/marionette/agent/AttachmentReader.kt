package dev.marionette.agent

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.ContactsContract
import android.provider.OpenableColumns
import android.util.Base64
import dev.marionette.MarionetteApp
import dev.marionette.core.Logger
import dev.marionette.settings.ContextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object AttachmentReader {
    private const val MAX_SIDE = 1568
    private const val THUMB_SIDE = 160
    private const val JPEG_QUALITY = 85
    private const val MAX_TEXT_CHARS = 30_000
    private const val MAX_PDF_PAGES = 4
    private val TEXT_TYPES = setOf("application/json", "application/xml", "application/javascript", "application/x-yaml", "application/csv")

    suspend fun read(context: Context, uri: Uri, typeHint: String? = null): List<PendingAttachment> = withContext(Dispatchers.IO) {
        val name = runCatching { displayName(context, uri) }.getOrNull() ?: uri.lastPathSegment ?: "file"
        runCatching {
            val resolver = context.contentResolver
            val type = typeHint ?: resolver.getType(uri).orEmpty()
            when {
                type.startsWith("image/") -> listOf(image(context, uri, name))
                type == "application/pdf" -> pdf(context, uri, name)
                type.startsWith("text/") || type in TEXT_TYPES -> listOf(text(context, uri, name))
                else -> listOf(PendingAttachment(AttachmentType.TEXT, name, text = "A file named $name ($type) that Marionette cannot read."))
            }
        }.getOrElse {
            Logger.w("Attachment not read", it)
            listOf(PendingAttachment(AttachmentType.TEXT, "$name (not readable)", text = "A file named $name that Marionette could not open (${it.javaClass.simpleName}). Tell the user it could not be read."))
        }
    }

    fun image(context: Context, uri: Uri, label: String): PendingAttachment {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val side = max(info.size.width, info.size.height)
            if (side > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / side
                decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return fromBitmap(bitmap, label)
    }

    private fun fromBitmap(bitmap: Bitmap, label: String): PendingAttachment {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        val scale = THUMB_SIDE.toFloat() / max(bitmap.width, bitmap.height)
        val thumb = Bitmap.createScaledBitmap(bitmap, max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), true)
        return PendingAttachment(AttachmentType.IMAGE, label, jpeg = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), thumbnail = thumb)
    }

    private fun pdf(context: Context, uri: Uri, name: String): List<PendingAttachment> {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        return descriptor.use { fd ->
            PdfRenderer(fd).use { renderer ->
                (0 until minOf(renderer.pageCount, MAX_PDF_PAGES)).map { index ->
                    renderer.openPage(index).use { page ->
                        val scale = MAX_SIDE.toFloat() / max(page.width, page.height)
                        val bitmap = Bitmap.createBitmap((page.width * scale).roundToInt(), (page.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val skipped = if (index == MAX_PDF_PAGES - 1 && renderer.pageCount > MAX_PDF_PAGES) " (pages ${MAX_PDF_PAGES + 1} to ${renderer.pageCount} not attached)" else ""
                        val label = if (renderer.pageCount > 1) "$name, page ${index + 1} of ${renderer.pageCount}$skipped" else name
                        fromBitmap(bitmap, label)
                    }
                }
            }
        }
    }

    private fun text(context: Context, uri: Uri, name: String): PendingAttachment {
        val body = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val buffer = CharArray(MAX_TEXT_CHARS + 1)
            var filled = 0
            while (filled < buffer.size) {
                val read = reader.read(buffer, filled, buffer.size - filled)
                if (read < 0) break
                filled += read
            }
            String(buffer, 0, filled)
        }.orEmpty()
        return cutText(name, body)
    }

    private fun cutText(label: String, body: String): PendingAttachment =
        if (body.length <= MAX_TEXT_CHARS) {
            PendingAttachment(AttachmentType.TEXT, label, text = body)
        } else {
            PendingAttachment(AttachmentType.TEXT, "$label (cut)", text = body.take(MAX_TEXT_CHARS) + "\n[Only the first $MAX_TEXT_CHARS characters were attached. Tell the user the rest was not read.]")
        }

    suspend fun contact(context: Context, uri: Uri): List<PendingAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val (id, name) = resolver.query(uri, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
            } ?: return@runCatching emptyList()
            val phones = resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id), null,
            )?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.let(::add) } }.orEmpty()
            val emails = resolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?", arrayOf(id), null,
            )?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.let(::add) } }.orEmpty()
            val body = listOfNotNull("Name: $name", phones.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Phone: "), emails.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Email: ")).joinToString("\n")
            listOf(PendingAttachment(AttachmentType.TEXT, name ?: "Contact", text = body))
        }.onFailure { Logger.w("Contact not read", it) }.getOrDefault(emptyList())
    }

    suspend fun location(context: Context, label: String): List<PendingAttachment> {
        val graph = MarionetteApp.graph
        val snapshot = runCatching { graph.device.snapshot(setOf(ContextField.LOCATION), graph.settings.current.language) }.getOrNull() ?: return emptyList()
        val lat = snapshot.latitude ?: return emptyList()
        val lng = snapshot.longitude ?: return emptyList()
        val body = listOfNotNull(snapshot.place, "Coordinates: %.6f, %.6f".format(java.util.Locale.ROOT, lat, lng), snapshot.accuracyMeters?.let { "Accuracy: ${it.roundToInt()} m" }).joinToString("\n")
        return listOf(PendingAttachment(AttachmentType.TEXT, label, text = body))
    }

    suspend fun clipboard(context: Context, label: String): List<PendingAttachment> {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return emptyList()
        if (clip.itemCount == 0) return emptyList()
        val item = clip.getItemAt(0)
        item.uri?.let { return read(context, it) }
        val text = item.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return listOf(cutText(label, text))
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
}
