package app.lawnchair.search.fold

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.lawnchair.search.algorithms.data.SettingInfo
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.GeneralIconPack
import app.lawnchair.ui.preferences.navigation.GlassBlur
import app.lawnchair.ui.preferences.navigation.OrigamiSetup
import app.lawnchair.ui.preferences.navigation.OrigamiPage
import app.lawnchair.ui.preferences.destinations.OrigamiPageId
import app.lawnchair.ui.preferences.destinations.OrigamiSettingsIndex
import app.lawnchair.ui.preferences.navigation.PreferenceRoute
import app.lawnchair.ui.preferences.navigation.Root
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo

/**
 * Origami: a named index of system settings pages, like Pixel's settings results.
 *
 * Lawnchair's original settings search matches the names of the `Settings.ACTION_*` constants
 * ("ACTION_WIFI_SETTINGS"), so "Wi-Fi", "brightness" or "developer" find nothing useful and the
 * titles read like code. This index gives each page a proper title and the words people type
 * for it, lists a few alternative actions per page (OEM builds differ), and adds the launcher's
 * own settings pages plus "App info" / "App notifications" for the top matched app.
 *
 * Only pages whose intent resolves to an exported activity are shown (checked when the result
 * is built), so a page Samsung's Settings does not have is skipped silently.
 */
object FoldSettingsIndex {

    private class Entry(
        val id: String,
        val title: String,
        val keywords: List<String>,
        /** Tried in order; the first that resolves wins. */
        val actions: List<String>,
    )

    /** Shortest query that matches settings by prefix and keyword. */
    const val MIN_QUERY_LENGTH = 2

