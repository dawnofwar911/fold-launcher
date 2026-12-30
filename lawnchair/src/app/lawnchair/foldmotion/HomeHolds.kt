package app.lawnchair.foldmotion

/**
 * Every hold Origami puts on home (pure bookkeeping, see HomeHoldsTest): frames held through a
 * rebind, home hidden while posed, widget provider updates held for an unfold run. Build 285
 * (Alex, 22:01: "closed an app, then widgets and notifications hadn't loaded") made it a rule that
 * no hold can outlive its reason: each one has a time limit ([Hold.maxMs]) and is let go on every
 * way out (its own end, a cancel or skip, the launcher paused, stopped or destroyed, a
 * configuration change, the home watchdog), exactly once, whichever comes first.
 *
 * [begin] registers a hold with the action that lets it go; [end] lets it go (idempotent: a hold
 * already let go is ignored, so a release path that also calls [end] can't run it twice);
 * [endOwner] lets go every hold of one launcher Activity; [sweep] lets go those past their limit.
 * The clock is passed in, so the release paths are tested without Android.
 */
class HomeHolds(private val clock: () -> Long) {

    enum class Kind(val label: String) {
        FRAMES("frames held for a rebind"),
        HIDDEN("home hidden while posed"),
        WIDGET_UPDATES("widget updates held for the unfold"),
    }

    /** Why a hold was let go. */
    enum class Exit(val label: String) {
        DONE("done"),
        TIMEOUT("timed out"),
        CANCEL("cancelled"),
        SKIP("skipped"),
        PAUSE("launcher paused"),
        STOP("launcher stopped"),
        DESTROY("launcher destroyed"),
        CONFIG("configuration change"),
        WATCHDOG("home watchdog"),
    }

    class Hold internal constructor(
        val id: Long,
        val kind: Kind,
        /** The launcher Activity it is on (identity hash, 0: none). */
        val owner: Int,
        val since: Long,
        val maxMs: Long,
        internal val release: () -> Unit,
    ) {
        fun ageAt(now: Long): Long = now - since

        fun expiredAt(now: Long): Boolean = now - since >= maxMs
    }

    /** One hold let go: what, after how long, and why. */
    data class Released(val kind: Kind, val owner: Int, val heldMs: Long, val exit: Exit, val failed: Boolean) {
        fun describe(): String = "${kind.label} let go after $heldMs ms (${exit.label}${if (failed) ", release threw" else ""})"
    }

    private val holds = LinkedHashMap<Long, Hold>()
    private var nextId = 1L

    /** Registers a hold that lasts at most [maxMs] (≥ 1); [release] lets it go. Its id. */
    fun begin(kind: Kind, owner: Int, maxMs: Long, release: () -> Unit): Long {
        val id = nextId++
        holds[id] = Hold(id, kind, owner, clock(), maxMs.coerceAtLeast(1L), release)
        return id
    }

    /** Lets hold [id] go ([exit]); null if it was already let go (or never existed). */
    fun end(id: Long, exit: Exit): Released? {
        val h = holds.remove(id) ?: return null
        return letGo(h, exit)
    }

    /** Lets every hold of [owner] go. */
    fun endOwner(owner: Int, exit: Exit): List<Released> =
        holds.values.filter { it.owner == owner }.mapNotNull { end(it.id, exit) }

    /** Lets every hold of [kind] go (any owner). */
    fun endKind(kind: Kind, exit: Exit): List<Released> =
        holds.values.filter { it.kind == kind }.mapNotNull { end(it.id, exit) }

    /** Lets every hold go. */
    fun endAll(exit: Exit): List<Released> = holds.keys.toList().mapNotNull { end(it, exit) }

    /** Lets every hold past its limit go ([Exit.TIMEOUT]). */
    fun sweep(): List<Released> {
        val now = clock()
        return holds.values.filter { it.expiredAt(now) }.mapNotNull { end(it.id, Exit.TIMEOUT) }
    }

    /** The holds still on, oldest first. */
    fun active(): List<Hold> = holds.values.toList()

    fun isActive(id: Long): Boolean = holds.containsKey(id)

    /** The holds on longer than [ms], oldest first. */
    fun olderThan(ms: Long): List<Hold> {
        val now = clock()
        return holds.values.filter { it.ageAt(now) > ms }
    }

    /** "none" or "frames held for a rebind (812 ms, limit 400 ms), ..." for the log. */
    fun describe(): String {
        val now = clock()
        if (holds.isEmpty()) return "none"
        return holds.values.joinToString(", ") { "${it.kind.label} (${it.ageAt(now)} ms, limit ${it.maxMs} ms)" }
    }

    private fun letGo(h: Hold, exit: Exit): Released {
        val failed = try {
            h.release()
            false
        } catch (t: Throwable) {
            true
        }
        return Released(h.kind, h.owner, clock() - h.since, exit, failed)
    }
}
