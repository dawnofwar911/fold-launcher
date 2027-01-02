# Origami unit tests

JVM unit tests for Origami's own pure logic (JUnit 4; the `test` source set and
`testImplementation libs.junit` are set up in `build.gradle`).

## Rules

Adding or changing tests follows the shared testing rule for Origami, Enhanced Glance and Enhanced
Feed: [origami-core TESTING.md](https://github.com/dawnofwar911/origami-core/blob/main/TESTING.md)
("Tests: edit before you add"). In short: a test file is named after the class it tests and is
extended rather than copied; one test per rule, with a table row per case (and the build or log
line it came from as a comment); a rule is asserted in one place; tests go with the code they test;
no tests for constants or data-class equality; a new screenshot golden must show something no other
golden shows. Each PR states tests added / changed / removed and the new total.

## Files

- `BackupFileNamesTest`: new backups are named `Origami_Backup <date>.origamibackup`, and
  backups made before the rename (`.lawnchairbackup`) are still recognised as restorable.
- `BrandingStringsTest`: no Lawnchair name where it means this app (build 385: Search bar widget read "Cover Lawnchair"): the per-screen summary shows a mode's option label (`OrigamiDiffers.modeLabel`, "Origami") rather than its stored id, and every shown string naming Lawnchair has an Origami override in fold/res, English and each shipped locale, except the attribution ones (credits, sponsored search revenue share, importing a Lawnchair backup).
- `DeveloperOptionsTest`: Developer options hidden by default: seven quick taps on the version
  show it (a slow tap starts again, hints for the last four), "enabled" once and "already enabled"
  once per burst of taps (`VersionTaps`); search is `OrigamiSettingsIndexTest`.
- `DockCustomPinsTest`: the dock's custom pinned list (`DockCustomPins`): round trip, add, remove,
  move, cap, and switching mode keeps both lists.
- `DockDropTimingTest`: SystemUI's pid read at the drop stands in only while fresh (`DockDropPid`),
  and the "timing:" line adds up and never goes negative (`DockDropTiming`).
- `DockHideRulesTest`: the dock's hide rules (`DockHideRules`): one state → reason table (folded
  first; keyboard and picture-in-picture only while the window list is used; the keyboard side
  handle keeps the strip), the keyboard's 300 ms return, the inner-screen and shade checks.
- `DockKeyboardTest` (Robolectric): the dock and the keyboard: the side handle above the keyboard,
  the keyboard top when its bounds look wrong, the dock dropping back down when the keyboard
  closes, and the trigger re-added rather than slid across the keyboard (build 544 video; every
  dock window opts out of move animations).
- `DockPairsTest`: app pairs (`DockPairs`, `DockPairOpen`): storage, the same apps saved again, the
  cap, a pair from a split, and opening one through the split route.
- `DockSearchWidthTest`: the home dock's Search bar width (`DockSearchWidth`): unset keeps each
  layout's old width (home grid on one panel, dock on two), old stored values mean the same, the
  inner screen's Home grid spans both pages and Custom 100% is the full width, Dock keeps Launcher3's
  width, Custom is clamped, and picking a choice stores it ([docs/HOME_DOCK.md](../../docs/HOME_DOCK.md)).
- `DockSplitCheckTest`: Origami Dock's "did it split?" check (`DockSplitCheck`): one table of the
  window lists from the build 281/292/313 debug reports (full screen, a pane app's two panes,
  left | right and top | bottom splits, settling, pop-ups), the orientation, the log description
  and the app on each half.
- `DockSplitSequenceTest`: the split request (`DockSplitWatch`, `DockSplitSequence`): decide only
  once the screen settled (full screen only after 1.8 s and held, undecided at 4.5 s, at once from
  a split when the app came up, an empty window list waited out), one try at a time (no cascade,
  WMShell's command and the split toggle never while a split is up, a drop on a split replaces the
  half in place), and cancel when the user moves on.
- `DockTaskCacheTest`: the drag's task list reused at the drop (`DockTaskCache`, build 390) only
  while young, on the same screen and when a fresh list agrees; the WMShell guard rules stay.
