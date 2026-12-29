package app.lawnchair.ui.preferences.destinations

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import app.lawnchair.smartspace.glance.GlanceApi
import app.lawnchair.smartspace.glance.GlanceCardStore
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TextPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import com.android.launcher3.R
import dev.dawnofwar911.core.protocol.Packages

/**
 * Origami: settings for the open At a Glance API (docs/GLANCE_API.md).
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
        ClickablePreference(
            label = stringResource(id = R.string.glance_api_guide),
            subtitle = stringResource(id = R.string.glance_api_guide_description),
        ) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GUIDE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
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
                label = stringResource(id = R.string.glance_api_test),
                subtitle = stringResource(id = R.string.glance_api_test_description),
            ) {
                val now = System.currentTimeMillis()
                store.post(
                    GlanceApi.Card(
                        id = "fold_test", title = context.getString(R.string.glance_api_test_title),
                        subtitle = context.getString(R.string.glance_api_test_subtitle), icon = "info",
                        score = GlanceApi.scoreFor("high"), expiresAt = now + 60_000L, tapUri = null, postedAt = now,
                    ),
                )
            }
            ClickablePreference(
                label = stringResource(id = R.string.glance_api_copy_ha),
                subtitle = stringResource(id = R.string.glance_api_copy_ha_description),
            ) {
                copy(context, context.getString(R.string.glance_api_copy_ha), homeAssistantExample(key))
            }
            ClickablePreference(
                label = stringResource(id = R.string.glance_api_copy_tasker),
                subtitle = stringResource(id = R.string.glance_api_copy_tasker_description),
            ) {
                copy(context, context.getString(R.string.glance_api_copy_tasker), taskerExample(key))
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

private const val LAUNCHER_PACKAGE = Packages.ORIGAMI
private const val GUIDE_URL = "https://github.com/dawnofwar911/origami/blob/main/docs/GLANCE_API.md"

private fun copy(context: Context, label: String, text: String) {
    context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(label, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, context.getString(R.string.glance_api_example_copied), Toast.LENGTH_SHORT).show()
    }
}

/** A ready-to-paste Home Assistant action (Developer tools → Actions, or an automation). */
private fun homeAssistantExample(key: String) = """
action: notify.mobile_app_YOUR_PHONE
data:
  message: command_broadcast_intent
  data:
    intent_package_name: $LAUNCHER_PACKAGE
    intent_action: ${GlanceApi.ACTION_POST}
    intent_extras: >-
      id:test,title:Hello from Home Assistant,priority:high,expires_in_s:300,key:$key
""".trimStart()

/** A Tasker Run Shell command (Code → Run Shell). */
private fun taskerExample(key: String) =
    "am broadcast -p $LAUNCHER_PACKAGE -a ${GlanceApi.ACTION_POST} " +
        "--es id test --es title \"Hello from Tasker\" --es priority high --es expires_in_s 300 --es key $key"
