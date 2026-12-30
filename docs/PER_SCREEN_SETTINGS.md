# Separate settings for the cover and the inner screen

Settings → General → Screens → **Separate settings for cover and inner screen** (off by default).

With it off nothing changes: every setting is read from and written to its usual key.

## What it does

When turned on, the current settings are copied to the inner screen, so both screens start
identical. From then on each screen keeps its own value of every launcher appearance and
behaviour setting: home screen (icon and label sizes, paddings, page indicator, text colour,
rounded widgets, Glance look), folders (Lawnchair's folder settings and every Folder style
value: preset, colours, panel width, icon spacing, columns, rows, title, solid panel…), dock
(background, search bar, width, labels), app drawer (columns, opacity, sizes, layout options),
search bar look, Glance look (date/time, max cards, background plate),
Glass & blur, DIY options and home-screen gestures.

Pages that hold per-screen settings show a small **Cover** / **Inner** chip (fold icon, tonal
pill, 32dp) at the top right of the top app bar, in the same row as the back button. It shows
the screen being edited; tapping it switches to the other screen (the label crossfades and the
phone gives a light haptic tick). TalkBack reads "Editing settings for cover screen. Tap to
switch to inner screen" (or inner). The chip is there only while the switch is on, on: Home
screen, Home screen popup menu, Dock, App drawer, Folders (with Folder style), Glass & blur,
Gestures, At a Glance (its look), Search bar, Quickstep (Recents), Experimental features, and
the colour pickers for a per-screen colour (dock and drawer background, search bar stroke, folder
colour, notification dots, work profile tab). Pages with only shared settings don't show it:
General, About, Acknowledgements, Backup, Debug, the icon pages, fonts, search providers, Home
screen grid, hidden apps, the feed and Glance source pages, and the Settings home (dashboard).
General's only per-screen rows are the notification dot's: its colours open their colour pages
(which have the chip), and the "Show notification count" row says "For the cover screen" /
"For the inner screen" while the switch is on.

Each time Settings opens (a fresh start, opened again from the launcher or a shortcut, or back
after more than 10 s away) it starts on the screen the phone is using; picking the other one
shows and changes that screen's values on every page until Settings is left. Rotating or folding
with Settings open keeps the pick. Settings search opens pages in the picked screen too.

The launcher uses the values of the screen it is on, and switches with the fold itself: the
launcher's layout for each screen (its DeviceProfile) is built ahead of time with that screen's
settings, so folding swaps them exactly as Launcher3 always does, and the settings it reads
elsewhere are re-read by the fold's own rebind and the preference listeners. No rebuild, no
relaunch.

The only exception is a setting the launcher reads only when it starts (its setting says the
launcher restarts: dock background and insets, search bar corner/opacity/stroke, drawer
opacity/background, Glass & blur (on/off, style, blur radius, grain, which surfaces), wallpaper
blur and depth, window corner radius, workspace text colour, drawer search bar options, Glance
max cards, a few search options). If one of those differs between the screens, the launcher is
recreated at the moment of the fold, hidden: its window shows only the wallpaper and touches are
ignored until the recreated launcher has bound and drawn its first frame, and never for longer
than 1.5 s (FoldScreenScope logs `revealed after Xms (reason)`). Glass & blur's maximum opacity
is applied live (no restart), so it can differ between the screens without that rebuild.
Keep those the same on both screens for an instant switch (FoldScreenScope logs which ones
differ on each fold).

Turning it off makes both screens use the cover's settings again. The inner screen's values stay
stored but unused; turning it on again copies the current (cover) settings over them.

## Shared by both screens

These stay global, because they belong to the home screen layout, the shared icon cache, an
account or data source, or are internal state:

| Group | Keys | Why |
|---|---|---|
| Layout database | workspace rows/columns, dock columns (folded and unfolded), dock rows, dock pages, increased max grid, DIY fine grid, drawer columns when unfolded, Lawn Deck, lock home screen, widget overlap / force resize / unlimited size, Glance on/off, placement and height, add new apps to home | They pick or fill the workspace database both screens share (the layouts per grid are already separate); changing them per fold would reload or rewrite it |
| Icons and theme | icon pack, themed icons (home / drawer), icon shape, custom icon shape, folder shape, custom folder shape, Folder style "shape follows icon", adaptive wrapping, transparent backgrounds, icon shadows, monochrome, themed source priority, coloured background lightness, app theme, accent colour, colour style | The icon cache is built for one shape/pack/theme; per screen it would be rebuilt on every fold |
| Fonts | font selection and every font | Cached for the whole app |
| Apps and search | hidden apps (and in search), renamed apps, hide apps in folders, predictions, search algorithm, web suggestion provider, result counts and result types, device search | App data and search engines, not looks |
| Feed and Glance sources | feed on/off and provider, At a Glance provider and its stock source switches | Accounts, polling and data |
| System / Launcher3 | home screen rotation, taskbar on phone, two-line drawer labels, haptics level, live wallpaper capture | Read directly by Launcher3 or system-wide |
| Internal | version, migrations, debug menu, updater, onboarding, has-opened-settings, any key containing token / api key / secret / password / home assistant / backup / debug, per-app gesture entries | State, credentials and debug |

Also shared: the feed backdrop opacity, DIY Home's editor toggles (Snap,
Grid), and everything in the launcher database.

## Design

Implemented once, in the preference layer, by `app.lawnchair.preferences.ScreenScope`:

