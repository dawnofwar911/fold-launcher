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

package app.lawnchair.dock

import android.util.Log
import android.view.WindowManager

/**
 * How the dock's windows get to a new place (Alex's video, 1 Jan 2027, build 544: right after an
 * app switch the trigger's hint pill was showing on the bottom strip when the keyboard came up;
 * the strip became the side handle above the keyboard through updateViewLayout, and Android's
 * window move animation slid the window's frame from the strip's corner to the right edge, so the
 * pill floated diagonally across the keyboard for ~150 ms).
 *
 * Two rules, both here and unit-tested (OrigamiDockImeDriftTest):
 * - every dock window asks Android not to animate its moves ([noMoveAnimation]);
 * - the trigger never travels between kinds of place: a change of trigger (bottom strip ↔ side
 *   handle) or a sideways move takes the window off and adds it again at the new place
 *   ([DockTriggerMove.how] = READD), so it can't slide even where the flag isn't honoured.
 *
 * The dock itself only ever moves vertically with the keyboard ([DockDockMove.keyboardTarget]).
 */
object DockTriggerMove {
    enum class How {
        /** No trigger window yet: add it. */
        ADD,

        /** Already there. */
        SAME,

        /** Same kind of trigger, same x (height, or the side handle following the keyboard up/down). */
        UPDATE,

        /** A different kind of trigger or a sideways move: remove and add again, never slide. */
        READD,
    }

    fun how(oldRect: DockRect?, oldType: DockTrigger?, newRect: DockRect, newType: DockTrigger): How = when {
        oldRect == null || oldType == null -> How.ADD
        oldRect == newRect && oldType == newType -> How.SAME
        oldType != newType || oldRect.left != newRect.left -> How.READD
        else -> How.UPDATE
    }

    /** Why the trigger moved, in words for the log. */
    fun reason(oldType: DockTrigger?, newType: DockTrigger, overKeyboard: Boolean, keyboardTop: Int): String = when {
        oldType == null -> if (overKeyboard) "shown as side handle (keyboard up, top at $keyboardTop px)" else "shown"
        oldType == newType -> if (overKeyboard) "keyboard moved (top at $keyboardTop px)" else "strip size or screen changed"
        overKeyboard -> "keyboard up (top at $keyboardTop px): ${oldType.id} strip to ${newType.id} side handle"
        else -> "keyboard down: ${oldType.id} side handle back to ${newType.id} strip"
    }

    /** One FoldDock line for a trigger position change. */
    fun describe(how: How, oldRect: DockRect?, oldType: DockTrigger?, newRect: DockRect, newType: DockTrigger, reason: String): String =
        "trigger ${how.name.lowercase()}: ${oldType?.id ?: "none"} ${oldRect?.let(::rect) ?: "-"} -> ${newType.id} ${rect(newRect)} ($reason)"

    fun rect(r: DockRect): String = "[${r.left},${r.top}][${r.right},${r.bottom}]"
}

/** The open dock's window while the keyboard comes and goes: up and down only. */
object DockDockMove {
    /** Where the dock window goes for the keyboard: x is always kept, only y follows. */
    fun keyboardTarget(currentX: Int, targetY: Int): Pair<Int, Int> = currentX to targetY

    /** One FoldDock line for a dock position change. */
    fun describe(fromX: Int, fromY: Int, toX: Int, toY: Int, reason: String): String =
        "dock moved: x $fromX${if (toX != fromX) " -> $toX" else " (kept)"}, y $fromY -> $toY ($reason)"
}

/** The FoldDock log (copied into the debug zip by FoldLog): every dock or trigger position change with its reason. */
object DockPositionLog {
    const val TAG = "FoldDock"

    fun d(message: String) {
        runCatching { Log.d(TAG, message) }
    }
}

/**
 * Asks Android not to animate this window's moves (WindowManager's move animation slides an
 * overlay's frame from its old position when x/y change). The flag is a private one; where the
 * field can't be reached nothing changes and the trigger's re-add still stops the slide.
 */
fun WindowManager.LayoutParams.noMoveAnimation(): WindowManager.LayoutParams {
    runCatching { privateFlags = privateFlags or NO_MOVE_ANIMATION_FLAG }
    return this
}

/** WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION (0x40, hidden). */
const val NO_MOVE_ANIMATION_FLAG = 0x00000040
