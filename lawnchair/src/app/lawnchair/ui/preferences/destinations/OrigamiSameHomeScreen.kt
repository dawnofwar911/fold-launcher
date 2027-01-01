/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.ui.preferences.destinations

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.lawnchair.backup.preview.HomePreviewConfirmRow
import app.lawnchair.backup.preview.HomePreviewConfirmation
import app.lawnchair.backup.preview.HomePreviewSources
import app.lawnchair.layouts.IndependentWidgets
import app.lawnchair.layouts.SeparateLayouts
import app.lawnchair.layouts.SeparateLayoutsMigration
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.util.bottomSheetHandler
import com.android.launcher3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Origami: Home screen › Both screens (separate-layouts plan v2; since 1 Jan 16:15 modelled on
 * One UI's Cover screen mirroring).
 *
 * - "Same home screen on both screens" (on by default). Off: the inner screen gets a fresh start,
 *   its own dock and an empty page ([SeparateLayoutsMigration.turnOn]: backups first, checked,
 *   Undo). Back on: both screens show the cover's home again, the inner one kept (Undo).
 * - While separate: "Copy cover home to inner screen" and "Start inner screen fresh"
 *   ([InnerHomeCopyRow], [InnerHomeFreshRow]), each asking with the cover and inner screen as they would be after.
 *
 * Every change runs in [InnerHomeOps], outside this screen, so turning the phone or folding it
 * mid-change never cancels one half done; its Undo bar and the one widget bind prompt a copy may
 * need come back with the screen.
 */
@Composable
fun SameHomeScreenSwitch(modifier: Modifier = Modifier) {
    if (!isFoldableDevice) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheet = bottomSheetHandler
    val separate by InnerHomeOps.separate(context).collectAsState()
    val busy by InnerHomeOps.busy.collectAsState()
    var kept by remember { mutableStateOf(false) }
    var join by remember { mutableStateOf(false) }

    SwitchPreference(
        checked = !separate,
        onCheckedChange = { same ->
            if (busy == null) {
                if (!same) {
                    scope.launch {
                        if (SeparateLayoutsMigration.innerRowsKept(context) > 0) {
                            kept = true
                        } else {
                            val title = context.getString(R.string.sl_separate_title)
                            sheet.show {
                                HomePreviewConfirmation(
                                    title = title,
                                    text = context.getString(R.string.sl_separate_text),
                                    load = { HomePreviewSources.innerAfter(context, copy = false) },
                                    onConfirm = { InnerHomeOps.separate(context, SeparateLayoutsMigration.Start.FRESH) },
                                    onDismissRequest = { sheet.hide() },
                                )
                            }
                        }
                    }
                } else {
                    join = true
                }
            }
        },
        label = stringResource(R.string.sl_same_home_label),
        description = stringResource(
            when {
                busy == InnerHomeOps.Kind.SEPARATE -> R.string.sl_busy
                separate -> R.string.sl_same_home_off
                else -> R.string.sl_same_home_on
            },
        ),
        enabled = busy == null,
        modifier = modifier,
    )

    if (kept) {
        AlertDialog(
            onDismissRequest = { kept = false },
            title = { Text(stringResource(R.string.sl_kept_title)) },
            text = { Text(stringResource(R.string.sl_kept_text)) },
            confirmButton = {
                TextButton(onClick = {
                    kept = false
                    InnerHomeOps.separate(context, SeparateLayoutsMigration.Start.KEEP)
                }) { Text(stringResource(R.string.sl_kept_use)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    kept = false
                    InnerHomeOps.separate(context, SeparateLayoutsMigration.Start.FRESH)
                }) { Text(stringResource(R.string.sl_kept_fresh)) }
            },
        )
    }
    if (join) {
        AlertDialog(
            onDismissRequest = { join = false },
            title = { Text(stringResource(R.string.sl_join_title)) },
            text = { Text(stringResource(R.string.sl_join_text)) },
            confirmButton = {
                TextButton(onClick = {
                    join = false
                    InnerHomeOps.join(context)
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { join = false }) { Text(stringResource(R.string.bplus_cancel)) }
            },
        )
    }

    InnerHomeBindPrompt()
    InnerHomeUndoBar()
}

/**
 * Home screen › Both screens, shown only while each screen has its own home: copy the cover's
 * home to the inner screen. Asks with both screens as they would be after; a safety backup is
 * taken first and the Undo bar puts the inner screen back.
 */
@Composable
fun InnerHomeCopyRow() {
    val context = LocalContext.current
    val busy by InnerHomeOps.busy.collectAsState()
    HomePreviewConfirmRow(
        label = stringResource(R.string.sl_copy_label),
        subtitle = stringResource(if (busy == InnerHomeOps.Kind.COPY) R.string.sl_copy_busy else R.string.sl_copy_sub),
        confirmationText = stringResource(R.string.sl_copy_text),
        load = { HomePreviewSources.innerAfter(context, copy = true) },
        onConfirm = { InnerHomeOps.replace(context, SeparateLayoutsMigration.Fill.COPY) },
    )
}

/** Home screen › Both screens, while separate: the inner screen back to its default view. */
@Composable
fun InnerHomeFreshRow() {
    val context = LocalContext.current
    val busy by InnerHomeOps.busy.collectAsState()
    HomePreviewConfirmRow(
        label = stringResource(R.string.sl_fresh_label),
        subtitle = stringResource(if (busy == InnerHomeOps.Kind.FRESH) R.string.sl_busy else R.string.sl_fresh_sub),
        confirmationText = stringResource(R.string.sl_fresh_text),
        load = { HomePreviewSources.innerAfter(context, copy = false) },
        onConfirm = { InnerHomeOps.replace(context, SeparateLayoutsMigration.Fill.FRESH) },
    )
}

/**
 * Android's "allow Origami to create widgets" prompt, once per copy, for its first widget that
 * waits on it ([IndependentWidgets.promptFor]); the answer binds the rest or leaves them
 * "Tap to set up". Survives the screen being rebuilt (the request lives in [InnerHomeOps]).
 */
@Composable
private fun InnerHomeBindPrompt() {
    val context = LocalContext.current
    val request by InnerHomeOps.bindRequest.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        InnerHomeOps.afterBindPrompt(context, result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        InnerHomeOps.bindRequest.value = null // asked once, whatever happens
        val provider = ComponentName.unflattenFromString(r.provider)
        if (provider == null) {
            InnerHomeOps.afterBindPrompt(context, false)
            return@LaunchedEffect
        }
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, r.appWidgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
        runCatching { launcher.launch(intent) }.onFailure {
            Log.w(InnerHomeOps.TAG, "copy cover home: bind prompt didn't open; widgets stay \"Tap to set up\"", it)
            InnerHomeOps.afterBindPrompt(context, false)
        }
    }
}

/** The quiet Undo bar at the bottom after a change to either home screen (8 s). */
@Composable
private fun InnerHomeUndoBar() {
    val context = LocalContext.current
    val done by InnerHomeOps.done.collectAsState()
    val d = done ?: return
    LaunchedEffect(d.at) {
        delay(8_000)
        if (InnerHomeOps.done.value?.at == d.at) InnerHomeOps.done.value = null
    }
    Popup(popupPositionProvider = BottomCenter, properties = PopupProperties(focusable = false)) {
        Snackbar(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 32.dp),
            action = {
                TextButton(onClick = { InnerHomeOps.undo(context, d) }) { Text(stringResource(R.string.sl_done_undo)) }
            },
        ) { Text(stringResource(d.message)) }
    }
}

private object BottomCenter : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
        IntOffset((windowSize.width - popupContentSize.width) / 2, windowSize.height - popupContentSize.height)
}

