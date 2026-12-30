package app.lawnchair.foldmotion

/**
 * Fold: what a fold or unfold does to home (pure, see FoldHomeReloadTest).
 *
 * A fold changes the launcher's device profile (cover <-> inner). Launcher3 then binds home
 * again for the new screen. When home is loaded that bind comes from memory (no database read);
 * the database is read only when the model isn't loaded.
 *
 * Builds 273/274 (Alex, 19:22 log): the bind on every fold was a full reload from the database.
 * Not because the two screens' grids differ (the grid, dock and database are the same on both
 * screens: "Migration is not needed", launcher_7_5_5.db both ways; the 6 vs 5 dock in that log
 * line is the stored state of an older load against the current one, the same on both screens),
 * but because home was never "loaded": after its workspace a load still reads all apps, shortcuts
 * and the widget list (5-6 s on Alex's phone), and Launcher3's rebind stops a running load and
 * starts a new one from the database. Folding every few seconds restarted it every time, so the
 * load never finished and every fold read the database, re-ran the load's database checks and
 * created every icon, folder and widget again.
 *
 * Now a fold never stops a running load ([decide]):
 * - the load has already bound home ([Action.BIND_KEEP_LOADING]): home is bound again from what
 *   it loaded (memory), and the load carries on with apps, shortcuts and widgets;
 * - the load hasn't bound home yet ([Action.LET_LOAD_BIND]): nothing more, its own bind comes
 *   after the fold and so is for the new screen;
 * - no load running: Launcher3 as before, from memory when loaded ([Action.BIND_LOADED]), the
 *   database only when home isn't loaded ([Action.LOAD]).
 * A real model change (the grid or icon size, InvariantDeviceProfile) still reloads, as before.
 */
object FoldHomeReload {

    enum class Action {
        /** Home is loaded and no load runs: bound again from memory (Launcher3's own path). */
        BIND_LOADED,

        /** A load is running and has bound home: bound again from memory, the load kept. */
        BIND_KEEP_LOADING,

        /** A load is running and hasn't bound home yet: its bind is for the new screen. */
        LET_LOAD_BIND,

        /** Home isn't loaded and nothing is loading it: a load from the database. */
        LOAD,
    }

    data class Decision(val action: Action, val reason: String) {
        /** Whether home is read from the database again. */
        val reloads: Boolean get() = action == Action.LOAD

        /** Whether this bind is the fold's own (a running load's bind otherwise, or a load). */
        val bindsFromMemory: Boolean get() = action == Action.BIND_LOADED || action == Action.BIND_KEEP_LOADING

        /** "fold: relayout only (...)" or "fold: reload (...)". */
        fun logLine(cause: String): String =
            if (reloads) "fold: reload ($reason; $cause)" else "fold: relayout only ($reason; $cause)"
    }

    /**
     * What a device profile change (fold / unfold) does to home: [hasLoader] a load is queued or
     * running, [loaderBoundHome] that load has bound home (its workspace is in memory),
     * [modelLoaded] the last load finished.
     */
    @JvmStatic
    fun decide(hasLoader: Boolean, loaderBoundHome: Boolean, modelLoaded: Boolean): Decision = when {
        hasLoader && loaderBoundHome -> Decision(
            Action.BIND_KEEP_LOADING,
            "home bound again from memory, the running load kept (apps, shortcuts, widgets still loading)",
        )
        hasLoader -> Decision(
            Action.LET_LOAD_BIND,
            "the running load hasn't bound home yet; its bind is for this screen",
        )
        modelLoaded -> Decision(Action.BIND_LOADED, "home bound again from memory")
        else -> Decision(Action.LOAD, "home not loaded yet")
    }

    /** What happens to a running load when the launcher Activity's callbacks change. */
    enum class CallbacksAction {
        /** Launcher3 as before: the running load (if any) is stopped and home read again. */
        RELOAD,

        /** The load keeps running; its binds go to the callbacks now registered. */
        KEEP_LOAD,

        /** As [KEEP_LOAD], and the new callbacks are bound from memory now (home, then what the load has bound). */
        KEEP_LOAD_BIND_FROM_MEMORY,
    }

