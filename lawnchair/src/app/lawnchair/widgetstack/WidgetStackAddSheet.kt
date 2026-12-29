package app.lawnchair.widgetstack

import android.appwidget.AppWidgetProviderInfo
import android.graphics.drawable.Drawable
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lawnchair.diy.FineGrid
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import com.android.launcher3.widget.util.WidgetSizes
import com.google.accompanist.drawablepainter.rememberDrawablePainter

/**
 * Fold: the picker behind "Create stack" and the "+" tile of Edit stack: only the widgets that
 * fit the stack (or the widget a stack is made from), grouped by app. Tap a widget, or touch and
 * hold it and drag it up, and it goes into the stack straight away (with its configuration
 * activity first if it has one); from Edit stack the sheet then comes back.
 */
object WidgetStackAddSheet {

    private val TILE_WIDTH = 132.dp

    private class AppGroup(val title: String, val icon: Drawable?, val widgets: List<LauncherAppWidgetProviderInfo>)

    /** Shows the picker; false when the widget list isn't loaded yet (use the full picker). */
    @JvmStatic
    fun show(launcher: Launcher, target: View, returnToEditSheet: Boolean): Boolean {
        val info = target.tag as? ItemInfo ?: return false
        val all = runCatching { launcher.widgetPickerDataProvider.get().allWidgets }.getOrNull()
        if (all.isNullOrEmpty()) return false
        val spanX = info.spanX
        val spanY = info.spanY
        val seen = HashSet<String>()
        val groups = ArrayList<AppGroup>()
        for (entry in all) {
            val pkg = entry.mPkgItem
            val key = pkg.packageName + "/" + pkg.user
            if (!seen.add(key)) continue
            val widgets = entry.mWidgets
                .mapNotNull { it.widgetInfo }
                .filter { fits(it, spanX, spanY) }
                .distinctBy { it.provider }
            if (widgets.isEmpty()) continue
            val icon = runCatching { launcher.packageManager.getApplicationIcon(pkg.packageName) }.getOrNull()
            val title = pkg.title?.toString()?.takeIf { it.isNotBlank() }
                ?: widgets.first().getLabel()?.toString()
                ?: pkg.packageName
            groups += AppGroup(title, icon, widgets)
        }
        groups.sortBy { it.title.lowercase() }
        ComposeBottomSheet.show(context = launcher) {
            AddContent(
                launcher = launcher,
                groups = groups,
                onPick = { provider ->
                    close(true)
                    WidgetStackController.addPickedWidget(launcher, target, provider, returnToEditSheet)
                },
            )
        }
        return true
    }

    /** A widget fits when it can be shown at the stack's size (resized if it allows it). */
    private fun fits(p: LauncherAppWidgetProviderInfo, spanX: Int, spanY: Int): Boolean {
        if (p.isCustomWidget()) return false
        val resizeX = (p.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0
        val resizeY = (p.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0
        val needX = if (resizeX) p.minSpanX else p.spanX
        val needY = if (resizeY) p.minSpanY else p.spanY
        return needX in 1..spanX && needY in 1..spanY
    }

    @Composable
    private fun AddContent(
        launcher: Launcher,
        groups: List<AppGroup>,
        onPick: (LauncherAppWidgetProviderInfo) -> Unit,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.fold_widget_stack_add_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            Text(
                text = stringResource(
                    if (groups.isEmpty()) R.string.fold_widget_stack_add_none else R.string.fold_widget_stack_add_hint,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
            ) {
                items(groups, key = { it.title + it.widgets.first().provider }) { group ->
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                        ) {
                            Image(
                                painter = rememberDrawablePainter(group.icon),
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = group.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(group.widgets, key = { it.provider.flattenToString() }) { provider ->
                                WidgetTile(launcher, provider, group.icon) { onPick(provider) }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun WidgetTile(
        launcher: Launcher,
        provider: LauncherAppWidgetProviderInfo,
        appIcon: Drawable?,
        onPick: () -> Unit,
    ) {
        val haptic = LocalHapticFeedback.current
        val density = LocalDensity.current
        var dragY by remember { mutableFloatStateOf(0f) }
        var lifted by remember { mutableStateOf(false) }
        val lift by animateFloatAsState(if (lifted) 1.06f else 1f, label = "lift")
        val addDistance = with(density) { 48.dp.toPx() }
        val dp = launcher.deviceProfile
        val idp = dp.inv
        val sizeLabel = stringResource(
            R.string.fold_widget_stack_size,
            FineGrid.displaySpan(provider.spanX, idp),
            FineGrid.displaySpan(provider.spanY, idp),
        )
        val natural = remember(provider) { WidgetSizes.getWidgetSizePx(dp, provider.spanX, provider.spanY) }
        val boxHeight: Dp = (TILE_WIDTH * (natural.height.toFloat() / natural.width.coerceAtLeast(1)))
            .coerceIn(56.dp, 160.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(TILE_WIDTH)
                .graphicsLayer {
                    translationY = dragY
                    scaleX = lift
                    scaleY = lift
                }
                .pointerInput(provider) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            lifted = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDragEnd = {
                            val add = dragY < -addDistance
                            lifted = false
                            dragY = 0f
                            if (add) onPick()
                        },
                        onDragCancel = {
                            lifted = false
                            dragY = 0f
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            dragY = (dragY + amount.y).coerceAtMost(0f)
                        },
                    )
                }
                .clickable(onClick = onPick),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 2.dp,
                modifier = Modifier
                    .width(TILE_WIDTH)
                    .height(boxHeight),
            ) {
                if (WidgetPreviews.hasPreview(provider)) {
                    val scale = with(density) {
                        minOf(TILE_WIDTH.toPx() / natural.width, boxHeight.toPx() / natural.height)
                    }
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().clipToBounds()) {
                        AndroidView(
                            factory = { ctx ->
                                WidgetPreviews.createPreviewView(ctx, provider, natural.width, natural.height)
                                    ?: View(ctx)
                            },
                            modifier = Modifier
                                .requiredSize(
                                    with(density) { natural.width.toDp() },
                                    with(density) { natural.height.toDp() },
                                )
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                },
                        )
                    }
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = rememberDrawablePainter(appIcon),
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = provider.getLabel()?.toString().orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = sizeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
