package app.lawnchair.foldmotion

/**
 * The home check [CHECK_AFTER_MS] after home is shown (pure, see HomeWatchdogTest).
 *
 * Build 285 (Alex, 22:01): after closing Settings, home stayed without its widgets and
 * notification dots for seconds. Whatever the cause, home now checks itself once it has been in
 * view for [CHECK_AFTER_MS]: its first bind landed, every widget is a real widget with content
 * from its provider and none is still held, no Origami hold is still on, and the notification
 * dots were refreshed since home was shown. Anything else is logged (FoldHome "home check") and
 * healed: holds let go, held widget updates applied, placeholder widgets inflated, the dots
 * refreshed, home bound again from memory when its first bind never came, and widgets without
 * content asked for it again (the system's current RemoteViews, else a nudge to the provider).
 */
object HomeWatchdog {

    /** How long after home is shown it is checked. */
    const val CHECK_AFTER_MS = 2000L

    /** A widget whose provider hasn't sent content this long after home was shown is reported and asked again. */
    const val CONTENT_SLOW_MS = CHECK_AFTER_MS

    /** What home looked like at the check (gathered from the launcher; plain values). */
    data class Snapshot(
        /** Home has been shown (resumed, in front) this long. */
        val shownForMs: Long,
        /** The launcher still waits for its first bind (draws held by Launcher3 until then). */
        val firstBindPending: Boolean,
        /** Real widgets on home (provider widgets, not placeholders). */
        val widgets: Int,
        /** Real widgets with no content from their provider yet. */
        val widgetsWithoutContent: Int,
        /** Widgets whose provider updates are still held (deferred), past any hold. */
        val widgetsHeld: Int,
        /** Widgets that got an update while held and never had it applied. */
        val widgetsWithHeldUpdate: Int,
        /** Placeholders waiting for the widget host to listen ("deferred" widgets, not restores). */
        val deferredPlaceholders: Int,
        /** The widget host is listening for provider updates. */
        val hostListening: Boolean,
        /** Origami holds still on (see [HomeHolds]), each "kind (age)". */
        val holds: List<String>,
        /** Dots: the notification listener is connected (dots on in system settings). */
        val dotsConnected: Boolean,
        /** Dots: a full refresh reached home after it was shown. */
        val dotsRefreshedSinceShown: Boolean,
    )

    enum class Heal(val label: String) {
        RELEASE_HOLDS("holds let go"),
        APPLY_HELD_UPDATES("held widget updates applied"),
        INFLATE_PLACEHOLDERS("placeholder widgets inflated"),
        REFRESH_DOTS("dots refreshed"),
        BIND_FROM_MEMORY("home bound again"),
        REQUEST_CONTENT("widget content asked for again"),
    }

    data class Verdict(val problems: List<String>, val heals: Set<Heal>) {
        val ok: Boolean get() = problems.isEmpty()
    }

    @JvmStatic
    fun evaluate(s: Snapshot): Verdict {
        val problems = ArrayList<String>()
        val heals = LinkedHashSet<Heal>()
        if (s.firstBindPending) {
            problems += "first bind still to come after ${s.shownForMs} ms"
            heals += Heal.BIND_FROM_MEMORY
        }
        if (s.holds.isNotEmpty()) {
            problems += "holds still on: ${s.holds.joinToString(", ")}"
            heals += Heal.RELEASE_HOLDS
        }
        if (s.widgetsHeld > 0 || s.widgetsWithHeldUpdate > 0) {
            problems += "${s.widgetsHeld} widgets held, ${s.widgetsWithHeldUpdate} with an update never applied"
            heals += Heal.APPLY_HELD_UPDATES
        }
        if (s.deferredPlaceholders > 0) {
            problems += "${s.deferredPlaceholders} widgets still placeholders" +
                if (s.hostListening) " (host listening)" else " (host not listening)"
            if (s.hostListening) heals += Heal.INFLATE_PLACEHOLDERS
        }
        if (s.widgetsWithoutContent > 0) {
            problems += "${s.widgetsWithoutContent} of ${s.widgets} widgets without content from their provider yet"
            // 1 Jan 2027 (Health widget blank): the content may have been lost on the way, not
            // slow; the system is asked again for what it holds (at most every 30 s a widget,
            // see WidgetContent). Needs the host listening; held widgets get theirs applied first.
            if (s.hostListening) heals += Heal.REQUEST_CONTENT
        }
        if (s.dotsConnected && !s.dotsRefreshedSinceShown) {
            problems += "notification dots not refreshed since home was shown"
            heals += Heal.REFRESH_DOTS
        }
        return Verdict(problems, heals)
    }

    /** The FoldHome line for a check. */
    @JvmStatic
    fun logLine(s: Snapshot, v: Verdict, healed: List<String>): String {
        val head = "home check (+${s.shownForMs} ms after home shown)"
        if (v.ok) {
            return "$head: ok (${s.widgets} widgets with content, " +
                (if (s.dotsConnected) "dots refreshed" else "dots off") + ")"
        }
        val heal = if (healed.isEmpty()) "nothing to heal" else "healed: ${healed.joinToString("; ")}"
        return "$head: ${v.problems.joinToString("; ")}; $heal"
    }
}