    private fun e(id: String, title: String, keywords: String, vararg actions: String) =
        Entry(id, title, keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }, actions.toList())

    private val systemEntries = listOf(
        e("wifi", "Wi-Fi", "wifi, wi fi, wireless, wlan, internet, network", Settings.ACTION_WIFI_SETTINGS),
        e("network", "Network & internet", "internet, network, connections, sim, mobile", Settings.ACTION_WIRELESS_SETTINGS),
        e("mobile", "Mobile network", "mobile data, sim, roaming, 5g, 4g, carrier, apn", Settings.ACTION_DATA_ROAMING_SETTINGS, Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
        e("data_usage", "Data usage", "data, data saver, usage", "android.settings.DATA_USAGE_SETTINGS"),
        e("hotspot", "Hotspot & tethering", "hotspot, tethering, share internet", "android.settings.TETHER_SETTINGS", "com.android.settings.TETHER_SETTINGS"),
        e("airplane", "Aeroplane mode", "airplane, aeroplane, flight mode, plane", Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        e("bluetooth", "Bluetooth", "bluetooth, pair, pairing, headphones, buds, earbuds, watch", Settings.ACTION_BLUETOOTH_SETTINGS),
        e("nfc", "NFC", "nfc, contactless", Settings.ACTION_NFC_SETTINGS),
        e("nfc_payment", "Contactless payments", "tap to pay, wallet, contactless, google pay", Settings.ACTION_NFC_PAYMENT_SETTINGS),
        e("cast", "Cast", "cast, screen mirroring, smart view, chromecast", Settings.ACTION_CAST_SETTINGS),
        e("vpn", "VPN", "vpn", Settings.ACTION_VPN_SETTINGS),
        e("display", "Display", "display, screen, brightness, refresh rate, resolution, screen timeout, font size", Settings.ACTION_DISPLAY_SETTINGS),
        e("dark", "Dark theme", "dark mode, dark theme, night mode", "android.settings.DARK_THEME_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        e("night_light", "Night light", "night light, eye comfort, blue light", "android.settings.NIGHT_DISPLAY_SETTINGS"),
        e("wallpaper", "Wallpaper & style", "wallpaper, background, style, colours, colors, theme", Intent.ACTION_SET_WALLPAPER),
        e("battery", "Battery", "battery, power, charging, battery usage", Intent.ACTION_POWER_USAGE_SUMMARY),
        e("battery_saver", "Battery saver", "battery saver, power saving, low power", Settings.ACTION_BATTERY_SAVER_SETTINGS),
        e("notifications", "Notifications", "notifications, alerts, notification history", "android.settings.NOTIFICATION_SETTINGS", "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"),
        e("dnd", "Do Not Disturb", "do not disturb, dnd, silent, modes, quiet", "android.settings.ZEN_MODE_SETTINGS", Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
        e("sound", "Sound & vibration", "sound, volume, ringtone, vibration, vibrate, haptics", Settings.ACTION_SOUND_SETTINGS),
        e("apps", "Apps", "apps, applications, uninstall, app list, all apps", Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS, Settings.ACTION_APPLICATION_SETTINGS),
        e("default_apps", "Default apps", "default apps, default browser, browser, default home", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        e("home_app", "Home app", "home app, launcher, default launcher", Settings.ACTION_HOME_SETTINGS),
        e("storage", "Storage", "storage, space, free up space, memory", Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        e("location", "Location", "location, gps, maps", Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        e("security", "Security & lock screen", "security, lock screen, screen lock, fingerprint, face unlock, pin, password, biometrics", Settings.ACTION_SECURITY_SETTINGS),
        e("privacy", "Privacy", "privacy, permissions, permission manager", Settings.ACTION_PRIVACY_SETTINGS),
        e("accounts", "Accounts", "accounts, sync, google account, passwords", Settings.ACTION_SYNC_SETTINGS),
        e("accessibility", "Accessibility", "accessibility, talkback, magnification, font size, text size", Settings.ACTION_ACCESSIBILITY_SETTINGS),
        e("captions", "Captions", "captions, subtitles, live caption", Settings.ACTION_CAPTIONING_SETTINGS),
        e("language", "Languages & region", "language, languages, region, locale", Settings.ACTION_LOCALE_SETTINGS),
        e("keyboard", "Keyboard", "keyboard, gboard, input, typing", Settings.ACTION_INPUT_METHOD_SETTINGS),
        e("date", "Date & time", "date, time, clock, time zone", Settings.ACTION_DATE_SETTINGS),
        e("users", "Users", "users, multiple users, guest", "android.settings.USER_SETTINGS"),
        e("print", "Printing", "print, printer, printing", Settings.ACTION_PRINT_SETTINGS),
        e("developer", "Developer options", "developer options, developer, usb debugging, adb, animation scale", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        e("update", "Software update", "software update, system update, update", "android.settings.SYSTEM_UPDATE_SETTINGS"),
        e("about", "About phone", "about phone, about, phone, device, model, build number, android version, imei", Settings.ACTION_DEVICE_INFO_SETTINGS),
        e("settings", "Settings", "settings, system settings", Settings.ACTION_SETTINGS),
    )

    private class LauncherPage(val id: String, val title: String, val keywords: String, val route: PreferenceRoute)

    // Origami: the Settings pages (PLAN.md tree); each opens the Origami page, never an old one
    private val launcherPages = listOf(
        LauncherPage("root", "Launcher settings", "launcher settings, home settings, origami, fold launcher", Root),
        LauncherPage("home", "Home screen", "home screen, launcher, layout, icons, labels, behaviour", OrigamiPageId.HOME.route),
        LauncherPage("diy", "DIY fine grid", "diy, fine grid, diy grid, free placement, freeform, home up, good lock, sub grid, precision, small grid", OrigamiPage(OrigamiPageId.HOME_GRID.id, "fine_grid")),
        LauncherPage("grid", "Home screen grid", "grid, columns, rows, padding, page dots", OrigamiPageId.HOME_GRID.route),
        LauncherPage("dock", "Dock", "dock, hotseat, search bar position, dock width, search bar width", OrigamiPageId.HOME_DOCK.route),
        LauncherPage("folders", "Folders", "folders, folder style, folder colour, folder shape", OrigamiPageId.HOME_FOLDERS.route),
        LauncherPage("drawer", "App drawer", "app drawer, drawer, hidden apps, deck, apps on home", OrigamiPageId.APPS.route),
        LauncherPage("search", "Search", "search, keyboard, search bar", OrigamiPageId.SEARCH.route),
        LauncherPage("glass", "Glass & blur", "glass, blur, liquid glass, transparency", GlassBlur),
        LauncherPage("gestures", "Gestures", "gestures, swipe, double tap, pinch, recents, recents screen", OrigamiPageId.GESTURES.route),
        LauncherPage("glance", "Glance & Feed", "enhanced glance, at a glance, glance, smartspace, glance height, glance provider", OrigamiPageId.GLANCE.route),
        LauncherPage("feed", "Feed provider", "enhanced feed, feed, discover, news, minus one, feed provider", OrigamiPage(OrigamiPageId.GLANCE.id, "feed")),
        LauncherPage("icons", "Icon pack", "icon pack, icons, themed icons", GeneralIconPack),
        LauncherPage("look", "Look", "look, theme, colours, colors, accent, font, fonts, origami sans, dark mode, icon shape, motion, fold animations, unfold animation", OrigamiPageId.LOOK.route),
        LauncherPage("backup", "Backup & import", "backup, restore, import, import layout, layout file, one ui layout, nova, nova launcher, another launcher, undo import, safety backup", OrigamiPageId.BACKUP.route),
        LauncherPage("about", "About & troubleshooting", "about, about origami, troubleshooting, version, updates, update, update channel, stable, nightly, debug logs, share logs, bug report, setup again, developer options", app.lawnchair.ui.preferences.navigation.About),
        LauncherPage("setup", "Origami setup", "setup, set up, welcome, onboarding, first run", OrigamiSetup),
    )

    /** Lower is better; null means no match. */
    private fun score(query: String, title: String, keywords: List<String>): Int? {
        val q = FoldSearch.normalize(query)
        if (q.isEmpty()) return null
        val t = FoldSearch.normalize(title)
        val qCompact = q.replace("-", "").replace(" ", "")
        // A one-letter query matches far too many pages ("t" found Hotspot & tethering, Dark
        // theme and Date & time), so it only finds a page with a title word that is exactly
        // that letter. Pixel shows apps for one letter and settings from the second.
        if (q.length < MIN_QUERY_LENGTH) {
            return if (t == q || FoldSearch.words(title).any { it == q }) 2 else null
        }
        return when {
            t == q -> 0
            t.startsWith(q) || t.replace("-", "").startsWith(qCompact) -> 1
            t.split(' ', '-', '&').any { it.isNotEmpty() && it.startsWith(q) } -> 2
            keywords.any { it == q } -> 3
            keywords.any { it.startsWith(q) } -> 4
            keywords.any { kw -> kw.split(' ').any { it.startsWith(q) } } -> 5
            q.length >= 3 && (t.contains(q) || keywords.any { it.contains(q) }) -> 6
            else -> null
        }
    }

    private fun resolves(context: Context, intent: Intent): Boolean =
        intent.resolveActivity(context.packageManager) != null

    /**
     * Settings pages for [query], best first: system pages, then the launcher's own pages.
     * App pages for the top matched app come from [appPages].
     */
    fun search(context: Context, query: String, max: Int): List<SettingInfo> {
        if (max <= 0 || query.isBlank()) return emptyList()

        val system = systemEntries.mapNotNull { entry ->
            val s = score(query, entry.title, entry.keywords) ?: return@mapNotNull null
            val action = entry.actions.firstOrNull { resolves(context, Intent(it)) } ?: return@mapNotNull null
            s to SettingInfo(
                id = "fold_setting_${entry.id}",
                name = entry.title,
                action = action,
                title = entry.title,
                intent = Intent(action),
            )
        }
        val launcherTitleFormat = context.getString(R.string.fold_search_launcher_setting)
        val launcher = launcherPages.mapNotNull { page ->
            val s = score(query, page.title, page.keywords.split(',').map { it.trim() }) ?: return@mapNotNull null
            // Launcher pages rank a little below system pages with the same score
            s + 1 to SettingInfo(
                id = "fold_launcher_${page.id}",
                name = page.title,
                action = Intent.ACTION_MAIN,
                title = String.format(launcherTitleFormat, page.title),
                intent = PreferenceActivity.createIntent(context, page.route),
            )
        }
        // Origami: every row of the Settings pages (opens its page at the row)
        val rows = OrigamiSettingsIndex.shownEntries(context).mapNotNull { entry ->
            val title = runCatching { context.getString(entry.label) }.getOrNull() ?: return@mapNotNull null
            val s = score(query, title, entry.keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() }) ?: return@mapNotNull null
            s + 2 to SettingInfo(
                id = "fold_launcher_row_${entry.page?.id ?: "settings"}_${entry.anchor}",
                name = title,
                action = Intent.ACTION_MAIN,
                title = String.format(launcherTitleFormat, title),
                intent = PreferenceActivity.createIntent(context, entry.destination()),
            )
        }
        return (system + launcher + rows)
            .sortedBy { it.first }
            .map { it.second }
            .distinctBy { it.intent?.action + it.title }
            .take(max)
    }

    /** "App info" and "App notifications" for [app], the top app match. */
    fun appPages(context: Context, app: AppInfo): List<SettingInfo> {
        val packageName = app.componentName?.packageName ?: return emptyList()
        if (packageName == context.packageName) return emptyList()
        val label = app.title?.toString().orEmpty()
        val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        return listOf(
            SettingInfo(
                id = "fold_app_info_$packageName",
                name = label,
                action = info.action!!,
                title = context.getString(R.string.fold_search_app_info, label),
                intent = info,
            ),
            SettingInfo(
                id = "fold_app_notifications_$packageName",
                name = label,
                action = notifications.action!!,
                title = context.getString(R.string.fold_search_app_notifications, label),
                intent = notifications,
            ),
        )
    }
}
