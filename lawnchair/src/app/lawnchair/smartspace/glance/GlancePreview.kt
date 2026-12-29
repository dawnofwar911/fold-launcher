package app.lawnchair.smartspace.glance

import app.lawnchair.smartspace.model.SmartspaceTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Origami: "Preview cards" in At a Glance settings. While on, At a Glance shows every
 * source's sample() card instead of the real ones, a new one in front every [FRAME_MS], each
 * marked "Sample" and untappable. Turns itself off after [DURATION_MS].
 *
 * A new source joins the preview by overriding SmartspaceDataSource.sample().
 */
object GlancePreview {
    const val FRAME_MS = 4_000L
    const val DURATION_MS = 2 * 60_000L

    /** Above everything real, onboarding (1000) included, so the preview always wins. */
    private const val FRONT_SCORE = 5_000f

    /** Epoch millis the preview ends at, or null when off. */
    private val until = MutableStateFlow<Long?>(null)

    /** True while the preview runs; flips back to false by itself when time is up. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<Boolean> = until.flatMapLatest { end ->
        if (end == null) {
            flowOf(false)
        } else {
            flow {
                val left = end - System.currentTimeMillis()
                if (left > 0) {
                    emit(true)
                    delay(left)
                }
                emit(false)
                until.compareAndSet(end, null)
            }
        }
    }

    /** For the settings switch, which should show off once the preview ends. */
    val endsAt: StateFlow<Long?> = until.asStateFlow()

    fun start() {
        until.value = System.currentTimeMillis() + DURATION_MS
    }

    fun stop() {
        until.value = null
    }

    /**
     * The samples, rotated: frame n puts sample n in front. [samplesAt] is asked again each frame,
     * so countdowns in the samples stay believable.
     */
    fun frames(samplesAt: (now: Long) -> List<SmartspaceTarget>, sampleLabel: String): Flow<List<SmartspaceTarget>> = flow {
        var frame = 0
        while (true) {
            val samples = samplesAt(System.currentTimeMillis()).map { mark(it, sampleLabel) }
            if (samples.isEmpty()) {
                emit(emptyList())
                return@flow
            }
            val front = frame % samples.size
            emit(
                samples.indices.map { i ->
                    // Front first, then the rest in their usual order after it.
                    val rank = (i - front + samples.size) % samples.size
                    samples[i].copy(score = FRONT_SCORE - rank)
                }.sortedByDescending { it.score },
            )
            frame++
            delay(FRAME_MS)
        }
    }

    /** "Sample" goes in front of the subtitle; ids are kept apart from real cards; taps (buttons too) do nothing. */
    private fun mark(target: SmartspaceTarget, sampleLabel: String): SmartspaceTarget {
        val header = target.headerAction ?: return target.copy(id = "sample-${target.id}", bold = (target.bold ?: GlanceBold.Info()).copy(sample = sampleLabel))
        val subtitle = header.subtitle?.takeIf { it.isNotBlank() }?.let { "$sampleLabel · $it" } ?: sampleLabel
        return target.copy(
            id = "sample-${target.id}",
            headerAction = header.copy(
                id = "sample-${header.id}",
                subtitle = subtitle,
                intent = null,
                pendingIntent = null,
                onClick = null,
            ),
            baseAction = null,
            // Buttons still show, so a sample looks like the real card, but send nothing.
            glanceButtons = target.glanceButtons.map { it.copy(url = null, homeAssistant = null, cast = null, media = null) },
            // Fold: the 2-row Glance shows "Sample" after the eyebrow instead of in the subtitle.
            bold = (target.bold ?: GlanceBold.Info()).copy(sample = sampleLabel),
        )
    }
}
