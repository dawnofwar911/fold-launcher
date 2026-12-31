package app.lawnchair.hotseat

import app.lawnchair.preferences.PreferenceManager

/** Origami: the inner screen's Dock style and its options as stored (docs/HOME_DOCK.md). */
object HomeDockStyleSettings {

    @JvmStatic
    fun style(prefs: PreferenceManager): HomeDockStyle.Style = HomeDockStyle.Style.of(prefs.foldHomeDockStyle.get())

    @JvmStatic
    fun options(prefs: PreferenceManager): HomeDockStyle.Options = HomeDockStyle.Options(
        inlineSearch = prefs.foldHomeDockInlineSearch.get(),
        restOneRow = prefs.foldHomeDockRestOneRow.get(),
        trayApps = prefs.foldHomeDockTrayApps.get().coerceIn(0, HomeDockStyle.TRAY_MAX_APPS),
        splitRecents = prefs.foldHomeDockSplitRecents.get().coerceIn(0, HomeDockStyle.SPLIT_MAX_RECENTS),
    )
}
