package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import android.util.Log
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.glance.GlanceCardCache
import app.lawnchair.smartspace.glance.GlanceColdStart
import app.lawnchair.smartspace.glance.GlancePreview
import app.lawnchair.smartspace.glance.GlanceRanker
import app.lawnchair.smartspace.glance.GlanceTimers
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

    // Fold: cold start. Every source used to have to answer before any card showed (combine waits
    // for all of them), so one slow source (the Google weather widget binding, the notification
    // listener connecting, a network fetch) held the whole Glance back. Now each source starts
    // "not reported yet", the last cards stored by GlanceCardCache stand in for those sources, and
    // a source's cached cards give way the moment it answers.
    private val coldStartScope = MainScope()
    private val sourceKeys = dataSources.map { it.javaClass.simpleName }
    private val cachedCards = MutableStateFlow<List<GlanceCardCache.Entry>?>(null)
    private var saveJob: Job? = null
    private var lastSavedSignature: String? = null
    private var prewarmJob: Job? = null

    init {
        // Fold: read the stored cards off the main thread, as soon as the provider exists.
        coldStartScope.launch(Dispatchers.IO) {
            val loaded = GlanceCardCache.load(context)
            cachedCards.value = loaded
            GlanceColdStart.cacheLoaded(loaded.size)
        }
    }

    private class Merged(
        val state: SmartspaceDataSource.State,
        val fromCache: Int,
        val reported: Int,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val merged = combine(
        dataSources.mapIndexed { index, source ->
            source.targets
                .onEach { GlanceColdStart.sourceReported(sourceKeys[index]) }
                .map<SmartspaceDataSource.State, SmartspaceDataSource.State?> { it }
                .onStart { emit(null) }
        },
    ) { it.toList() }
        .combine(cachedCards.filterNotNull()) { states, cached -> merge(states, cached) }
        // While sources are still arriving one by one, let them settle briefly so the cards don't
        // reshuffle on every answer. The first result (cached cards) and the complete one go out
        // straight away.
        .transformLatest { result ->
            if (result.reported in 1 until dataSources.size) delay(PARTIAL_SETTLE_MS)
            emit(result)
        }
        .shareIn(
            MainScope(),
            SharingStarted.WhileSubscribed(),
            replay = 1,
        )

    private val state = merged.map { it.state }

    private fun merge(
        states: List<SmartspaceDataSource.State?>,
        cached: List<GlanceCardCache.Entry>,
    ): Merged {
        val now = System.currentTimeMillis()
        var total = SmartspaceDataSource.State()
        var fromCache = 0
        var reported = 0
        val toSave = ArrayList<GlanceCardCache.Entry>()
        states.forEachIndexed { index, sourceState ->
            val key = sourceKeys[index]
            if (sourceState != null) {
                reported++
                total += sourceState
                sourceState.targets.forEach { target ->
                    GlanceCardCache.ttlFor(target)?.let { ttl -> toSave += GlanceCardCache.Entry(key, target, now + ttl) }
                }
            } else {
                val mine = cached.filter { it.source == key && it.expiresAt > now }
                if (mine.isNotEmpty()) {
                    fromCache += mine.size
                    total += SmartspaceDataSource.State(targets = mine.map { it.target })
                    // Still the best we know for this source: keep it stored.
                    toSave += mine
                }
            }
        }
        if (reported == states.size) GlanceColdStart.allReported(states.size)
        if (reported > 0) scheduleSave(toSave, now)
        return Merged(total, fromCache, reported)
    }

    private fun scheduleSave(entries: List<GlanceCardCache.Entry>, now: Long) {
        // Only when the cards change (timers ticking aren't stored), or every 15 min to keep expiry fresh.
        val signature = (now / SAVE_REFRESH_MS).toString() + entries.joinToString("|") { entry ->
            val header = entry.target.headerAction
            // Fold: include the bold 2-row fields (#20) so a changed headline/progress is stored too.
            val bold = entry.target.bold
            "${entry.source}:${entry.target.id}:${entry.target.score}:${header?.title}:${header?.subtitle}" +
                ":${bold?.eyebrow}:${bold?.headline}:${bold?.support}:${bold?.progress}:${bold?.visuals?.size}"
        }
        if (signature == lastSavedSignature) return
        lastSavedSignature = signature
        saveJob?.cancel()
        val snapshot = entries.sortedByDescending { it.target.score }
        saveJob = coldStartScope.launch {
            delay(SAVE_DELAY_MS)
            withContext(Dispatchers.IO) { GlanceCardCache.save(context, snapshot) }
        }
    }

    /**
     * Fold: called from Launcher onCreate. Starts every source now, in parallel, instead of when
     * the Glance view attaches after the workspace binds. Holds them for a short while; the view
     * takes over the subscription when it attaches.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun prewarm() {
        if (prewarmJob?.isActive == true) return
        val enabled = runCatching { PreferenceManager2.getInstance(context).enableSmartspace.firstCached() }
            .getOrDefault(true)
        if (!enabled) return
        prewarmJob = coldStartScope.launch {
            // Origami: only the sources that will be drawn: none while the Enhanced Glance app
            // supplies the cards.
            withTimeoutOrNull(PREWARM_MS) {
                appCards.flatMapLatest { cards -> if (cards != null) emptyFlow<Merged>() else merged }.collect { }
            }
        }
    }

    private val ranker = GlanceRanker()
    private val singleLine = PreferenceManager2.getInstance(context).smartspaceSingleLine.get()

    private val builtInTargets = merged
        .combine(singleLine) { result, oneCard ->
            val current = result.state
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
            // Fold: Launcher onCreate to first card, see GlanceColdStart
            GlanceColdStart.firstCard(shown.size, result.fromCache, result.reported, dataSources.size)
            if (current.requiresSetup.isNotEmpty()) {
                listOf(setupTarget) + shown
            } else {
                shown
            }
        }
    private val builtInPreviewTargets = state
        .map { it.targets }

    // Origami: the "Enhanced Glance app" provider. Its cards replace the built-in ones while the
    // client has them (targets non-null); otherwise the built-in Glance is drawn as before.
    private val appClient = EnhancedGlanceAppClient.get(context)
    private val appModeActive = PreferenceManager2.getInstance(context).smartspaceMode.get()
        .map { it == EnhancedGlanceAppSmartspace }
        .distinctUntilChanged()

    // The app's list is authoritative (launcher API v1 final, section 6): drawn in its order, every
    // card, through the same pager as the built-in cards (pips, swipe, snapping). It is never
    // re-ranked, its scores are never touched, and "Most important first" (a built-in ranking
    // setting, hidden while the app is the provider) never cuts it down to one card.
    //
    // Origami: the built-in sources are only collected while they are drawn. While the app supplies
    // cards the switch below lets go of them, so `merged` (WhileSubscribed) stops every built-in
    // source; when the app disconnects (targets back to null) they start again, the cards stored by
    // GlanceCardCache standing in until each one answers.
    private val appCards = combine(appModeActive, appClient.targets) { appMode, cards ->
        if (appMode) cards else null
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val liveTargets = appCards.flatMapLatest { cards ->
        if (cards != null) flowOf(cards) else builtInTargets
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val livePreviewTargets = appCards.flatMapLatest { cards ->
        if (cards != null) flowOf(cards) else builtInPreviewTargets
    }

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

        // Fold: cold start timings
        private const val PARTIAL_SETTLE_MS = 150L
        private const val SAVE_DELAY_MS = 2_000L
        private const val SAVE_REFRESH_MS = 15 * 60_000L
        private const val PREWARM_MS = 20_000L
    }
}
