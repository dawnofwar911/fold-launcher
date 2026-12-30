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
