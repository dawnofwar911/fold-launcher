package app.lawnchair.ui.preferences.components

import android.content.SharedPreferences
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.lawnchair.folderstyle.FoldFolderStyle
import app.lawnchair.preferences.PerScreenPageKeys
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken

/**
 * Fold: the Cover / Inner pill in the top app bar's actions of a Settings page that holds
 * per-screen settings, shown only while separate settings for the cover and the inner screen are
 * on. Two segments, a closed phone (the cover) and an open one (the inner screen); the lit one is
 * the screen whose settings the page shows and changes. It follows the hinge: Settings edits the
 * screen the phone is using, and switches as soon as it's folded or unfolded. Tapping the other
 * segment peeks at that screen's settings: the pill takes the tertiary (cool) tint and the page
 * says which screen it edits under its title ([perScreenSubtitle]) until the next fold or unfold,
 * or until Settings is opened again (afresh, or after more than 10 s away). A dot on the pill means a setting on this page differs between the
 * screens ([pageKeys]).
 */
@Composable
fun PerScreenPill(
    modifier: Modifier = Modifier,
    pageKeys: PerScreenPageKeys? = null,
    // Origami: long-press opens "Separate settings for each screen" (the sheet); there is no row for it
    onLongClick: (() -> Unit)? = rememberPerScreenSheet(),
) {
    val ui by ScreenScope.uiState.collectAsState()
    if (!ui.enabled) return
    val context = LocalContext.current
    val msdl = remember(context) { MSDLPlayerWrapper.INSTANCE.get(context) }
    val cover = ui.editing == ScreenScope.Screen.COVER
    val differs = rememberPageDiffers(pageKeys)
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        if (ui.peeking) colors.tertiaryContainer else colors.surfaceContainerHighest,
        label = "perScreenPillContainer",
    )
    val indicator by animateColorAsState(
        if (ui.peeking) colors.tertiary else colors.primary,
        label = "perScreenPillIndicator",
    )
    val selectedIcon by animateColorAsState(
        if (ui.peeking) colors.onTertiary else colors.onPrimary,
        label = "perScreenPillSelectedIcon",
    )
    val otherIcon by animateColorAsState(
        if (ui.peeking) colors.onTertiaryContainer else colors.onSurfaceVariant,
        label = "perScreenPillOtherIcon",
    )
    val offset by animateDpAsState(
        targetValue = if (cover) 0.dp else PillSegmentWidth,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "perScreenPillSlide",
    )
    val pick: (ScreenScope.Screen) -> Unit = { screen ->
        if (screen != ui.editing) {
            msdl.playToken(MSDLToken.TAP_LOW_EMPHASIS)
            ScreenScope.setEditScreen(screen)
        }
    }
    val other = if (cover) ScreenScope.Screen.INNER else ScreenScope.Screen.COVER
    val description = stringResource(
        if (cover) R.string.fold_per_screen_pill_cover else R.string.fold_per_screen_pill_inner,
    )
    val actionLabel = stringResource(
        if (cover) R.string.fold_per_screen_pill_action_inner else R.string.fold_per_screen_pill_action_cover,
    )
    val perScreenLabel = stringResource(R.string.fold_per_screen_label)
    val peekState = stringResource(R.string.fold_per_screen_pill_peeking)
    val differsState = stringResource(R.string.fold_per_screen_pill_differs)
    Box(
        modifier = modifier
            .padding(horizontal = 4.dp)
            .clearAndSetSemantics {
                contentDescription = description
                val states = listOfNotNull(peekState.takeIf { ui.peeking }, differsState.takeIf { differs })
                if (states.isNotEmpty()) stateDescription = states.joinToString(". ")
                role = Role.Button
                onClick(label = actionLabel) {
                    pick(other)
                    true
                }
                val longClick = onLongClick
                if (longClick != null) {
                    this.onLongClick(label = perScreenLabel) {
                        longClick()
                        true
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .height(PillHeight)
                .width(PillSegmentWidth * 2 + PillPadding * 2)
                .clip(CircleShape)
                .background(container)
                .padding(PillPadding),
        ) {
            // The lit segment, sliding between the two
            Box(
                modifier = Modifier
                    .offset { IntOffset(offset.roundToPx(), 0) }
                    .width(PillSegmentWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(indicator),
            )
            Row(modifier = Modifier.fillMaxHeight()) {
                PillSegment(
                    icon = closedPhoneIcon,
                    tint = if (cover) selectedIcon else otherIcon,
                    onClick = { pick(ScreenScope.Screen.COVER) },
                    onLongClick = onLongClick,
                )
                PillSegment(
                    icon = openPhoneIcon,
                    tint = if (cover) otherIcon else selectedIcon,
                    onClick = { pick(ScreenScope.Screen.INNER) },
                    onLongClick = onLongClick,
                )
            }
        }
        AnimatedVisibility(
            visible = differs,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 2.dp, y = (-2).dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PillSegment(icon: ImageVector, tint: Color, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(PillSegmentWidth)
            .fillMaxHeight()
            .clip(CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * Fold: "Editing Cover screen" / "Editing Inner screen" under a page's title while the page peeks
 * at the screen that isn't in use (null otherwise, and with separate settings off).
 */
@Composable
fun perScreenSubtitle(): (@Composable () -> Unit)? {
    val ui by ScreenScope.uiState.collectAsState()
    if (!ui.enabled || !ui.peeking) return null
    val text = stringResource(
        if (ui.editing == ScreenScope.Screen.COVER) R.string.fold_per_screen_editing_cover else R.string.fold_per_screen_editing_inner,
    )
    return {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1,
        )
    }
}

/**
 * Whether a per-screen setting on the page ([pageKeys]) differs between the screens, kept up to
 * date as settings change (launcher SharedPreferences, Folder style, the DataStore).
 */
@Composable
private fun rememberPageDiffers(pageKeys: PerScreenPageKeys?): Boolean {
    if (pageKeys == null) return false
    val context = LocalContext.current
    val keys = pageKeys.keys
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        val launcherPrefs = LauncherPrefs.getPrefs(context)
        val folderPrefs = FoldFolderStyle.rawPrefs(context)
        launcherPrefs.registerOnSharedPreferenceChangeListener(listener)
        folderPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            launcherPrefs.unregisterOnSharedPreferenceChangeListener(listener)
            folderPrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val raw by remember(context) {
        PreferenceManager2.getInstance(context).rawPreferencesFlow()
    }.collectAsState(initial = null)
    return remember(keys, version, raw) { ScreenScope.differsBetweenScreens(keys, raw) }
}

private val PillHeight = 40.dp
private val PillPadding = 4.dp
private val PillSegmentWidth = 48.dp

/** A closed phone: one tall rounded screen. */
private val closedPhoneIcon: ImageVector by lazy {
    ImageVector.Builder("FoldClosedPhone", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
            moveTo(9.5f, 3f)
            horizontalLineTo(14.5f)
            arcTo(2f, 2f, 0f, false, true, 16.5f, 5f)
            verticalLineTo(19f)
            arcTo(2f, 2f, 0f, false, true, 14.5f, 21f)
            horizontalLineTo(9.5f)
            arcTo(2f, 2f, 0f, false, true, 7.5f, 19f)
            verticalLineTo(5f)
            arcTo(2f, 2f, 0f, false, true, 9.5f, 3f)
            close()
        }
    }.build()
}

/** An open phone: a near-square screen with the hinge down the middle. */
private val openPhoneIcon: ImageVector by lazy {
    ImageVector.Builder("FoldOpenPhone", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
            moveTo(5.5f, 3.5f)
            horizontalLineTo(18.5f)
            arcTo(2f, 2f, 0f, false, true, 20.5f, 5.5f)
            verticalLineTo(18.5f)
            arcTo(2f, 2f, 0f, false, true, 18.5f, 20.5f)
            horizontalLineTo(5.5f)
            arcTo(2f, 2f, 0f, false, true, 3.5f, 18.5f)
            verticalLineTo(5.5f)
            arcTo(2f, 2f, 0f, false, true, 5.5f, 3.5f)
            close()
        }
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f) {
            moveTo(12f, 3.5f)
            verticalLineTo(20.5f)
        }
    }.build()
}

/** Fold: the "Separate settings for cover and inner screen" switch (General). */
@Composable
fun PerScreenSwitchPreference(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ui by ScreenScope.uiState.collectAsState()
    val busy = remember { mutableStateOf(false) }
    SwitchPreference(
        checked = ui.enabled,
        onCheckedChange = { on ->
            if (!busy.value) {
                busy.value = true
                ScreenScope.setEnabled(context, on) { busy.value = false }
            }
        },
        label = stringResource(R.string.fold_per_screen_label),
        description = stringResource(
            if (ui.enabled) R.string.fold_per_screen_description_on else R.string.fold_per_screen_description_off,
        ),
        enabled = !busy.value,
        modifier = modifier,
    )
}

/**
 * Origami: the "Separate settings for each screen" sheet (from a long-press on the Cover | Inner
 * pill, or a tap on the caption under Settings' search): the switch with its explanation, and
 * copying one screen's settings to the other. Returns the lambda that opens it.
 */
@Composable
fun rememberPerScreenSheet(): () -> Unit {
    val sheet = app.lawnchair.ui.util.bottomSheetHandler
    return {
        sheet.show {
            app.lawnchair.ui.ModalBottomSheetContent(
                title = { Text(stringResource(R.string.fold_per_screen_label)) },
                buttons = {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { sheet.hide() },
                        shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                    ) {
                        Text(text = stringResource(id = android.R.string.ok))
                    }
                },
            ) {
                PerScreenSheetContent()
            }
        }
    }
}

@Composable
private fun PerScreenSheetContent() {
    val context = LocalContext.current
    val ui by ScreenScope.uiState.collectAsState()
    val busy = remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Column(
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        modifier = Modifier.clip(MaterialTheme.shapes.large),
    ) {
        PerScreenSwitchPreference()
        if (ui.enabled) {
            val done = stringResource(R.string.origami_per_screen_copied)
            val failed = stringResource(R.string.origami_per_screen_copy_failed)
            val copy: (ScreenScope.Screen) -> Unit = { from ->
                if (!busy.value) {
                    busy.value = true
                    ScreenScope.copyScreen(context, from) { ok ->
                        busy.value = false
                        android.widget.Toast.makeText(context, if (ok) done else failed, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            app.lawnchair.ui.preferences.components.controls.ClickablePreference(
                label = stringResource(R.string.origami_per_screen_copy_cover_to_inner),
                confirmationText = stringResource(R.string.origami_per_screen_copy_cover_to_inner_confirm),
                onClick = { copy(ScreenScope.Screen.COVER) },
            )
            app.lawnchair.ui.preferences.components.controls.ClickablePreference(
                label = stringResource(R.string.origami_per_screen_copy_inner_to_cover),
                confirmationText = stringResource(R.string.origami_per_screen_copy_inner_to_cover_confirm),
                onClick = { copy(ScreenScope.Screen.INNER) },
            )
        }
    }
}
