package app.lawnchair.ui.preferences.destinations

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.glance.GlanceCast
import app.lawnchair.smartspace.glance.GlanceHomeAssistant
import app.lawnchair.smartspace.glance.HomeAssistantCredentials
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.provider.GoogleHomeTimerProvider
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TextPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.util.bottomSheetHandler
import com.android.launcher3.R
import kotlinx.coroutines.launch

/**
 * Fold Launcher: the user's Home Assistant (URL and long-lived token, kept encrypted), used by the
 * house-wide Now Playing. The token is never put back in a field or shown whole.
 */
@Composable
fun GlanceHomeAssistantPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val credentials = remember { HomeAssistantCredentials.get(context) }
    val config by credentials.config.collectAsState()
    val reachable by GlanceHomeAssistant.reachable.collectAsState()
    val discovered by GlanceHomeAssistant.discovered.collectAsState()
    val scope = rememberCoroutineScope()
    val configured = config?.complete == true

    LaunchedEffect(config) {
        if (configured) GlanceHomeAssistant.check(context)
    }

    PreferenceGroup(
        heading = stringResource(id = R.string.glance_ha_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        val urlHint = stringResource(id = R.string.glance_ha_url_hint)
        TextPreference(
            value = config?.baseUrl.orEmpty(),
            onChange = { credentials.save(baseUrl = it, token = null) },
            label = stringResource(id = R.string.glance_ha_url),
            description = { value -> value.ifBlank { urlHint } },
        )
        val masked = config?.token?.takeIf { it.isNotEmpty() }?.let { credentials.maskedToken() }
        val tokenHint = stringResource(id = R.string.glance_ha_token_description)
        TextPreference(
            value = "",
            onChange = { credentials.save(baseUrl = null, token = it) },
            label = stringResource(id = R.string.glance_ha_token),
            description = { masked ?: tokenHint },
        )
        ExpandAndShrink(visible = configured) {
            ClickablePreference(
                label = stringResource(id = R.string.glance_ha_status),
                subtitle = when (reachable) {
                    true -> stringResource(id = R.string.glance_ha_status_connected, discovered.size)
                    false -> stringResource(id = R.string.glance_ha_status_failed)
                    null -> stringResource(id = R.string.glance_ha_status_checking)
                },
            ) {
                scope.launch { GlanceHomeAssistant.check(context) }
            }
        }
        if (config != null) {
            ClickablePreference(
                label = stringResource(id = R.string.glance_ha_forget),
                confirmationText = stringResource(id = R.string.glance_ha_forget_confirm),
            ) {
                credentials.clear()
            }
        }
    }
}

/**
 * Fold Launcher: under the Now Playing switch: include other devices at home, from which sources
 * (Google Cast receivers on the Wi-Fi, no setup; Home Assistant, optional), and which devices to
 * leave out (any Yoto is left out unless the user ticks it off).
 */
@Composable
fun HouseNowPlayingPreferences() {
    val context = LocalContext.current
    val prefs = preferenceManager2()
    val nowPlaying by prefs.smartspaceNowPlaying.getAdapter()
    val credentials = remember { HomeAssistantCredentials.get(context) }
    val config by credentials.config.collectAsState()
    val includeAdapter = prefs.smartspaceHouseNowPlaying.getAdapter()
    val castAdapter = prefs.smartspaceHouseCast.getAdapter()
    val haAdapter = prefs.smartspaceHouseHomeAssistant.getAdapter()
    val haConfigured = config?.complete == true

    ExpandAndShrink(visible = nowPlaying) {
        Column {
            SwitchPreference(
                adapter = includeAdapter,
                label = stringResource(id = R.string.glance_house_include),
                description = stringResource(id = R.string.glance_house_include_description),
            )
            ExpandAndShrink(visible = includeAdapter.state.value) {
                Column {
                    SwitchPreference(
                        adapter = castAdapter,
                        label = stringResource(id = R.string.glance_house_source_cast),
                        description = stringResource(id = R.string.glance_house_source_cast_description),
                    )
                    if (castAdapter.state.value) LocalNetworkPermissionPreference()
                    SwitchPreference(
                        adapter = haAdapter,
                        label = stringResource(id = R.string.glance_house_source_ha),
                        description = stringResource(
                            id = if (haConfigured) R.string.glance_house_source_ha_description else R.string.glance_house_source_ha_setup,
                        ),
                    )
                    HouseIgnorePreference(scanCast = castAdapter.state.value)
                }
            }
        }
    }
}

