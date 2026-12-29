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
search bar look, Glance look (on/off, single line, date/time, max cards, background plate),
Glass & blur, DIY options and home-screen gestures.

Settings shows **Settings for: Cover | Inner** under the title of every page. It starts on the
screen Settings was opened on; picking the other one shows and changes that screen's values.
Settings search opens pages in the picked screen too.

The launcher uses the values of the screen it is on. When you fold or unfold and the two screens'
settings differ, the device profiles are rebuilt and the launcher is recreated with the other
screen's settings (a short rebuild, like changing a grid setting). Right after turning the switch
on (identical settings) a fold does nothing extra.

Turning it off makes both screens use the cover's settings again. The inner screen's values stay
stored but unused; turning it on again copies the current (cover) settings over them.

## Shared by both screens

These stay global, because they belong to the home screen layout, the shared icon cache, an
account or data source, or are internal state:

| Group | Keys | Why |
|---|---|---|
| Layout database | workspace rows/columns, dock columns (folded and unfolded), dock rows, dock pages, increased max grid, DIY fine grid, drawer columns when unfolded, Lawn Deck, lock home screen, widget overlap / force resize / unlimited size, Glance placement and height, add new apps to home | They pick or fill the workspace database both screens share (the layouts per grid are already separate); changing them per fold would reload or rewrite it |
| Icons and theme | icon pack, themed icons (home / drawer), icon shape, custom icon shape, folder shape, custom folder shape, Folder style "shape follows icon", adaptive wrapping, transparent backgrounds, icon shadows, monochrome, themed source priority, coloured background lightness, app theme, accent colour, colour style | The icon cache is built for one shape/pack/theme; per screen it would be rebuilt on every fold |
| Fonts | font selection and every font | Cached for the whole app |
| Apps and search | hidden apps (and in search), renamed apps, hide apps in folders, predictions, search algorithm, web suggestion provider, result counts and result types, device search | App data and search engines, not looks |
| Feed and Glance sources | built-in feed on/off and provider, Glance mode, every Glance source switch and its settings (teams, regions, Octopus, Leave by, Home Assistant house now playing, alarm app…) | Accounts, polling and data |
| System / Launcher3 | home screen rotation, taskbar on phone, two-line drawer labels, haptics level, live wallpaper capture | Read directly by Launcher3 or system-wide |
| Internal | version, migrations, debug menu, updater, onboarding, has-opened-settings, any key containing token / api key / secret / password / home assistant / backup / debug, per-app gesture entries | State, credentials and debug |

Also shared: the Glance API keys file, the feed's own store, DIY Home's editor toggles (Snap,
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
- **Live updates.** When the screen in use changes, `ScreenScope` listeners run on the main
  thread: SharedPreferences prefs re-read and refresh the settings UI, Folder style clears its
  cache, DataStore flows re-emit. When the launcher moves to the other screen and the screens'
  settings differ (`screensDiffer()`), the device profiles are rebuilt
  (`InvariantDeviceProfile.onPreferencesChanged`) and the launcher recreated. If Settings changed
  the screen the launcher isn't on, the same happens when Settings leaves the front.
- **Backups** contain both screens' values: the launcher SharedPreferences and the DataStore were
  already backed up, and Folder style's file (`fold_folder_style.xml`) is now included too
  (an older backup without it restores everything else and keeps the current Folder style).

Log tag: `FoldScreenScope` (`adb logcat -s FoldScreenScope`).

## Folder style on the inner screen (fixed at the same time)

The folder grid set in Settings (Folders → columns / rows; the One UI preset's fixed 4 columns)
was only written to the portrait phone index of the grid. The inner screen uses the two-panel
index, so it kept the grid's own 3 columns: One UI folders there showed 3 columns in the 70%
panel and column/row changes seemed to be ignored. `DeviceProfileOverrides` now applies a
changed value to every index (portrait, landscape, two-panel portrait and landscape).
