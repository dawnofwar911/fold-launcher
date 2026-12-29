package app.lawnchair.smartspace.glance

/**
 * Origami: which app notifications become At a Glance cards (Wallet passes, parcels).
 *
 * Pure logic on the notification's package and text (no Android types) so it can be unit tested.
 */
object GlanceNotices {

    // ---- Wallet passes ----

    const val SCORE_BOARDING_PASS = 10.2f
    const val SCORE_OTHER_PASS = 6f

    /** Wallet apps, by package, with the name the card's header shows. */
    val WALLET_APPS = mapOf(
        "com.google.android.apps.walletnfcrel" to "Google Wallet",
        "com.samsung.android.spay" to "Samsung Wallet",
        "com.samsung.android.samsungpay.gear" to "Samsung Wallet",
    )

    /** "Samsung Wallet" or "Google Wallet" for a Wallet package, null for any other app. */
    fun walletAppName(packageName: String): String? = WALLET_APPS[packageName]

    enum class PassKind { BOARDING_PASS, TICKET, PASS }

    /** What a Wallet notification carries, read off the notification (no Android types, so it can be unit tested). */
    data class WalletNotice(
        val packageName: String,
        val title: String,
        val text: String,
        /** [android.app.Notification.category], e.g. "promo", "transport", "event", "reminder". */
        val category: String? = null,
        val channelId: String? = null,
        val channelName: String? = null,
        /** FLAG_ONGOING_EVENT or FLAG_NO_CLEAR: a pass Wallet keeps up while it's needed. */
        val ongoing: Boolean = false,
    )

    /** A pass card to show ([kind] set), or why the notification was skipped ([reason]). */
    data class WalletDecision(val kind: PassKind?, val reason: String) {
        val show: Boolean
            get() = kind != null
    }

    private val BOARDING = Regex("""(?i)\bboarding\b""")
    private val TICKET = Regex("""(?i)\b(tickets?|admission|admit one|e-?ticket|event)\b""")
    private val PASS = Regex("""(?i)\b(pass|passes|loyalty card|membership card|member card|rewards card|show your card|tap to (show|open|use))\b""")

    // Wallet also posts payment receipts and card alerts; never turn those into a pass.
    private val PAYMENT = Regex("""(?i)\b(paid|payment|purchase|transaction|refund|card ending|balance|top.?up)\b|[£${'$'}€¥]\s?\d""")

    /** Notification categories that mean the notification is about a pass being used now. */
    private val PASS_CATEGORIES = setOf("transport", "event", "reminder")

    private val PROMO_CATEGORIES = setOf("promo", "recommendation", "social")

    /** Channels Wallet apps post offers on (Samsung Wallet "Benefits", "Marketing", "News"; Google Wallet "Offers"). */
    private val PROMO_CHANNEL = Regex(
        """(?i)(promo|market|offer|benefit|news|recommend|deal|advert|coupon|tips?\b|campaign|discount)""",
    )

    /** Wording only an offer uses: never a pass, unless it is a boarding pass. */
    private val PROMO_TEXT = Regex(
        """(?i)(\boffers?\b|\bdeals?\b|\d+\s?% off|\b\d+[- ]for[- ]\d+\b|\bbogof\b|cash ?back|spend less|\bdiscount|""" +
            """\bvoucher|\bcoupon|\bpromo|\bexclusive|\bsign up|\bjoin now|\blimited time|\bdon'?t miss|\bt&cs?\b|""" +
            """\bterms apply|\bclaim\b|\bgiveaway|\bunlock|\bbonus)""",
    )

    /** Wording offers often use but a pass can too ("Enjoy the show"): needs a pass's details or an ongoing pass. */
    private val SOFT_PROMO_TEXT = Regex("""(?i)(\bsave\b|\bsaving|\bearn\b|\bpoints?\b|\bfree\b|\benjoy\b|\bwin\b)""")

