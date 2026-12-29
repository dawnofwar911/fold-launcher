package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.model.EnhancedGlanceAppSmartspace
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import app.lawnchair.util.dropWhileBusy
import com.android.launcher3.R
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppComponent
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.util.DaggerSingletonObject
import com.android.launcher3.util.SafeCloseable
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

@LauncherAppSingleton
class SmartspaceProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : SafeCloseable {

    // Upstream Lawnchair's built-in sources, unchanged. Origami's own Glance sources were removed:
    // Enhanced Glance is the only extended Glance.
    val dataSources = listOf(
        SmartspaceWidgetReader(context),
        BatteryStatusProvider(context),
        TorchProvider(context),
        NowPlayingProvider(context),
        OnboardingProvider(context),
    )

    private val state = dataSources
        .map { it.targets }
        .reduce { acc, flow -> flow.combine(acc) { a, b -> a + b } }
        .shareIn(
            MainScope(),
            SharingStarted.WhileSubscribed(),
            replay = 1,
        )
    private val builtInTargets = state
        .map {
            if (it.requiresSetup.isNotEmpty()) {
                listOf(setupTarget) + it.targets
            } else {
                it.targets
            }
        }
    private val builtInPreviewTargets = state
        .map { it.targets }

    // Origami: the "Enhanced Glance" provider. While it is chosen and the client has cards
    // (targets non-null) they replace the built-in ones; while the app is missing, untrusted, too
    // old, not allowed or silent, the client gives null and the built-in (stock) cards are drawn.
    // The app's list is authoritative: drawn in its order, never re-ranked or cut down.
    // While the app supplies cards the switch lets go of the built-in sources (WhileSubscribed), so
    // they only run while drawn.
    private val appClient = EnhancedGlanceAppClient.get(context)
    private val appModeActive = PreferenceManager2.getInstance(context).smartspaceMode.get()
        .map { it == EnhancedGlanceAppSmartspace }
        .distinctUntilChanged()
    private val appCards = combine(appModeActive, appClient.targets) { appMode, cards ->
        if (appMode) cards else null
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val targets = appCards.flatMapLatest { cards ->
        if (cards != null) flowOf(cards) else builtInTargets
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val previewTargets = appCards.flatMapLatest { cards ->
        if (cards != null) flowOf(cards) else builtInPreviewTargets
    }

    private val setupTarget = SmartspaceTarget(
        id = "smartspaceSetup",
        headerAction = SmartspaceAction(
            id = "smartspaceSetupAction",
            title = context.getString(R.string.smartspace_requires_setup),
            intent = PreferenceActivity.createIntent(context, Smartspace),
        ),
        score = 999f,
        featureType = SmartspaceTarget.FeatureType.FEATURE_TIPS,
    )

    suspend fun startSetup(activity: Activity) {
        state
            .map { it.requiresSetup }
            .dropWhileBusy()
            .collect { sources ->
                sources.forEach {
                    it.startSetup(activity)
                    it.onSetupDone()
                }
            }
    }

    /**
     * Origami: called from Launcher onCreate. Kept as a no-op so callers stay simple: the stock
     * sources start when the Glance view subscribes, as upstream.
     */
    fun prewarm() = Unit

    override fun close() {
        TODO("Not yet implemented")
    }

    companion object {
        @JvmField val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getSmartspaceProvider)
    }
}
