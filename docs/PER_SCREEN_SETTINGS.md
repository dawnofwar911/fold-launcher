# Settings for the cover and the inner screen (B+)

Settings › Home screen → **Same settings on both screens** (foldables only, on by default).
Decided by Alex on 31 Dec 2026 (work/settings-redesign-v2/NOTES.md, "Decision").

## What it does

The switch, **Same settings on both screens** ("One layout for the cover and inner screen"), is at
the top of Settings › Home screen (foldables only), in a small **Both screens** group with **Same
home screen on both screens**, where One UI keeps Cover screen mirroring (moved there 1 Jan 2027;
it was the first row of Settings itself before). It still changes Home, Apps, Search, Gestures,
Look and the dock. The old caption
under the search ("Both screens share settings") is gone. Settings search finds both switches ("mirroring",
"same settings", "same home screen"); the result opens Home screen at the switch.

- **On:** both screens use one set of settings. Every row shows one value.
- **Off:** each screen keeps its own value of every per-screen setting (the registry's
  `PER_SCREEN` list since the per-screen trim: icon and label sizes, show labels, paddings tied to
  width, the whole Dock page, the folder grid and panel, drawer grid and paddings, the default page,
  the recents corner radius; see "Per-screen trim"). Each such row shows both values, **Cover 90% · Inner 100%** (always, even when
  they are equal, so it's clear they're separate). A tap opens a small dialog with the row's own
  control twice, under "Cover screen" and "Inner screen". There is no per-row "same" switch: to
  match one row, set both the same.
- **Turning it off:** both screens start with the current shared values. Nothing moves.
- **Turning it on:** if nothing differs it just turns on. Otherwise a dialog lists what differs,
  with both values, and asks **Keep cover** / **Keep inner**; **Cancel** leaves it off. A backup of
  every store is written first (`SettingsBPlusMigration.backupNow`), then the kept screen's values
  are copied to the other (`ScreenScope.joinScreens`). Nothing is ever overwritten silently.

Stored inverted, as before: `pref_foldPerScreenSettings` true means the screens are separate. The
cover's values live under each key, the inner screen's under `key__inner`.

## Same home screen on both screens (separate home screens)

The second switch of **Both screens** is about what is *on* home, not settings. Changed 1 Jan 2027
(16:15, Alex, modelled on One UI with Cover screen mirroring off):

- **Turning it off (separate):** the inner screen starts fresh, it no longer gets a copy of the
  cover. Its default view is the cover's dock copied as the inner screen's own items (folders and
  app pairs with their apps), an empty first page, and the Glance on it when the Glance is on. A
  safety backup and a settings backup are taken first; the change is one checked, all-or-nothing
  write; the Undo bar puts the inner screen back as it was and the switch back on. An inner home
  kept from an earlier time asks **Use it again** / **Start fresh**.
- **Turning it back on:** both screens show the cover's home again; the inner home is kept. Undo.
- **While separate**, two rows under the switch (same quiet style, grey one-line subtitles):
  - **Copy cover home to inner screen** ("Pages, folders, apps and widgets"): every page, folder,
    app and widget of the cover as fully independent items. Cover pages pair onto the wide inner
    page (0+1 → page 0, 2+3 → page 1). Every widget gets its own new widget id: bound silently
    where Android allows; otherwise Android's bind prompt opens **once** for the whole copy and,
    allowed, the rest are bound without asking. A widget with its own set-up screen, or one whose
    bind was declined, shows a quiet **Tap to set up** placeholder on the inner screen (no chain of
    set-up screens). Nothing stays linked to the cover.
  - **Start inner screen fresh** ("Dock and an empty page"): back to the default inner view.
  - Both open a sheet with the cover and the inner screen as they would be after (the backup
    preview renderer), then **OK**. A safety backup first ("Before copying the cover home" /
    "Before starting the inner screen fresh" under Backup & import › Undo); the cover's rows are
    never written; inner rows are replaced only after the backup and are kept for the **Undo** bar
    (8 s), which also gives back the widget ids the copy made. Logged under `FoldLayout`.
