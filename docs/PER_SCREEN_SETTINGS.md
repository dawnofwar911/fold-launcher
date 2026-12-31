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

Pages that hold per-screen settings show a **Cover / Inner toggle** at the top right of the top
app bar, in the same row as the back button: a two-part pill (40dp tall), a closed phone on the
left for the cover and an open phone on the right for the inner screen. The lit half (filled with
the accent colour; the other icon in the muted on-surface-variant colour) is the screen whose
settings the page shows and changes; the lit half slides across with a light spring and the phone
gives a light haptic tick. The toggle is there only while the switch is on, on: Home
screen, Home screen popup menu, Dock, App drawer, Folders (with Folder style), Glass & blur,
Gestures, At a Glance (its look), Search bar, Quickstep (Recents), Experimental features, and
the colour pickers for a per-screen colour (dock and drawer background, search bar stroke, folder
colour, notification dots, work profile tab). Pages with only shared settings don't show it:
General, About, Acknowledgements, Backup, Debug, the icon pages, fonts, search providers, Home
screen grid, hidden apps, the feed and Glance source pages, and the Settings home (dashboard).
General's only per-screen rows are the notification dot's: its colours open their colour pages
(which have the toggle), and the "Show notification count" row says "For the cover screen" /
"For the inner screen" while the switch is on.

**It follows the hinge.** Settings edits the screen the phone is using: open, the inner screen;
shut, the cover. Folding or unfolding with Settings open switches the edited screen (and every
value on the page) straight away.

**Peeking at the other screen.** Tapping the other half shows and changes the other screen's
settings: the pill turns the cool tertiary tint (tertiary container, the lit half tertiary) and a
line under the page title says "Editing Cover screen" / "Editing Inner screen" in that tint. The
peek holds across pages and Settings search until the phone is folded or unfolded, or Settings is
opened again (a fresh start, opened again from the launcher or a shortcut, or back after more
than 10 s away); then it snaps back to the screen in use. Tapping the lit half of the screen in
use ends it too.

**The dot.** A small accent dot on the pill's top right corner means at least one per-screen
setting on the page has a different value on the cover and the inner screen. The page's settings
are the ones its preference adapters read while they're composed (`PerScreenPageKeys`, kept per
navigation destination), plus every Folder style value on Folders; a setting further down a long
lazily composed list counts once it has been scrolled into view, and a row that only opens
another page (a colour, a sub-page) counts on that page.