- `DockTaskListTest`: Origami Dock's task list (`DockTaskList`, `DockTaskRead`): every shell dump
  format it parses, the task kept on a split, a list the shell cut at 16 KB (build 385) and how a
  missing app is explained from recents.
- `EgGlanceGatingTest`: Origami's Enhanced Glance hosting settings (placement, Glance height,
  2-row plate) apply only while Enhanced Glance is the Glance source (chosen and usable); with any
  other source the upstream Lawnchair layout is used (pinned, 1 row, no plate) and the stored
  values come back unchanged; a drop while Enhanced Glance is still chosen settles first
  ([docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md)).
- `EnhancedAppPinsTest`: the Enhanced Feed / Enhanced Glance signing pins (current release-2 key,
  retired release-1 key accepted, never the public CI key), how a fingerprint parses, and the
  pin-matching helper behind every trust check.
- `FineGridPlanTest`: the DIY fine grid leaves the layout alone when nothing changed
  (`FineGridPlan`: no whole-cell rounding without a real grid migration, no conversion or backup at
  the same precision).
- `FoldBindTimingTest`: the fold timing baseline (`FoldBindTiming`): one "fold timing:" line per
  fold with the configuration change's main-thread steps, the bind's first page, all pages and the
  first frame after it, for a relayout and a hidden rebuild.
- `FoldDeviceTest`: whether this device folds (`FoldDevice`, the one check every fold option asks):
  only Launcher3's multi-display type folds; Developer options › Act as a phone that doesn't fold
  makes a foldable one screen (and keeps its own row); a device that doesn't fold names its one
  screen by size (600 dp and up = inner).
- `FoldMotionTest`: Fold animations (`FoldMotionTimeline`, `UnfoldTrigger`): the unfold reveal
  always ends at rest and its dim never hides home, the folder sheet ends flat and closing
  reverses it, an unfold plays once, only after a cover-to-inner move, within its window, and
  (`UnfoldHome`) it plays on the launcher showing home even when per-screen settings are applied
  live with no recreate (still resumed, no onResume) and a second launcher Activity sits stopped.
- `FoldRecreateTest`: AI review fixes (31 Dec 2026): a fold back inside the hidden rebuild's 2 s
  cooldown is deferred to its end and done only if the launcher was made for the other screen
  (`FoldRecreate`); the start-up-only DataStore keys are all PreferenceManager2 keys that can be per
  screen (the nine shared ones are gone); the folder grid gives every display size its screen's value
  (`FoldFolderGrid`, same as before on Origami's grids).
- `GlanceCountdownTest`: the Glance timer countdown (`GlanceCountdown`): remaining time rounds down
  like android.widget.Chronometer (Enhanced Glance docs/LAUNCHER_API.md), the 1-row title ticks just
  past each second, and the 2-row bold countdown shows half a roll ahead so its roll is half done
  on the second.
- `GlancePlateSplitTest`: the Glance backdrop per screen (`GlancePlateSplit`): split, read shared
  until seeded, both screens seeded from the one value, its own safety backup note.
- `GlanceReflowTest`: moving the home screen out of the built-in Glance's way when its size changes
  (`GlanceReflow`): a page moves down as a whole (back up when the Glance shrinks), only the items
  pushed past the bottom go to the top of the next page in the same columns, cascading page by page
  and onto new pages; DIY fine grid moves in whole rows; nothing is deleted or resized, nothing
  lands in a Glance row or on another item, a size no page can take moves nothing, and `verify`
  rejects a bad plan. The recovery on other loads (`GlanceReflow.recover`) moves only items off the
  grid, under the Glance or (without overlap) on another item.
- `GlanceReflowUndoTest`: build 332's 26-move layout (Make Glance bigger, 2 -> 3 rows, DIY fine
  grid): the plan matches the log, adds no overlap and nothing the loader would drop (the Fitbit
  widget over Chrome was Alex's own, kept as is), Undo (`GlanceReflow.undoPlan`, also used when the
  size is set straight back) puts all 26 back exactly and never stacks an item on another, and when
  home shows the Undo offer (`GlanceUndoOffer`: waits until home is in front, valid 10 minutes,
  offered again if hardly seen).
