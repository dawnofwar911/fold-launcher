package app.lawnchair.smartspace.model

import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceButton

data class SmartspaceTarget(
    val id: String,
    val headerAction: SmartspaceAction? = null,
    val baseAction: SmartspaceAction? = null,
    val score: Float = 0f,
    val featureType: FeatureType,
    // Fold: small buttons a posted card (open cards API) shows after its subtitle.
    val glanceButtons: List<GlanceButton> = emptyList(),
    // Fold: what the 2-row Glance's bold layout shows (eyebrow, headline, progress, visuals).
    val bold: GlanceBold.Info? = null,
    // Origami: the card's place in an authoritative external order (the Enhanced Glance app's
    // "rank", 0 = front). When every target has one the pager keeps that order and ignores score.
    val rank: Int? = null,
    // Origami: glance-wide v1, the card's detail panel and tile from the Enhanced Glance app, drawn
    // on the unfolded inner screen (smartspace/glance/wide). Null everywhere else.
    val wide: app.lawnchair.smartspace.glance.wide.GlanceWideModel.CardWide? = null,
) {

    enum class FeatureType {
        FEATURE_UNDEFINED,
        FEATURE_WEATHER,
        FEATURE_CALENDAR,
        FEATURE_COMMUTE_TIME,
        FEATURE_FLIGHT,
        FEATURE_TIPS,
        FEATURE_REMINDER,
        FEATURE_ALARM,
        FEATURE_ONBOARDING,
        FEATURE_SPORTS,
        FEATURE_WEATHER_ALERT,
        FEATURE_CONSENT,
        FEATURE_STOCK_PRICE_CHANGE,
        FEATURE_SHOPPING_LIST,
        FEATURE_LOYALTY_CARD,
        FEATURE_MEDIA,
        FEATURE_BEDTIME_ROUTINE,
        FEATURE_FITNESS_TRACKING,
        FEATURE_ETA_MONITORING,
        FEATURE_MISSED_CALL,
        FEATURE_PACKAGE_TRACKING,
        FEATURE_TIMER,
        FEATURE_STOPWATCH,
        FEATURE_UPCOMING_ALARM,
        FEATURE_GAS_STATION_PAYMENT,
        FEATURE_PAIRED_DEVICE_STATE,
        FEATURE_DRIVING_MODE,
        FEATURE_SLEEP_SUMMARY,
        FEATURE_FLASHLIGHT,
        FEATURE_TIME_TO_LEAVE,
        FEATURE_DOORBELL,
        FEATURE_MEDIA_RESUME,
        FEATURE_CROSS_DEVICE_TIMER,
        FEATURE_SEVERE_WEATHER_ALERT,
        FEATURE_HOLIDAY_ALARM,
        FEATURE_SAFETY_CHECK,
        FEATURE_MEDIA_HEADS_UP,
        FEATURE_STEP_COUNTING,
        FEATURE_EARTHQUAKE_ALERT,
        FEATURE_STEP_DATE,
        FEATURE_BLAZE_BUILD_PROGRESS,
        FEATURE_EARTHQUAKE_OCCURRED,
    }
}