    /** Details only a real pass has: a gate, seat, boarding or doors time, a platform, a venue. */
    private val PASS_DETAILS = Regex(
        """(?i)(\bgate\s?[A-Z]?\d|\bseat\s?\d|\bboards?\b|\bboarding (time|at|from|closes)|\bdeparts?\b|\bdeparture|""" +
            """\bterminal\s?\d|\bplatform\s?\d|\bcoach\s?[A-Z0-9]|\bcarriage\b|\bdoors (open|at)|\bkick.?off|""" +
            """\bsection\s?[A-Z0-9]|\brow\s?[A-Z0-9]|\bblock\s?[A-Z0-9]|\bvenue\b|\bvalid (until|today|from)|\btoday at\b|""" +
            """\b([01]?\d|2[0-3]):[0-5]\d\b)""",
    )

    private fun isPromoChannel(n: WalletNotice): Boolean =
        listOfNotNull(n.channelId, n.channelName).any { PROMO_CHANNEL.containsMatchIn(it) }

    /**
     * Whether a Wallet notification is a real pass (a boarding pass, a ticket, a transport or event
     * pass, a loyalty card Wallet shows because you're there) and which kind, or why it was skipped.
     * Offers and marketing from Samsung Wallet and Google Wallet never become a pass card.
     */
    fun classifyWallet(n: WalletNotice): WalletDecision {
        if (n.packageName !in WALLET_APPS) return WalletDecision(null, "not a wallet app")
        val text = "${n.title} ${n.text}"
        val category = n.category?.lowercase().orEmpty()
        if (category in PROMO_CATEGORIES) return WalletDecision(null, "promo category $category")
        if (isPromoChannel(n)) return WalletDecision(null, "promo channel")
        if (PAYMENT.containsMatchIn(text)) return WalletDecision(null, "payment")
        val details = PASS_DETAILS.containsMatchIn(text)
        val kind = when {
            BOARDING.containsMatchIn(text) -> PassKind.BOARDING_PASS
            TICKET.containsMatchIn(text) -> PassKind.TICKET
            PASS.containsMatchIn(text) -> PassKind.PASS
            category in PASS_CATEGORIES -> PassKind.PASS
            else -> return WalletDecision(null, "no pass wording")
        }
        val boarding = kind == PassKind.BOARDING_PASS && (details || flightCodeIn(text) != null)
        // Offer wording ("2-for-1", "Spend less", "% off") is never a pass; softer words need a pass's details.
        if (!boarding && PROMO_TEXT.containsMatchIn(text)) return WalletDecision(null, "promo wording")
        if (!boarding && !details && !n.ongoing && SOFT_PROMO_TEXT.containsMatchIn(text)) {
            return WalletDecision(null, "promo wording")
        }
        // A pass Wallet keeps up while it's needed, or one about travel/an event, or one with a pass's details.
        if (!n.ongoing && category !in PASS_CATEGORIES && !details && !boarding) {
            return WalletDecision(null, "not ongoing or time-sensitive")
        }
        return WalletDecision(kind, "pass")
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

    /**
     * A delivery that has already happened, checked before [ARRIVING] (whose "delivered today" is
     * there for future phrasings that [NOT_DELIVERED] already caught, like "will be delivered
     * today"): "was / has been / have been / got delivered", "delivered (today|yesterday)? at
     * 10:42 / at 2pm", "delivered yesterday", and "delivered today" unless a time limit or a
     * question follows ("delivered today by 6pm", "want it delivered today?" stay arriving).
     * "Delivery today", "Arriving today" and "Out for delivery" never match it.
     */
    private val DELIVERED_DONE = Regex(
        """(?i)\b(?:was|has been|have been|got)\s+delivered\b|""" +
            """\bdelivered\s+(?:(?:today|yesterday)\s*,?\s*)?(?:at|@)\s*\d{1,2}(?:[:.]\d{2})?\s*(?:am|pm)?\b|""" +
            """\bdelivered\s+yesterday\b|""" +
            """\bdelivered\s+today\b(?!\s*(?:(?:by|before|between|from|until|after)\b|\?))""",
    )

    fun parcelState(text: String): ParcelState? = when {
        NOT_DELIVERED.containsMatchIn(text) -> if (ARRIVING.containsMatchIn(text)) ParcelState.ARRIVING_TODAY else null
        DELIVERED_DONE.containsMatchIn(text) -> ParcelState.DELIVERED
        ARRIVING.containsMatchIn(text) -> ParcelState.ARRIVING_TODAY
        DELIVERED.containsMatchIn(text) -> ParcelState.DELIVERED
        else -> null
    }
}