- `GlanceSettingsTest`: glance-settings v1 ([docs/contracts/glance-settings-v1.md](../../docs/contracts/glance-settings-v1.md)):
  Enhanced Glance's settings schema as Origami reads it (versions, unknown types and keys skipped, limits),
  whether a wide layout fits the Glance (Dashboard at 2 rows needs 3; Normal width needs Full; wide layouts
  off; Move anywhere; too big), the smallest bigger size offered and that a request only ever grows it,
  what is drawn meanwhile (Dashboard shown as Card + tiles), and who owns each setting and its screen tag.
- `GlanceSizeDraftTest`: the Glance size page (B+ stage 3): height and width are a draft shown as
  Now / After until Apply, which saves only what changed (rows kept in 1-3); taller moves apps
  down, shorter back up, width alone says so; Cancel goes back to what is saved, and once Apply
  lands nothing is left to apply.
- `GlanceSourceMigrationTest`: the At a Glance provider rules (auto-select Enhanced Glance from
  Built-in, fall back to the built-in cards while Enhanced Glance can't supply them, when the
  built-in content rows apply). One-time upgrade from #38: delete with that code.
- `GlanceWideTest`: glance-wide v1 ([docs/contracts/glance-wide-v1.md](../../docs/contracts/glance-wide-v1.md)),
  driven by origami-core's shared fixtures (`core/fixtures/glance-wide-v1/*.json`, the same files Enhanced Glance
  tests against): which layout the inner screen gets (off, API v1, cover, narrow, no payload, Dashboard too short,
  size mismatch), the tiles for each front card (next, pinned, a card's own tile ids), each detail panel capped to
  the room (rows with a second line, bars, labels, highlight, marker, stats, chips), truncation and wrong types,
  the exact setHostSpace keys, sub-dp jitter is no space change, the geometry never overlaps or leaves the Glance.
- `GlassOpacityTest`: the Glass & blur maximum opacity cap applied live (`GlassOpacity`), and the
  floor that keeps the inner-screen widget picker's cards readable under glass.
- `HomeDockStyleTest`: the inner screen's Dock style (`HomeDockStyle`): Standard is exactly the
  stored Dock settings, Extended row / Two rows + pages derive only their minimums and fixed rows
  (never stored, so back to Standard is the same dock), rank ↔ page/row/column round trip, dock items
  keep their order and are only hidden (never lost) across style and count switches, each screen shows
  its own count of the same ordered items, the dock database holds every rank either screen shows, and the
  other styles' options (Search bar in the row, Swipe-up tray, Split dock, Two rows + pages resting
  at one row): default options change no stored dock, the tray's ranks are kept in the database
  and new items go to its first free rank, Rest at one row keeps every item where the open dock has
  it, the Split dock's bar is centred and its recents shrink first (pinned never), the tray swipe,
  read-only recents after Clear ([docs/HOME_DOCK.md](../../docs/HOME_DOCK.md)).
- `HomeItemGuardTest`: the home item-count guard (`HomeItemGuard`): a bulk write that would leave
  fewer home items of a type than it may (moves only, no loss, a whole copy, a replace with its own
  Undo) is refused and rolled back, with one "home item guard:" log line; run on the sample databases.
- `HomePopupWidthTest`: the home long-press menu is the cover's width on the inner screen
  (`HomePopupWidth`, build 380), Lawnchair's half width on a phone, capped on a tablet.
