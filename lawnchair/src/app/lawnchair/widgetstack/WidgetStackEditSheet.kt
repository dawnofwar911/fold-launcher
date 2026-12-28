package app.lawnchair.widgetstack

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import com.android.launcher3.widget.WidgetManagerHelper
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * Fold: the "Edit stack" sheet, One UI style and compact: a horizontal row of large previews of
 * the stack's widgets (touch and hold one to move it, "–" to remove it, tap it for more), a "+"
 * tile at the end that opens the picker of widgets that fit, and the stack's Auto-rotate and
 * Smart order settings at the bottom.
 */
object WidgetStackEditSheet {

    private val ROTATE_CHOICES = listOf(1, 5, 15, 30, 60)
    private const val ADD_KEY = "fold_add"
    private val CARD_WIDTH = 188.dp

    @JvmStatic
    fun show(launcher: Launcher, stackView: WidgetStackView) {
        ComposeBottomSheet.show(context = launcher) {
            EditStackContent(
                launcher = launcher,
                stackView = stackView,
                onClose = { close(true) },
            )
        }
    }

    private class StackCard(
        val info: LauncherAppWidgetInfo,
        val label: String,
        val icon: Drawable?,
        val provider: LauncherAppWidgetProviderInfo?,
        val snapshot: Bitmap?,
    )

    private fun cardFor(launcher: Launcher, stackView: WidgetStackView, info: LauncherAppWidgetInfo): StackCard {
        var label: String? = null
        var icon: Drawable? = null
        var provider: LauncherAppWidgetProviderInfo? = null
        try {
            provider = WidgetManagerHelper(launcher)
                .getLauncherAppWidgetInfo(info.appWidgetId, info.providerName)
            if (provider != null) {
                label = provider.getLabel()?.toString()
                icon = provider.loadIcon(launcher, launcher.resources.displayMetrics.densityDpi)
            }
        } catch (e: RuntimeException) {
            // fall through to the app's name and icon
        }
        val pkg = info.providerName?.packageName
        if (icon == null && pkg != null) {
            icon = try {
                launcher.packageManager.getApplicationIcon(pkg)
            } catch (e: Exception) {
                null
            }
        }
        if (label.isNullOrBlank() && pkg != null) {
            label = try {
                val appInfo = launcher.packageManager.getApplicationInfo(pkg, 0)
                launcher.packageManager.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                pkg
            }
        }
        val maxPx = (CARD_WIDTH.value * launcher.resources.displayMetrics.density * 1.5f).toInt()
        return StackCard(
            info = info,
            label = label ?: launcher.getString(R.string.fold_widget_stack_widget),
            icon = icon,
            provider = provider,
            snapshot = stackView.snapshotChild(info, maxPx),
        )
    }

