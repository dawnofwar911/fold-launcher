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

package app.lawnchair.backup.ui

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.backup.RestoreLogic
import app.lawnchair.backup.SafetyBackups
import app.lawnchair.backup.preview.HomePreviewConfirmRow
import app.lawnchair.backup.preview.HomePreviewSources
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.GlanceResizeBackup
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.destinations.OrigamiAnchor
import app.lawnchair.ui.preferences.destinations.OrigamiNavRow
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.navigation.RestoreBackup
import com.android.launcher3.R
import java.io.File
import java.util.Base64
import kotlinx.coroutines.launch

/**
 * Origami (Option C, 1 Jan 2027): the Undo group of Backup & import. It is always there, with the
 * same two rows in the same place, so the page never changes shape after a restore or an import:
 *
 * - **Undo last import** (or **Undo last restore**, when that came last): the newest safety backup
 *   ([SafetyBackups], home screen and settings), opened in the normal restore screen. This one row
 *   replaces the two that undid the same import (the layout importer's own "Undo import" and the
 *   Safety backups group's "Undo last import (full)"). The layout importer's home-screen-only
 *   snapshot is used only when it is newer than any safety backup (the safety backup failed).
 *   Nothing to undo: the row is shown greyed out.
 * - **Older safety backups**: the rest of them, on their own page ([OlderSafetyBackupsContent]).
 *
 * The copy taken before a Glance resize moved things (only while one is kept) comes last, so the
 * rows above it never move. One grey line under the group says when safety backups are saved.
 */
