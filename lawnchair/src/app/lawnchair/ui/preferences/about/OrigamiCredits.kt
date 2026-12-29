package app.lawnchair.ui.preferences.about

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.navigation.AboutLicenses
import com.android.launcher3.R

/*
 * Origami: one Credits row in About. Origami is based on Lawnchair and AOSP Launcher3 (Apache
 * License 2.0); the row opens a small dialog with the licence notice and the links.
 */

@Composable
fun OrigamiCreditsPreference(modifier: Modifier = Modifier) {
    var showDialog by remember { mutableStateOf(false) }
    ClickablePreference(
        label = stringResource(R.string.origami_credits),
        subtitle = stringResource(R.string.origami_credits_summary),
        modifier = modifier,
        onClick = { showDialog = true },
    )
    if (showDialog) {
        OrigamiCreditsDialog(onDismiss = { showDialog = false })
    }
}

@Composable
private fun OrigamiCreditsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.origami_credits)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.origami_credits_licence),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                CreditsLink(stringResource(R.string.origami_credits_lawnchair_site)) {
                    context.openCreditsUrl(LAWNCHAIR_SITE)
                }
                CreditsLink(stringResource(R.string.origami_credits_lawnchair_contributors)) {
                    context.openCreditsUrl(LAWNCHAIR_CONTRIBUTORS)
                }
                CreditsLink(stringResource(R.string.origami_credits_launcher3)) {
                    context.openCreditsUrl(LAUNCHER3_SOURCE)
                }
                CreditsLink(stringResource(R.string.origami_credits_licences)) {
                    onDismiss()
                    navController.navigate(route = AboutLicenses)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}

@Composable
private fun CreditsLink(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text = label, modifier = Modifier.fillMaxWidth())
    }
}

private fun Context.openCreditsUrl(url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    if (intent.resolveActivity(packageManager) != null) {
        startActivity(intent)
    }
}

private const val LAWNCHAIR_SITE = "https://lawnchair.app"
private const val LAWNCHAIR_CONTRIBUTORS = "https://github.com/LawnchairLauncher/lawnchair/graphs/contributors"
private const val LAUNCHER3_SOURCE = "https://android.googlesource.com/platform/packages/apps/Launcher3/"