- **Make separate** (widget long-press) is no longer needed: no new setup links a widget. It still
  shows for a widget that is linked from an M3/M4 test build, so those can be split by hand; they
  are not split automatically (a load never opens bind prompts or changes widgets on its own).
- The changes run outside the Settings screen: folding, unfolding or rotating mid-change never
  stops one halfway (it finishes, or its checked write rolls back), and the Undo bar and the bind
  prompt come back with the screen.

## Rows

How a row is drawn (`SplitRowRule`, `OrigamiAnchor` → `SplitScreenRow` in `OrigamiBPlus.kt`):

| Row | Same on both | Separate |
|---|---|---|
| Per-screen setting with its own control | the control | label + "Cover x · Inner y"; tap → two-value dialog |
| Per-screen Folder style or colour row (P20) | the control | label + "Cover x · Inner y"; tap → two-value dialog (swatches in place; a colour page opens for that screen) |
| Also holds a shared setting | the control | the control for the screen you're holding, with "Cover x · Inner y · Fold or unfold to change the other screen" under it |
| Dock icons, drawer columns (`ScreenPairRow`) | one value for both screens | "Cover x · Inner y"; tap → a slider per screen |
| Shared setting | the control | the control |
| Used on one screen only | shown and editable on both; on the other screen a grey "Inner screen" / "Cover screen" line under its summary | the same |
| Opens another page | the row | the row |

The dialog's two halves draw the row's own composable with `LocalSettingsScreen` set to that
screen. The preference adapters (`PreferenceAdapter.kt`) then read and write that screen's value
explicitly: SharedPreferences through `ScreenScope.building(screen)` (the thread-local used to
build a screen's DeviceProfile), the DataStore through the stored key (`ScreenScope.keyFor`,
`PreferenceManager2.writeRawValue`). Writing the other screen's value never changes what the
launcher reads now; it is used when you fold or unfold.

No differs dots: a split row already shows both values.

## Settings follow the screen you're holding

There is no Cover / Inner picker and no peek. Settings shows the screen the phone is using: open,
the inner screen; shut, the cover. Pages with a live preview (Dock, Home screen) preview that
screen. `ScreenScope.effective()` (what every launcher read resolves to) is the screen in use, or
the screen whose DeviceProfile is being built on this thread; Settings can no longer change it
(`setEditScreen` is a no-op), which is what used to make a read on the wrong thread or at the
wrong moment get the other screen's value. Developer options › Force screen profile still forces
one screen's settings for testing.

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

## Scope registry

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

## Per-screen trim (31 Dec 2026)

Alex (31 Dec 12:13, "notification settings overkill split"; answers 12:32): only what the screen's
size or shape needs stays split. Proposal and full table: work/settings-perscreen-trim/PROPOSAL.md.

**Split (35 rows, 39 keys in `PER_SCREEN`, plus the dock icons and drawer columns pairs):**
- Home: icon size, show labels, label size; Grid: horizontal and vertical padding.
- Home › Dock, every row ("Dock should be separate settings"): show dock, show labels, dock width,
  search bar (Origami / Google / Off), its position and width, show background, colour & opacity,
  corner radius, space below, left / right / top / bottom margins. Dock icons follow Same settings
  as before (ScreenPairs).
- Home › Folders: columns × rows, app labels (show and size), open folder panel width, title
  size, icon size, spacing.
- Apps: row height, icon size, show labels, label size, side and top padding; drawer columns (pair).
- Gestures › Recents: custom screen corner radius (the panels have different corners).
- No row: the default home page (each screen has its own pages).
- Glance & Feed › Glance size: Background plate and Frosted glass (added after the trim, see
  "Glance backdrop per screen").

**Shared now (85 rows, `PerScreenTrim.MOVED`, listed in `SHARED`):** label colour, infinite
scrolling, tilt, overlap animation, folded-paper dots, page indicator height, the Search › Search
bar page (provider, tap opens app search, same buttons, accent, corners, opacity, outline), folder
look and behaviour (style preset, opens, plate and panel colour, preview, name, closed and open
folder look, buttons), widgets, notification dots, Home › Advanced and pop-up menu, drawer look and
behaviour (swipe up, list / folders, single-app folders, suggestions, backgrounds, scroll, scrollbar,
haptics), Search page switches, Glance & Feed content and date & time, Look › Glass and blur (and
the old wallpaper blur keys), every gesture, recents actions, order and background.

