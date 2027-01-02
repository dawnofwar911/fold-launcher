package app.lawnchair.backup.layoutimport.ui

import app.lawnchair.backup.preview.HomePreview
import app.lawnchair.backup.preview.HomePreviewConfirmation
import app.lawnchair.backup.preview.HomePreviewPair
import app.lawnchair.backup.preview.HomePreviewSources
import app.lawnchair.backup.preview.rememberCurrentPreviewWallpaper
import app.lawnchair.ui.util.bottomSheetHandler
import android.app.Activity
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.lawnchair.backup.layoutimport.LayoutAppResolver
import app.lawnchair.backup.layoutimport.LayoutFile
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.backup.layoutimport.LayoutImporter.Plan
import app.lawnchair.backup.layoutimport.ui.ImportLayoutViewModel.Event
import app.lawnchair.backup.layoutimport.ui.ImportLayoutViewModel.State
import app.lawnchair.backup.layoutimport.ui.ImportLayoutViewModel.WidgetStatus
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.navigation.ImportLayout
import app.lawnchair.util.BackHandler
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import java.util.Base64
import kotlinx.coroutines.flow.Flow

/** Origami: "Import layout" (see [app.lawnchair.backup.layoutimport.LayoutImporter]). */
fun NavGraphBuilder.importLayoutGraph() {
    composable<ImportLayout> { backStackEntry ->
        val route: ImportLayout = backStackEntry.toRoute()
        val uri = remember { String(Base64.getDecoder().decode(route.base64Uri)).toUri() }
        val viewModel: ImportLayoutViewModel = viewModel()
        DisposableEffect(key1 = null) {
            viewModel.init(uri)
            onDispose { }
        }
        ImportLayoutScreen(viewModel)
    }
}

@Composable
internal fun ImportLayoutScreen(viewModel: ImportLayoutViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEvents(viewModel.events)
    WidgetRequests(viewModel)

    PreferenceLayout(
        label = stringResource(R.string.fold_import_layout),
        backArrowVisible = !LocalIsExpandedScreen.current,
    ) {
        when (val current = state) {
            is State.Loading -> Loading()
            is State.Error -> InvalidFile()
            is State.Preview -> PreviewContent(
                state = current,
                onApplyGridChange = viewModel::setApplyGrid,
                onChooseWidget = viewModel::chooseWidget,
                onImport = viewModel::startImport,
            )
            is State.Done -> DoneContent(
                state = current,
                onUndo = viewModel::undo,
                onSkipWidgetSetup = viewModel::skipWidgetSetup,
            )
        }
    }
}

@Composable
private fun WidgetRequests(viewModel: ImportLayoutViewModel) {
    val request by viewModel.request.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onRequestResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(request) {
        val current = request ?: return@LaunchedEffect
        if (!viewModel.markLaunched(current)) return@LaunchedEffect
        try {
            launcher.launch(current.intent())
        } catch (e: RuntimeException) {
            Log.w("FoldLayoutImport", "Couldn't start the bind permission screen", e)
            viewModel.onRequestFailed()
        }
    }
}

