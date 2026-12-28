package app.lawnchair.backup.layoutimport.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import app.lawnchair.backup.layoutimport.LayoutFile
import app.lawnchair.backup.layoutimport.LayoutImporter.Plan
import app.lawnchair.backup.layoutimport.ui.ImportLayoutViewModel.Event
import app.lawnchair.backup.layoutimport.ui.ImportLayoutViewModel.State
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

/** Fold Launcher: "Import layout" (see [app.lawnchair.backup.layoutimport.LayoutImporter]). */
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
                onImport = viewModel::startImport,
            )
            is State.Done -> DoneContent(state = current, onUndo = viewModel::undo)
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
            // e.g. a widget setup screen other apps aren't allowed to open.
            viewModel.onRequestFailed()
        }
    }
}

@Composable
private fun ColumnScope.PreviewContent(
    state: State.Preview,
    onApplyGridChange: (Boolean) -> Unit,
    onImport: () -> Unit,
) {
    if (state.busy) BackHandler {}
    val plan = state.plan
    val context = LocalContext.current
    val idp = remember { InvariantDeviceProfile.INSTANCE.get(context) }

    PlanSummary(plan)

    val fileColumns = plan.file.columns
    val fileRows = plan.file.rows
    if (fileColumns != null && fileRows != null && !plan.splitForInner &&
        (fileColumns != idp.numColumns || fileRows != idp.numRows)
    ) {
        PreferenceGroup {
            SwitchPreference(
                checked = state.applyGrid,
                onCheckedChange = onApplyGridChange,
                label = stringResource(R.string.fold_import_layout_use_grid, fileColumns, fileRows),
                description = stringResource(R.string.fold_import_layout_use_grid_description, idp.numColumns, idp.numRows),
                enabled = !state.busy,
            )
        }
    }

    Notes(plan)
    MissingItems(plan)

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
            add(
                stringResource(
                    if (plan.file.display == LayoutFile.Display.INNER) {
                        R.string.fold_import_layout_note_made_for_inner
                    } else {
                        R.string.fold_import_layout_note_made_for_cover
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

@Composable
private fun MissingItems(plan: Plan) {
    if (plan.missingApps.isEmpty() && plan.missingWidgets.isEmpty()) return
    PreferenceGroup(heading = stringResource(R.string.fold_import_layout_not_found)) {
        if (plan.missingApps.isNotEmpty()) {
            InfoRow(R.string.nova_app_label, plan.missingApps.distinct().joinToString(", "))
        }
        if (plan.missingWidgets.isNotEmpty()) {
            InfoRow(R.string.nova_widget_label, plan.missingWidgets.joinToString(", "))
        }
    }
}

@Composable
private fun ColumnScope.DoneContent(state: State.Done, onUndo: () -> Unit) {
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
        if (state.skippedWidgets.isNotEmpty()) {
            InfoRow(R.string.fold_import_layout_widgets_skipped, state.skippedWidgets.joinToString(", "))
        }
    }
    MissingItems(state.plan)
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
            OutlinedButton(onClick = onUndo, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(text = stringResource(R.string.fold_undo_layout_import))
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
