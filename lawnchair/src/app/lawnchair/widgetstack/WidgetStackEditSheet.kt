package app.lawnchair.widgetstack

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.preferences.components.reorderable.ReorderableDragHandle
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.widget.WidgetManagerHelper
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import sh.calvin.reorderable.ReorderableColumn

/**
 * Fold: the "Edit stack" sheet: reorder widgets by dragging, move one out to the home screen,
 * remove one, add one, and the stack's auto-rotate and smart order settings.
 */
object WidgetStackEditSheet {

    private val ROTATE_CHOICES = listOf(1, 5, 15, 30, 60)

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

    private class StackRow(val info: LauncherAppWidgetInfo, val label: String, val icon: Drawable?)

    private fun rowFor(launcher: Launcher, info: LauncherAppWidgetInfo): StackRow {
        var label: String? = null
        var icon: Drawable? = null
        try {
            val provider = WidgetManagerHelper(launcher)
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
        return StackRow(info, label ?: launcher.getString(R.string.fold_widget_stack_widget), icon)
    }

    @Composable
    private fun EditStackContent(
        launcher: Launcher,
        stackView: WidgetStackView,
        onClose: () -> Unit,
    ) {
        val stack = stackView.stackInfo
        var version by remember { mutableIntStateOf(0) }
        val rows = remember(version) { stack.contents.map { rowFor(launcher, it) } }
        var autoRotate by remember { mutableStateOf(stack.hasOption(WidgetStackInfo.FLAG_AUTO_ROTATE)) }
        var minutes by remember { mutableIntStateOf(stack.rotateMinutes) }
        var smart by remember { mutableStateOf(stack.hasOption(WidgetStackInfo.FLAG_SMART_ORDER)) }

        val refresh: () -> Unit = {
            if (stack.size() < 2 || stackView.parent == null) onClose() else version++
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.fold_widget_stack_edit),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = stringResource(R.string.fold_widget_stack_edit_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )

            ReorderableColumn(
                list = rows,
                onSettle = { fromIndex, toIndex ->
                    val order = rows.map { it.info }.toMutableList()
                    if (fromIndex in order.indices && toIndex in order.indices) {
                        order.add(toIndex, order.removeAt(fromIndex))
                        WidgetStackController.reorder(launcher, stackView, order)
                    }
                    version++
                },
                modifier = Modifier.fillMaxWidth(),
            ) { _, row, isDragging ->
                key(row.info.id) {
                    ReorderableItem {
                        val handleScope = this
                        Surface(
                            tonalElevation = if (isDragging) 6.dp else 0.dp,
                            shadowElevation = if (isDragging) 4.dp else 0.dp,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                ReorderableDragHandle(scope = handleScope)
                                Spacer(Modifier.width(8.dp))
                                Image(
                                    painter = rememberDrawablePainter(row.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = row.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = {
                                    if (WidgetStackController.moveWidgetToWorkspace(
                                            launcher,
                                            stackView,
                                            row.info,
                                        )
                                    ) {
                                        refresh()
                                    }
                                }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Home,
                                        contentDescription = stringResource(R.string.fold_widget_stack_move_out),
                                    )
                                }
                                IconButton(onClick = {
                                    WidgetStackController.removeWidget(launcher, stackView, row.info)
                                    refresh()
                                }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = stringResource(R.string.fold_widget_stack_remove),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (stack.size() < WidgetStackController.MAX_WIDGETS) {
                TextButton(
                    onClick = {
                        onClose()
                        WidgetStackController.pickWidgetFor(launcher, stackView)
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Icon(imageVector = Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.fold_widget_stack_add))
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            SwitchRow(
                title = stringResource(R.string.fold_widget_stack_auto_rotate),
                summary = stringResource(R.string.fold_widget_stack_auto_rotate_summary),
                checked = autoRotate,
                onCheckedChange = {
                    autoRotate = it
                    WidgetStackController.setOption(
                        launcher,
                        stackView,
                        WidgetStackInfo.FLAG_AUTO_ROTATE,
                        it,
                    )
                },
            )
            if (autoRotate) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 24.dp),
                ) {
                    ROTATE_CHOICES.forEach { choice ->
                        FilterChip(
                            selected = minutes == choice,
                            onClick = {
                                minutes = choice
                                WidgetStackController.setRotateMinutes(launcher, stackView, choice)
                            },
                            label = {
                                Text(stringResource(R.string.fold_widget_stack_minutes, choice))
                            },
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
                    WidgetStackController.setOption(
                        launcher,
                        stackView,
                        WidgetStackInfo.FLAG_SMART_ORDER,
                        it,
                    )
                },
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
