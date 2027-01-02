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

package app.lawnchair.layouts

import android.util.Log
import android.view.View
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherConstants.ActivityCodes
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import com.android.launcher3.views.Snackbar
import com.android.launcher3.widget.LauncherAppWidgetHostView
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo
import com.android.launcher3.widget.WidgetAddFlowHandler
import com.android.launcher3.widget.WidgetManagerHelper
import com.android.launcher3.widget.util.WidgetSizes

/**
 * Origami: "Make separate" for a linked widget (separate-layouts plan, M4; rules in
 * [LayoutEditRules]). Since 1 Jan 16:15 no new setup links widgets (separate home screens start
 * fresh, and "Copy cover home to inner screen" gives every widget its own id), so the menu only
 * ever offers this for a widget still linked from an M3/M4 test build ([SeparateLayouts.linkedWidgetIds]
 * is empty otherwise). Kept rather than splitting them on load: splitting needs a new id and a
 * bind for each, which may ask, and a load must never open prompts or change widgets on its own. A widget the migration copied is linked: both screens' rows use one
 * `appWidgetId`, so it is one widget with one setup. Make separate gives the row on the screen in
 * use a new id for the same provider, so each screen's copy can be set up on its own. The other
 * screen keeps the old id and its setup. Nothing is deleted: Undo gives the row its linked id
 * back (the new id is dropped only once no row uses it).
 *
 * Android can't copy a widget's own setup to a new id, so a widget with a set-up screen opens it
 * once. When Android asks before Origami may bind a widget (it isn't a system app), the row shows
 * "Tap to finish setup" and the system's bind prompt opens; if anything fails, the row keeps the
 * linked id.
 */
object MakeSeparate {

    private const val TAG = LayoutEditRules.TAG
    private const val KEY_UNDO = "make_separate_undo"

    /** Whether the long-press menu on [widget] offers Make separate. */
    @JvmStatic
    fun offers(launcher: Launcher, widget: LauncherAppWidgetHostView): Boolean {
        val info = widget.tag as? LauncherAppWidgetInfo ?: return false
        return LayoutEditRules.offersMakeSeparate(
            separateOn = SeparateLayouts.isOn(launcher),
            appWidgetId = info.appWidgetId,
            onDesktop = info.container == Favorites.CONTAINER_DESKTOP,
            inStack = widget is app.lawnchair.widgetstack.WidgetStackView,
            linkedIds = SeparateLayouts.linkedWidgetIds,
        )
    }

    /** Make separate, from the long-press menu (main thread). */
    @JvmStatic
    fun run(launcher: Launcher, widget: LauncherAppWidgetHostView) {
        val info = widget.tag as? LauncherAppWidgetInfo ?: return
        val provider = widget.appWidgetInfo as? LauncherAppWidgetProviderInfo
            ?: WidgetManagerHelper(launcher).findProvider(info.providerName, info.user)
        val layout = info.layout
        val oldId = info.appWidgetId
        val oldStatus = info.restoreStatus
        if (provider == null) {
            Log.w(TAG, "make separate: widget id $oldId has no provider, nothing changed")
            Snackbar.show(launcher, launcher.getString(R.string.sl_make_separate_failed), null)
            return
        }
        val holder = launcher.appWidgetHolder
        val newId = runCatching { holder.allocateAppWidgetId() }.getOrElse {
            Log.e(TAG, "make separate: couldn't allocate a widget id", it)
            -1
        }
        val bound = newId > 0 && runCatching {
            WidgetManagerHelper(launcher).bindAppWidgetIdIfAllowed(
                newId, provider,
                WidgetSizes.getWidgetSizeOptions(launcher, provider.provider, info.spanX, info.spanY),
            )
        }.getOrElse {
            Log.w(TAG, "make separate: bind of new id $newId refused", it)
            false
        }
        val step = LayoutEditRules.separateStep(newId, bound)
        if (step == LayoutEditRules.SeparateStep.KEEP_LINKED) {
            Log.w(TAG, "make separate: item ${info.id} kept linked id $oldId (no new id)")
            Snackbar.show(launcher, launcher.getString(R.string.sl_make_separate_failed), null)
            return
        }

        // The undo record first: the row's old id is never lost, even across a restart
        val undo = LayoutEditRules.SeparateUndo(info.id, layout, oldId, oldStatus, newId, System.currentTimeMillis())
        SeparateLayouts.prefs(launcher).edit().putString(KEY_UNDO, undo.encode()).commit()

        info.appWidgetId = newId
        info.restoreStatus = when (step) {
            // Bound: the widget's set-up (if it has one) finishes it, as after a restore
            LayoutEditRules.SeparateStep.BOUND -> LauncherAppWidgetInfo.FLAG_UI_NOT_READY
            // Not allowed yet: "Tap to finish setup" with the id allocated; the bind prompt opens
            else -> LauncherAppWidgetInfo.FLAG_ID_NOT_VALID or LauncherAppWidgetInfo.FLAG_ID_ALLOCATED or
                LauncherAppWidgetInfo.FLAG_UI_NOT_READY
        }
        SeparateLayouts.forgetLinked(oldId)
        launcher.workspace.removeWorkspaceItem(widget)
        launcher.modelWriter.updateItemInDatabase(info)
        launcher.bindAppWidget(info)
        Log.i(
            TAG,
            "make separate: item ${info.id} on the ${HomeLayouts.name(layout)} layout, widget id $oldId -> $newId " +
                "(${if (step == LayoutEditRules.SeparateStep.BOUND) "bound" else "asks to bind"}); " +
                "the other screen keeps $oldId",
        )

        val handler = WidgetAddFlowHandler(provider)
        val setupStarted = if (step == LayoutEditRules.SeparateStep.BOUND) {
            val started = runCatching {
                handler.startConfigActivityForRestore(launcher, info, ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET)
            }.getOrDefault(false)
            if (!started) launcher.finishPendingWidgetRestore(newId)
            started
        } else {
            runCatching {
                handler.startBindFlow(launcher, newId, info, ActivityCodes.REQUEST_BIND_PENDING_APPWIDGET)
                true
            }.getOrDefault(false)
        }
        Snackbar.show(
            launcher,
            launcher.getString(if (setupStarted) R.string.sl_made_separate_setup else R.string.sl_made_separate),
            R.string.undo,
            null,
        ) { undo(launcher, "snackbar") }
    }

