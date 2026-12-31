package app.lawnchair.preferences2

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import app.lawnchair.preferences.ScreenScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Origami: the preferences DataStore seen from the current screen (see [ScreenScope]).
 * Every preference of [PreferenceManager2] reads [data] and writes through [updateData], so the
 * cover and the inner screen each get their own values without any call site knowing.
 *
 * [data] emits again when the screen in use changes, or which keys are per screen (per-screen trim). On the cover (and with separate settings off)
 * reads and writes are [delegate]'s own.
 */
class ScopedPreferencesDataStore(
    private val delegate: DataStore<Preferences>,
) : DataStore<Preferences> {

    override val data: Flow<Preferences> =
        combine(delegate.data, ScreenScope.state, ScreenScope.scopesVersion) { raw, _, _ -> ScreenScope.viewOf(raw) }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val raw = delegate.updateData { current ->
            if (ScreenScope.effective() != ScreenScope.Screen.INNER) {
                transform(current)
            } else {
                val view = ScreenScope.viewOf(current)
                val edited = transform(view)
                ScreenScope.writeBackInner(current, view, edited)
            }
        }
        return ScreenScope.viewOf(raw)
    }
}