/**
 * The changes of Home screen › Both screens, run outside any one screen (an app-wide scope), so a
 * fold, an unfold or the Settings screen being rebuilt never stops one halfway: it finishes, or
 * its checked write rolls back. One change at a time ([busy]).
 */
internal object InnerHomeOps {

    const val TAG = "FoldLayout"

    enum class Kind { SEPARATE, JOIN, COPY, FRESH }

    /** The last change, for the Undo bar. */
    data class Done(val kind: Kind, val message: Int, val at: Long = System.nanoTime())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var separateState: MutableStateFlow<Boolean>? = null

    val busy = MutableStateFlow<Kind?>(null)
    val done = MutableStateFlow<Done?>(null)
    val bindRequest = MutableStateFlow<IndependentWidgets.Outcome?>(null)

    /** Whether each screen has its own home, read again each time (a restore can change it). */
    fun separate(context: Context): StateFlow<Boolean> {
        val on = SeparateLayouts.isOn(context)
        val state = separateState ?: MutableStateFlow(on).also { separateState = it }
        if (busy.value == null && state.value != on) state.value = on
        return state
    }

    private fun setSeparate(context: Context) {
        val on = SeparateLayouts.isOn(context)
        val state = separateState
        if (state != null) state.value = on else separateState = MutableStateFlow(on)
    }

