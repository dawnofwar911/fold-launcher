package app.lawnchair.preferences

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap

/**
 * Origami: the per-screen settings a Settings page shows, for the dot on its Cover / Inner pill
 * (lit when one of them differs between the screens). Every preference adapter composed on a page
 * registers its key while it's composed ([RegisterPerScreenKey]); pages whose values aren't read
 * through adapters (Folder style) register theirs themselves ([RegisterPerScreenKeys]).
 *
 * A page is its navigation destination: the keys are kept per `LocalLifecycleOwner` (each
 * destination's back stack entry), so adapters made before the page's layout count too.
 */
class PerScreenPageKeys {
    private val counts = mutableStateMapOf<String, Int>()

    /** The keys registered now (snapshot state: reading it in composition follows changes). */
    val keys: Set<String> get() = counts.keys.toSet()

    fun add(key: String) {
        counts[key] = (counts[key] ?: 0) + 1
    }

    fun remove(key: String) {
        val n = (counts[key] ?: return) - 1
        if (n <= 0) counts.remove(key) else counts[key] = n
    }

    companion object {
        // Main thread only (composition)
        private val pages = WeakHashMap<LifecycleOwner, PerScreenPageKeys>()

        fun of(owner: LifecycleOwner): PerScreenPageKeys = pages.getOrPut(owner) { PerScreenPageKeys() }
    }
}

/** The current page's [PerScreenPageKeys]. */
@Composable
fun currentPerScreenPageKeys(): PerScreenPageKeys = PerScreenPageKeys.of(LocalLifecycleOwner.current)

/** Registers the per-screen keys among [keys] with the current page while this is composed. */
@Composable
fun RegisterPerScreenKeys(keys: Collection<String>) {
    val page = currentPerScreenPageKeys()
    DisposableEffect(page, keys) {
        val registered = keys.filter { ScreenScope.isPerScreen(it) }
        registered.forEach(page::add)
        onDispose { registered.forEach(page::remove) }
    }
}

/** Registers [key] with the current page while this is composed, if it's a per-screen key. */
@Composable
fun RegisterPerScreenKey(key: String) {
    val page = currentPerScreenPageKeys()
    DisposableEffect(page, key) {
        val perScreen = ScreenScope.isPerScreen(key)
        if (perScreen) page.add(key)
        onDispose { if (perScreen) page.remove(key) }
    }
}