    @Composable
    private fun EditStackContent(
        launcher: Launcher,
        stackView: WidgetStackView,
        onClose: () -> Unit,
    ) {
        val stack = stackView.stackInfo
        var version by remember { mutableIntStateOf(0) }
        val cards = remember(version) {
            mutableStateListOf<StackCard>().apply {
                addAll(stack.contents.map { cardFor(launcher, stackView, it) })
            }
        }
        var autoRotate by remember { mutableStateOf(stack.hasOption(WidgetStackInfo.FLAG_AUTO_ROTATE)) }
        var minutes by remember { mutableIntStateOf(stack.rotateMinutes) }
        var smart by remember { mutableStateOf(stack.hasOption(WidgetStackInfo.FLAG_SMART_ORDER)) }
        val haptic = LocalHapticFeedback.current

        val refresh: () -> Unit = {
            if (stack.size() < 2 || stackView.parent == null) onClose() else version++
        }

        // Card size follows the stack's shape on the home screen.
        val aspect = if (stackView.width > 0 && stackView.height > 0) {
            (stackView.height.toFloat() / stackView.width).coerceIn(0.35f, 1.4f)
        } else {
            0.5f
        }
        val cardHeight = CARD_WIDTH * aspect

        val listState = rememberLazyListState()
        val reorderState = rememberReorderableLazyListState(listState) { from, to ->
            val fromIndex = cards.indexOfFirst { it.info.id == from.key }
            val toIndex = cards.indexOfFirst { it.info.id == to.key }
            if (fromIndex >= 0 && toIndex >= 0) {
                cards.add(toIndex, cards.removeAt(fromIndex))
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
        val persistOrder: () -> Unit = {
            val order = cards.map { it.info }
            if (order != stack.contents) {
                WidgetStackController.reorder(launcher, stackView, order)
            }
        }

        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.fold_widget_stack_edit),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClose) {
                    Text(stringResource(android.R.string.ok))
                }
            }
            Text(
                text = stringResource(R.string.fold_widget_stack_reorder_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
            )

            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(cards, key = { it.info.id }) { card ->
                    ReorderableItem(reorderState, key = card.info.id) { isDragging ->
                        val active = stack.active?.id == card.info.id
                        CardItem(
                            launcher = launcher,
                            stackView = stackView,
                            card = card,
                            active = active,
                            dragging = isDragging,
                            cardHeight = cardHeight,
                            handle = Modifier.longPressDraggableHandle(
                                onDragStarted = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragStopped = { persistOrder() },
                            ),
                            onRemove = {
                                WidgetStackController.removeWidget(launcher, stackView, card.info)
                                refresh()
                            },
                            onShow = {
                                val index = stack.contents.indexOf(card.info)
                                if (index >= 0) stackView.showPage(index, true)
                                version++
                            },
                            onMoveOut = {
                                if (WidgetStackController.moveWidgetToWorkspace(launcher, stackView, card.info)) {
                                    refresh()
                                }
                            },
                        )
                    }
                }
                if (stack.size() < WidgetStackController.MAX_WIDGETS) {
                    item(key = ADD_KEY) {
                        AddTile(cardHeight = cardHeight) {
                            onClose()
                            WidgetStackController.pickWidgetFor(launcher, stackView, true)
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))

            SwitchRow(
                title = stringResource(R.string.fold_widget_stack_auto_rotate),
                summary = stringResource(R.string.fold_widget_stack_auto_rotate_summary),
                checked = autoRotate,
                onCheckedChange = {
                    autoRotate = it
                    WidgetStackController.setOption(launcher, stackView, WidgetStackInfo.FLAG_AUTO_ROTATE, it)
                },
            )
            if (autoRotate) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp),
                ) {
                    ROTATE_CHOICES.forEach { choice ->
                        FilterChip(
                            selected = minutes == choice,
                            onClick = {
                                minutes = choice
                                WidgetStackController.setRotateMinutes(launcher, stackView, choice)
                            },
                            label = { Text(stringResource(R.string.fold_widget_stack_minutes, choice)) },
                        )
                    }
                }
            }
            SwitchRow(
                title = stringResource(R.string.fold_widget_stack_smart),
                summary = stringResource(R.string.fold_widget_stack_smart_summary),
                checked = smart,
                onCheckedChange = {
                    smart = it
                    WidgetStackController.setOption(launcher, stackView, WidgetStackInfo.FLAG_SMART_ORDER, it)
                },
            )
        }
    }

    @Composable
    private fun CardItem(
        launcher: Launcher,
        stackView: WidgetStackView,
        card: StackCard,
        active: Boolean,
        dragging: Boolean,
        cardHeight: Dp,
        handle: Modifier,
        onRemove: () -> Unit,
        onShow: () -> Unit,
        onMoveOut: () -> Unit,
    ) {
        var menu by remember { mutableStateOf(false) }
        val removeDesc = stringResource(R.string.fold_widget_stack_remove_desc, card.label)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(CARD_WIDTH)
                .graphicsLayer {
                    val s = if (dragging) 1.04f else 1f
                    scaleX = s
                    scaleY = s
                },
        ) {
            Box {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 2.dp,
                    shadowElevation = if (dragging) 8.dp else 0.dp,
                    border = if (active) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .padding(top = 8.dp, start = 8.dp)
                        .width(CARD_WIDTH - 8.dp)
                        .height(cardHeight)
                        .then(handle)
                        .clickable { menu = true },
                ) {
                    CardPreview(launcher, stackView, card, CARD_WIDTH - 8.dp, cardHeight)
                }
                // One UI style remove badge
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(26.dp)
                        .shadow(2.dp, CircleShape)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                        .clickable(onClick = onRemove)
                        .semantics { contentDescription = removeDesc },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fold_widget_stack_show)) },
                        onClick = {
                            menu = false
                            onShow()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.fold_widget_stack_move_out)) },
                        onClick = {
                            menu = false
                            onMoveOut()
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = card.label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }

    @Composable
    private fun CardPreview(
        launcher: Launcher,
        stackView: WidgetStackView,
        card: StackCard,
        width: Dp,
        height: Dp,
    ) {
        val snapshot = card.snapshot
        if (snapshot != null) {
            Image(
                bitmap = snapshot.asImageBitmap(),
                contentDescription = card.label,
                modifier = Modifier.fillMaxSize(),
            )
            return
        }
        val provider = card.provider
        val density = LocalDensity.current
        if (provider != null && WidgetPreviews.hasPreview(provider) && stackView.width > 0) {
            // The widget's own preview, laid out at the stack's size and scaled into the card.
            val naturalW = stackView.width
            val naturalH = stackView.height
            val scale = with(density) { minOf(width.toPx() / naturalW, height.toPx() / naturalH) }
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().clipToBounds()) {
                AndroidView(
                    factory = { ctx ->
                        WidgetPreviews.createPreviewView(ctx, provider, naturalW, naturalH) ?: View(ctx)
                    },
                    modifier = Modifier
                        .requiredSize(with(density) { naturalW.toDp() }, with(density) { naturalH.toDp() })
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                )
            }
            return
        }
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Image(
                painter = rememberDrawablePainter(card.icon),
                contentDescription = card.label,
                modifier = Modifier.size(48.dp),
            )
        }
    }

    @Composable
    private fun AddTile(cardHeight: Dp, onClick: () -> Unit) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(CARD_WIDTH * 0.6f),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .height(cardHeight)
                    .clip(RoundedCornerShape(20.dp))
                    .border(
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
                        RoundedCornerShape(20.dp),
                    )
                    .clickable(onClick = onClick),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.fold_widget_stack_add),
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.fold_widget_stack_add),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun SwitchRow(
        title: String,
        summary: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 24.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(16.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
