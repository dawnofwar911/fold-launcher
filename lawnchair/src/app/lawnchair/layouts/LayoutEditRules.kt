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

/**
 * Origami: separate layouts, editing per screen (separate-layouts plan, M4). Pure rules, tested
 * by LayoutEditRulesTest. Every rule answers exactly today's behaviour while "Same home screen on
 * both screens" is on.
 */
object LayoutEditRules {

    const val TAG = "FoldLayout"

    // ---- New apps and pinned shortcuts: the screen in use, stamped when queued ----

    /**
     * Intent extra that carries the layout an install-queue entry was queued for. The queue is
     * persisted as intent URIs (PersistedItemArray), so the stamp survives a restart.
     */
    const val EXTRA_QUEUE_LAYOUT = "app.lawnchair.origami.QUEUE_LAYOUT"

    /** The stamp an entry gets when it is queued: the screen in use, with separate layouts on. */
    @JvmStatic
    fun stampAtQueue(separateOn: Boolean, onInnerScreen: Boolean): Int =
        HomeLayouts.layoutForNewItem(separateOn, onInnerScreen)

    /**
     * The layout a queued entry is placed in when the queue is flushed. [stored] is the stamp read
     * back (null when the entry has none: queued by a build before M4, or while separate layouts
     * were off). No stamp, a value we don't know, or separate layouts off: the cover, which is
     * where every entry went before.
     */
    @JvmStatic
    fun layoutAtFlush(stored: Int?, separateOn: Boolean): Int = when {
        !separateOn -> HomeLayouts.COVER
        stored == HomeLayouts.INNER -> HomeLayouts.INNER
        else -> HomeLayouts.COVER
    }

    /**
     * Whether an existing home item of [itemLayout] stops an app of the queue going onto
     * [targetLayout] ("already on home"). Off: any item counts, as before. On: only the target
     * screen's own items, so an app already on the cover still gets an icon on the inner screen
     * when it was installed there (One UI with mirroring off).
     */
    @JvmStatic
    fun blocksInstall(separateOn: Boolean, itemLayout: Int, targetLayout: Int): Boolean =
        !separateOn || itemLayout == targetLayout

    // ---- "Make separate" for a linked widget ----

    /** A widget row, as the linked-widget rules see it. */
    data class WidgetRow(val itemId: Int, val layout: Int, val appWidgetId: Int)

    /**
     * The widget ids used by rows of both layouts (linked: the migration copies a widget with the
     * same id, so both screens show one widget with one setup). Empty while off.
     */
    @JvmStatic
    fun linkedWidgetIds(separateOn: Boolean, rows: Iterable<WidgetRow>): Set<Int> {
        if (!separateOn) return emptySet()
        val cover = HashSet<Int>()
        val inner = HashSet<Int>()
        rows.forEach { r ->
            if (r.appWidgetId <= 0) return@forEach
            if (r.layout == HomeLayouts.INNER) inner += r.appWidgetId else cover += r.appWidgetId
        }
        return cover.intersect(inner)
    }

    /**
     * Whether the widget long-press menu offers "Make separate": separate layouts on, a real
     * widget id (not a custom widget, not pending) on the home page itself (not in a stack), and
     * the other screen's layout uses the same id.
     */
    @JvmStatic
    fun offersMakeSeparate(
        separateOn: Boolean,
        appWidgetId: Int,
        onDesktop: Boolean,
        inStack: Boolean,
        linkedIds: Set<Int>,
    ): Boolean = separateOn && appWidgetId > 0 && onDesktop && !inStack && appWidgetId in linkedIds

    /** What happens to this screen's row once a new id is allocated for it. */
    enum class SeparateStep {
        /** Bound at once: the row takes the new id; the widget's set-up opens when it has one. */
        BOUND,
        /** Android asked first: the row takes the new id as "Tap to finish setup", and the bind prompt opens. */
        ASK_TO_BIND,
        /** No new id could be allocated: nothing changes, the widget stays linked. */
        KEEP_LINKED,
    }

    @JvmStatic
    fun separateStep(newId: Int, bound: Boolean): SeparateStep = when {
        newId <= 0 -> SeparateStep.KEEP_LINKED
        bound -> SeparateStep.BOUND
        else -> SeparateStep.ASK_TO_BIND
    }

    /**
     * The undo record of one "Make separate": enough to give the row its linked id back. Stored
     * (as a short string) before the row changes, so the old id is in the log and on disk even if
     * the launcher stops half way; the snackbar's Undo reads it back.
     */
    data class SeparateUndo(
        val itemId: Int,
        val layout: Int,
        val oldAppWidgetId: Int,
        val oldRestoreStatus: Int,
        val newAppWidgetId: Int,
        val atMs: Long,
    ) {
        fun encode(): String = "v1|$itemId|$layout|$oldAppWidgetId|$oldRestoreStatus|$newAppWidgetId|$atMs"

        companion object {
            @JvmStatic
            fun decode(s: String?): SeparateUndo? {
                val p = s?.split('|') ?: return null
                if (p.size != 7 || p[0] != "v1") return null
                return runCatching {
                    SeparateUndo(p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5].toInt(), p[6].toLong())
                }.getOrNull()
            }
        }
    }

    /**
     * Whether Undo may give [undo] back to the row now ([currentAppWidgetId] is what the row holds
     * now). Only while the row still has the id "Make separate" gave it and the linked id is still
     * in use by the other screen (a deleted widget on the other screen would make the old id a
     * dead one).
     */
    @JvmStatic
    fun undoApplies(undo: SeparateUndo, currentAppWidgetId: Int, otherScreenStillUsesOld: Boolean): Boolean =
        currentAppWidgetId == undo.newAppWidgetId && otherScreenStillUsesOld

    // ---- Folding or unfolding during a drag ----

    enum class FoldDrag {
        /** No drag, or the layout doesn't change: nothing to do. */
        NONE,
        /** Cancelled before the fold binds the other layout: the item goes back where it was. */
        CANCEL_BEFORE_REBIND,
        /** Same home screen: left to the rebind, which cancels it (today's behaviour). */
        LEFT_TO_REBIND,
    }

    /**
     * What a fold or unfold does to a drag in progress. With separate layouts on, a drag that
     * started on one layout must never drop onto the other: it is cancelled before the profile
     * (and the writer's layout) change, so nothing is written for it and the item is back in its
     * own layout when the other layout binds.
     */
    @JvmStatic
    fun foldDuringDrag(separateOn: Boolean, dragging: Boolean, layoutBefore: Int, layoutAfter: Int): FoldDrag = when {
        !dragging -> FoldDrag.NONE
        !separateOn -> FoldDrag.LEFT_TO_REBIND
        layoutBefore == layoutAfter -> FoldDrag.NONE
        else -> FoldDrag.CANCEL_BEFORE_REBIND
    }
}
