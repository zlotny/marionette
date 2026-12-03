package dev.marionette.ui.activity

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.tools.ScheduledAction
import dev.marionette.tools.ScheduledActions
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScheduledScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var actions by remember { mutableStateOf<List<ScheduledAction>?>(null) }
    suspend fun reload() {
        actions = withContext(Dispatchers.IO) { ScheduledActions.all(context).sortedBy { it.at } }
    }
    LaunchedEffect(Unit) { reload() }
    SettingsScaffold(title = stringResource(R.string.scheduled_title), onBack = onBack, spacing = ListItemDefaults.SegmentedGap) {
        val list = actions ?: return@SettingsScaffold
        if (list.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 96.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Schedule, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
                    Text(
                        stringResource(R.string.scheduled_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            return@SettingsScaffold
        }
        itemsIndexed(list, key = { _, action -> action.id }) { index, action ->
            val when_ = DateUtils.formatDateTime(context, action.at, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
            val tools = action.calls.joinToString(", ") { call -> MarionetteApp.graph.registry[call.tool]?.summary(call.arguments)?.takeIf { it.isNotBlank() } ?: call.tool }
            SegmentedListItem(
                onClick = {},
                shapes = ListItemDefaults.segmentedShapes(index, list.size),
                colors = ListItemDefaults.segmentedColors(),
                leadingContent = { SettingsIcon(Icons.Rounded.Schedule) },
                supportingContent = { Text("$when_ · $tools") },
                trailingContent = {
                    IconButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { ScheduledActions.remove(context, action.id) }
                            reload()
                        }
                    }) { Icon(Icons.Rounded.Delete, stringResource(R.string.scheduled_cancel)) }
                },
            ) { Text(action.label.ifBlank { tools }) }
        }
    }
}
