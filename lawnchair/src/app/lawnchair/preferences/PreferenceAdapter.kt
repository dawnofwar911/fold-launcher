/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.preferences

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences2.IdpPreference
import app.lawnchair.preferences2.asState
import app.lawnchair.preferences2.firstCached
import app.lawnchair.preferences2.preferenceManager2
import com.android.launcher3.InvariantDeviceProfile
import com.patrykmichalik.opto.core.PreferenceImpl
import com.patrykmichalik.opto.domain.Preference
import kotlin.reflect.KProperty
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

interface PreferenceAdapter<T> {
    val state: State<T>
    fun onChange(newValue: T)

    operator fun getValue(thisObj: Any?, property: KProperty<*>): T = state.value
    operator fun setValue(thisObj: Any?, property: KProperty<*>, newValue: T) {
        onChange(newValue)
    }
}

private class MutableStatePreferenceAdapter<T>(
    private val mutableState: MutableState<T>,
) : PreferenceAdapter<T> {
    override val state = mutableState

    override fun onChange(newValue: T) {
        mutableState.value = newValue
    }
}

class PreferenceAdapterImpl<T>(
    private val get: () -> T,
    private val set: (T) -> Unit,
) : PreferenceAdapter<T>,
    PreferenceChangeListener {
    private val stateInternal = mutableStateOf(get())
    override val state: State<T> get() = stateInternal

    override fun onChange(newValue: T) {
        set(newValue)
        stateInternal.value = newValue
    }

    override fun onPreferenceChange() {
        stateInternal.value = get()
    }
}

private class StatePreferenceAdapter<T>(
    override val state: State<T>,
    private val set: (T) -> Unit,
) : PreferenceAdapter<T> {

    override fun onChange(newValue: T) {
        set(newValue)
    }
}

@Composable
fun BasePreferenceManager.IdpIntPref.getAdapter(): PreferenceAdapter<Int> {
    val context = LocalContext.current
    val idp = remember { InvariantDeviceProfile.INSTANCE.get(context) }
    val defaultGrid = idp.closestProfile
    return getAdapter(
        this,
        { get(defaultGrid) },
        { newValue -> set(newValue, defaultGrid) },
    )
}

/**
 * Origami settings B+: the screen whose values a row's adapters read and write, for the two halves
 * of a split row's dialog ("Cover screen" / "Inner screen"); null (everywhere else) is the screen
 * you're holding. Only per-screen settings, and only while the screens are separate, are pinned:
 * a pinned read or write names its screen ([ScreenScope.building] for SharedPreferences, the
 * stored key for the DataStore) and never changes what the launcher reads.
 */
val LocalSettingsScreen = staticCompositionLocalOf<ScreenScope.Screen?> { null }

/** The screen [key] is pinned to here, or null when it follows the screen in use. */
@Composable
@ReadOnlyComposable
internal fun pinnedScreen(key: String): ScreenScope.Screen? {
    val screen = LocalSettingsScreen.current ?: return null
    if (!ScreenScope.isSeparate() || !ScreenScope.isPerScreen(key)) return null
    return if (screen == ScreenScope.effective()) null else screen
}

@Composable
fun <T> PrefEntry<T>.getAdapter(): PreferenceAdapter<T> {
    val pinned = pinnedScreen(key)
    if (pinned != null) {
        return getAdapter(
            this,
            { ScreenScope.building(pinned) { get() } },
            { value: T ->
                ScreenScope.building(pinned) { set(value) }
                // set() also cached the value for the screen in use: read it again from now on
                (this as? BasePreferenceManager.BasePref<*>)?.invalidate()
            },
        )
    }
    return getAdapter(this, ::get, ::set)
}

@Composable
fun <T> PrefEntry<T>.getState() = getAdapter().state

@Composable
fun <T> PrefEntry<T>.observeAsState() = getAdapter().state

@Composable
private fun <P, T> getAdapter(
    pref: PrefEntry<P>,
    get: () -> T,
    set: (T) -> Unit,
): PreferenceAdapter<T> {
    val adapter = remember { PreferenceAdapterImpl(get, set) }
    RegisterPerScreenKey(pref.key) // Fold: the Cover / Inner pill's dot
    DisposableEffect(pref) {
        pref.addListener(adapter)
        onDispose { pref.removeListener(adapter) }
    }
    return adapter
}