@Composable
fun BackupUndoGroup(olderPage: OrigamiPageId) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf(SafetyBackups.list(context)) }
    var layoutUndoAt by remember { mutableStateOf(LayoutImporter.undoTakenAt(context)) }
    var glanceCopy by remember { mutableStateOf(GlanceResizeBackup.info(context)) }
    fun reload() {
        backups = SafetyBackups.list(context)
        layoutUndoAt = LayoutImporter.undoTakenAt(context)
        glanceCopy = GlanceResizeBackup.info(context)
    }
    LifecycleResumeEffect(Unit) {
        reload()
        onPauseOrDispose { }
    }
    val latest = backups.firstOrNull()
    val latestAt = latest?.let { takenAtMillis(it) }
    val undo = UndoChoice.of(latestAt, layoutUndoAt)

    PreferenceGroup(
        heading = stringResource(R.string.origami_section_undo),
        description = stringResource(R.string.origami_safety_backup_footer),
    ) {
        OrigamiAnchor("undo_import", icon = Icons.AutoMirrored.Outlined.Undo) {
            when (undo) {
                UndoChoice.SAFETY_BACKUP -> {
                    val file = latest!!
                    val reason = SafetyBackups.reasonOf(context, file)
                    ClickablePreference(
                        label = stringResource(
                            when (reason) {
                                SafetyBackups.REASON_RESTORE -> R.string.origami_undo_restore
                                SafetyBackups.REASON_SEPARATE -> R.string.origami_undo_separate
                                SafetyBackups.REASON_INNER_COPY, SafetyBackups.REASON_INNER_FRESH -> R.string.origami_undo_inner
                                else -> R.string.origami_undo_import
                            },
                        ),
                        subtitle = stringResource(R.string.origami_undo_from, whenTaken(context, file)),
                        onClick = { navController.navigate(RestoreBackup(encode(file))) },
                    )
                }
                // Origami: asks with the home it puts back (cover and inner screen)
                UndoChoice.LAYOUT_SNAPSHOT -> HomePreviewConfirmRow(
                    label = stringResource(R.string.origami_undo_import),
                    subtitle = stringResource(R.string.origami_undo_home_only),
                    confirmationText = stringResource(R.string.fold_undo_layout_import_confirm),
                    load = { HomePreviewSources.layoutImportUndo(context) },
                    onConfirm = {
                        scope.launch {
                            val ok = runCatching { LayoutImporter.undo(context) }.getOrDefault(false)
                            reload()
                            Toast.makeText(
                                context,
                                if (ok) R.string.fold_undo_layout_import_done else R.string.fold_undo_layout_import_error,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
                UndoChoice.NOTHING -> PreferenceTemplate(
                    title = { Text(stringResource(R.string.origami_undo_import)) },
                    description = { Text(stringResource(R.string.origami_undo_nothing)) },
                    enabled = false,
                )
            }
        }
        val older = (backups.size - 1).coerceAtLeast(0)
        OrigamiNavRow(
            olderPage,
            subtitle = if (older > 0) {
                stringResource(R.string.origami_older_safety_backups_count, older, RestoreLogic.SAFETY_KEEP)
            } else {
                stringResource(R.string.origami_older_safety_backups_none, RestoreLogic.SAFETY_KEEP)
            },
            anchor = "older_backups",
            icon = Icons.Outlined.History,
        )
        // Only while a copy from before a Glance resize is kept: last, so nothing above it moves
        glanceCopy?.let { copy -> GlanceResizeRestoreRow(copy) }
    }
}

/** Which undo the Undo row offers. */
enum class UndoChoice {
    SAFETY_BACKUP,
    LAYOUT_SNAPSHOT,
    NOTHING,
    ;

    companion object {
        /** Slack between the layout snapshot and the safety backup taken with it (same import). */
        const val SAME_IMPORT_MS = 5 * 60 * 1000L

        /**
         * The newest safety backup (taken at [safetyAt]) unless the layout importer's snapshot
         * (taken at [layoutAt]) is clearly newer: then that import's safety backup is missing.
         */
        fun of(safetyAt: Long?, layoutAt: Long?): UndoChoice = when {
            safetyAt == null && layoutAt == null -> NOTHING
            safetyAt == null -> LAYOUT_SNAPSHOT
            layoutAt != null && layoutAt > safetyAt + SAME_IMPORT_MS -> LAYOUT_SNAPSHOT
            else -> SAFETY_BACKUP
        }
    }
}

/**
 * Backup & import › Older safety backups: every safety backup but the newest (that one is the
 * Undo row), newest first, each opening the restore screen, which shows what it holds.
 */
@Composable
fun OlderSafetyBackupsContent() {
    val context = LocalContext.current
    val navController = LocalNavController.current
    var backups by remember { mutableStateOf(SafetyBackups.list(context)) }
    LifecycleResumeEffect(Unit) {
        backups = SafetyBackups.list(context)
        onPauseOrDispose { }
    }
    val older = backups.drop(1)
    if (older.isEmpty()) {
        Text(
            text = stringResource(R.string.origami_older_safety_backups_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
        )
        return
    }
    PreferenceGroup(description = stringResource(R.string.origami_safety_backup_footer)) {
        older.forEach { file ->
            val reason = when (SafetyBackups.reasonOf(context, file)) {
                SafetyBackups.REASON_RESTORE -> R.string.origami_safety_backup_before_restore
                SafetyBackups.REASON_IMPORT -> R.string.origami_safety_backup_before_import
                SafetyBackups.REASON_SEPARATE -> R.string.origami_safety_backup_before_separate
                SafetyBackups.REASON_INNER_COPY -> R.string.origami_safety_backup_before_inner_copy
                SafetyBackups.REASON_INNER_FRESH -> R.string.origami_safety_backup_before_inner_fresh
                else -> R.string.origami_safety_backup_before_other
            }
            OrigamiAnchor("backup_" + file.name, icon = Icons.Outlined.History) {
                ClickablePreference(
                    label = whenTaken(context, file),
                    subtitle = stringResource(reason),
                    onClick = { navController.navigate(RestoreBackup(encode(file))) },
                )
            }
        }
    }
}

private fun encode(file: File): String =
    Base64.getEncoder().encodeToString(Uri.fromFile(file).toString().toByteArray())

private fun takenAtMillis(file: File): Long = SafetyBackups.takenAt(file)?.time ?: file.lastModified()

private fun whenTaken(context: Context, file: File): String = DateUtils.formatDateTime(
    context,
    takenAtMillis(file),
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
)

@Composable
private fun GlanceResizeRestoreRow(copy: GlanceResizeBackup.Info) {
    val context = LocalContext.current
    val taken = DateUtils.formatDateTime(
        context,
        copy.at,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    val width = stringResource(if (copy.width == GlancePlacement.WIDTH_FULL) R.string.glance_width_full else R.string.glance_width_normal)
    // Same undo icon (and so the same indent) as the Undo row and Older safety backups
    OrigamiAnchor("glance_resize_restore", icon = Icons.AutoMirrored.Outlined.Undo) {
        // Origami: asks with the home it puts back (cover and inner screen)
        HomePreviewConfirmRow(
            label = stringResource(R.string.glance_resize_restore),
            subtitle = stringResource(R.string.glance_resize_restore_description, taken, stringResource(R.string.glance_resize_size, copy.rows, width)),
            confirmationText = stringResource(R.string.glance_resize_restore_confirm),
            load = { HomePreviewSources.glanceResizeCopy(context) },
            onConfirm = {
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
