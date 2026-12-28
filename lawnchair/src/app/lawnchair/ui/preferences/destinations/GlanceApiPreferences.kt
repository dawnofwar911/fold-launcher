package app.lawnchair.ui.preferences.destinations

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import app.lawnchair.smartspace.glance.GlanceCardStore
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TextPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import com.android.launcher3.R

/**
 * Fold Launcher: settings for the open At a Glance API (docs/GLANCE_API.md).
 * Turn the open receiver on, copy or replace the key, list trusted apps, clear posted cards.
 */
@Composable
fun GlanceApiPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val store = remember { GlanceCardStore.get(context) }
    val allowOpen by store.allowOpen.collectAsState()
    val key by store.key.collectAsState()
    val trusted by store.trustedPackages.collectAsState()
    val cards by store.cards.collectAsState()

    PreferenceGroup(
        heading = stringResource(id = R.string.glance_api_heading),
        modifier = modifier.padding(top = 8.dp),
    ) {
        SwitchPreference(
            checked = allowOpen,
            onCheckedChange = store::setAllowOpen,
            label = stringResource(id = R.string.glance_api_allow),
            description = stringResource(id = R.string.glance_api_allow_description),
        )
        if (allowOpen) {
            val copied = stringResource(id = R.string.glance_api_key_copied)
            ClickablePreference(
                label = stringResource(id = R.string.glance_api_key),
                subtitle = stringResource(id = R.string.glance_api_key_description, key),
            ) {
                context.getSystemService<ClipboardManager>()
                    ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.glance_api_key), key))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                }
            }
            ClickablePreference(
                label = stringResource(id = R.string.glance_api_new_key),
                subtitle = stringResource(id = R.string.glance_api_new_key_description),
                confirmationText = stringResource(id = R.string.glance_api_new_key_confirm),
            ) {
                store.regenerateKey()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val none = stringResource(id = R.string.glance_api_trusted_none)
                val hint = stringResource(id = R.string.glance_api_trusted_description)
                TextPreference(
                    value = trusted,
                    onChange = store::setTrustedPackages,
                    label = stringResource(id = R.string.glance_api_trusted),
                    description = { value -> if (value.isBlank()) "$none · $hint" else value },
                )
            }
        }
        if (cards.isNotEmpty()) {
            ClickablePreference(
                label = stringResource(id = R.string.glance_api_clear),
                subtitle = pluralStringResource(id = R.plurals.glance_api_clear_description, cards.size, cards.size),
            ) {
                store.clear()
            }
        }
    }
}