- `InstallPlacementTest` (Robolectric): a new app's icon goes to the first free cell below the
  Glance, page 0 included (1 Jan 2027, Alex: it went to a new page), top to bottom then left to
  right, so the first app under a Glance-only page 0 lands at the far left of the row under it on
  the cover and inner grids; the Glance's reserved rows and the "Move anywhere" Glance widget's
  cells are never used; pages in order; DIY fine grid on cell boundaries. Separate layouts (#117):
  the cover and the inner screen share one path; inner pages in the inner page order, on the wide
  inner grid (its right half counts).
- `LauncherColorsSchemeTest`: the "Use launcher's colours" getScheme payload (origami-core
  `LauncherColors` v1): `version`, `updatedAt`, `source`, and an ARGB Int at `light.<role>` /
  `dark.<role>` for exactly the roles the settings scheme sets (dark leaves tertiaryContainer /
  onTertiaryContainer out), equal to the colours Origami's settings draw with; the change
  signature moves only when a colour or the source changes.
- `LayoutCopyTest`: separate layouts M3, the copy that becomes the inner layout on the four sample
  databases: every row once with a new id, pages 0+1 -> inner 0 (right page moved right by the cover's
  columns, fine grid in sub-cells), dock unchanged, folder and widget-stack children follow their parent,
  the page order, and the checks catch a missing row, an overlap and a copy not widened.
- `LayoutFixturesTest`: the sample home databases in `fold/tests/fixtures/layouts` (anonymised
  `favorites` rows shaped like Alex's layout, made by `fold/tools/generate_layout_fixtures.py` from
  `fold/layouts/oneui-cover-example.json`: whole cells, DIY fine grid x24 with build 332's
  free-canvas overlap, a widget stack, a free Glance) load as Launcher3 would read them, are
  anonymised and keep the layout's shape (separate-layouts plan, M0).
- `LegacyGlanceFeedDataTest`: a feed provider still saved as the removed built-in feed, and what
  the one-time cleanup of the old Glance/feed data leaves alone. Delete with that code.
- `OrigamiDockPassThroughTest`: tap pass-through on the dock's trigger strip (build 282, the strip
  sat over Hark's message box): a tap, a still finger (long-press) and a sideways or downward move
  are replayed in the app underneath; a swipe up is the dock's even when it doesn't open; hold to
  open is off on the bottom strip by default (600 ms when on, earlier releases are long-presses)
  and always on for edge handles; replay durations and path thinning.
- `OrigamiDockSplitTest`: Origami Dock v2 (build 281 feedback): overlay windows (Dynamic Island apps, the screen recorder toolbar) not counted as
  the app in front, the board-04 drag targets and their hit test, the split plan (Shizuku's WMShell command, then launch adjacent, then a pop-up),
  the shell commands, and the dock drawer's A–Z order, search and panel.
- `OrigamiDockTest`: Origami Dock's pure rules (`app.lawnchair.dock`, work/dock-design/DESIGN.md):
  the recents list (newest first, max 20, never the app on screen, pinned apps, Origami or
  unlaunchable packages; Usage access seeding; stored form), the strip just above the gesture inset and the 24 × 120 dp edge
  handle, the slot rule (10 slots portrait = drawer + 6 + 3 at 599 dp, 12 landscape at 711 dp,
  recents shrink first), the reveal gesture (slop, abandon, rubber band, commit and fling), the
  long-press menu kept off the crease and the edges, and (stage 1) running dots, haptics, the drop
  preview and the phone taskbar turned off once.
- `OrigamiLookTest`: only fresh installs take Origami's look defaults (an update in place keeps
  the old ones), the fold-aware drawer's two panes either side of the hinge, and the paper grain
  for glass (stable, translucent, two warm tones).
- `OrigamiSettingsIndexTest`: Settings search (`OrigamiSettingsIndex.visible`): a row hidden while
  it doesn't apply (DESIGN.md 4.7) isn't found and comes back when it applies; a row blocked by
  something off its page (grey reason and a fix) is always found; hidden Developer options aren't
  searched; on a device that doesn't fold no fold option is found, nor Origami Dock on a phone.
- `OrigamiVersionTest`: a stable release names itself by its version only ("1.0.0", release
  link, no commit hash), nightlies keep "0.1.0-<sha> (build)", and "Latest build" follows the
  update channel (Stable: newest stable release or `/releases/latest`, Nightly: `fold-nightly`).
- `PerScreenTrimTest`: the per-screen trim (docs/PER_SCREEN_SETTINGS.md "Per-screen trim"): the
  rows that stay split, moved keys read per screen until the migration ran, the choice rules on a
  snapshot shaped like Alex's settings (equal, only one screen changed since the last backup, inner
  default, both changed, a row's keys together), split rows and other state untouched, no value lost
  (the one not kept is in the Undo line), Undo puts the other screen's value in place, Same settings on
  keeps the one value, and a resumed run writes the same.
- `ReplyCloserTest`: the live wallpaper capture service (Glass & blur, Shizuku) closes each
  frame only on the binder thread that returned it, after its reply is written, so an
  overlapping call (an old and a new glass stream across a fold) never closes a frame still
  waiting to be sent (`ReplyCloser`; the build 278 "HardwareBuffer has been closed" crash).
- `ResizeFrameCloseTest`: the widget resize frame closes once (`ResizeFrameClose`): its own removal
  hides its window and must not close and remove it again (1 Jan 2027 19:38: resizing a widget a
  second time crashed home with a StackOverflowError, either screen); a later frame still closes;
  a runaway crash trace is kept to its head and tail and the log keeps at most 400 AndroidRuntime
  lines in a row (`CrashTrim`).
- `RestoreLogicTest`: restoring a backup or importing a layout without losing widgets, folders or
  per-screen settings (`RestoreLogic`): widget minimum sizes in whole cells during a grid
  migration with the DIY fine grid (and never deleted for being too big), the backup's own grid
  preferences winning over its grid state (no database rename on the Fold), widgets still bound to
  the launcher keeping their id (and their settings), a work profile still on the phone keeping its
  apps, the inner screen's settings kept when the backup has none, and the safety backups kept.
- `RevealGateTest`: the launcher hidden for a per-screen rebuild on a fold is always shown again
  (`RevealGate`: first signal or the 1.5 s timeout, once).
- `ScreenEditStateTest`: which screen Settings edits with separate settings for the cover and the
  inner screen (follows the hinge, a peek at the other screen ends on the next fold or when
  Settings is opened again) and when the Cover / Inner pill's dot is lit
  ([docs/PER_SCREEN_SETTINGS.md](../../docs/PER_SCREEN_SETTINGS.md)).
- `ScreenOnlyTest`: settings used on one screen only (Origami Dock, unfold motion, the fold-aware
  drawer's two panes; the cover's compact drawer rows) have one value: they never differ between
  the screens, are shown and editable on both screens with a grey hint on the other one, and per-screen copies from earlier builds are folded into the one value from the
  screen they apply to; compact cover rows stay as they were when they stop depending on
  fold-aware; on a device that doesn't fold there is one screen: only its own rows, no fold-only
  ones, no hint ([docs/PER_SCREEN_SETTINGS.md](../../docs/PER_SCREEN_SETTINGS.md)).
- `SeparateLayoutsBindTest`: separate home screens, the inner layout itself (`WideHome`,
  `LayoutBindSet`, `HomeLayouts.layoutForAddedItem`; plan M2): with Same home screen on every answer is
  today's (two paired panels, the cover's grid, today's Glance rows and width, every item bound, new items
  on the cover); with it off the inner screen is one wide page (panel count 1, no pairing, grid = today's
  rows x twice today's columns unless set, fine grid included), the loader checks inner rows against the
  inner grid, the cover's page 1 keeps no Glance rows, a full-width Glance is a wide item rather than a
  paired overlay, a bind shows only the shown layout (folder contents with their folder), a prepared set
  is used only while the model is unchanged, the fold timing line says whether it was preloaded, and new
  items land in the layout (or folder) they're added to. Also widget span limits (grow to the larger
  screen's grid, default to the smaller) and the every-page Glance on the wide page.
- `SeparateLayoutsStorageTest`: separate home screens, storage (`HomeLayouts`, `WidgetIdRefs`;
  separate-layouts plan M1): with Same home screen on (the only state while `SeparateLayouts.AVAILABLE`
  is false) the loader reads only `favorites` even when `favorites_inner` exists and every write goes to
  `favorites`; with it on, both are read, writes go to the item's table, ids stay unique, pages are per
  layout; `favorites` recreated empty keeps the inner table; a linked widget id is deleted only once no
  row of either table uses it (removal on one screen, a stack member, an uninstall removing both rows
  and deleting the id once), and the ghost clean-up and system restore keep inner-only widgets.
- `SeparateLayoutsWideBindTest` (Robolectric): a bind on the wide inner page on real launcher objects:
  only the inner layout's items, all inside the wide grid with no overlap (the right half at x >= the
  cover's columns), the cover binds only its own, the prepared set is used while the model is unchanged,
  switch off binds the whole model as today; linked widget ids kept on a real SQLite database.
- `SettingScopeRegistryTest`: the one scope registry (`SettingScopes`, docs/PER_SCREEN_SETTINGS.md
  "Scope registry"): every key in PreferenceManager, PreferenceManager2 and Folder style has exactly
  one scope (a new setting without one fails the build), every key keeps the scope it had before B+,
  and one table holds every key's scope (registry scope, the one screen of a
  screen-only setting, the key each screen reads), so a scope change edits one row.
