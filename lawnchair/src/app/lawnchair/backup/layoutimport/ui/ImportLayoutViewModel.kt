package app.lawnchair.backup.layoutimport.ui

import android.app.Application
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.lawnchair.backup.layoutimport.LayoutFile
import app.lawnchair.backup.layoutimport.LayoutImporter
import app.lawnchair.backup.layoutimport.LayoutImporter.BoundWidget
import app.lawnchair.backup.layoutimport.LayoutImporter.Plan
import app.lawnchair.backup.layoutimport.LayoutImporter.PlannedWidget
import com.android.launcher3.widget.LauncherWidgetHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: drives "Import layout": reads the file, previews what will be found, asks for
 * the system's widget permission (and each widget's own setup) one widget at a time, then hands
 * the bound widgets to [LayoutImporter.apply].
 */
internal class ImportLayoutViewModel(
    application: Application,
) : AndroidViewModel(application) {

    sealed interface State {
        data object Loading : State
        data object Error : State
        data class Preview(
            val plan: Plan,
            val applyGrid: Boolean,
            val busy: Boolean = false,
        ) : State
        data class Done(
            val plan: Plan,
            val result: LayoutImporter.Result,
            val skippedWidgets: List<String>,
            val undoing: Boolean = false,
        ) : State
    }

    /** A system screen to show for one widget: the bind permission, or the widget's setup. */
    sealed interface Request {
        val widget: PlannedWidget
        val appWidgetId: Int
        fun intent(): Intent

        data class Bind(override val widget: PlannedWidget, override val appWidgetId: Int) : Request {
            override fun intent(): Intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, widget.provider.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, widget.user)
        }

        data class Configure(override val widget: PlannedWidget, override val appWidgetId: Int) : Request {
            override fun intent(): Intent = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .setComponent(widget.provider.configure)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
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
    private val bound = mutableMapOf<Int, BoundWidget>()
    private val skippedWidgets = mutableListOf<String>()

    private val host by lazy { AppWidgetHost(getApplication(), LauncherWidgetHolder.APPWIDGET_HOST_ID) }

    fun init(uri: Uri) {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            try {
                file = withContext(Dispatchers.IO) { LayoutImporter.readFile(getApplication(), uri) }
                plan(applyGrid = true)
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
            plan(applyGrid)
        }
    }

    private suspend fun plan(applyGrid: Boolean) {
        val plan = LayoutImporter.plan(getApplication(), file, applyGrid)
        _state.value = State.Preview(plan, applyGrid)
    }

    fun startImport() {
        val state = _state.value as? State.Preview ?: return
        if (state.busy) return
        _state.value = state.copy(busy = true)
        bound.clear()
        skippedWidgets.clear()
        queue.clear()

        val manager = AppWidgetManager.getInstance(getApplication())
        for (widget in state.plan.widgets) {
            val id = runCatching { host.allocateAppWidgetId() }.getOrNull() ?: continue
            val allowed = runCatching {
                manager.bindAppWidgetIdIfAllowed(id, widget.user, widget.provider.provider, null)
            }.getOrDefault(false)
            when {
                !allowed -> queue += Request.Bind(widget, id)
                widget.provider.configure != null -> queue += Request.Configure(widget, id)
                else -> bound[widget.key] = BoundWidget(id, configured = true)
            }
        }
        next()
    }

    /** Returns whether [request] should be shown now (false if it already is). */
    fun markLaunched(request: Request): Boolean {
        if (launched === request) return false
        launched = request
        return true
    }

    fun onRequestResult(ok: Boolean) {
        val request = _request.value ?: return
        when (request) {
            is Request.Bind -> if (ok) {
                if (request.widget.provider.configure != null) {
                    queue.addFirst(Request.Configure(request.widget, request.appWidgetId))
                } else {
                    bound[request.widget.key] = BoundWidget(request.appWidgetId, configured = true)
                }
            } else {
                runCatching { host.deleteAppWidgetId(request.appWidgetId) }
                skippedWidgets += widgetName(request.widget)
            }
            // Not set up now: the launcher shows "tap to set up" on it instead.
            is Request.Configure -> bound[request.widget.key] = BoundWidget(request.appWidgetId, configured = ok)
        }
        next()
    }

    /** The system screen couldn't be opened (e.g. a widget whose setup can't be started by others). */
    fun onRequestFailed() = onRequestResult(ok = false).also { Log.w(TAG, "Couldn't open a widget screen") }

    private fun next() {
        val nextRequest = queue.removeFirstOrNull()
        _request.value = nextRequest
        if (nextRequest == null) finishImport()
    }

    private fun finishImport() {
        val state = _state.value as? State.Preview ?: return
        viewModelScope.launch {
            try {
                val result = LayoutImporter.apply(getApplication(), state.plan, bound.toMap())
                _state.value = State.Done(state.plan, result, skippedWidgets.toList())
            } catch (t: Throwable) {
                Log.e(TAG, "Couldn't import the layout", t)
                _state.value = state.copy(busy = false)
                _events.send(Event.ImportError)
            }
        }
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

    private fun widgetName(widget: PlannedWidget): String =
        widget.source.label ?: widget.provider.provider.packageName

    companion object {
        private const val TAG = "ImportLayout"
    }
}
