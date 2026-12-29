package app.lawnchair.backup.layoutimport.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lawnchair.backup.layoutimport.LayoutAppResolver
import app.lawnchair.backup.layoutimport.LayoutFile
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.backup.layoutimport.LayoutImporter.Plan
import app.lawnchair.backup.layoutimport.LayoutImporter.WidgetOutcome
import app.lawnchair.diy.FineGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: drives "Import layout": reads the file, previews what will be found (and lets
 * each widget's match be changed), writes the layout, then asks for the system's widget
 * permission one widget at a time for the widgets it couldn't bind on its own.
 *
 * Every matched widget is written to its cell before any permission is asked for: unbound ones
 * show "tap to set up" there, so nothing is lost if a prompt is declined or the screen is left.
 * A widget's own settings screen is opened by tapping it on the home screen, from the launcher's
 * widget host (only the host may start it).
 */
internal class ImportLayoutViewModel(
    application: Application,
) : AndroidViewModel(application) {

    enum class WidgetStatus { ADDED, NEEDS_SETUP, NOT_INSTALLED, LEFT_OUT, NO_ROOM }

    data class WidgetSummary(
        val name: String,
        val status: WidgetStatus,
        /** The provider used ("Clock · Alarm"), or the app the file guessed when none was found. */
        val detail: String,
    )

    sealed interface State {
        data object Loading : State
        data object Error : State
        data class Preview(
            val plan: Plan,
            val applyGrid: Boolean,
            val widgetChoices: Map<Int, String?> = emptyMap(),
            val busy: Boolean = false,
        ) : State
        data class Done(
            val plan: Plan,
            val result: LayoutImporter.Result,
            val widgets: List<WidgetSummary>,
            val settingUpWidgets: Boolean = false,
            val undoing: Boolean = false,
        ) : State
    }

    /** The system's "allow Fold to create widgets" screen for one widget. */
    data class Request(val outcome: WidgetOutcome) {
        fun intent(): Intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, outcome.appWidgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, outcome.provider.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, outcome.user)
    }

    sealed interface Event {
        data object ImportError : Event
        data object Undone : Event
        data object UndoError : Event
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    private val _events = Channel<Event>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var initialized = false
    private lateinit var file: LayoutFile
    private val queue = ArrayDeque<Request>()
    private var launched: Request? = null
    private val outcomes = mutableMapOf<Int, WidgetOutcome>()
    private var boundInScreen = 0

    fun init(uri: Uri) {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            try {
                file = withContext(Dispatchers.IO) { LayoutImporter.readFile(getApplication(), uri) }
                Log.i(TAG, "Read layout file: ${file.appCount} apps, ${file.folderCount} folders, ${file.widgetCount} widgets")
                plan(applyGrid = true, widgetChoices = emptyMap())
            } catch (t: Throwable) {
                Log.e(TAG, "Couldn't read the layout file", t)
                _state.value = State.Error
            }
        }
    }

    fun setApplyGrid(applyGrid: Boolean) {
        val state = _state.value as? State.Preview ?: return
        if (state.busy || state.applyGrid == applyGrid) return
        viewModelScope.launch {
            _state.value = state.copy(busy = true)
            plan(applyGrid, state.widgetChoices)
        }
    }

    /**
     * Changes the match of the widget with [LayoutItem.id] [sourceId]: an option key, null to
     * leave it out, or [AUTOMATIC] to go back to the automatic match.
     */
    fun chooseWidget(sourceId: Int, optionKey: String?) {
        val state = _state.value as? State.Preview ?: return
        if (state.busy) return
        val choices = state.widgetChoices.toMutableMap()
        if (optionKey == AUTOMATIC) choices.remove(sourceId) else choices[sourceId] = optionKey
        Log.i(TAG, "Widget #$sourceId match chosen: ${optionKey ?: "leave out"}")
        viewModelScope.launch {
            _state.value = state.copy(busy = true)
            plan(state.applyGrid, choices)
        }
    }

    private suspend fun plan(applyGrid: Boolean, widgetChoices: Map<Int, String?>) {
        val plan = LayoutImporter.plan(getApplication(), file, applyGrid, widgetChoices)
        _state.value = State.Preview(plan, applyGrid, widgetChoices)
    }

    fun startImport() {
        val state = _state.value as? State.Preview ?: return
        if (state.busy) return
        _state.value = state.copy(busy = true)
        queue.clear()
        outcomes.clear()
        boundInScreen = 0
        viewModelScope.launch {
            try {
                Log.i(TAG, "Import: ${state.plan.widgets.size} widgets to place")
                val result = LayoutImporter.apply(getApplication(), state.plan)
                result.widgets.forEach { outcomes[it.sourceId] = it }
                result.widgets.filter { it.placed && !it.bound && it.appWidgetId > 0 }
                    .forEach { queue += Request(it) }
                Log.i(TAG, "Import written; ${queue.size} widgets need the bind permission")
                _state.value = State.Done(state.plan, result, summarize(state.plan), settingUpWidgets = queue.isNotEmpty())
                next()
            } catch (t: Throwable) {
                Log.e(TAG, "Couldn't import the layout", t)
                _state.value = state.copy(busy = false)
                _events.send(Event.ImportError)
            }
        }
    }

    /** Returns whether [request] should be shown now (false if it already is). */
    fun markLaunched(request: Request): Boolean {
        if (launched === request) return false
        launched = request
        Log.i(TAG, "Asking for the bind permission for ${request.outcome.provider.provider} (id ${request.outcome.appWidgetId})")
        return true
    }

    fun onRequestResult(ok: Boolean) {
        val request = _request.value ?: return
        _request.value = null
        Log.i(TAG, "Bind permission for ${request.outcome.provider.provider}: ${if (ok) "given" else "not given"}")
        viewModelScope.launch {
            // RESULT_OK alone isn't proof on every build: check the id is really bound now.
            val manager = AppWidgetManager.getInstance(getApplication())
            val bound = ok || isBound(manager, request.outcome)
            if (bound) markBound(request.outcome)
            // "Always allow" may have been ticked: the rest may now bind without asking.
            if (bound) {
                val silent = queue.filter { tryBind(manager, it.outcome) }
                silent.forEach { markBound(it.outcome) }
                queue.removeAll(silent.toSet())
            }
            next()
        }
    }

    /** The system screen couldn't be opened. The widget stays as "tap to set up". */
    fun onRequestFailed() {
        Log.w(TAG, "Couldn't open the bind permission screen")
        onRequestResult(ok = false)
    }

    /** Leaves the remaining widgets as "tap to set up" on the home screen. */
    fun skipWidgetSetup() {
        Log.i(TAG, "Widget setup skipped; ${queue.size} left as tap to set up")
        queue.clear()
        _request.value = null
        viewModelScope.launch { finishWidgetSetup() }
    }

    private suspend fun markBound(outcome: WidgetOutcome) {
        runCatching { LayoutImporter.markBound(getApplication(), outcome.rowId, outcome.needsConfigure) }
            .onFailure { Log.e(TAG, "Couldn't update widget row ${outcome.rowId}", it) }
            .onSuccess {
                outcomes[outcome.sourceId] = outcome.copy(bound = true)
                boundInScreen++
            }
    }

    private fun isBound(manager: AppWidgetManager, outcome: WidgetOutcome) =
        runCatching { manager.getAppWidgetInfo(outcome.appWidgetId)?.provider == outcome.provider.provider }.getOrDefault(false)

    private fun tryBind(manager: AppWidgetManager, outcome: WidgetOutcome): Boolean = runCatching {
        manager.bindAppWidgetIdIfAllowed(outcome.appWidgetId, outcome.user, outcome.provider.provider, null)
    }.getOrDefault(false).also { if (it) Log.i(TAG, "Bound ${outcome.provider.provider} without asking") }

    private suspend fun next() {
        val nextRequest = queue.removeFirstOrNull()
        _request.value = nextRequest
        if (nextRequest == null) finishWidgetSetup()
    }

    private suspend fun finishWidgetSetup() {
        val state = _state.value as? State.Done ?: return
        if (boundInScreen > 0) {
            Log.i(TAG, "$boundInScreen widgets bound in the import screen; reloading")
            runCatching { LayoutImporter.reload(getApplication()) }
            boundInScreen = 0
        }
        _state.value = state.copy(widgets = summarize(state.plan), settingUpWidgets = false)
    }

    private fun summarize(plan: Plan): List<WidgetSummary> = plan.widgetEntries.map { entry ->
        val match = entry.match
        val outcome = outcomes[entry.source.id]
        val status = when {
            match == null && entry.chosen -> WidgetStatus.LEFT_OUT
            match == null -> WidgetStatus.NOT_INSTALLED
            outcome == null || !outcome.placed -> WidgetStatus.NO_ROOM
            outcome.bound && !outcome.needsConfigure -> WidgetStatus.ADDED
            else -> WidgetStatus.NEEDS_SETUP
        }
        WidgetSummary(
            name = entry.name,
            status = status,
            detail = match?.let { "${it.appLabel} · ${it.widgetLabel}" } ?: entry.guessedApp,
        ).also { Log.i(TAG, "Widget #${entry.source.id} '${entry.name}': $status (${it.detail})") }
    }

    fun undo() {
        val state = _state.value as? State.Done ?: return
        if (state.undoing) return
        _state.value = state.copy(undoing = true)
        viewModelScope.launch {
            val ok = runCatching { LayoutImporter.undo(getApplication()) }
                .onFailure { Log.e(TAG, "Couldn't undo the import", it) }
                .getOrDefault(false)
            _state.value = state.copy(undoing = false)
            _events.send(if (ok) Event.Undone else Event.UndoError)
        }
    }

    companion object {
        private const val TAG = "FoldLayoutImport"

        /** [chooseWidget] key for going back to the automatic match. */
        const val AUTOMATIC = "\u0000auto"

        fun optionLabel(option: LayoutAppResolver.WidgetOption): String = buildString {
            append(option.appLabel).append(" · ").append(option.widgetLabel)
            if (option.spanX != null && option.spanY != null) {
                // Fold: DIY fine grid - provider spans count sub-cells; show whole cells.
                val m = FineGrid.lastMultiplier
                append(" (").append(FineGrid.displaySpan(option.spanX, m)).append("×")
                    .append(FineGrid.displaySpan(option.spanY, m)).append(")")
            }
        }
    }
}