The Folder style preset is shared while its grid stays split: with separate screens a preset sets
the grid, panel width, title and icon size and spacing on both screens (the other screen's first),
and each screen can change its own after (`applyPresetBothScreens`).

**Migration** (`PerScreenTrimMigration`, once, after the B+ and redesign steps; logged to fold.log
under FoldScreenScope, one line per choice):
1. Backup of every store ("before per-screen trim"); if it fails nothing changes and it is tried
   again next start. Marker `fold_settings_trim_migrated`: 0 pending, 2 in progress (a stopped run
   plans again from that backup), 1 done, -1 reverted.
2. Until it is done the moved keys still read per screen (`SettingScopes.trimPending`), so nothing
   on screen changes before every value is carried over.
3. One value per moved key ([PerScreenTrim.plan]): equal → that value; Same settings on → the key's
   own value (the inner copy was never read); otherwise only one screen changed since the newest
   earlier backup → that screen's; else the inner screen's is its default and the cover's isn't →
   the cover's; else the inner screen's. A row with several keys takes one screen for all of them.
   The `__inner` copies of moved keys are removed.
4. The value not kept goes to the Undo line `fold_trim_undo`; Settings shows "N settings now match on
   both screens. OK / Undo" under Same settings. Undo gives each of those rows the other screen's
   value (they stay shared), with a backup first.
5. Developer options › Restore settings with the "before per-screen trim" backup puts every value
   back and splits those rows again (marker -1, the step doesn't run again).

Fewer start-only keys can differ now, so fewer folds recreate the launcher: among split rows only the
dock background, colour, corners and margins and the recents corner radius still do.

## Glance backdrop per screen (31 Dec 2026)

Alex (31 Dec 17:01): the At a Glance backdrop is set per screen, on for the inner screen and off
for the cover. Glance & Feed › Glance size › **Background plate** and **Frosted glass**
(`pref_foldGlanceBoldPlate`, `pref_foldGlanceBoldPlateFrosted`) are in `PER_SCREEN` (41 keys), out
of `SHARED` and out of `ScreenOnly.NOW_SHARED` (whose start-up step used to drop their inner copies).
With Same settings on both screens off each row shows **Cover x · Inner y** and a tap sets each
screen, like the other split rows.

**Migration** (`GlancePlateSplitMigration`, once, after the per-screen trim; logged under
FoldScreenScope):
1. Backup of every store, "before Glance backdrop per screen" (files/settings_backup/); if it fails
   nothing changes and it is tried again next start.
2. Until it is done the two keys still read shared (`SettingScopes.plateSplitPending`).
3. The inner screen's copies take the one value both screens read until now
   (`GlancePlateSplit.plan`); an unset key stays the default on both. Nothing flips: the cover is
   turned off in Settings by hand. Marker `fold_glance_plate_split_migrated` = 1.
4. Developer options › Restore settings with that backup puts its one value back on both screens.

The wide Glance's small cards and boxed figures (Dashboard, Card + tiles) follow the same two
settings of the screen they are on (`GlanceWideTileLook`, 1 Jan 2027): frosted glass only with
Background plate and Frosted glass on and no one plate drawn behind them; otherwise a light tint
with no blur. Before, they drew the widgets' Glass & blur glass even with Frosted glass off.

## Glance height per screen (1 Jan 2027)

Alex (1 Jan 2027 21:39): the built-in At a Glance height is set per screen, like the backdrop.
Glance & Feed › Glance size › **Height** (`glance_height_rows`, DataStore) is in `PER_SCREEN`
(42 keys), out of `SHARED`. Width (`glance_width`) stays inner-screen only.

- **Same settings on both screens on:** one height for both screens, as before (the Height row
  says "Both screens").
- **Off:** the cover reads `glance_height_rows`, the inner screen `glance_height_rows__inner`. The
  Height row shows **Cover x · Inner y**, a Cover screen / Inner screen choice (the screen you're
  holding first), and the Now / After preview and Apply for the chosen screen. The Glance size
  row's summary says "Cover 1 · Inner 2 rows" when they differ. The plate rows are enabled when
  either screen's Glance is 2 rows or more.

**Which height each home layout keeps free** (`GlanceHeightSplit.layoutRows`, used by the reflow,
the loader's placement check, drops, resizes and new-app placement through
`GlancePlacement.layoutRows` / `reservedRows` / `SeparateLayouts.glanceReservedRows`):

- **Separate home screens** ("Same home screen on both screens" off): the cover layout reflows
  for the cover's height, the inner layout for the inner screen's. Changing one screen's height
  reflows only that screen's layout.
- **One home screen for both** (on): the shared layout keeps the **larger** of the two heights
  free, and each screen draws its Glance at its own height (`GlancePlacement.rows`, capped by the
  layout's rows). On the screen with the smaller Glance the difference is empty rows under it.
  Chosen because it is the only safe option with one layout: items have one position for both
  screens, so "per-screen rows" would put items under the taller Glance on the other screen (the
  loader's placement check would then drop them), and reflowing on every fold would move items
  each time you fold. With the larger height nothing can be under the Glance on either screen and
  folding never moves anything; a change that alters the larger height reflows the shared layout.

**Undo:** each reflow snapshot also keeps each screen's height before and after, and the load it
was recorded in. Undo (snackbar or Settings › Glance & Feed › **Undo last Glance resize**) puts
back only the screen(s) that resize changed (`GlanceHeightSplit.undoHeights`); the other screen's
height is left as it is, even if it changed since. A resize of one layout drops the other layout's
snapshot from an earlier resize, so Undo is always the last resize only. The Undo row names the
screen ("Inner screen: Glance back to 2 rows…") when one screen was resized. A size a layout
can't take puts back only that screen (both while the layout is shared). Restore home from before
the Glance resize puts back the cover's height (and the inner screen's too while the layout is
shared). Nothing is ever deleted or shrunk; the usual copy, checked write and Undo apply.

**Migration** (`GlanceHeightSplitMigration`, once, after the backdrop step; logged under
FoldScreenScope):
1. Backup of every store, "before Glance height per screen" (files/settings_backup/); if it fails
   nothing changes and it is tried again next start.
2. Until it is done the height still reads shared (`SettingScopes.heightSplitPending`).
3. The inner screen's copy takes the one height both screens read until now
   (`GlanceHeightSplit.plan`, the same seeding as the backdrop's); an unset height stays the default
   on both (a stale inner copy is removed). Nothing moves on either screen: each layout's Glance
   rows are what they were. Marker `fold_glance_height_split_migrated` = 1.
4. Developer options › Restore settings with that backup puts its one height back on both screens.

Enhanced Glance's host settings still tag Height "both" (like the backdrop: a value on both
screens, each its own); it reads and "Make Glance bigger" writes the height of the screen in use.
No contract change.

## Dock icons and drawer columns (settings redesign, 31 Dec 2026)

These two keep a cover key and an inner key of their own (`ScreenPairs`: `pref_hotseatColumns` /
`pref_hotseatColumnsUnfolded`, `drawer_columns` / `drawer_columns_unfolded`) and follow the
master switch like One UI's Cover screen mirroring:

- **Same settings on**: one value used on both screens (`pref_foldDockIconsSame`,
  `pref_foldDrawerColumnsSame`); the inner screen shows the same counts, larger. The per-screen
  keys keep their values untouched, so turning Same settings off gives each screen its own values
  back (One UI restores the main screen's layout when mirroring is turned off). The one value is a
  key of its own because the cover's dock key names the home database
  (`launcher_<rows>_<cols>_<hotseat>.db`): writing it from a migration or the switch would switch
  databases.
- **Separate**: each screen's own key, shown as "Cover 5 · Inner 10" with a slider per screen.
- **Turning it on** with different counts lists them in the Keep cover / Keep inner dialog; the
  one value comes from the kept screen. Settings then shows "Dock icons and drawer columns now
  match on both screens. OK / Undo" (Undo puts the previous one values back).
- The dock database never shrinks for it (at least the inner key's count), so no dock item is ever
  past its end; items a screen can't show stay stored and hidden there (HOME_DOCK.md).
- `drawer_columns` was in the per-screen list, but the inner screen never read its `__inner` copy
  (it reads `drawer_columns_unfolded`); it is now shared (the cover's key of the pair). The dead
  `drawer_columns__inner` copy is left in place (and in the backups), never read.

## Moving to the settings redesign (backup and migration)

`SettingsRedesignMigration` carries every current value forward, once, in steps (marker
`fold_settings_redesign_migrated`, logged under FoldScreenScope):

1. Backup of every store to `files/settings_backup/` (note "before settings redesign"), after the
   B+ migration and before anything changes. If it fails nothing changes, tried next start.
2. Dock icons and drawer columns, once the launcher is up: only while Same settings is on, each
   pair with no one value takes the shared number when the screens agree; when they differ, the
   screen the last turn-on kept (the newest backup note "…, keeping COVER/INNER"), else the inner
   screen's. Only the two one-value keys and the Undo line are written; no key is removed or reset
   (SettingsRedesignMigrationTest migrates a snapshot and checks every value is still there).
3. Glance wide layouts (stage E): "Wide layouts on the inner screen" is merged into Width, so
   `glance_wide_inner` takes the value Width gives it (`GlanceWideFollowsWidth`: Full width on,
   Normal off; Move anywhere keeps the stored value). A fresh backup first (note "before Glance
   wide layouts follow Width"), the old value in `fold_redesign_glance_wide_undo`; only that key
   is written, the Glance's size and placement aren't touched, so nothing on home moves
   (GlanceWideFollowsWidthTest). Afterwards every width write keeps it in step
   (PreferenceManager2.glanceWidth / glancePlacement onSet, and the size page's Apply).

Restore settings (Developer options) puts the newest backup back; the redesign's marker and Undo
line aren't settings, so a restore isn't redone by the migration. The oldest backup (from before
B+) is never pruned.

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

It logs "B+ migration: … -> same settings on both screens on/off" to fold.log. (Stage 1 builds ran
it dry: backup and plan only.) Developer options › Diagnostics and resets › **Restore settings
from before B+** runs the restore (confirmed first), then rebuilds the launcher.

## Glance size page (B+ stage 3; Size and position since the settings redesign stage E)

Stage E: the page is **Size and position**: Position (Placement, applies at once as before), Size
(Height; Width, where Full width also means Enhanced Glance's wide layouts), Look, then "Undo last
Glance resize" while there is one. Glance & Feed keeps one row for it ("Every page · 3 rows · Full
width") and one row into Enhanced Glance, "Cards, layout and order · Set in Enhanced Glance"
(Allow access / Get handled on it); the Layout section, its wide switch, EG's options drawn in
Origami and the Enhanced apps section are gone. Enhanced Glance's placement and layout links open
this page too.

Glance & Feed › **Glance size** is an ordinary page now (`OrigamiPageId.GLANCE_SIZE`,
`OrigamiGlanceSizePage`), not a sheet; Enhanced Glance's "Change in Origami" opens it too.
- **Height** (1-3 rows, "Both screens") and **Width** (Normal / Full width, "Inner screen"; on
  the cover too since 1 Jan 2027, where Now / After then draw the inner screen) are picked first. A **Now / After** drawing of home
  on this screen and one grey line (apps move down a row / back up / only the width changes) show
  what Apply will do. **Apply** saves through `GlanceSettingsWrites` (deadline, fold.log, says so
  if it fails), then home reflows with Undo as before. **Cancel**, back or leaving the page saves
  nothing (`GlanceSizeDraft`, `GlanceSizeDraftTest`).
- **Every resize path goes through this page**: "Change in Origami" (`GlanceSettingsLinkActivity`
  opens the page), Enhanced Glance's "Make Glance bigger" request (`GlanceSizeRequestActivity`
  opens the page with the asked-for size picked and returns RESULT_CANCELED with
  `origami_opened_size_page`; EG sees the new size from GLANCE_HOST_CHANGED after Apply), and
  Origami's own "Make Glance bigger" on an EG layout that doesn't fit (picks the size; the layout
  choice is set once Apply lands). The page says why ("Dashboard needs a bigger Glance.").
  Apply, then home reflows with the Undo snackbar (GlanceReflowUndo; the offer and the fallback
  "Undo last Glance resize" row are owned by fold/reflow-undo-offer).
- **Background plate** and **Frosted glass** apply at once, per screen ("Glance backdrop per screen").
- Quiet: the screens a choice applies to are grey words; the chosen chip and Apply use the accent.
  The coloured "Both screens" / "Inner screen only" tags elsewhere are grey text now too.
- Not drawn: how many apps move (the mockup's "6 apps move down a row"); the line says what moves
  without a count.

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

## Phones that don't fold

`FoldDevice` is the one check every fold option asks: a foldable is Launcher3's
`TYPE_MULTI_DISPLAY` (the default display has a phone-sized and a tablet-sized state), or
hardware `FoldHardware` has ever seen fold: the hinge angle feature, a hinge angle sensor, a
device state with a foldable property (Android 15+), a Jetpack folding feature (Settings on the
unfolded screen), or the default display seen at a phone size and a tablet size of a different
shape. Once seen it is kept (device protected storage) and never downgraded, whatever Launcher3's
type says later. Every decision is logged under `FoldDevice` (a Fold log tag).
On anything else (a phone, a tablet, a flip phone, a desktop) everything is one screen:

- `ScreenScope` is never separate (`isSeparate()`): every per-screen setting reads the cover's
  (shared) value, and Settings' state says "Same settings" with the cover being edited. The stored
  switch and every `__inner` copy are left as they are (`isEnabled()` still reads the switch for
  migrations), so a backup from a foldable loses nothing.
- Settings hides every fold option (DESIGN.md 4.7): the Same settings switch and the screens
  caption, fold-only rows (`FoldDevice.FOLD_ONLY_KEYS`: unfold animation and its developer rows,
  Fold-aware layout, Compact rows on the cover screen, Glance width on the inner screen, the inner
  screen's Dock style and its options; `OrigamiAnchor(foldOnly = true)`, `OrigamiPageId.foldOnly`),
  Force screen profile, and screen-only rows for the other size of screen (`ScreenOnly.appliesOn`:
  Origami Dock on a phone-sized screen). No row has an "Inner screen" / "Cover screen" hint. A
  group or card whose rows all hide goes with them. Search: `foldOnly` entries and pages, and pages
  for the other screen (with everything under them), are left out.
- Developer options › Act as a phone that doesn't fold (`pref_debugActNotFoldable`, foldables
  only, counted while Developer options is shown) makes a foldable take this path; Launcher3's
  grids and the fold motion still follow the real hardware.

## Settings for one screen only

Some settings only mean something on one screen: the inner screen's Origami Dock, the unfold
motion, the drawer's two panes either side of the hinge; the cover's compact drawer rows. Keeping
a second copy of them for the other screen would be a value nothing ever reads. One rule, for all
of them (`app.lawnchair.preferences.ScreenOnly`):

- **One value.** A screen-only setting is never split per screen (`ScreenScope.isPerScreen` is
  false for it): no `__inner` copy, no differs dot on its row, the pill or the nav rows above it,
  not counted in "N settings differ", not in the per-screen sheet, and Match / Copy Cover → Inner
  never touch it. It doesn't matter which screen Settings edits when it's changed.
- **Seen and changed on both screens** (Alex, 1 Jan 2027, replacing "hidden on the other
  screen": he saw an empty Origami Dock page on the cover and wants to see and edit inner-only
  settings from there). Its row, or whole page, is shown and editable on either screen, whether
  or not the screens share their settings, with one quiet grey hint on the other screen:
  - a row: a grey **Inner screen** (or **Cover screen**) line under its summary, or as its
    summary when it has none (`OrigamiRowDecor.screenHint`, drawn by `PreferenceTemplate`; a
    slider puts it above its track, `OrigamiScreenHintLine`). The Settings home entry for a
    screen-only page gets it as a suffix ("… · Inner screen").
  - a whole page (Origami Dock and its Pinned apps, Look › Unfold animation): its settings as
    usual under one grey subtitle, **Applies to the inner screen**. Its rows don't repeat the hint.
  - No coloured tag, no dot, nothing dimmed or disabled.
  - An edit writes the one value, exactly as on its own screen (a screen-only key is never split,
    so there is nothing else to write); Same settings on both screens is untouched by it.
  - Previews: where a page draws one, the cover draws the inner screen's version for an
    inner-only choice (the Dock style picker's pictures are the inner screen's bands; Glance size
    draws the inner screen in Now / After when Width is changed on the cover). Home screen ›
    Dock's own preview keeps drawing the cover's dock (Dock style doesn't change it).
  - Settings search finds them on either screen (`OrigamiRowCondition.INNER_SCREEN` /
    `COVER_SCREEN` hold on both). Dock width and the search bar position aren't screen-only:
    they do nothing on two panels, so they stay on the cover only (`COVER_HELD`).
  - On Home screen › Dock, the inner screen's Dock style and that style's own options (Search bar
    in the row, Rest at one row, tray apps / recents / folders, Recent apps in the dock) show on
    the cover for the inner screen's style; the cover's rows below (Dock rows, pages, width) keep
    the cover's own layout.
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
| Inner | Dock style options: Search bar in the row (`pref_foldHomeDockInlineSearch`), Rest at one row (`pref_foldHomeDockRestOneRow`), Apps / Recent apps / Folders in the tray (`pref_foldHomeDockTrayApps`, `pref_foldHomeDockTrayRecents`, `pref_foldHomeDockTrayFolders`), Recent apps in the dock (`pref_foldHomeDockSplitRecents`) | Home screen › Dock › Layout, under Dock style, only for the style they belong to ([HOME_DOCK.md](HOME_DOCK.md)) |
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
the page take it too). `ScreenOnlyGate` (ui/preferences/components) draws the rule (the grey hint
from `ScreenOnly.hintOn`); a row that isn't an `OrigamiAnchor` wraps itself in `ScreenOnlyGate`. `ScreenOnlyTest` covers the rule and the
migration; the settings coverage check fails a screen-only key that a per-screen list names or
whose row isn't gated.

## Design

Implemented once, in the preference layer, by `app.lawnchair.preferences.ScreenScope`:

- **Keys.** The cover keeps every existing key; the inner screen uses the same key with the
  suffix `__inner` (`folder_columns` → `folder_columns__inner`), stored in the same file. So
  nothing moves when the switch is turned on or off, and no existing value can be lost.
- **Which keys.** `ScreenScope.isPerScreen(key)`: the registry's `PER_SCREEN` scope
  (`SettingScopes`, "Scope registry" above).
- **Which screen.** `ScreenScope.effective()`: the cover when the switch is off; otherwise the
  screen whose DeviceProfile is being built on this thread, else the screen in use (from the
  display; Developer options can force one). Settings never picks one of its own (B+).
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

- **Settings (B+).** No toggle: `ScreenEditState`'s peek is no longer used (`setEditScreen` is a
  no-op, `ScreenScope.uiState.editing` is the screen in use). Split rows read both screens from
  storage (`OrigamiDiffers.valueOf`) and edit the other screen through `LocalSettingsScreen`
  ("Rows" above). While Settings is in front the launcher isn't rebuilt on a fold (unchanged);
  when a fold happens then and a setting the launcher only reads when created differs, it's
  rebuilt once Settings leaves the front (`editDiverged`). "N settings differ" is
  `ScreenScope.differingKeys()` over the stored values (`ScreenEditState.differing` with each
  store's stored defaults, `FoldFolderStyleValues` for Folder style), never what is composed.

Log tag: `FoldScreenScope` (`adb logcat -s FoldScreenScope`).

## Folder style on the inner screen (fixed at the same time)

The folder grid set in Settings (Folders → columns / rows; the One UI preset's fixed 4 columns)
was only written to the portrait phone index of the grid. The inner screen uses the two-panel
index, so it kept the grid's own 3 columns: One UI folders there showed 3 columns in the 70%
panel and column/row changes seemed to be ignored. `DeviceProfileOverrides` now applies a
changed value to every index (portrait, landscape, two-panel portrait and landscape).