    /**
     * Gives the row of the last Make separate its linked id back, when it still has the new one
     * and the other screen still uses the old one. Returns false (and changes nothing) otherwise.
     */
    @JvmStatic
    fun undo(launcher: Launcher, source: String): Boolean {
        val p = SeparateLayouts.prefs(launcher)
        val undo = LayoutEditRules.SeparateUndo.decode(p.getString(KEY_UNDO, null)) ?: return false
        val view: View? = launcher.workspace.mapOverItems { item, _ ->
            item is LauncherAppWidgetInfo && item.id == undo.itemId
        }
        val row = view?.tag as? LauncherAppWidgetInfo
        if (row == null) {
            Log.w(TAG, "make separate undo ($source): item ${undo.itemId} isn't on this screen, nothing changed")
            return false
        }
        val otherTable = HomeLayouts.tableOf(LayoutBindSet.otherLayout(undo.layout))
        MODEL_EXECUTOR.execute {
            val db = runCatching { LauncherAppState.getInstance(launcher).model.modelDbController.db }.getOrNull()
            val otherUsesOld = db != null &&
                SeparateLayouts.rowsUsingWidgetId(db, otherTable, undo.oldAppWidgetId).isNotEmpty()
            MAIN_EXECUTOR.execute {
                if (!LayoutEditRules.undoApplies(undo, row.appWidgetId, otherUsesOld)) {
                    Log.w(
                        TAG,
                        "make separate undo ($source): item ${undo.itemId} has id ${row.appWidgetId}, " +
                            "other screen uses ${undo.oldAppWidgetId}: $otherUsesOld; nothing changed",
                    )
                    return@execute
                }
                row.appWidgetId = undo.oldAppWidgetId
                row.restoreStatus = undo.oldRestoreStatus
                view?.let { launcher.workspace.removeWorkspaceItem(it) }
                launcher.modelWriter.updateItemInDatabase(row)
                launcher.bindAppWidget(row)
                p.edit().remove(KEY_UNDO).commit()
                SeparateLayouts.rememberLinked(undo.oldAppWidgetId)
                Log.i(TAG, "make separate undo ($source): item ${undo.itemId} linked again to ${undo.oldAppWidgetId}")
                Snackbar.show(launcher, launcher.getString(R.string.sl_make_separate_undone), null)
                // The new id is dropped only once no row of either table uses it
                MODEL_EXECUTOR.execute {
                    val d = runCatching { LauncherAppState.getInstance(launcher).model.modelDbController.db }.getOrNull()
                        ?: return@execute
                    val used = SeparateLayouts.rowsUsingWidgetId(d, HomeLayouts.COVER_TABLE, undo.newAppWidgetId).isNotEmpty() ||
                        SeparateLayouts.rowsUsingWidgetId(d, HomeLayouts.INNER_TABLE, undo.newAppWidgetId).isNotEmpty()
                    if (!used) {
                        runCatching { launcher.appWidgetHolder.deleteAppWidgetId(undo.newAppWidgetId) }
                        Log.i(TAG, "make separate undo: unused widget id ${undo.newAppWidgetId} released")
                    }
                }
            }
        }
        return true
    }
}