- **Keys.** The cover keeps every existing key; the inner screen uses the same key with the
  suffix `__inner` (`folder_columns` → `folder_columns__inner`), stored in the same file. So
  nothing moves when the switch is turned on or off, and no existing value can be lost.
- **Which keys.** `ScreenScope.isPerScreen(key)`: every key except `GLOBAL_KEYS` and the
  prefix/substring rules next to it (the table above).
- **Which screen.** `ScreenScope.effective()`: the cover when the switch is off; while Settings
  is in front, the screen picked there; otherwise the screen the launcher is on, from its
  DeviceProfile (`isTablet()`: the inner screen; reported from `Launcher.initDeviceProfile`).
- **SharedPreferences** (`PreferenceManager`, Folder style): read and written through
  `ScopedSharedPreferences`, which resolves the key on each call. Change listeners get the base
  key, and only for the screen in use.
- **DataStore** (`PreferenceManager2`, and the grid's `IdpPreference`s): its
  `preferencesDataStore` is a `ScopedPreferencesDataStore`. `data` is the stored preferences seen
  from the current screen (`ScreenScope.viewOf`: on the inner screen each per-screen key holds
  its `__inner` value); `updateData` writes changed per-screen keys to their `__inner` keys. The
  in-memory cache (`firstCached()`) holds the stored values and returns the same view.
- **Profiles per screen.** `DeviceProfile.Builder.build()` runs inside
  `ScreenScope.beginBuilding(isTablet)` / `endBuilding`, so every preference read while a profile
  is constructed resolves to that profile's screen (preference caches are skipped while
  building). `InvariantDeviceProfile.initGrid` takes `DeviceProfileOverrides` twice
  (`getOverridesFor(..., inner)`): the cover's for the phone indices (portrait, landscape) and the
  single values, the inner screen's for the two-panel indices (icon size, drawer icon and label
  size, folder columns/rows). So both screens' profiles exist before a fold.
- **On a fold.** `Launcher.initDeviceProfile` reports the new profile's screen to
  `ScreenScope.onDeviceProfile` before `dispatchDeviceProfileChanged`, the UI reapply and the
  model rebind; the screen in use switches, `ScreenScope` listeners run on the main thread
  (SharedPreferences prefs re-read, Folder style clears its cache, DataStore flows re-emit), and
  the rebind rebuilds icons and folders with the new values. Settings whose change recreates the
  launcher are tracked (`markNeedsRecreate`: the launcher SharedPreferences register theirs from
  their change listener, the DataStore ones are listed in `ScreenScope`); only when one of them
  differs is the launcher recreated, straight away and hidden (window content alpha 0, touches
  dropped). It is shown again when the recreated launcher has bound its workspace (next frame)
  or drawn its first frame after resuming, and always after 1.5 s whatever happens
  (`ScreenScope.reveal`, logged `revealed after Xms (reason)`). The hidden view is remembered
  itself, not the old launcher: Android can relaunch with `preserveWindow=true`, handing the
  same (hidden) window to the recreated launcher, which is how build 29 Dec stayed invisible
  until the next fold. If Settings changed the screen the launcher isn't on,
  the launcher is rebuilt once when Settings leaves the front.
- **Which screen is in front** comes from the default display's real size (smallest width
  600dp and up = inner; `ScreenScope.physicalScreen`), read when the system swaps panels
  (a DisplayManager listener) and on every new launcher profile - never from the profile
  itself: a launcher created or recreated mid-fold, or one being destroyed, briefly holds the
  other screen's profile, which made build 141 flip COVER/INNER several times a second, each
  flip rebuilding the launcher. A rebuild happens at most once per 2 s.
- **Safety.** A touch while the pages are being rebound is ignored (`Workspace.isEventOverQsb`
  no longer assumes a page at the current index); touches are dropped while a per-screen rebuild
  is pending (2.5 s cap). An exception while switching or rebuilding falls back to the cover's
  (shared) settings on both screens; if the launcher dies during a per-screen rebuild twice in a
  row, separate settings are suspended until the switch is turned on again (logged).
- **Backups** contain both screens' values: the launcher SharedPreferences and the DataStore were
  already backed up, and Folder style's file (`fold_folder_style.xml`) is now included too
  (an older backup without it restores everything else and keeps the current Folder style).

- **The chip in Settings.** `PerScreenChip` (draws nothing unless the switch is on), put in the
  top app bar's actions by `PreferenceScaffold` when a page opts in with `perScreen = true` on
  `PreferenceLayout`, `PreferenceLayoutLazyColumn`, `TwoTabPreferenceLayout` or
  `PreferenceScaffold`; the colour picker sets it from `ScreenScope.isPerScreen(key)`. Nothing is
  added to the scrolling content, so nothing sits under the collapsing large title. The screen
  edited is `ScreenScope.setEditScreen`; `PreferenceActivity` calls
  `ScreenScope.resetEditScreen()` on a fresh create, `onNewIntent` and `onRestart` after more than
  10 s stopped, so `beginEditing` starts on the current screen. A new page whose settings are
  per-screen keys should opt in.

Log tag: `FoldScreenScope` (`adb logcat -s FoldScreenScope`).

## Folder style on the inner screen (fixed at the same time)

The folder grid set in Settings (Folders → columns / rows; the One UI preset's fixed 4 columns)
was only written to the portrait phone index of the grid. The inner screen uses the two-panel
index, so it kept the grid's own 3 columns: One UI folders there showed 3 columns in the 70%
panel and column/row changes seemed to be ignored. `DeviceProfileOverrides` now applies a
changed value to every index (portrait, landscape, two-panel portrait and landscape).
