package dev.marionette.ui.settings

import androidx.annotation.StringRes
import kotlinx.coroutines.launch
import dev.marionette.ui.components.SwitchRow
import dev.marionette.ui.components.PuppetMark
import dev.marionette.MarionetteApp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.marionette.BuildConfig
import dev.marionette.R
import dev.marionette.ui.openUrl
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.theme.Brand

const val SOURCE_URL = "https://github.com/zlotny/marionette"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val updates = MarionetteApp.graph.updates
    val update by updates.available.collectAsStateWithLifecycle()
    val checking by updates.enabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var licenses by remember { mutableStateOf(false) }
    val open = { url: String -> context.openUrl(url); Unit }
    SettingsScaffold(title = stringResource(R.string.settings_about), onBack = onBack) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                PuppetMark(size = 96.dp)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium.copy(brush = Brand.textBrush()))
                Text(
                    stringResource(R.string.about_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SettingsGroup(null) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.about_version),
                        supporting = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})${if (BuildConfig.DEBUG) " · debug" else ""}",
                        leading = { SettingsIcon(Icons.Rounded.Info) },
                    )
                }
                update?.let { available ->
                    item { i, n ->
                        SettingsRow(
                            i, n,
                            headline = stringResource(R.string.about_update_available, available.version),
                            supporting = stringResource(R.string.about_update_download),
                            leading = { SettingsIcon(Icons.Rounded.SystemUpdate, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) },
                            onClick = { open(available.url) },
                        )
                    }
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.about_update_check),
                        supporting = stringResource(R.string.about_update_check_body),
                        checked = checking,
                        onCheckedChange = { on ->
                            updates.setEnabled(on)
                            if (on) scope.launch { updates.check() }
                        },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.about_source),
                        supporting = SOURCE_URL.removePrefix("https://"),
                        leading = { SettingsIcon(Icons.Rounded.Code) },
                        onClick = { open(SOURCE_URL) },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.about_privacy)) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.about_privacy_title),
                        supporting = stringResource(R.string.about_privacy_body),
                        leading = { SettingsIcon(Icons.Rounded.Lock) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.about_privacy_policy),
                        supporting = PRIVACY_URL.removePrefix("https://"),
                        leading = { SettingsIcon(Icons.Rounded.Policy) },
                        onClick = { open(PRIVACY_URL) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.about_licenses),
                        supporting = stringResource(R.string.about_licenses_body),
                        leading = { SettingsIcon(Icons.Rounded.Gavel) },
                        onClick = { licenses = true },
                    )
                }
            }
        }
    }
    if (licenses) {
        AlertDialog(
            onDismissRequest = { licenses = false },
            confirmButton = { TextButton(onClick = { licenses = false }) { Text(stringResource(R.string.action_close)) } },
            title = { Text(stringResource(R.string.about_licenses)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LICENSES.forEach { entry ->
                        Column {
                            Text(entry.name, style = MaterialTheme.typography.titleSmall)
                            val text = listOfNotNull(entry.license.ifEmpty { null }, entry.note?.let { stringResource(it) }).joinToString(" ")
                            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
        )
    }
}

const val PRIVACY_URL = "https://marionette.ndrs.es/privacy.html"

private class License(val name: String, val license: String, @StringRes val note: Int? = null)

private val LICENSES = listOf(
    License("Marionette", "", R.string.license_source),
    License("ONNX Runtime", "MIT License, Microsoft."),
    License("WebRTC Audio Processing", "BSD 3-Clause License, The WebRTC project authors."),
    License("Abseil", "Apache License 2.0, Google."),
    License("openWakeWord models", "Apache License 2.0, David Scripka."),
    License("LiveKit WakeWord encoder", "Apache License 2.0, LiveKit."),
    License("Silero VAD", "MIT License, Silero Team."),
    License("Parakeet TDT 0.6B v3 Ultra", "CC BY 4.0, NVIDIA and Moondream.", R.string.license_downloaded),
    License("Phonon 40M multilingual", "CC BY-NC 4.0, Gradium.", R.string.license_downloaded),
    License("Geist font", "SIL Open Font License 1.1, Vercel."),
    License("OkHttp", "Apache License 2.0, Square."),
    License("JNA", "Apache License 2.0, JNA authors."),
    License("Kotlin, kotlinx", "Apache License 2.0, JetBrains."),
    License("AndroidX, Jetpack Compose, Media3", "Apache License 2.0, Google."),
    License("Multiplatform Markdown Renderer", "Apache License 2.0, Mike Penz."),
    License("ML Kit GenAI", "ML Kit Terms of Service, Google."),
    License("OpenStreetMap data (Photon, Nominatim, Overpass)", "ODbL, OpenStreetMap contributors."),
)