@Composable
private fun ColumnScope.PreviewContent(
    state: State.Preview,
    onApplyGridChange: (Boolean) -> Unit,
    onChooseWidget: (Int, String?) -> Unit,
    onImport: () -> Unit,
) {
    if (state.busy) BackHandler {}
    val plan = state.plan
    val context = LocalContext.current
    val idp = remember { InvariantDeviceProfile.INSTANCE.get(context) }

    // Origami: the home this file gives, both screens, before you import it
    val preview by produceState<HomePreview?>(null, plan) { value = HomePreviewSources.forLayoutPlan(context, plan) }
    HomePreviewPair(
        preview = preview,
        wallpaper = rememberCurrentPreviewWallpaper(),
        modifier = Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
        maxHeight = 300.dp,
    )

    PlanSummary(plan)

    val fileColumns = plan.file.columns
    val fileRows = plan.file.rows
    if (fileColumns != null && fileRows != null && !plan.splitForInner &&
        (fileColumns != idp.logicalColumns || fileRows != idp.logicalRows)
    ) {
        PreferenceGroup {
            SwitchPreference(
                checked = state.applyGrid,
                onCheckedChange = onApplyGridChange,
                label = stringResource(R.string.fold_import_layout_use_grid, fileColumns, fileRows),
                description = stringResource(R.string.fold_import_layout_use_grid_description, idp.logicalColumns, idp.logicalRows),
                enabled = !state.busy,
            )
        }
    }

    Notes(plan)
    WidgetMatches(plan, enabled = !state.busy, onChooseWidget = onChooseWidget)
    MissingItems(plan, includeWidgets = false)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .padding(horizontal = 16.dp),
    ) {
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.fold_import_layout_action))
            }
        }
    }
    Text(
        text = stringResource(R.string.fold_import_layout_footer),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun PlanSummary(plan: Plan) {
    PreferenceGroup(heading = stringResource(R.string.fold_import_layout_summary)) {
        InfoRow(R.string.fold_import_layout_grid, stringResource(R.string.nova_grid_value, plan.columns, plan.rows))
        InfoRow(R.string.fold_import_layout_pages, plan.pages.size.toString())
        InfoRow(
            R.string.nova_app_label,
            stringResource(R.string.fold_import_layout_found_of, plan.foundApps, plan.file.appCount),
        )
        InfoRow(R.string.nova_folder_label, plan.folders.toString())
        InfoRow(
            R.string.nova_widget_label,
            stringResource(R.string.fold_import_layout_found_of, plan.widgets.size, plan.file.widgetCount),
        )
        InfoRow(R.string.nova_dock_label, plan.hotseat.size.toString())
    }
}

@Composable
private fun Notes(plan: Plan) {
    val notes = buildList {
        if (plan.splitForInner) add(stringResource(R.string.fold_import_layout_note_split))
        if (plan.displayMismatch) {
            // A phone that doesn't fold has one screen: no "both screens share one layout"
            val foldable = app.lawnchair.preferences.FoldDevice.isFoldable
            add(
                stringResource(
                    when {
                        plan.file.display == LayoutFile.Display.INNER && foldable -> R.string.fold_import_layout_note_made_for_inner
                        plan.file.display == LayoutFile.Display.INNER -> R.string.fold_import_layout_note_made_for_inner_one_screen
                        foldable -> R.string.fold_import_layout_note_made_for_cover
                        else -> R.string.fold_import_layout_note_made_for_cover_one_screen
                    },
                ),
            )
        }
        add(stringResource(R.string.fold_import_layout_note_glance))
    }
    PreferenceGroup {
        notes.forEach { note -> PreferenceTemplate(title = { Text(text = note) }) }
    }
}

/** Each widget in the file with the installed widget it matched; tap one to change it. */
@Composable
private fun WidgetMatches(plan: Plan, enabled: Boolean, onChooseWidget: (Int, String?) -> Unit) {
    if (plan.widgetEntries.isEmpty()) return
    var choosing by remember { mutableStateOf<LayoutImporter.WidgetEntry?>(null) }
    PreferenceGroup(heading = stringResource(R.string.nova_widget_label)) {
        plan.widgetEntries.forEach { entry ->
            val match = entry.match
            PreferenceTemplate(
                title = { Text(text = entry.name) },
                description = {
                    Text(
                        text = when {
                            match != null -> ImportLayoutViewModel.optionLabel(match)
                            entry.chosen -> stringResource(R.string.fold_import_layout_widget_left_out)
                            else -> stringResource(R.string.fold_import_layout_widget_no_app, entry.guessedApp)
                        },
                    )
                },
                enabled = enabled,
                onClick = { choosing = entry },
            )
        }
    }
    choosing?.let { entry ->
        WidgetPickerDialog(
            entry = entry,
            options = plan.widgetOptions,
            onDismiss = { choosing = null },
            onChoose = { key ->
                choosing = null
                onChooseWidget(entry.source.id, key)
            },
        )
    }
}

@Composable
private fun WidgetPickerDialog(
    entry: LayoutImporter.WidgetEntry,
    options: List<LayoutAppResolver.WidgetOption>,
    onDismiss: () -> Unit,
    onChoose: (String?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, options) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            options
        } else {
            options.filter { it.appLabel.lowercase().contains(q) || it.widgetLabel.lowercase().contains(q) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = entry.name) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(text = stringResource(R.string.fold_import_layout_widget_search)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    item {
                        PickerRow(stringResource(R.string.fold_import_layout_widget_automatic), selected = !entry.chosen) {
                            onChoose(ImportLayoutViewModel.AUTOMATIC)
                        }
                    }
                    item {
                        PickerRow(stringResource(R.string.fold_import_layout_widget_leave_out), selected = entry.chosen && entry.match == null) {
                            onChoose(null)
                        }
                    }
                    items(filtered, key = { it.key }) { option ->
                        PickerRow(ImportLayoutViewModel.optionLabel(option), selected = entry.match?.key == option.key) {
                            onChoose(option.key)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun PickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text = label, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun MissingItems(plan: Plan, includeWidgets: Boolean = true) {
    if (plan.missingApps.isEmpty() && (!includeWidgets || plan.missingWidgets.isEmpty())) return
    PreferenceGroup(heading = stringResource(R.string.fold_import_layout_not_found)) {
        if (plan.missingApps.isNotEmpty()) {
            InfoRow(R.string.nova_app_label, plan.missingApps.distinct().joinToString(", "))
        }
        if (includeWidgets && plan.missingWidgets.isNotEmpty()) {
            InfoRow(R.string.nova_widget_label, plan.missingWidgets.joinToString(", "))
        }
    }
}

@Composable
private fun ColumnScope.DoneContent(state: State.Done, onUndo: () -> Unit, onSkipWidgetSetup: () -> Unit) {
    if (state.undoing) BackHandler {}
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    PreferenceGroup(heading = stringResource(R.string.fold_import_layout_done)) {
        InfoRow(R.string.fold_import_layout_placed, state.result.placed.toString())
        if (state.result.movedToNewPage > 0) {
            InfoRow(R.string.fold_import_layout_moved, state.result.movedToNewPage.toString())
        }
        if (state.result.skippedHotseat > 0) {
            InfoRow(R.string.fold_import_layout_dock_full, state.result.skippedHotseat.toString())
        }
    }
    if (state.widgets.isNotEmpty()) {
        PreferenceGroup(heading = stringResource(R.string.nova_widget_label)) {
            state.widgets.forEach { widget ->
                PreferenceTemplate(
                    title = { Text(text = widget.name) },
                    description = {
                        Text(
                            text = when (widget.status) {
                                WidgetStatus.ADDED -> stringResource(R.string.fold_import_layout_widget_added, widget.detail)
                                WidgetStatus.NEEDS_SETUP -> stringResource(R.string.fold_import_layout_widget_needs_setup, widget.detail)
                                WidgetStatus.NOT_INSTALLED -> stringResource(R.string.fold_import_layout_widget_no_app, widget.detail)
                                WidgetStatus.LEFT_OUT -> stringResource(R.string.fold_import_layout_widget_left_out)
                                WidgetStatus.NO_ROOM -> stringResource(R.string.fold_import_layout_widget_no_room, widget.detail)
                            },
                        )
                    },
                )
            }
        }
    }
    if (state.settingUpWidgets) {
        Text(
            text = stringResource(R.string.fold_import_layout_widget_permission_note),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        OutlinedButton(
            onClick = onSkipWidgetSetup,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Text(text = stringResource(R.string.fold_import_layout_widget_skip_setup))
        }
    }
    MissingItems(state.plan, includeWidgets = false)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .padding(horizontal = 16.dp),
    ) {
        if (state.undoing) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
        } else {
            Button(onClick = { backDispatcher?.onBackPressed() }, modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.fold_import_layout_close))
            }
            // Origami: asks first, with the home the Undo puts back (cover and inner screen)
            val sheet = bottomSheetHandler
            val context = LocalContext.current
            val undoTitle = stringResource(R.string.fold_undo_layout_import)
            val undoText = stringResource(R.string.fold_undo_layout_import_confirm)
            OutlinedButton(
                onClick = {
                    sheet.show {
                        HomePreviewConfirmation(
                            title = undoTitle,
                            text = undoText,
                            load = { HomePreviewSources.layoutImportUndo(context) },
                            onConfirm = onUndo,
                            onDismissRequest = { sheet.hide() },
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text(text = undoTitle)
            }
        }
    }
}

@Composable
private fun InfoRow(labelRes: Int, value: String) {
    PreferenceTemplate(
        title = { Text(text = stringResource(labelRes)) },
        description = { Text(text = value) },
    )
}

@Composable
private fun Loading() {
    Box(modifier = Modifier.fillMaxSize()) {
        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun InvalidFile() {
    val context = LocalContext.current
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(Unit) {
        Toast.makeText(context, R.string.fold_import_layout_invalid, Toast.LENGTH_SHORT).show()
        backDispatcher?.onBackPressed()
    }
}

@Composable
private fun CollectEvents(events: Flow<Event>) {
    val context = LocalContext.current
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(Unit) {
        events.collect { event ->
            when (event) {
                Event.ImportError -> Toast.makeText(context, R.string.fold_import_layout_error, Toast.LENGTH_SHORT).show()
                Event.UndoError -> Toast.makeText(context, R.string.fold_undo_layout_import_error, Toast.LENGTH_SHORT).show()
                Event.Undone -> {
                    Toast.makeText(context, R.string.fold_undo_layout_import_done, Toast.LENGTH_SHORT).show()
                    backDispatcher?.onBackPressed()
                }
            }
        }
    }
}

/** Opens the system file picker, then the import screen for the chosen file. */
@Composable
fun importLayoutOpener(): () -> Unit {
    val navController = LocalNavController.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = it.data?.data ?: return@rememberLauncherForActivityResult
        val base64Uri = Base64.getEncoder().encodeToString(uri.toString().toByteArray())
        navController.navigate(ImportLayout(base64Uri))
    }
    return {
        Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
            .let { request.launch(it) }
    }
}
