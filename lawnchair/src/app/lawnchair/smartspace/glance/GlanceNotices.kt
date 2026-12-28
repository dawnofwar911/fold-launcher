package app.lawnchair.smartspace.glance

/**
 * Fold Launcher: which app notifications become At a Glance cards (Wallet passes, parcels).
 *
 * Pure logic on the notification's package and text (no Android types) so it can be unit tested.
 */
object GlanceNotices {

    // ---- Wallet passes ----

    const val SCORE_BOARDING_PASS = 10.2f
    const val SCORE_OTHER_PASS = 6f

    val WALLET_PACKAGES = setOf(
        "com.google.android.apps.walletnfcrel", // Google Wallet
        "com.samsung.android.spay", // Samsung Wallet
    )

    enum class PassKind { BOARDING_PASS, TICKET, PASS }

    private val BOARDING = Regex("""(?i)\bboarding\b""")
    private val TICKET = Regex("""(?i)\b(tickets?|admission|admit one|e-?ticket|event)\b""")
    private val PASS = Regex("""(?i)\b(pass|passes)\b""")

    // Wallet also posts payment receipts and card alerts; never turn those into a pass.
    private val PAYMENT = Regex("""(?i)\b(paid|payment|purchase|transaction|refund|card ending|balance|top.?up)\b|[£${'$'}€¥]\s?\d""")

    /** What kind of pass a Wallet notification is about, or null when it isn't one. */
    fun passKind(packageName: String, text: String): PassKind? {
        if (packageName !in WALLET_PACKAGES) return null
        if (PAYMENT.containsMatchIn(text)) return null
        return when {
            BOARDING.containsMatchIn(text) -> PassKind.BOARDING_PASS
            TICKET.containsMatchIn(text) -> PassKind.TICKET
            PASS.containsMatchIn(text) -> PassKind.PASS
            else -> null
        }
    }

    private val FLIGHT_CODE = Regex("""\b([A-Z]{2,3}|[A-Z][0-9]|[0-9][A-Z])\s?(\d{1,4})\b""")

    /** "BA 31" from a boarding pass notification, when it names a flight. */
    fun flightCodeIn(text: String): String? = FLIGHT_CODE.findAll(text)
        .firstOrNull { it.groupValues[1] !in setOf("Q1", "Q2", "Q3", "Q4", "AM", "PM") }
        ?.let { "${it.groupValues[1]} ${it.groupValues[2].trimStart('0').ifEmpty { "0" }}" }

    // ---- Parcels ----

    const val SCORE_PARCEL_TODAY = 5f
    const val SCORE_PARCEL_DELIVERED = 3f
    const val DELIVERED_SHOWN_MS = 2 * 60 * 60_000L

    /** Delivery apps, by package, with the carrier name the card shows. */
    val PARCEL_APPS = mapOf(
        "com.royalmail.app.droid" to "Royal Mail",
        "com.hermes.hercules" to "Evri",
        "com.dpd.yourdpd" to "DPD",
        "com.amazon.mShop.android.shopping" to "Amazon",
        "com.ups.mobile.android" to "UPS",
        "com.dhlparcel.consumerapp" to "DHL",
        "com.dhl.exp.dhlmobile" to "DHL Express",
        "de.dhl.paket" to "DHL",
        "uk.co.yodel.app" to "Yodel",
        "pl.inpost.inmobile" to "InPost",
    )

    enum class ParcelState { ARRIVING_TODAY, DELIVERED }

    private val NOT_DELIVERED = Regex(
        """(?i)\b(not|couldn'?t|could not|wasn'?t|was not|unable to|will be|to be|be|being|attempted|failed)\s+(be\s+)?delivered\b""",
    )
    private val DELIVERED = Regex("""(?i)\b(delivered|left (in|at|with) (your|a|the)|handed to)\b""")
    private val ARRIVING = Regex(
        """(?i)\b(out for delivery|arriving today|arrives today|due today|coming today|delivering today|""" +
            """delivered today|on (its|the) way to you|with (our|your|the) (driver|courier)|""" +
            """next stop|\d+ stops? away|is nearby|on board for delivery)\b""",
    )

    fun parcelState(text: String): ParcelState? = when {
        NOT_DELIVERED.containsMatchIn(text) -> if (ARRIVING.containsMatchIn(text)) ParcelState.ARRIVING_TODAY else null
        ARRIVING.containsMatchIn(text) -> ParcelState.ARRIVING_TODAY
        DELIVERED.containsMatchIn(text) -> ParcelState.DELIVERED
        else -> null
    }
}