@Composable
fun <T> Preference<T, *, *>.getAdapter(): PreferenceAdapter<T> {
    RegisterPerScreenKey(key.toString()) // Preferences.Key.toString() is its name, Fold: the Cover / Inner pill's dot
    val pinned = pinnedScreen(key.toString())
    @Suppress("UNCHECKED_CAST")
    val impl = this as? PreferenceImpl<T, Any?>
    if (pinned != null && impl != null) return pinnedDataStoreAdapter(impl, ScreenScope.keyFor(key.toString(), pinned))
    return createStateAdapter(state = asState(), set = this::set)
}

/** B+: [pref] read from and written to its stored key on one screen ([stored]), whatever screen is in use. */
@Composable
private fun <T> pinnedDataStoreAdapter(pref: PreferenceImpl<T, Any?>, stored: String): PreferenceAdapter<T> {
    val prefs2 = preferenceManager2()
    val read: (Preferences) -> T = remember(pref, stored) {
        { raw ->
            val value = raw.asMap().entries.firstOrNull { it.key.name == stored }?.value
            if (value == null) pref.defaultValue else runCatching { pref.parse(value) }.getOrDefault(pref.defaultValue)
        }
    }
    val flow = remember(pref, stored) { prefs2.rawPreferencesFlow().map(read) }
    val initial = remember(pref, stored) { read(prefs2.getRawCachedPreferences()) }
    val state = flow.collectAsStateWithLifecycle(initialValue = initial)
    return createStateAdapter(state = state, set = { value -> prefs2.writeRawValue(stored, pref.save(value)) })
}

@Composable
fun IdpPreference.getAdapter(): PreferenceAdapter<Int> {
    val context = LocalContext.current
    val idp = remember { InvariantDeviceProfile.INSTANCE.get(context) }
    val defaultGrid = idp.closestProfile
    val prefs2 = preferenceManager2()
    val pinned = pinnedScreen(key.name)
    if (pinned != null) {
        // B+: the other screen's stored value (-1 or unset: the grid's own)
        val stored = ScreenScope.keyFor(key.name, pinned)
        val read: (Preferences) -> Int = remember(stored) {
            { raw ->
                val value = raw.asMap().entries.firstOrNull { it.key.name == stored }?.value as? Int
                if (value == null || value == -1) defaultSelector(defaultGrid) else value
            }
        }
        val flow = remember(stored) { prefs2.rawPreferencesFlow().map(read) }
        val pinnedState = flow.collectAsStateWithLifecycle(initialValue = remember(stored) { read(prefs2.getRawCachedPreferences()) })
        return createStateAdapter(state = pinnedState, set = { value ->
            prefs2.writeRawValue(stored, if (value == defaultSelector(defaultGrid)) null else value)
        })
    }
    val state = get(defaultGrid).collectAsStateWithLifecycle(initialValue = firstCached(defaultGrid, prefs2))
    return createStateAdapter(state = state, set = { set(it, defaultGrid) })
}

@Composable
private fun <T> createStateAdapter(
    state: State<T>,
    set: suspend (T) -> Unit,
): PreferenceAdapter<T> {
    val scope = rememberCoroutineScope()
    return remember {
        StatePreferenceAdapter(state) {
            scope.launch { set(it) }
        }
    }
}

@Composable
fun <T, R> rememberTransformAdapter(
    adapter: PreferenceAdapter<T>,
    transformGet: (T) -> R,
    transformSet: (R) -> T,
): PreferenceAdapter<R> = remember(adapter) {
    TransformPreferenceAdapter(adapter, transformGet, transformSet)
}

@Composable
fun <T> MutableState<T>.asPreferenceAdapter(): PreferenceAdapter<T> {
    return remember(this) { MutableStatePreferenceAdapter(this) }
}

private class TransformPreferenceAdapter<T, R>(
    private val parent: PreferenceAdapter<T>,
    private val transformGet: (T) -> R,
    private val transformSet: (R) -> T,
) : PreferenceAdapter<R> {
    override val state = derivedStateOf { transformGet(parent.state.value) }

    override fun onChange(newValue: R) {
        parent.onChange(transformSet(newValue))
    }
}

@Composable
fun <T> customPreferenceAdapter(value: T, onValueChange: (T) -> Unit): PreferenceAdapter<T> {
    val state = remember { mutableStateOf(value) }
    state.value = value
    return object : PreferenceAdapter<T> {
        override val state = state
        override fun onChange(newValue: T) {
            onValueChange(newValue)
        }
    }
}

@Composable
operator fun PreferenceAdapter<Boolean>.not(): PreferenceAdapter<Boolean> {
    return rememberTransformAdapter(adapter = this, transformGet = { !it }, transformSet = { !it })
}
