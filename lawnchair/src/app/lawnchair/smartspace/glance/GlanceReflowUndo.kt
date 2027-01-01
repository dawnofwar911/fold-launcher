/*
 * Copyright (C) 2026 dawnofwar911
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

package app.lawnchair.smartspace.glance

import app.lawnchair.diy.HomeItemGuard
import app.lawnchair.diy.HomeItemGuardDb
import android.content.ContentValues
import android.content.Context
import android.os.SystemClock
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import app.lawnchair.preferences.scope.GlanceHeightSplit
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.views.Snackbar
import com.patrykmichalik.opto.core.setBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Origami: the safety net for a Glance size change ([GlancePlacementMigration], [GlanceReflow]).
 *
 * - Before the moves are written, where every moved item was is kept ([record], one snapshot: the
 *   last reflow), with the Glance height / width settings from before.
 * - The snackbar ("Moved N items…", Undo) is offered for every user resize, whatever started it
 *   (Origami's size sheet, Enhanced Glance's "Make Glance bigger", Settings open or closed): it
 *   waits until home is next in front, focused and bound ([offer], from Launcher's bind and
 *   resume; rules in [GlanceUndoOffer]), up to 10 minutes after the resize, and comes back if
 *   home went away right after showing it. Every decision is logged ("reflow: Undo offer …").
 * - While the snapshot is kept ([hasSnapshot] / [lastResize]), Settings › Glance & Feed has
 *   "Undo last Glance resize" as the fallback; both call [undo].
 * - Undo puts the settings back; on that load the items return to their old cells
 *   ([restoreIfAsked], [GlanceReflow.undoPlan]). Setting the Glance back to the size it had
 *   before the last resize, by hand, counts as Undo too ([armIfReverse]), so a shrink right
 *   after a grow puts the layout back exactly instead of reflowing it a second time.
 * - A size the home screen couldn't take ([refused]) puts the setting back and says so.
 *
 * API for other screens (e.g. Settings' Glance size page): [hasSnapshot], [lastResize], [undo],
 * [changes] (bumps whenever the snapshot or offer changes). Nothing else is needed.
 */
object GlanceReflowUndo {

    private const val TAG = "GlancePlacement"
    private const val PREFS_NAME = "fold_glance_reflow"
    private const val KEY_SNAPSHOT = "snapshot"
    private const val KEY_OFFER = "offer" // "moved" or "refused": waiting to be shown
    private const val KEY_OFFER_AT = "offer_at" // when the resize was recorded (wall clock)
    private const val KEY_SHOWS = "offer_shows"
    private const val KEY_UNDO = "undo"
    // Origami: separate layouts (M5), the inner layout's own reflow of the same resize
    private const val KEY_SNAPSHOT_INNER = "snapshot_inner"
    private const val KEY_UNDO_INNER = "undo_inner"
    private const val KIND_MOVED = "moved"
    private const val KIND_REFUSED = "refused"
    private const val RETRY_MS = 400L
    private const val MAX_RETRIES = 8

    /** The last resize Undo would revert. */
    data class LastResize(
        val beforeRows: Int,
        val beforeWidth: String,
        val afterRows: Int,
        val afterWidth: String,
        val moved: Int,
        val at: Long,
        // Origami (1 Jan 2027): which screens' heights it changed (GlanceHeightSplit)
        val screens: app.lawnchair.preferences.scope.GlanceHeightSplit.Changed =
            app.lawnchair.preferences.scope.GlanceHeightSplit.Changed.BOTH,
    )

    /** Bumped whenever the snapshot or offer changes, for screens showing [hasSnapshot]. */
    val changes = MutableStateFlow(0L)

    // The snackbar on screen now (main thread only)
    private var shownKind: String? = null
    private var shownAtUptime = 0L
    private var lastWaitReason: String? = null
    private var retries = 0

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun bump() {
        changes.value = changes.value + 1
    }

