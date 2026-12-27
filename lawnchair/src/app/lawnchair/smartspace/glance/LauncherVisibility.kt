package app.lawnchair.smartspace.glance

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fold Launcher: whether the home screen is in front (between the launcher's onResume and onPause),
 * so At a Glance sources that cost network or battery only work while someone can see them.
 */
object LauncherVisibility {
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    @JvmStatic
    fun setVisible(visible: Boolean) {
        _visible.value = visible
    }
}