    data class CallbacksDecision(val action: CallbacksAction, val reason: String) {
        /** Whether the new launcher Activity gets home synchronously (from memory). */
        val bindsNow: Boolean get() = action == CallbacksAction.KEEP_LOAD_BIND_FROM_MEMORY

        /** "launcher recreated: (...)" for the FoldHome log. */
        fun logLine(event: String): String = "$event: ${
            when (action) {
                CallbacksAction.RELOAD -> "home read again"
                CallbacksAction.KEEP_LOAD -> "the running load kept"
                CallbacksAction.KEEP_LOAD_BIND_FROM_MEMORY -> "home bound from memory, the running load kept"
            }
        } ($reason)"
    }

    /**
     * What a change of the launcher Activity's callbacks does to a running load (pure).
     *
     * Build 285 (Alex, 22:01 log, "closed an app, then widgets and notifications hadn't loaded"):
     * closing Settings after a change resumed home, and the restart Lawnchair keeps pending for
     * that change recreated the Activity 0.4 s later, while a load was 3 s into its 5.4 s all-apps
     * icon pass. Launcher3 stopped that load when the old Activity went (removeCallbacks) and
     * started a new one for the new Activity (addCallbacksAndLoad); the old load only sees its
     * stop flag between steps, so the new one waited 2.4 s on the model thread, and the new
     * Activity, which can't draw before its first bind, showed the old Activity's last frame
     * (widgets just recreated, no dots) all that time.
     *
     * Now: a home load that is running and not stopped is kept ([hasLoader], [isHomeLoad],
     * [stopped]); its binds go to the callbacks registered now. If it has bound home
     * ([loaderBoundHome]) a newly added Activity ([newCallbacks] > 0) is bound from memory at once
     * (home, then all apps / shortcuts / widgets as far as the load has bound them); otherwise its
     * own bind is still to come and goes to the new Activity. With no load running, Launcher3 as
     * before ([CallbacksAction.RELOAD]: from memory when loaded, else a load).
     */
    @JvmStatic
    fun decideCallbacksChange(
        hasLoader: Boolean,
        isHomeLoad: Boolean,
        stopped: Boolean,
        loaderBoundHome: Boolean,
        newCallbacks: Int,
    ): CallbacksDecision = when {
        !hasLoader -> CallbacksDecision(CallbacksAction.RELOAD, "no load running")
        !isHomeLoad -> CallbacksDecision(CallbacksAction.RELOAD, "not the home load")
        stopped -> CallbacksDecision(CallbacksAction.RELOAD, "the running load was already stopped")
        loaderBoundHome && newCallbacks > 0 -> CallbacksDecision(
            CallbacksAction.KEEP_LOAD_BIND_FROM_MEMORY,
            "the running load has bound home; apps, shortcuts and widgets follow from it",
        )
        loaderBoundHome -> CallbacksDecision(CallbacksAction.KEEP_LOAD, "the running load has bound home")
        else -> CallbacksDecision(CallbacksAction.KEEP_LOAD, "the running load hasn't bound home yet; its bind goes to this launcher")
    }

    /**
     * The model values that differ between two device profiles, as "name old -> new, ..." (the
     * ones that make Launcher3 reload home from the database), or "" when none differ.
     */
    @JvmStatic
    fun modelStateChange(names: Array<String>, old: Array<Any?>, new: Array<Any?>): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(old.size, new.size)) {
            if (old[i] == new[i]) continue
            if (sb.isNotEmpty()) sb.append(", ")
            sb.append(names.getOrElse(i) { "#$i" }).append(' ').append(old[i]).append(" -> ").append(new[i])
        }
        if (old.size != new.size) {
            if (sb.isNotEmpty()) sb.append(", ")
            sb.append("fields ").append(old.size).append(" -> ").append(new.size)
        }
        return sb.toString()
    }

    /** Whether a device profile change makes Launcher3 reload home ([modelStateChange] not empty). */
    @JvmStatic
    fun modelChanged(old: Array<Any?>, new: Array<Any?>): Boolean = !old.contentEquals(new)
}