/** Android 17 asks for "Nearby devices" before an app can reach the Wi-Fi's devices; offer it when missing. */
@Composable
private fun LocalNetworkPermissionPreference() {
    if (!GoogleHomeTimerProvider.needsLocalNetworkPermission()) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var granted by remember { mutableStateOf(GoogleHomeTimerProvider.hasLocalNetworkPermission(context)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = GoogleHomeTimerProvider.hasLocalNetworkPermission(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (granted) return
    ClickablePreference(
        label = stringResource(id = R.string.glance_house_permission),
        subtitle = stringResource(id = R.string.glance_house_permission_description),
    ) {
        runCatching {
            context.startActivity(
                PermissionRequestActivity.intent(context, GoogleHomeTimerProvider.PERMISSION_LOCAL_NETWORK)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

@Composable
private fun HouseIgnorePreference(scanCast: Boolean) {
    val context = LocalContext.current
    val prefs = preferenceManager2()
    val ignoredAdapter = prefs.smartspaceHouseIgnored.getAdapter()
    val allowedAdapter = prefs.smartspaceHouseAllowed.getAdapter()
    val ignored = ignoredAdapter.state.value
    val allowed = allowedAdapter.state.value
    val haDiscovered by GlanceHomeAssistant.discovered.collectAsState()
    val castDiscovered by GlanceCast.discovered.collectAsState()
    val castLabel = stringResource(id = R.string.glance_house_source_label_cast)
    // Cast receivers first, then Home Assistant's players: (id, name, source line).
    val discovered = remember(haDiscovered, castDiscovered, castLabel) {
        castDiscovered.map { (id, name) -> Triple(id, name, castLabel) } +
            haDiscovered.map { (id, name) -> Triple(id, name, id) }
    }
    val bottomSheetHandler = bottomSheetHandler

    LaunchedEffect(scanCast) {
        if (scanCast) GlanceCast.scan(context)
    }

    fun isIgnored(id: String, name: String) =
        id in ignored || (GlanceHomeAssistant.isYoto(id, name) && id !in allowed)

    val ignoredNames = discovered.filter { (id, name) -> isIgnored(id, name) }.map { it.second }.distinct()
    ClickablePreference(
        label = stringResource(id = R.string.glance_house_ignore),
        subtitle = ignoredNames.joinToString().ifEmpty { stringResource(id = R.string.glance_house_ignore_none) },
    ) {
        val players = discovered
        bottomSheetHandler.show {
            HouseIgnoreSheet(
                players = players,
                initiallyIgnored = players.filter { (id, name) -> isIgnored(id, name) }.map { it.first }.toSet(),
                onDismiss = { bottomSheetHandler.hide() },
                onDone = { selected ->
                    val ids = players.map { it.first }.toSet()
                    val yoto = players.filter { (id, name) -> GlanceHomeAssistant.isYoto(id, name) }.map { it.first }
                    ignoredAdapter.onChange((ignored - ids) + selected)
                    allowedAdapter.onChange((allowed - ids) + yoto.filter { it !in selected })
                    bottomSheetHandler.hide()
                },
            )
        }
    }
}

@Composable
private fun HouseIgnoreSheet(
    players: List<Triple<String, String, String>>,
    initiallyIgnored: Set<String>,
    onDismiss: () -> Unit,
    onDone: (Set<String>) -> Unit,
) {
    var selected by remember { mutableStateOf(initiallyIgnored) }
    ModalBottomSheetContent(
        title = { Text(stringResource(id = R.string.glance_house_ignore)) },
        buttons = {
            OutlinedButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
            Spacer(modifier = Modifier.requiredWidth(8.dp))
            Button(onClick = { onDone(selected) }, shapes = ButtonDefaults.shapes()) {
                Text(text = stringResource(id = R.string.glance_house_done))
            }
        },
    ) {
        if (players.isEmpty()) {
            Text(
                text = stringResource(id = R.string.glance_house_ignore_empty),
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                items(players, key = { it.first }) { (id, name, source) ->
                    val checked = id in selected
                    PreferenceTemplate(
                        title = { Text(name) },
                        description = { Text(source) },
                        onClick = { selected = if (checked) selected - id else selected + id },
                        startWidget = { Checkbox(checked = checked, onCheckedChange = null) },
                        colors = ListItemDefaults.colors(
                            containerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                        ),
                    )
                }
            }
        }
    }
}