- `SettingsBPlusMigrationTest`: moving to B+ ("Moving to B+"): Separate settings off, or on with
  nothing different, becomes Same settings on both screens; on with a difference stays separate;
  differences are read from storage (defaults where unset, floats within 0.0001, screen-only and
  shared keys never differ); the backup keeps every value and type exactly and a bad file is never
  read; a restore puts settings back and leaves Launcher3 state alone; migrate then restore is
  exactly the stored settings from before.
- `SettingsBPlusRowsTest`: how B+ draws a row (`SplitRowRule`): with Same settings on both screens
  every row is its own control; separate, a per-screen row shows both values and opens the
  two-value dialog, shared / screen-only / pair rows and rows that open a page never split, and a
  row mixed with a shared setting or read outside the adapters (Folder style, colours) keeps its
  control with both values under it (which screen-only rows are shown: `ScreenOnlyTest`).
- `SettingsDiffersTest`: Settings' differs dots and "N settings differ" count (`ScreenEditState.differing` /
  `anyDiffers`, one table) compare what each screen reads, with an unset key read as its default: a toggle turned on and off again, a slider
  moved back (within 0.0001), a choice set back, and a Folder style made "Custom" and changed
  back no longer differ; a default that can't be told keeps the old rule (set on one screen only
  differs).
