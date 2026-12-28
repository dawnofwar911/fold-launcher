package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlancePreview
import app.lawnchair.smartspace.glance.GlanceRanker
import app.lawnchair.smartspace.glance.GlanceTimers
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

@LauncherAppSingleton
class SmartspaceProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : SafeCloseable {

    val dataSources = listOf(
        SmartspaceWidgetReader(context),
        BatteryStatusProvider(context),
        TorchProvider(context),
        NowPlayingProvider(context),
        CalendarEventProvider(context),
        TimerProvider(context),
        GoogleHomeTimerProvider(context),
        // Fold: flights, Wallet passes, parcels, next alarm, earbuds, cards from other apps
        FlightProvider(context),
        WalletPassProvider(context),
        ParcelProvider(context),
        NextAlarmProvider(context),
        HeadphoneBatteryProvider(context),
        GlanceApiProvider(context),
        // Fold: F1, football, Octopus Energy, birthdays, Met Office warnings
        F1Provider(context),
        FootballProvider(context),
        OctopusEnergyProvider(context),
        BirthdayProvider(context),
        WeatherWarningProvider(context),
        RainProvider(context), // Fold: rain soon
        LeaveByProvider(context), // Fold: leave by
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
    private val ranker = GlanceRanker()
    private val singleLine = PreferenceManager2.getInstance(context).smartspaceSingleLine.get()

    private val liveTargets = state
        .combine(singleLine) { current, oneCard ->
            val all = GlanceTimers.dedupe(
                current.targets,
                endsAtOf = { target ->
                    target.headerAction?.extras?.getLong(GlanceTimers.EXTRA_ENDS_AT, -1L)?.takeIf { it > 0 }
                },
                fromSpeaker = { target ->
                    target.headerAction?.extras?.getBoolean(GlanceTimers.EXTRA_FROM_SPEAKER, false) == true
                },
            )
            val shown = if (oneCard) ranker.pick(all) else all
            if (current.requiresSetup.isNotEmpty()) {
                listOf(setupTarget) + shown
            } else {
                shown
            }
        }
    private val livePreviewTargets = state
        .map { it.targets }

    // Fold: "Preview cards" swaps every source's sample() in for the real cards, on home and in settings.
    private val sampleLabel = context.getString(R.string.smartspace_sample)
    private val samples = GlancePreview.frames(
        samplesAt = { now ->
            dataSources.flatMap { source ->
                runCatching { source.sample(now) }
                    .onFailure { Log.d("SmartspaceProvider", "sample() failed", it) }
                    .getOrDefault(emptyList())
            }
        },
        sampleLabel = sampleLabel,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val targets = GlancePreview.active.flatMapLatest { if (it) samples else liveTargets }

    @OptIn(ExperimentalCoroutinesApi::class)
    val previewTargets = GlancePreview.active.flatMapLatest { if (it) samples else livePreviewTargets }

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

    override fun close() {
        TODO("Not yet implemented")
    }

    companion object {
        @JvmField val INSTANCE = DaggerSingletonObject(LauncherAppComponent::getSmartspaceProvider)
    }
}
