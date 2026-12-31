package app.lawnchair.backup.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.widget.Toast
import app.lawnchair.backup.SafetyBackups
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceResizeBackup
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.navigation.RestoreBackup
import com.android.launcher3.R
import java.io.File
import java.util.Base64

/**
 * Origami: Backup & restore's safety backups, taken automatically before each restore and layout
 * import ([SafetyBackups]). "Undo last restore" opens the newest in the normal restore screen,
 * which shows what it holds and restores it (taking a safety backup of its own first).
 */
@Composable
fun SafetyBackupsGroup() {
    val context = LocalContext.current
    val navController = LocalNavController.current
    var backups by remember { mutableStateOf(SafetyBackups.list(context)) }
    var glanceCopy by remember { mutableStateOf(GlanceResizeBackup.info(context)) }
    LifecycleResumeEffect(Unit) {
        backups = SafetyBackups.list(context)
        glanceCopy = GlanceResizeBackup.info(context)
        onPauseOrDispose { }
    }
    if (backups.isEmpty() && glanceCopy == null) return

    fun open(file: File) {
        val base64Uri = Base64.getEncoder().encodeToString(Uri.fromFile(file).toString().toByteArray())
        navController.navigate(RestoreBackup(base64Uri))
    }

    fun whenTaken(file: File): String {
        val at = SafetyBackups.takenAt(file)?.time ?: file.lastModified()
        return DateUtils.formatDateTime(
            context,
            at,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )
    }

    PreferenceGroup(heading = stringResource(R.string.origami_safety_backups_heading)) {
        // Origami: the copy of the home screen taken before the last Glance resize moved anything
        glanceCopy?.let { copy -> GlanceResizeRestoreRow(copy) }
        val latest = backups.firstOrNull() ?: return@PreferenceGroup
        val isImport = SafetyBackups.reasonOf(context, latest) == SafetyBackups.REASON_IMPORT
        ClickablePreference(
            label = stringResource(if (isImport) R.string.origami_undo_last_import else R.string.origami_undo_last_restore),
            subtitle = stringResource(R.string.origami_safety_backup_description, whenTaken(latest)),
            onClick = { open(latest) },
        )
        backups.drop(1).forEach { file ->
            ClickablePreference(
                label = whenTaken(file),
                subtitle = stringResource(R.string.origami_older_safety_backups_description),
                onClick = { open(file) },
            )
        }
    }
}

@Composable
private fun GlanceResizeRestoreRow(copy: GlanceResizeBackup.Info) {
    val context = LocalContext.current
    val taken = DateUtils.formatDateTime(
        context,
        copy.at,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    val width = stringResource(if (copy.width == GlancePlacement.WIDTH_FULL) R.string.glance_width_full else R.string.glance_width_normal)
    run {
        ClickablePreference(
            label = stringResource(R.string.glance_resize_restore),
            subtitle = stringResource(R.string.glance_resize_restore_description, taken, stringResource(R.string.glance_resize_size, copy.rows, width)),
            confirmationText = stringResource(R.string.glance_resize_restore_confirm),
            onClick = {
                GlanceResizeBackup.restoreAsync(context) { ok ->
                    Toast.makeText(
                        context,
                        if (ok) R.string.glance_resize_restore_done else R.string.glance_resize_restore_none,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}
