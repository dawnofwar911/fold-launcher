package app.lawnchair.ui.preferences.destinations

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.backup.ui.SafetyBackupsGroup
import app.lawnchair.backup.layoutimport.ui.importLayoutOpener
import app.lawnchair.backup.ui.restoreBackupOpener
import app.lawnchair.backup.ui.restoreNovaBackupOpener
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.navigation.CreateBackup
import com.android.launcher3.R
import kotlinx.coroutines.launch

@Composable
fun BackupAndRestorePreference(
    modifier: Modifier = Modifier,
) {
    PreferenceLayout(
        label = stringResource(R.string.backup_and_restore_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup {
            NavigationActionPreference(
                label = stringResource(R.string.create_backup),
                subtitle = stringResource(R.string.create_backup_description),
                destination = CreateBackup,
            )
            ClickablePreference(
                label = stringResource(R.string.restore_backup),
                subtitle = stringResource(R.string.restore_backup_description),
                onClick = restoreBackupOpener(),
            )
        }
        // Origami: undo a restore or an import from the safety backup taken just before it
        SafetyBackupsGroup()
        PreferenceGroup {
            ClickablePreference(
                label = stringResource(R.string.restore_nova_backup),
                subtitle = stringResource(R.string.restore_nova_backup_description),
                onClick = restoreNovaBackupOpener(),
            )
        }
        // Fold: import a home screen layout file (e.g. transcribed from another launcher), and undo it
        PreferenceGroup {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            var canUndo by remember { mutableStateOf(LayoutImporter.hasUndo(context)) }
            LifecycleResumeEffect(Unit) {
                canUndo = LayoutImporter.hasUndo(context)
                onPauseOrDispose { }
            }
            ClickablePreference(
                label = stringResource(R.string.fold_import_layout),
                subtitle = stringResource(R.string.fold_import_layout_description),
                onClick = importLayoutOpener(),
            )
            if (canUndo) {
                ClickablePreference(
                    label = stringResource(R.string.fold_undo_layout_import),
                    subtitle = stringResource(R.string.fold_undo_layout_import_description),
                    confirmationText = stringResource(R.string.fold_undo_layout_import_confirm),
                    onClick = {
                        scope.launch {
                            val ok = runCatching { LayoutImporter.undo(context) }.getOrDefault(false)
                            canUndo = LayoutImporter.hasUndo(context)
                            Toast.makeText(
                                context,
                                if (ok) R.string.fold_undo_layout_import_done else R.string.fold_undo_layout_import_error,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
            }
        }
    }
}
