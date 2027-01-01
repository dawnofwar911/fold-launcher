/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.SmartspaceMode
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import com.android.launcher3.R

/**
 * Origami: chooses the Enhanced Glance app as the Glance provider. Asks for the read permission if
 * it isn't granted yet (the client re-checks when the dialog closes) and re-checks the connection.
 */
fun chooseEnhancedGlanceApp(
    context: Context,
    adapter: PreferenceAdapter<SmartspaceMode>,
    permissionLauncher: ActivityResultLauncher<Intent>?,
) {
    val client = EnhancedGlanceAppClient.get(context)
    adapter.onChange(EnhancedGlanceAppSmartspace)
    if (!client.hasPermission()) {
        val intent = client.permissionIntent(context)
        if (permissionLauncher != null) {
            runCatching { permissionLauncher.launch(intent) }
        } else {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    client.refresh()
}

/** Origami: the permission dialog, re-checking the client when it closes. */
@Composable
fun rememberEnhancedGlancePermissionLauncher(onResult: () -> Unit = {}): ActivityResultLauncher<Intent> {
    val context = LocalContext.current
    return rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        EnhancedGlanceAppClient.get(context).refresh()
        onResult()
    }
}

/**
 * Origami: offered once while Enhanced Glance is installed and another provider is chosen:
 * "Use the Enhanced Glance app" or "Not now" (which hides it for good).
 */
@Composable
fun EnhancedGlanceAppOffer(
    adapter: PreferenceAdapter<SmartspaceMode>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { EnhancedGlanceAppClient.get(context) }
    val installed by client.installed.collectAsState()
    var dismissed by remember { mutableStateOf(client.offerDismissed) }
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher()

    if (!installed || dismissed || adapter.state.value == EnhancedGlanceAppSmartspace) return

    PreferenceGroup(
        heading = stringResource(id = R.string.enhanced_glance_app_offer_title),
        modifier = modifier.padding(top = 8.dp),
    ) {
        // The explanation sits in the card under "Use", not as loose text below the group
        ClickablePreference(
            label = stringResource(id = R.string.enhanced_glance_app_offer_use),
            subtitle = stringResource(id = R.string.enhanced_glance_app_offer_description),
        ) {
            client.offerDismissed = true
            dismissed = true
            chooseEnhancedGlanceApp(context, adapter, permissionLauncher)
        }
        ClickablePreference(label = stringResource(id = R.string.enhanced_glance_app_offer_not_now)) {
            client.offerDismissed = true
            dismissed = true
        }
    }
}

/** Origami: settings while the Enhanced Glance app is the provider: status, access, open the app. */
@Composable
fun EnhancedGlanceAppPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { EnhancedGlanceAppClient.get(context) }
    val status by client.status.collectAsState()
    val installed by client.installed.collectAsState()
    // Re-read after the permission dialog closes (the status flow follows once the client re-checks).
    var permitted by remember { mutableStateOf(client.hasPermission()) }
    val permissionLauncher = rememberEnhancedGlancePermissionLauncher { permitted = client.hasPermission() }

    LaunchedEffect(Unit) {
        client.refresh()
        permitted = client.hasPermission()
    }

    PreferenceGroup(
        heading = stringResource(id = R.string.enhanced_glance_app_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        val statusText = stringResource(id = statusRes(status, installed, permitted))
        val fallbackNote = stringResource(id = R.string.enhanced_glance_app_fallback_note)
        // The fallback note sits in the Status card, not as loose text below the group
        PreferenceTemplate(
            title = { Text(text = stringResource(id = R.string.enhanced_glance_app_status)) },
            description = {
                Column {
                    Text(text = statusText)
                    Text(text = fallbackNote, modifier = Modifier.padding(top = 4.dp))
                }
            },
        )
        if (installed) {
            if (!permitted || status == EnhancedGlanceAppClient.Status.NO_PERMISSION) {
                ClickablePreference(
                    label = stringResource(id = R.string.enhanced_glance_app_allow),
                    subtitle = stringResource(id = R.string.enhanced_glance_app_allow_description),
                ) {
                    runCatching { permissionLauncher.launch(client.permissionIntent(context)) }
                }
            }
            ClickablePreference(
                label = stringResource(id = R.string.enhanced_glance_app_open),
                subtitle = stringResource(id = R.string.enhanced_glance_app_open_description),
            ) {
                app.lawnchair.util.EnhancedAppLinks.openSettings(context, client.appPackage())
            }
            GlanceWidePreference()
        } else {
            EnhancedGlanceGetLink()
        }
    }
}

internal fun statusRes(status: EnhancedGlanceAppClient.Status, installed: Boolean, permitted: Boolean): Int = when {
    !installed && status != EnhancedGlanceAppClient.Status.UNSUPPORTED -> R.string.enhanced_glance_app_status_not_installed
    else -> when (status) {
        EnhancedGlanceAppClient.Status.IDLE ->
            if (permitted) R.string.enhanced_glance_app_status_idle else R.string.enhanced_glance_app_status_no_permission
        EnhancedGlanceAppClient.Status.NOT_INSTALLED -> R.string.enhanced_glance_app_status_not_installed
        EnhancedGlanceAppClient.Status.UNSUPPORTED -> R.string.enhanced_glance_app_status_unsupported
        EnhancedGlanceAppClient.Status.NO_PERMISSION -> R.string.enhanced_glance_app_status_no_permission
        EnhancedGlanceAppClient.Status.CONNECTING -> R.string.enhanced_glance_app_status_connecting
        EnhancedGlanceAppClient.Status.CONNECTED -> R.string.enhanced_glance_app_status_connected
        EnhancedGlanceAppClient.Status.EMPTY -> R.string.enhanced_glance_app_status_empty
        EnhancedGlanceAppClient.Status.FAILED -> R.string.enhanced_glance_app_status_failed
    }
}

/**
 * Origami: in place of Origami's own Glance ranking settings while the Enhanced Glance app is the
 * provider. The app's order is authoritative, so its priorities live in its own settings screen.
 */
@Composable
fun EnhancedGlanceAppOrderLink(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { EnhancedGlanceAppClient.get(context) }
    ClickablePreference(
        label = stringResource(id = R.string.enhanced_glance_app_order),
        subtitle = stringResource(id = R.string.enhanced_glance_app_order_description),
        modifier = modifier,
    ) {
        app.lawnchair.util.EnhancedAppLinks.openSettings(context, client.appPackage())
    }
}

/**
 * Origami: glance-wide v1. Only here, under Enhanced Glance while it is the provider and installed:
 * the wide layout itself is chosen in Enhanced Glance; Origami only decides whether the Glance may
 * span the unfolded inner screen.
 */
@Composable
fun GlanceWidePreference(
    modifier: Modifier = Modifier,
) {
    // Inner screen only (ScreenOnly): one value, shown and editable on both screens
    val screen by app.lawnchair.preferences.ScreenScope.uiState.collectAsState()
    val shown = app.lawnchair.preferences.ScreenOnly.shown("glance_wide_inner", screen)
    val on = preferenceManager2().glanceWideInner.getAdapter()
    val width = preferenceManager2().glanceWidth.getAdapter().state.value
    val placement = preferenceManager2().glancePlacement.getAdapter().state.value
    // Wide needs a Glance at least 600 dp wide: say how while the built-in Glance is half width
    val hint = on.state.value && placement != app.lawnchair.smartspace.glance.GlancePlacement.FREE &&
        width != app.lawnchair.smartspace.glance.GlancePlacement.WIDTH_FULL
    app.lawnchair.ui.preferences.components.layout.ExpandAndShrink(visible = shown) {
        // Inner screen only: shown on the cover too, with a grey "Inner screen" hint
        app.lawnchair.ui.preferences.components.ScreenOnlyGate(app.lawnchair.preferences.ScreenScope.Screen.INNER) {
            SwitchPreference(
                adapter = on,
                label = stringResource(id = R.string.glance_wide_inner),
                description = stringResource(id = R.string.glance_wide_inner_description) +
                    if (hint) "\n" + stringResource(id = R.string.glance_wide_inner_hint) else "",
                modifier = modifier,
            )
        }
    }
}
