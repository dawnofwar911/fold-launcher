package app.lawnchair.ui.preferences.about

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.lawnchair.ui.preferences.components.layout.PreferenceGroupItem
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import com.android.launcher3.R
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The Updates sheet. Origami: its notes are loaded before it opens ([UpdateNotesSheet]), so it
 * opens once at its full height (skipPartiallyExpanded) and never grows while open; it slides up
 * without a spring bounce ([SheetMotion]). [lastLoaded]: GitHub didn't answer, these are the last
 * notes this channel loaded.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChangesDialog(
    changelogState: ChangelogState?,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    lastLoaded: Boolean = false,
    offerBuild: Int = 0,
    offerVersion: String = "",
) {
    // Settings' expressive motion overshoots the sheet's expand; the sheet (and its buttons) move
    // without a bounce
    MaterialExpressiveTheme(motionScheme = SheetMotion) {
        ChangesSheet(changelogState, sheetState, onDismiss, onDownload, lastLoaded, offerBuild, offerVersion)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangesSheet(
    changelogState: ChangelogState?,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    lastLoaded: Boolean,
    offerBuild: Int,
    offerVersion: String,
) {
    val changes = changelogState?.changes.orEmpty()
    val releases = changelogState?.releases.orEmpty()
    val stable = changelogState?.stable == true
    val currentBuild = changelogState?.currentBuildNumber ?: 0
    // The offered build names the header whatever notes are shown (none, or an older offer's)
    val latestBuild = offerBuild.takeIf { it > 0 } ?: changelogState?.latestBuildNumber ?: 0
    // Origami: a stable build names versions, never commits ("1.0.0 → 1.1.0")
    val installed = OrigamiVersion.current
    val latestVersion = offerVersion.ifEmpty { changelogState?.latestVersion.orEmpty() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp),
        ) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.changes_dialog_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = if (installed.isStable && latestVersion.isNotEmpty()) {
                        stringResource(R.string.origami_changes_version_format, OrigamiVersion.display(installed), latestVersion)
                    } else {
                        stringResource(
                            R.string.changes_dialog_build_format,
                            currentBuild,
                            latestBuild,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = if (lastLoaded && changelogState != null) 4.dp else 16.dp),
                )
                if (lastLoaded && changelogState != null) {
                    Text(
                        text = stringResource(R.string.origami_changes_last_loaded),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth(),
            ) {
                when {
                    changelogState == null -> item {
                        // Offline or GitHub's limit reached (and nothing loaded before)
                        Text(
                            text = stringResource(R.string.origami_changes_offline),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    // Origami, Stable: each release's notes, newest first
                    stable -> if (releases.isEmpty()) {
                        item { NoChanges() }
                    } else {
                        itemsIndexed(releases) { index, release ->
                            PreferenceGroupItem(
                                cutTop = index != 0,
                                cutBottom = index != releases.lastIndex,
                            ) {
                                ReleaseItem(release = release)
                            }
                            Spacer(Modifier.height(3.dp))
                        }
                    }
                    // Origami, Nightly: one entry per merged pull request
                    changes.isEmpty() -> item { NoChanges() }
                    else -> itemsIndexed(changes) { index, change ->
                        PreferenceGroupItem(
                            cutTop = index != 0,
                            cutBottom = index != changes.lastIndex,
                        ) {
                            ChangeItem(change = change)
                        }
                        Spacer(Modifier.height(3.dp))
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth(),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onDownload()
                        onDismiss()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(R.string.download_update))
                }
            }
        }
    }
}

@Composable
private fun NoChanges() {
    Text(
        text = stringResource(R.string.changes_dialog_no_changes),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** Origami: a merged pull request ("Developer options hidden by default", "#116 · e39dea8 · 3h"). */
@Composable
private fun ChangeItem(
    change: UpdateNotes.Change,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    PreferenceTemplate(
        title = {
            Text(
                text = change.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        description = {
            Text(
                text = UpdateNotes.subtitle(
                    change,
                    age = getTimeAgo(context, change.date),
                    showCommit = OrigamiVersion.showsCommit(OrigamiVersion.current),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = modifier,
        onClick = { openInBrowser(context, UpdateNotes.changeUrl(OrigamiVersion.REPO_URL, change)) },
    )
}

/** Origami: one stable release and its notes: version, then headings, bullets and paragraphs. */
@Composable
private fun ReleaseItem(
    release: UpdateNotes.Release,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = release.version,
            style = MaterialTheme.typography.titleMedium,
        )
        if (release.notes.isEmpty()) {
            Text(
                text = stringResource(R.string.origami_changes_no_notes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        release.notes.forEach { block ->
            when (block) {
                is UpdateNotes.Block.Heading -> Text(
                    text = styled(block.text),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
                is UpdateNotes.Block.Bullet -> Row(
                    modifier = Modifier.padding(start = (block.level * 16).dp, top = 4.dp),
                ) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(14.dp),
                    )
                    Text(text = styled(block.text), style = MaterialTheme.typography.bodyMedium)
                }
                is UpdateNotes.Block.Paragraph -> Text(
                    text = styled(block.text),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** `**bold**` as bold, the rest plain. */
private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    UpdateNotes.spans(text).forEach { span ->
        if (span.bold) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
        } else {
            append(span.text)
        }
    }
}

private fun openInBrowser(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun getTimeAgo(context: Context, dateString: String): String {
    return try {
        val commitDate = Instant.parse(dateString)
        val currentTime = Instant.now()
        val diffMillis = currentTime.toEpochMilli() - commitDate.toEpochMilli()

        when {
            diffMillis < TimeUnit.MINUTES.toMillis(1) -> {
                context.getString(R.string.time_just_now)
            }

            diffMillis < TimeUnit.HOURS.toMillis(1) -> {
                val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis)
                context.resources.getQuantityString(R.plurals.time_minutes_ago, minutes.toInt(), minutes)
            }

            diffMillis < TimeUnit.DAYS.toMillis(1) -> {
                val hours = TimeUnit.MILLISECONDS.toHours(diffMillis)
                context.resources.getQuantityString(R.plurals.time_hours_ago, hours.toInt(), hours)
            }

            diffMillis < TimeUnit.DAYS.toMillis(7) -> {
                val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                context.resources.getQuantityString(R.plurals.time_days_ago, days.toInt(), days)
            }

            diffMillis < TimeUnit.DAYS.toMillis(30) -> {
                val weeks = TimeUnit.MILLISECONDS.toDays(diffMillis) / 7
                context.resources.getQuantityString(R.plurals.time_weeks_ago, weeks.toInt(), weeks)
            }

            diffMillis < TimeUnit.DAYS.toMillis(365) -> {
                val months = TimeUnit.MILLISECONDS.toDays(diffMillis) / 30
                context.resources.getQuantityString(R.plurals.time_months_ago, months.toInt(), months)
            }

            else -> {
                val years = TimeUnit.MILLISECONDS.toDays(diffMillis) / 365
                context.resources.getQuantityString(R.plurals.time_years_ago, years.toInt(), years)
            }
        }
    } catch (e: Exception) {
        // If date parsing fails, fallback to date prefix
        dateString.substringBefore("T")
    }
}

/**
 * Standard motion with the spatial springs critically damped: the sheet slides up and stops, no
 * overshoot (the stiffness of standard motion). Effects (colour, alpha) as standard.
 */
private object SheetMotion : MotionScheme by MotionScheme.standard() {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1400f)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 300f)
}