    private fun launchOp(kind: Kind, block: suspend () -> Unit) {
        if (busy.value != null) return
        busy.value = kind
        done.value = null
        scope.launch {
            try {
                block()
            } finally {
                busy.value = null
            }
        }
    }

    private fun failed(context: Context, message: Int) {
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
    }

    /** "Same home screen on both screens" off: the inner screen starts fresh (or as kept). */
    fun separate(context: Context, start: SeparateLayoutsMigration.Start) {
        val app = context.applicationContext
        launchOp(Kind.SEPARATE) {
            when (SeparateLayoutsMigration.turnOn(app, start)) {
                is SeparateLayoutsMigration.Result.Done -> done.value = Done(Kind.SEPARATE, R.string.sl_done_text)
                is SeparateLayoutsMigration.Result.Failed -> failed(app, R.string.sl_failed)
            }
            setSeparate(app)
        }
    }

    /** "Same home screen on both screens" back on: the cover's home on both, the inner kept. */
    fun join(context: Context) {
        val app = context.applicationContext
        launchOp(Kind.JOIN) {
            SeparateLayoutsMigration.turnOff(app)
            setSeparate(app)
            done.value = Done(Kind.JOIN, R.string.sl_joined)
        }
    }

    /** Copy cover home to inner screen, or start it fresh (separate on). */
    fun replace(context: Context, fill: SeparateLayoutsMigration.Fill) {
        val app = context.applicationContext
        val kind = if (fill == SeparateLayoutsMigration.Fill.COPY) Kind.COPY else Kind.FRESH
        launchOp(kind) {
            when (val r = SeparateLayoutsMigration.replaceInner(app, fill)) {
                is SeparateLayoutsMigration.Result.Done -> {
                    val waiting = IndependentWidgets.promptFor(r.widgets)
                    val setUp = waiting != null || r.widgets.any { it.needsConfigure || it.appWidgetId <= 0 }
                    done.value = Done(
                        kind,
                        when {
                            kind == Kind.FRESH -> R.string.sl_started_fresh
                            setUp -> R.string.sl_copied_setup
                            else -> R.string.sl_copied
                        },
                    )
                    // One prompt for the whole copy, then the rest bind on their own
                    if (waiting != null) bindRequest.value = waiting
                }
                is SeparateLayoutsMigration.Result.Failed -> failed(app, R.string.sl_inner_failed)
            }
            setSeparate(app)
        }
    }

    /** The answer to the bind prompt: bind the copy's other waiting widgets, or leave them. */
    fun afterBindPrompt(context: Context, allowed: Boolean) {
        val app = context.applicationContext
        scope.launch { SeparateLayoutsMigration.afterBindPrompt(app, allowed) }
    }

    /** The Undo bar's Undo for [d]. */
    fun undo(context: Context, d: Done) {
        val app = context.applicationContext
        done.value = null
        bindRequest.value = null
        launchOp(d.kind) {
            val ok = when (d.kind) {
                Kind.SEPARATE -> SeparateLayoutsMigration.undo(app).let { true }
                Kind.JOIN -> SeparateLayoutsMigration.undoTurnOff(app)
                Kind.COPY, Kind.FRESH -> SeparateLayoutsMigration.undoReplace(app)
            }
            setSeparate(app)
            done.value = null
            Toast.makeText(
                app,
                when {
                    !ok -> R.string.sl_undo_failed
                    d.kind == Kind.SEPARATE -> R.string.sl_undone
                    d.kind == Kind.JOIN -> R.string.sl_same_home_off
                    else -> R.string.sl_inner_undone
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