- `SettingsOptionCRoutesTest`: Settings Option C (System split into Backup & import and About &
  troubleshooting): old page ids and rows open where they are now, sub-pages open above their entry's page (About's above
  About, build 380's Search bar above Search), and the one Undo row picks the newest undo.
- `SettingsScreenshotTest`: screenshots of the real Settings pages (Robolectric + Roborazzi), compared
  with the images in [screenshots/](screenshots/README.md): Settings home on the cover (light, dark),
  on a phone that doesn't fold, and the inner screen's two panes (light, Same settings off; the light one is also the inner Home
  screen page), Home screen on the cover (and with Same settings off: the "Foldable screens" switches
  at the top since 1 Jan), Home screen › Dock (cover, inner, inner dark, and the per-screen
  "Cover 5 · Inner 7" Dock icons row), App drawer, Search › Search bar, Glance & Feed › Size and
  position, Look › Glass & blur (inner), Origami Dock (cover, with "Applies to the inner screen"),
  Backup & import, About & troubleshooting and its Updates page (cover and inner). A changed page
  fails with its new image and a diff in the unit test results. Each golden shows something no
  other one does (TESTING.md rule 6). Every page is drawn as one fixed build ("0.1.0-0000000 (100)",
  set in `shoot()`), so the images are the same on a nightly, a pull request and a stable release run.
- `SystemColorSchemeTest`: accent System reads the system palettes with shade = 1000 - 10 x tone
  (the same mapping as Enhanced Glance / Enhanced Feed).