A setting differs only when what the two screens read is different. A screen that doesn't set a
key reads its default there, so a setting changed and changed back (or set to the other screen's
value) loses its dot, its entry's dot, the pill's dot and its place in the "N settings differ"
count at once, even though the screen keeps a key of its own for it. Sliders compare within
0.0001; Folder style compares what its getters read (the look's own defaults included), and a
style made "Custom" by a change counts as differing only when the look itself differs.

TalkBack reads the pill as one button: "Editing settings for inner screen. Double-tap to edit
cover screen" (or the other way round), adding "Not the screen in use" while peeking and "Some
settings here differ between the screens" with the dot.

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

## Scope registry (B+ stage 1)

Which screens a setting belongs to is written in one place:
`app.lawnchair.preferences.scope.SettingScopes`. Every key the preference managers declare
(PreferenceManager, PreferenceManager2, Folder style) is listed by name in exactly one of
`SHARED`, `PER_SCREEN`, `INNER_ONLY` or `COVER_ONLY`. `ScreenScope.isPerScreen`,
`ScreenScope.GLOBAL_KEYS` and `ScreenOnly.INNER` / `COVER` / `INNER_PREFIXES` read it. The family
rules (`SHARED_PREFIXES`, `SHARED_PARTS`, ids with `:` or `/`) only cover keys made at run time
(per-app gestures, Glance source accounts).

`SettingScopeRegistryTest` reads the three preference sources and fails the build for a key with
no scope or with two, and checks every key kept the scope it had before B+ (the lists were
generated from the old rules by `work/settings-bplus/gen_registry.py`). **A new setting:** add its
key to one list in `SettingScopes`.

## Moving to B+ (backup and migration)

On the first start of a B+ build, `SettingsBPlusMigration` (run from PreferenceManager2, off the
main thread, logged to fold.log under FoldScreenScope) first writes every settings store
(launcher SharedPreferences, Folder style, the preferences DataStore, every value with its type)
to `files/settings_backup/settings-before-bplus-<time>.json` (temp file, read back, renamed; the
newest five are kept). If the backup fails nothing changes and it is tried on the next start.

Then it sets **Same settings on both screens** (stored inverted, as `pref_foldPerScreenSettings`,
so nothing moves) from the old switch (`SettingsBPlusPlan`):

| Before | Values differ? | After |
|---|---|---|
| Separate settings off | (not read) | Same settings on both screens on |
| Separate settings on | no | on (both screens already read the same) |
| Separate settings on | yes | off: each screen keeps its own values |

Inner copies are never removed. `SettingsBPlusMigration.restoreLatest` puts every setting back as
it was in the newest backup (settings only; Launcher3 state and the home layout are left alone).

Stage 1 runs the migration dry (`APPLY = false`): it writes the backup once and logs the plan
("B+ migration (dry run): … -> same settings on both screens on/off"), and changes nothing.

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

## Settings for one screen only

Some settings only mean something on one screen: the inner screen's Origami Dock, the unfold
motion, the drawer's two panes either side of the hinge; the cover's compact drawer rows. Keeping
a second copy of them for the other screen would be a value nothing ever reads. One rule, for all
of them (`app.lawnchair.preferences.ScreenOnly`):

- **One value.** A screen-only setting is never split per screen (`ScreenScope.isPerScreen` is
  false for it): no `__inner` copy, no differs dot on its row, the pill or the nav rows above it,
  not counted in "N settings differ", not in the per-screen sheet, and Match / Copy Cover → Inner
  never touch it. It doesn't matter which screen Settings edits when it's changed.
- **Shown for its screen.** With separate settings on, its row is shown only while Settings
  edits its screen (the pill, a peek, or simply the screen in use) and folds away while Settings
  edits the other one; settings search leaves it out then too (`OrigamiRowCondition.INNER_SCREEN`
  / `COVER_SCREEN`). Pick the other half of the pill to see it again. A whole page that is
  screen-only (Origami Dock, Look › Unfold animation) stays reachable (from the Settings home,
  search or an old link): it shows a banner at its top, **Inner screen only** ("These settings
  are only used on the inner screen…") with an **Edit inner screen** button that switches
  Settings to that screen (a peek, as from the pill), and its rows dimmed and untouchable (the
  page still scrolls); the rows that open such a page are hidden like any other screen-only row.
  With separate settings off there is one set of settings and everything is shown as usual.
- **Earlier per-screen copies** are folded into the one value on the next start
  (`ScreenOnly.migration`, run by `ScreenScope.init` for the launcher SharedPreferences and by
  `PreferenceManager2` for the DataStore before its first read): an inner-only setting takes the
  inner screen's value when separate settings were on (with them off its inner copy was never
  read), a cover-only one keeps the cover's, and every inner copy is removed.

| Screen | Setting (stored key) | Where |
|---|---|---|
| Inner | Origami Dock, every setting (`pref_origamiDock*`, by prefix) | Origami Dock (whole page), Developer options › Show trigger strip |
| Inner | Unfold animation (`pref_foldUnfoldAnimation`) | Look › Unfold animation (whole page, and its row on Look) |
| Inner | Slow unfold animation (`pref_foldSlowUnfold`), Rest check toast (`pref_debugRestCheckToast`) | Developer options › Unfold motion |
| Inner | Fold-aware layout: two panes either side of the hinge (`fold_drawer_fold_aware`) | Apps › Layout |
| Inner | Wide layouts on the inner screen (`glance_wide_inner`) and Glance width on the inner screen (`glance_width`) | Glance & Feed › At a Glance (Enhanced Glance only) |
| Inner | Dock style (`pref_foldHomeDockStyle`) | Home screen › Dock › Icons ([HOME_DOCK.md](HOME_DOCK.md)); what it sets on Dock icons / rows / pages / width is derived, never stored |
| Cover | Compact rows on the cover screen (`fold_drawer_compact_cover`) | Apps › Layout |

Compact rows on the cover used to work only while Fold-aware layout was on (on the cover). They
are now separate settings, each for its own screen; where Fold-aware layout was off on the cover,
compact rows were turned off once (`ScreenOnly.compactCoverDecoupling`), so the cover's drawer
looks as it did.

Not screen-only, though they sound like it: **Fold animations** (also the folder sheet, on both
screens), **Frame stats toast** (also the feed swipe), the dock icons and drawer columns (a pair
of keys, one per screen, that follow the pill), Home screen rotation and Show taskbar (read by
Launcher3 directly, shared). Settings' two-pane layout on the inner screen isn't a setting.

Look applies to both screens (its page says so and has no pill), so its two motion rows that
were per-screen keys, **Folder animation speed** and **App closing animation**, are now shared
(`ScreenOnly.NOW_SHARED`: the cover's value is kept, the inner copy removed).

**A new screen-only setting:** add its stored key to `ScreenOnly.INNER` / `COVER` (or a prefix
to `INNER_PREFIXES`), pass `screenOnly = ScreenScope.Screen.INNER` (or `COVER`) to its row's
`OrigamiAnchor` and give its settings-search entry `shownWhen = OrigamiRowCondition.INNER_SCREEN`
(or `COVER_SCREEN`); or set `screenOnly` on its `OrigamiPageId` for a whole page (rows that open
the page take it too). `ScreenOnlyGate` (ui/preferences/components) draws the rule; a row that
isn't an `OrigamiAnchor` uses `ScreenOnlyGate` or `ScreenOnly.shown(key, ScreenScope.uiState)`. `ScreenOnlyTest` covers the rule and the
migration; the settings coverage check fails a screen-only key that a per-screen list names or
whose row isn't gated.

## Design

Implemented once, in the preference layer, by `app.lawnchair.preferences.ScreenScope`:

- **Keys.** The cover keeps every existing key; the inner screen uses the same key with the
  suffix `__inner` (`folder_columns` → `folder_columns__inner`), stored in the same file. So
  nothing moves when the switch is turned on or off, and no existing value can be lost.
- **Which keys.** `ScreenScope.isPerScreen(key)`: every key except `GLOBAL_KEYS`, the
  prefix/substring rules next to it (the table above) and the settings used on one screen only
  (`ScreenOnly`, above).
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

- **The toggle in Settings.** `PerScreenPill` (draws nothing unless the switch is on), put in the
  top app bar's actions by `PreferenceScaffold` when a page opts in with `perScreen = true` on
  `PreferenceLayout`, `PreferenceLayoutLazyColumn`, `TwoTabPreferenceLayout` or
  `PreferenceScaffold`, which also gives `TopBar` the peek line (`perScreenSubtitle`); the colour
  picker sets it from `ScreenScope.isPerScreen(key)`. Nothing is added to the scrolling content.
  Which screen Settings edits is `ScreenEditState` (pure, unit tested in
  `fold/tests/.../ScreenEditStateTest`): the screen in use (`ScreenScope.displayScreen`, from the
  display listener; re-read in `beginEditing`), or a peek set by `ScreenScope.setEditScreen`. Every
  move of the physical screen (`ScreenScope.moveTo`) ends the peek, and `PreferenceActivity`
  calls `ScreenScope.resetEditScreen()` on a fresh create, `onNewIntent` and `onRestart` after
  more than 10 s stopped. `ScreenScope.uiState` carries `editing`, `physical` and `peeking`.
  While Settings is in front the launcher isn't rebuilt on a fold (unchanged); when a fold happens
  then and a setting the launcher only reads when created differs, it's rebuilt once Settings
  leaves the front, as after a peek (`editDiverged`). The dot is
  `ScreenScope.differsBetweenScreens(keys)` over the page's `PerScreenPageKeys` (the same rule as
  `ScreenScope.differingKeys()`: `ScreenEditState.differing` with each store's stored defaults,
  `FoldFolderStyleValues` for Folder style), recomputed when
  the launcher SharedPreferences, Folder style or the DataStore change. A new page whose settings
  are per-screen keys should opt in.

Log tag: `FoldScreenScope` (`adb logcat -s FoldScreenScope`).

## Folder style on the inner screen (fixed at the same time)

The folder grid set in Settings (Folders → columns / rows; the One UI preset's fixed 4 columns)
was only written to the portrait phone index of the grid. The inner screen uses the two-panel
index, so it kept the grid's own 3 columns: One UI folders there showed 3 columns in the 70%
panel and column/row changes seemed to be ignored. `DeviceProfileOverrides` now applies a
changed value to every index (portrait, landscape, two-panel portrait and landscape).