    /** Keeps where [moves]' items were, and the settings before ([beforeRows], [beforeWidth]). */
    @WorkerThread
    @JvmOverloads
    fun record(
        context: Context,
        moves: List<GlanceReflow.Move>,
        beforeRows: Int,
        beforeWidth: String,
        afterRows: Int,
        afterWidth: String,
        table: String = Favorites.TABLE_NAME,
        before: GlanceHeightSplit.Heights = GlanceHeightSplit.Heights(beforeRows, beforeRows),
        after: GlanceHeightSplit.Heights = GlanceHeightSplit.Heights(afterRows, afterRows),
        resize: Long = 0L,
    ) {
        val inner = table == app.lawnchair.layouts.HomeLayouts.INNER_TABLE
        val list = JSONArray()
        moves.forEach {
            list.put(
                JSONObject()
                    .put("id", it.id)
                    .put("s", it.fromScreen).put("x", it.fromX).put("y", it.fromY)
                    .put("ts", it.toScreen).put("tx", it.toX).put("ty", it.toY),
            )
        }
        val now = System.currentTimeMillis()
        val snapshot = JSONObject()
            .put("beforeRows", beforeRows).put("beforeWidth", beforeWidth)
            .put("afterRows", afterRows).put("afterWidth", afterWidth)
            .put("at", now)
            // Origami (1 Jan 2027): each screen's height before and after, and the load it was
            // recorded in (both layouts' snapshots of one resize share it)
            .put("beforeCover", before.cover).put("beforeInner", before.inner)
            .put("afterCover", after.cover).put("afterInner", after.inner)
            .put("resize", resize)
            .put("moves", list)
            .put("up", moves.isNotEmpty() && moves.all { it.why == GlanceReflow.WHY_UP })
        // The other layout's snapshot from an earlier resize (the other screen's height) no longer
        // belongs to the last resize: Undo reverts only this one
        val other = if (inner) this.snapshot(context) else snapshotInner(context)
        val dropOther = other != null && !GlanceHeightSplit.sameResize(other.optLong("resize", 0L), resize)
        prefs(context).edit()
            .apply {
                if (dropOther) {
                    remove(if (inner) KEY_SNAPSHOT else KEY_SNAPSHOT_INNER)
                    remove(if (inner) KEY_UNDO else KEY_UNDO_INNER)
                }
            }
            .putString(if (inner) KEY_SNAPSHOT_INNER else KEY_SNAPSHOT, snapshot.toString())
            .putString(KEY_OFFER, KIND_MOVED)
            .putLong(KEY_OFFER_AT, now)
            .putInt(KEY_SHOWS, 0)
            .remove(if (inner) KEY_UNDO_INNER else KEY_UNDO)
            .commit()
        bump()
        Log.i(if (inner) app.lawnchair.layouts.LayoutEditRules.TAG else TAG, "reflow${if (inner) " (inner layout)" else ""}: snapshot of ${moves.size} item(s) kept for Undo (Glance $beforeRows rows $beforeWidth -> $afterRows rows $afterWidth; cover ${before.cover} -> ${after.cover}, inner ${before.inner} -> ${after.inner})${if (dropOther) "; the other layout's older snapshot dropped" else ""}; Undo offer pending until home is in front")
    }

    /**
     * Origami: separate layouts (M5), the inner layout was resized without moving anything: an
     * older inner snapshot no longer belongs to the last resize.
     */
    @WorkerThread
    fun forgetInner(context: Context) = forgetLayout(context, inner = true)

    /**
     * Origami (1 Jan 2027): a layout was resized without moving anything (its screen's Glance
     * height changed on its own): its older snapshot no longer belongs to the last resize.
     */
    @WorkerThread
    fun forgetLayout(context: Context, inner: Boolean) {
        val p = prefs(context)
        val snap = if (inner) KEY_SNAPSHOT_INNER else KEY_SNAPSHOT
        val undo = if (inner) KEY_UNDO_INNER else KEY_UNDO
        if (!p.contains(snap) && !p.contains(undo)) return
        p.edit().remove(snap).remove(undo).commit()
        bump()
    }

    /** The asked-for size didn't fit: the settings go back to [keptRows] / [keptWidth]. */
    @WorkerThread
    @JvmOverloads
    fun refused(context: Context, keptRows: Int, keptWidth: String, kept: GlanceHeightSplit.Heights = GlanceHeightSplit.Heights(keptRows, keptRows)) {
        prefs(context).edit()
            .putString(KEY_OFFER, KIND_REFUSED)
            .putLong(KEY_OFFER_AT, System.currentTimeMillis())
            .putInt(KEY_SHOWS, 0)
            .commit()
        bump()
        setSettings(context, kept.cover, kept.inner, keptWidth, "size refused")
    }

    /** Drops the last reflow's Undo (the layout was replaced by a copy). */
    @JvmStatic
    fun forget(context: Context) {
        prefs(context).edit().remove(KEY_SNAPSHOT).remove(KEY_OFFER).remove(KEY_OFFER_AT).remove(KEY_SHOWS).remove(KEY_UNDO)
            .remove(KEY_SNAPSHOT_INNER).remove(KEY_UNDO_INNER).commit()
        bump()
        Log.i(TAG, "reflow: Undo snapshot dropped (layout replaced)")
    }

    /** Whether the last reflow's snapshot is still kept (Settings' fallback "Undo last Glance resize" row). */
    @JvmStatic
    fun hasSnapshot(context: Context): Boolean = runCatching {
        prefs(context).let { it.contains(KEY_SNAPSHOT) || it.contains(KEY_SNAPSHOT_INNER) }
    }.getOrDefault(false)

    /** The resize Undo would revert, or null when there is none. */
    @JvmStatic
    fun lastResize(context: Context): LastResize? {
        val snapshot = snapshot(context) ?: snapshotInner(context) ?: return null
        val moved = movedCount(context)
        if (moved == 0) return null
        val screens = lastChanged(context)
        // Origami (1 Jan 2027): one screen resized: that screen's heights (a shared layout's
        // snapshot holds the larger of the two)
        val c = resizeOf(this.snapshot(context))
        val n = resizeOf(snapshotInner(context))
        val screenOf: (GlanceHeightSplit.Heights) -> Int? = { h ->
            when (screens) {
                GlanceHeightSplit.Changed.COVER -> h.cover
                GlanceHeightSplit.Changed.INNER -> h.inner
                else -> null
            }
        }
        val changedSnap = when (screens) {
            GlanceHeightSplit.Changed.COVER -> listOfNotNull(c, n).firstOrNull { it.before.cover != it.after.cover }
            GlanceHeightSplit.Changed.INNER -> listOfNotNull(n, c).firstOrNull { it.before.inner != it.after.inner }
            else -> null
        }
        val before = changedSnap?.let { screenOf(it.before) } ?: snapshot.optInt("beforeRows", 1)
        val after = changedSnap?.let { screenOf(it.after) } ?: snapshot.optInt("afterRows", 1)
        return LastResize(
            before,
            snapshot.optString("beforeWidth", GlancePlacement.WIDTH_NORMAL),
            after,
            snapshot.optString("afterWidth", GlancePlacement.WIDTH_NORMAL),
            moved,
            snapshot.optLong("at", 0L),
            screens,
        )
    }

    /** The heights a layout's snapshot kept (one for both screens in a snapshot from before the split). */
    private fun heightsOf(s: JSONObject, key: String): GlanceHeightSplit.Heights {
        val rows = s.optInt(key + "Rows", 1)
        return GlanceHeightSplit.Heights(s.optInt(key + "Cover", rows), s.optInt(key + "Inner", rows))
    }

    private fun resizeOf(s: JSONObject?): GlanceHeightSplit.Resize? =
        s?.let { GlanceHeightSplit.Resize(heightsOf(it, "before"), heightsOf(it, "after")) }

    /** Which screens' heights the last resize changed (both when only the width did). */
    private fun lastChanged(context: Context): GlanceHeightSplit.Changed =
        GlanceHeightSplit.changedBy(resizeOf(snapshot(context)), resizeOf(snapshotInner(context)))
            .takeIf { it != GlanceHeightSplit.Changed.NONE } ?: GlanceHeightSplit.Changed.BOTH

    private fun snapshot(context: Context): JSONObject? =
        prefs(context).getString(KEY_SNAPSHOT, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun snapshotInner(context: Context): JSONObject? =
        prefs(context).getString(KEY_SNAPSHOT_INNER, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** Items the last resize moved, on both layouts (separate layouts M5: the inner one's too). */
    private fun movedCount(context: Context): Int =
        (snapshot(context)?.optJSONArray("moves")?.length() ?: 0) +
            (snapshotInner(context)?.optJSONArray("moves")?.length() ?: 0)

    /**
     * Shows the snackbar for the last resize when home is ready for it ([GlanceUndoOffer]);
     * otherwise keeps it for the next resume. [trigger] is only for the log ("bind", "resume",
     * "retry").
     */
    @MainThread
    @JvmStatic
    @JvmOverloads
    fun offer(launcher: Launcher, trigger: String = "bind") {
        val p = prefs(launcher)
        val kind = p.getString(KEY_OFFER, null) ?: return
        val age = System.currentTimeMillis() - p.getLong(KEY_OFFER_AT, 0L)
        val shows = p.getInt(KEY_SHOWS, 0)
        val snapshot = if (kind == KIND_MOVED) (snapshot(launcher) ?: snapshotInner(launcher)) else null
        val count = if (kind == KIND_MOVED) movedCount(launcher) else 0
        val hasContent = kind == KIND_REFUSED || count > 0
        val home = GlanceUndoOffer.Home(
            started = launcher.isStarted,
            resumed = launcher.hasBeenResumed(),
            focused = launcher.hasWindowFocus(),
            loading = launcher.isWorkspaceLoading,
        )
        when (val d = GlanceUndoOffer.decide(age, hasContent, shows, home)) {
            is GlanceUndoOffer.Decision.Drop -> {
                p.edit().remove(KEY_OFFER).remove(KEY_OFFER_AT).apply()
                lastWaitReason = null
                Log.i(TAG, "reflow: Undo offer dropped ($trigger): ${d.reason}${if (kind == KIND_MOVED && count > 0) "; Settings › Glance & Feed › Undo last Glance resize still works" else ""}")
                bump()
            }
            is GlanceUndoOffer.Decision.Wait -> {
                if (lastWaitReason != d.reason) Log.i(TAG, "reflow: Undo offer skipped for now ($trigger): ${d.reason}; kept for ${(GlanceUndoOffer.VALID_MS - age) / 1000} s")
                lastWaitReason = d.reason
                if (d.retrySoon && retries < MAX_RETRIES) {
                    retries++
                    launcher.workspace?.postDelayed({ offer(launcher, "retry") }, RETRY_MS)
                }
            }
            is GlanceUndoOffer.Decision.Show -> {
                lastWaitReason = null
                retries = 0
                val shown = runCatching {
                    if (kind == KIND_REFUSED) {
                        Snackbar.show(launcher, launcher.getString(R.string.glance_reflow_refused), null)
                    } else {
                        val up = snapshot?.optBoolean("up", false) == true
                        val text = launcher.resources.getQuantityString(if (up) R.plurals.glance_reflow_moved_up else R.plurals.glance_reflow_moved, count, count)
                        Snackbar.show(launcher, text, R.string.undo, null) { undo(launcher.applicationContext, "snackbar") }
                    }
                }.onFailure { Log.w(TAG, "reflow: Undo snackbar failed ($trigger); kept for the next resume", it) }.isSuccess
                if (!shown) return
                p.edit().remove(KEY_OFFER).putInt(KEY_SHOWS, shows + 1).apply()
                shownKind = kind
                shownAtUptime = SystemClock.uptimeMillis()
                Log.i(TAG, "reflow: Undo offer shown ($trigger, ${d.reason}, ${age / 1000} s after the resize, showing ${shows + 1}): ${if (kind == KIND_REFUSED) "size refused" else "$count item(s) moved"}")
            }
        }
    }

    /**
     * Home went away: a snackbar the user hardly saw (shown under [GlanceUndoOffer.MIN_SEEN_MS]
     * ago) is offered again on the next resume.
     */
    @MainThread
    @JvmStatic
    fun onLauncherStopped(launcher: Launcher) {
        retries = 0
        val kind = shownKind ?: return
        shownKind = null
        val seen = SystemClock.uptimeMillis() - shownAtUptime
        val p = prefs(launcher)
        if (p.contains(KEY_OFFER)) return
        if (kind == KIND_MOVED && !p.contains(KEY_SNAPSHOT) && !p.contains(KEY_SNAPSHOT_INNER)) return // undone meanwhile
        val age = System.currentTimeMillis() - p.getLong(KEY_OFFER_AT, 0L)
        if (GlanceUndoOffer.reofferAfter(seen, p.getInt(KEY_SHOWS, 0), age)) {
            p.edit().putString(KEY_OFFER, kind).apply()
            Log.i(TAG, "reflow: Undo offer re-armed: home went away $seen ms after showing it")
        }
    }

    /**
     * Undo: the settings go back to the snapshot's; the next load puts the items back. Safe from
     * any thread. [from] is only for the log.
     */
    @JvmStatic
    @JvmOverloads
    fun undo(context: Context, from: String = "settings") {
        val cover = snapshot(context)
        val inner = snapshotInner(context)
        val snapshot = cover ?: inner ?: run {
            Log.w(TAG, "reflow: Undo pressed ($from) but no snapshot is kept")
            return
        }
        // Origami: separate layouts (M5), each layout's own moves go back on the next load
        prefs(context).edit()
            .putBoolean(KEY_UNDO, cover != null)
            .putBoolean(KEY_UNDO_INNER, inner != null)
            .remove(KEY_OFFER).commit()
        bump()
        // Origami (1 Jan 2027): each screen's height from before (only the resized screen changes)
        val (coverRows, innerRows) = GlanceHeightSplit.undoHeights(resizeOf(cover), resizeOf(inner))
        Log.i(TAG, "reflow: Undo pressed ($from): Glance height cover $coverRows, inner $innerRows")
        setSettings(context, coverRows, innerRows, snapshot.optString("beforeWidth", GlancePlacement.WIDTH_NORMAL), "undo")
    }

    /**
     * The user set the Glance from [fromRows] / [fromWidth] straight back to [toRows] / [toWidth],
     * the size it had before the last resize: that is Undo (items go back exactly) rather than a
     * second reflow. Returns whether it was armed.
     */
    @WorkerThread
    fun armIfReverse(context: Context, fromRows: Int, fromWidth: String, toRows: Int, toWidth: String): Boolean {
        val p = prefs(context)
        if (p.getBoolean(KEY_UNDO, false) || p.getBoolean(KEY_UNDO_INNER, false)) return false
        fun isReverse(s: JSONObject?) = s != null &&
            s.optInt("afterRows") == fromRows && s.optString("afterWidth") == fromWidth &&
            s.optInt("beforeRows") == toRows && s.optString("beforeWidth") == toWidth
        val cover = isReverse(snapshot(context))
        val inner = isReverse(snapshotInner(context))
        if (!cover && !inner) return false
        p.edit().putBoolean(KEY_UNDO, cover).putBoolean(KEY_UNDO_INNER, inner).remove(KEY_OFFER).commit()
        bump()
        Log.i(TAG, "reflow: Glance set back to $toRows rows $toWidth (its size before the last resize): putting the moved items back as Undo")
        return true
    }

    /**
     * Puts each screen's height ([GlanceHeights], null leaves a screen) and the width back, then
     * reloads home (the load after puts the items back).
     */
    private fun setSettings(context: Context, coverRows: Int?, innerRows: Int?, width: String, why: String) {
        val app = context.applicationContext
        Thread({
            runCatching {
                val prefs2 = PreferenceManager2.getInstance(app)
                prefs2.glanceWidth.setBlocking(width)
                if (coverRows == null && innerRows == null) {
                    // Only the width changes back: reload for it
                    prefs2.reloadWorkspace()
                } else {
                    GlanceHeights.writeBlocking(app, coverRows, innerRows, why)
                }
            }.onFailure { Log.w(TAG, "reflow: putting the Glance size back failed", it) }
        }, "GlanceReflowUndo").start()
    }

    /**
     * On the load after Undo, once the settings are back to the snapshot's ([storedRows] /
     * [storedWidth]): items still where the reflow put them go back ([GlanceReflow.undoPlan],
     * on the grid of [columns] x [rows] with [reserved] Glance rows, in steps of [step]), written
     * in one transaction and read back. Returns whether it ran (then the layout isn't shifted again).
     */
    @WorkerThread
    fun restoreIfAsked(
        context: Context,
        db: ModelDbController,
        storedRows: Int,
        storedWidth: String,
        columns: Int,
        rows: Int,
        reserved: (Int) -> Int,
        step: Int,
        table: String = Favorites.TABLE_NAME,
    ): Boolean {
        // Origami: separate layouts (M5), the inner layout's moves from its own snapshot
        val inner = table == app.lawnchair.layouts.HomeLayouts.INNER_TABLE
        val undoKey = if (inner) KEY_UNDO_INNER else KEY_UNDO
        val snapshotKey = if (inner) KEY_SNAPSHOT_INNER else KEY_SNAPSHOT
        val log = if (inner) app.lawnchair.layouts.LayoutEditRules.TAG else TAG
        val where = if (inner) " (inner layout)" else ""
        val p = prefs(context)
        if (!p.getBoolean(undoKey, false)) return false
        val snapshot = if (inner) snapshotInner(context) else snapshot(context)
        if (snapshot == null) {
            p.edit().remove(undoKey).apply()
            return false
        }
        // The settings may not have landed yet: wait for the load that has them
        if (snapshot.optInt("beforeRows") != storedRows || snapshot.optString("beforeWidth") != storedWidth) return false
        p.edit().remove(undoKey).remove(snapshotKey).remove(KEY_OFFER).apply()
        bump()

        val list = snapshot.optJSONArray("moves") ?: JSONArray()
        val moves = (0 until list.length()).map { i ->
            val m = list.getJSONObject(i)
            GlanceReflow.UndoMove(m.getInt("id"), m.getInt("s"), m.getInt("x"), m.getInt("y"), m.getInt("ts"), m.getInt("tx"), m.getInt("ty"))
        }
        val items = GlancePlacementMigration.readDesktopItems(db, table).filter { !it.isGlance }.map {
            GlanceReflow.Item(it.id, it.screen, it.x, it.y, it.spanX, it.spanY)
        }
        val firstNew = if (inner) db.getNewScreenId(app.lawnchair.layouts.HomeLayouts.INNER) else db.newScreenId
        val plan = GlanceReflow.undoPlan(items, moves, columns, rows, reserved, firstNew, step)
        if (!plan.ok) {
            Log.e(log, "reflow undo$where: ${plan.reason}; nothing moved (the size change reflows instead)")
            return false
        }
        val sql = db.db
        sql.beginTransaction()
        try {
            val guardBefore = HomeItemGuardDb.count(sql, table)
            for (m in plan.moves) {
                val values = ContentValues().apply {
                    put(Favorites.SCREEN, m.toScreen)
                    put(Favorites.CELLX, m.toX)
                    put(Favorites.CELLY, m.toY)
                }
                sql.update(table, values, "${BaseColumns._ID}=?", arrayOf(m.id.toString()))
            }
            val now = GlancePlacementMigration.readDesktopItems(db, table).associateBy { it.id }
            val wrong = plan.moves.firstOrNull { m -> now[m.id].let { it == null || it.screen != m.toScreen || it.x != m.toX || it.y != m.toY } }
            if (wrong != null) {
                Log.e(log, "reflow undo$where: item ${wrong.id} isn't where Undo put it after writing; rolled back, nothing moved")
                return false
            }
            // Origami: the item-count guard (moves only)
            HomeItemGuardDb.verify(sql, "Glance reflow undo", guardBefore, HomeItemGuard.Expect.Same, table)
            sql.setTransactionSuccessful()
        } catch (e: RuntimeException) {
            Log.e(log, "reflow undo$where: writing failed; rolled back, nothing moved", e)
            return false
        } finally {
            sql.endTransaction()
        }
        plan.moves.forEach { Log.i(log, "reflow undo$where: $it") }
        val back = plan.moves.count { it.why == GlanceReflow.WHY_UNDO }
        Log.i(log, "reflow undo$where: $back of ${moves.size} item(s) back where they were${if (plan.moves.size > back) ", ${plan.moves.size - back} elsewhere (their old spot was taken)" else ""}")
        return true
    }
}
