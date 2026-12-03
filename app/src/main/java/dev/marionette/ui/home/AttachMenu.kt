package dev.marionette.ui.home

import dev.marionette.MarionetteApp
import androidx.compose.runtime.saveable.rememberSaveable
import android.Manifest
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.R
import dev.marionette.agent.AttachmentReader
import dev.marionette.agent.AttachmentType
import dev.marionette.agent.Attachments
import dev.marionette.agent.PendingAttachment
import kotlinx.coroutines.launch
import java.io.File

enum class AttachKind { CAMERA, GALLERY, FILE, CONTACT, LOCATION, CLIPBOARD }

@Composable
fun rememberAttacher(): (AttachKind) -> Unit {
    val context = LocalContext.current
    val graph = MarionetteApp.graph
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val add = { block: suspend () -> List<PendingAttachment> -> graph.scope.launch { Attachments.add(block()) }; Unit }
    val photoLabel = stringResource(R.string.attach_photo_label)
    val locationLabel = stringResource(R.string.attach_location)
    val clipboardLabel = stringResource(R.string.attach_clipboard)
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val uri = photoUri
        if (taken && uri != null) add { AttachmentReader.read(context, uri, "image/jpeg").map { it.copy(label = photoLabel) } }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(Attachments.MAX_ITEMS)) { uris ->
        if (uris.isNotEmpty()) add { uris.flatMap { AttachmentReader.read(context, it) } }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) add { uris.flatMap { AttachmentReader.read(context, it) } }
    }
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) add { AttachmentReader.contact(context, uri) }
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) add { AttachmentReader.location(context, locationLabel) }
    }
    return { kind ->
        when (kind) {
            AttachKind.CAMERA -> photoFile(context).also { photoUri = it }.let(camera::launch)
            AttachKind.GALLERY -> gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            AttachKind.FILE -> files.launch(arrayOf("*/*"))
            AttachKind.CONTACT -> contact.launch(null)
            AttachKind.LOCATION -> location.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            AttachKind.CLIPBOARD -> add { AttachmentReader.clipboard(context, clipboardLabel) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(onPick: (AttachKind) -> Unit, onDismiss: () -> Unit) {
    val pick = { kind: AttachKind ->
        onDismiss()
        onPick(kind)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Option(Icons.Rounded.PhotoCamera, R.string.attach_camera) { pick(AttachKind.CAMERA) }
            Option(Icons.Rounded.PhotoLibrary, R.string.attach_gallery) { pick(AttachKind.GALLERY) }
            Option(Icons.Rounded.Description, R.string.attach_file) { pick(AttachKind.FILE) }
            Option(Icons.Rounded.Person, R.string.attach_contact) { pick(AttachKind.CONTACT) }
            Option(Icons.Rounded.Place, R.string.attach_location) { pick(AttachKind.LOCATION) }
            Option(Icons.Rounded.ContentPaste, R.string.attach_clipboard) { pick(AttachKind.CLIPBOARD) }
        }
    }
}

@Composable
private fun Option(icon: ImageVector, label: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    )
}

@Composable
fun PendingAttachments(modifier: Modifier = Modifier) {
    val items by Attachments.pending.collectAsStateWithLifecycle()
    if (items.isEmpty()) return
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp)) {
                    val thumb = item.thumbnail
                    if (item.type == AttachmentType.IMAGE && thumb != null) {
                        Image(thumb.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                    } else {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary) }
                    }
                    Text(item.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp).padding(start = 8.dp))
                    IconButton(onClick = { Attachments.remove(item.id) }) { Icon(Icons.Rounded.Close, stringResource(R.string.attach_remove), Modifier.size(18.dp)) }
                }
            }
        }
    }
}

private fun photoFile(context: Context): Uri {
    val dir = File(context.cacheDir, "attach").apply { mkdirs() }
    val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