- `UnfoldHingeTest`: Paper Unfold never slices an item at the hinge (`UnfoldHinge`): each item
  belongs wholly to one half (the one with its centre, or flat as one piece when it really sits
  across), and the cascade's pull toward the hinge is capped so the item's near edge stays on its
  own side for the whole run (every ring and row, real curves, the fold's foreshortening).
- `UnfoldRestTest`: Paper Unfold ends with home exactly where Launcher puts it (`UnfoldRest`): an
  item's rest translation is the sum of Launcher's own translate-delegate parts, not a value
  saved when the run started; the end-of-run check names each view and property not at rest
  (rotation, scale, translation, a hardware layer or a high frame-rate vote left on), and a
  relayout mid-run (bounds moved or resized) is detected so the run snaps to rest.
- `UnfoldSeamTest`: Paper Unfold lands and meets (`UnfoldSeam`, `FoldMotionTimeline`): the last
  frame before the end is within 0.5 px / 0.1° of rest and arrives with no velocity (120 and
  60 Hz, normal and the 5× slow debug speed), the crease shadow, ramp, bloom and sheen are gone
  before the end and fade with no step, the crease is soft (no narrow core), and two halves
  turning about one shared hinge point are mirror images with no vertical step at the hinge.
- `UnfoldSpreadTest`: Paper Unfold's start pose (`UnfoldSpread`): the pull toward the hinge keeps
  Concept A's proportions of the screen width (14 + 10 × ring px at 540 px, 2.6% to 6.3%), the
  hinge cap lowers a whole half as one so neighbours keep their spacing, and no two neighbours
  overlap at the start or anywhere in the run on roomy, tight, fine-DIY or touching grids.
- `UpdateChannelTest`: the updater's update channel: Stable is the default (and the value for a
  missing or unknown stored choice), which releases are stable (not draft, not pre-release, tag
  `v*`; never `fold-nightly`), Stable picks the highest build, the build number comes from the
  APK name or the release notes, "No stable release yet", and no downgrade (on Stable with a
  newer build installed it is "ahead of the latest stable release"), and a stable release's APK
  name without a commit (`Origami-1.0.0-270.apk`, commit from the release's target).
- `UpdateNotesTest`: the Updates sheet's readable list (`UpdateNotes`): a stable release's notes as
  headings, bullets (and indented bullets) and paragraphs, without the "Origami 1.1.0." line, the
  `<!-- build: … -->` marker or "Build N" lines, bold kept and links/code as plain text; which
  stable releases lie between the installed build and the offered one; on Nightly one entry per
  merged pull request (GitHub's merge button, the API merge "Merge <title> (#N) into main" and
  squash merges), titled with the PR title, with direct commits on main by their first line, branch
  commits, merges of main into a branch and release-bump PRs left out (main's first-parent line),
  the "#N · sha · age" line and where a tap goes.
- `WidgetContentTest` (Robolectric): widget updates handed over on the widget host's thread run on
  the main thread in the order they came (1 Jan 2027: the Health widget went blank after "provider
  changed" threw off the main thread and the views after it were lost), a throw while applying still
  means the host listens, each widget is asked again for its content at most every 30 s, and the
  "widget content:" log line, and which touches keep the widget resize frame (its handles only).
  `HomeWatchdogTest` covers the home check asking for it.
- `WidgetPickerLoadTest`: opening the widget picker (build 292): a grid change that keeps the
  icon size and dpi keeps the icon database (`IconParams`; wiping it made the next load draw all
  ~470 icons again, 14.8 s), "Loading widgets…" rather than "Widgets and shortcuts aren't
  available" until the widget list has arrived (`PickerListState`), previews held while the sheet
  slides up then put in two per frame, a recycled cell's held preview dropped (`PreviewQueue`),
  and the FoldWidget "picker open: first frame, list ready, previews N/N, frames" line
  (`PickerOpenTimeline`).
- `WidgetPickerSizesTest`: widget picker previews with the DIY fine grid on
  (`WidgetPreviewContainerSize.forSpans`): the preview container is matched on the whole cells
  the user sees and handed back in sub-cells, so it is the same at every precision (x2-x4, Free
  x24) as with the fine grid off; before, a 4x3 *sub-cell* container drew every preview as a dot. The cards'
  opacity floor is `GlassOpacityTest`.

```
./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests 'app.lawnchair.origamitests.*'
```

CI runs this before building the APK (`Unit tests` step in `.github/workflows/fold.yml`); a
failure fails the build. The `Unit test summary` step prints the test counts.

Glance and feed logic, and its tests, live in Enhanced Glance and Enhanced Feed. See
[docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md).
