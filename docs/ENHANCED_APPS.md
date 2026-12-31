# Origami ↔ Enhanced Glance / Enhanced Feed: the contract

At a Glance's extended cards and the -1 feed come from two separate apps:
[Enhanced Glance](https://github.com/dawnofwar911/enhanced-glance) (`dev.dawnofwar911.enhancedglance`)
and [Enhanced Feed](https://github.com/dawnofwar911/enhanced-feed) (`dev.dawnofwar911.enhancedfeed`).
Origami is only the host. Everything the three apps share on the wire (AIDL, constants, signing
pins) is in [origami-core](https://github.com/dawnofwar911/origami-core), the `core` submodule
(`core-protocol`), pinned to a tag. Origami has no Glance sources or feed of its own any more
(removed December 2026, decided by Alex on 29 Dec 2026).

## Trust

Origami talks to an Enhanced app only when it is signed by one of that app's **release keys**: the
current release-2 key (`SigningPins.ENHANCED_GLANCE_CERT_SHA256` / `ENHANCED_FEED_CERT_SHA256`) or the
retired release-1 key (`*_RELEASE1_CERT_SHA256`), origami-core v0.2.1+ (Origami pins v0.3.0). Both apps rotated on 30 Dec 2026 to
v3-only builds with lineage ci -> X-release -> X-release-2. The one helper for every check is
`util/EnhancedAppPins.kt` (`Pin.accepted`, `firstMatch`) + `util/EnhancedAppIdentity.kt`; it backs the
Glance provider trust (`EnhancedGlanceAppClient`), the feed picker and overlay bridge (`FeedBridge`
`CustomBridgeInfo`) and the debug report. On Android 9+ each pin is asked in turn with
`PackageManager.hasSigningCertificate(…, CERT_INPUT_SHA256)`, which matches through the v3 lineage,
so a new release-2 build and an old release-1 install (not updated yet) are both trusted; one signer
only. A build signed only with an app's retired public CI key is rejected (the CI pins were not
accepted before and still aren't). On Android 8 the v1/v2 signer is hashed, which on a rotated build
is still the retired key, so the apps aren't trusted there. Debug builds of Origami skip the check for the Glance
provider and the feed picker. Each decision is logged once under `FoldGlance` / `FoldFeed`.

## Enhanced Glance (At a Glance provider)

- **Discovery and binding** (`smartspace/glance/app/EnhancedGlanceAppClient.kt`): a service with
  `LauncherApi.ACTION_GLANCE_PROVIDER`; meta-data `API_VERSION` (Origami needs **launcher API v1**
  or later; later versions only add; v2 adds `setHostSpace` and the wide payload, below), `PERMISSION`, `PACKAGE`. Origami holds
  `dev.dawnofwar911.enhancedglance.permission.READ_GLANCE` (asked once while home is in view) and
  binds `IGlanceProvider` while home is visible, registers its `IGlanceListener` and draws the
  app's cards, in its order, in Origami's Glance view (1 or 2 rows, bold layout, buttons, pips).
- **Picker**: Upstream's providers (Built-in, Google, Google Search, Smartspacer) plus Enhanced
  Glance, enabled while it is installed, trusted and speaks v1+. "Built-in" is chosen as Enhanced
  Glance once, the first time a usable app is seen.
- **Fallback**: while Enhanced Glance is chosen but supplies no cards (not installed, untrusted,
  too old, not allowed, failed, silent), upstream's stock sources are drawn (date and weather,
  battery, torch, Now Playing, onboarding) with an install / allow / update / open card; the last
  cards are cached on disk (`origami_eg_cards_v1.json`) and shown on a cold start.
- **Hosting (who decides what)**: Enhanced Glance decides *what* cards show; Origami decides
  *where and how big* (placement: top of first page / Move anywhere / every page; height 1 or 2
  rows; the 2-row plate; wide-Glance span). Those hosting settings are in Origami's Glance & Feed
  settings and apply only while Enhanced Glance is the Glance source
  (`smartspace/glance/app/EgGlanceState.kt`: chosen as provider **and** installed, trusted, v1+;
  not "supplying cards", so a slow app doesn't move the layout). With any other source, or with
  Enhanced Glance uninstalled, the rows are hidden (and left out of settings search) and the Glance
  is laid out as upstream Lawnchair 16: pinned to row 0 of the first page, 1 row, no plate
  (`EgGlanceGating`). The user's values stay stored and apply again when Enhanced Glance is back.
  A change reloads home once (a drop while Enhanced Glance is still chosen waits 3 s, so an app
  update doesn't move the layout). New EG-only hosting settings read their value through
  `EgGlanceGating.hostValue(EgGlanceState.isActive(context), user, upstreamDefault)` and add their
  key to `EgGlanceGating.EG_ONLY_KEYS`.
- **Cards API**: the API and its key live only in Enhanced Glance (its README and docs). Apps post
  straight to it (`dev.dawnofwar911.enhancedglance.action.GLANCE_POST` / `GLANCE_REMOVE`, package
  `dev.dawnofwar911.enhancedglance`) with Enhanced Glance's own key; Home Assistant does this.
  Origami sends no key: the `set_host_key` hand-over (`GlanceHostKeyStore`) was removed on
  29 Dec 2026, once Home Assistant was posting with Enhanced Glance's key. Origami's old GLANCE_POST
  relay (`dev.dawnofwar911.foldlauncher.action.GLANCE_POST`, the POST_GLANCE permission and the
  "Cards from other apps" settings) went the same day. Its whole `fold_glance_api` prefs file (key,
  "Allow apps to post", trusted apps, posted cards) is deleted once by the legacy cleanup below.

## Wide At a Glance on the inner screen (glance-wide v1)

Full contract, keys, limits and fixtures: [docs/contracts/glance-wide-v1.md](contracts/glance-wide-v1.md)
(origami-core v0.3.0: `GlanceWide`, `GlanceHost`, launcher API v2 `setHostSpace`; JSON fixtures in
origami-core `fixtures/glance-wide-v1/`). Enhanced Glance decides **what** (layout A / B / C, tiles, detail
panels, charts); Origami decides **where and how big**:

- **Host space**: Origami reports the Glance's size per screen (dp, rows, columns, density, font scale, posture,
  active screen) with `IGlanceProvider.setHostSpace` (code 9) on connect and on every change (fold, resize,
  height setting), only to an app on launcher API v2+ (`smartspace/glance/wide/GlanceHostSpace.kt`).
- **Wide payload**: `getTargets()` may carry a feed-level `wide` Bundle (a layout per surface) and a `wide`
  Bundle per target (typed detail panel: rows / stats / hourly / steps / note / chart; tile text; pinned;
  tile ids). Parsed leniently (`GlanceWideModel`, `GlanceWideBundles`); anything unknown falls back.
- **Drawing**: on the inner screen only, the existing pager shows the card in front at the hero's size, with
  Origami-drawn detail panels and tiles on Origami's glass (`GlanceWideViews.kt`, `BcSmartspaceView.kt`).
  The cover screen, an old Enhanced Glance, or the setting off: today's card, unchanged.
- **Hosted by Origami**: exported, read-only `GlanceHostProvider` at `dev.dawnofwar911.foldlauncher.glancehost`
  (`call("getHost")`: hosting, wideAllowed, last space) and the broadcast
  `dev.dawnofwar911.origami.action.GLANCE_HOST_CHANGED` to Enhanced Glance, so its settings can hide the
  widget-only size options while Origami hosts (list in the contract, section 3.3).
- **Settings** (inner screen only, one value for both screens: `ScreenOnly`):
  - At a Glance › Enhanced Glance › **Wide layouts on the inner screen** (`glance_wide_inner`, default on =
    follow Enhanced Glance's layout when the Glance is at least 600 dp wide; off = the usual card).
  - At a Glance › **Glance width on the inner screen** (`glance_width`: `normal` one panel, ~400 dp on a Fold;
    `full` across both panels). Top of the first page and every page only; "Move anywhere" is sized with its
    handles (one panel at most, so never wide on a two-panel Fold). Full width keeps the second page's
    Glance rows free (on the cover too, the layout is shared) and draws the Glance in `GlanceOverlay` across
    the pair.
  - **Glance height** now 1, 2 or 3 rows (3: room for the Dashboard, which EG picks from 250 dp tall).
  Shown only while Enhanced Glance is the provider and installed. Logs: `FoldGlance` lines starting `wide:`
  (`wide: none (narrow: 400 dp, wide needs the Glance at least 600 dp wide …)`).
- **Size changes move the home screen out of the way** (`GlanceReflow`, `GlancePlacementMigration`): a page
  with room shifts as a whole; otherwise the items in the way go to a free cell on their page, then the next
  page with room, then new pages. Nothing is deleted or resized; every move is logged (`GlancePlacement`
  `reflow:`); a snackbar offers Undo (`GlanceReflowUndo`, the last reflow's snapshot). A size that can't fit
  (an item no page can take below the Glance) moves nothing: the size stays, the setting goes back, and a
  snackbar says so.

## At a Glance settings across both apps (glance-settings v1)

Full contract: [docs/contracts/glance-settings-v1.md](contracts/glance-settings-v1.md) (Origami
`smartspace/glance/settings/`, constants `GlanceSettingsContract`; origami-core `GlanceSettings` in a core PR,
not tagged). Same split as above: Enhanced Glance decides WHAT, Origami WHERE and HOW BIG, but the settings meet:

- **Origami's Glance & Feed (while it hosts EG)**: Provider, Placement, **Glance size** (one row opening a sheet:
  inner width + height and cover height side by side, tagged "Both screens" / "Inner screen only", Look = plate
  + frosted glass; no differs dots), then **Layout**: "Wide layouts on the inner screen" (tagged, no longer hidden
  while editing the cover) and EG's own layout options drawn natively from EG's schema
  (`<EG>.glancesettings` `getSettings` / `setSetting`, `EgGlanceSettingsClient`). An option that won't fit says
  so ("Needs 3 rows (both screens)", "Showing Card + tiles until then") with **Make Glance bigger**, which
  always asks first and then reflows with Undo. An EG without the provider: a "Layout and cards" link.
- **For EG's settings**: `getHost` adds `settingsVersion` + `hostSettings` (rows, width, placement, plate,
  screens), `getHostSettings`, `OPEN_GLANCE_SETTINGS` ("Change in Origami", opens the size sheet) and
  `REQUEST_GLANCE_SIZE` (Origami confirms; never silent). `GLANCE_HOST_CHANGED` also on size/look changes.
- The plate and frosted glass are now one value for both screens (`ScreenOnly.NOW_SHARED`, on if either
  screen had it on). Origami not the home app: a note on the page (EG uses its own settings then).
- Logs: `FoldGlance` lines starting `settings:`.

## Enhanced Feed (-1 screen)

- **Provider** (`FeedBridge.kt`, `ui/preferences/components/FeedPreference.kt`): upstream's picker
  of `com.android.launcher3.WINDOW_OVERLAY` services. Enhanced Feed is trusted by its release-key
  pin; the others by upstream's signature whitelist. Each listing is logged under `FoldFeed`.
- **Glass keys** (`feed/FeedGlassExtras.kt`, `GlassKeys`): `dev.dawnofwar911.glass.*` (version 1,
  enabled, style standard / liquid, radius, tint, wallpaper capture, dark) in the
  `ILauncherOverlay.windowAttached2` bundle, re-sent when they change. No opacity: the feed's own
  backdrop setting wins.

## Launcher colours (opt-in in the Enhanced apps)

Both apps default to the system palettes. For their "Use launcher's colours" option Origami
publishes its own settings scheme (origami-core `LauncherColors`, v1, from core v0.2.0):

- `LauncherColorsProvider`, exported and read-only at `dev.dawnofwar911.foldlauncher.colors`
  (`${applicationId}.colors`), no permission: theme colours only. `ContentResolver.call(uri,
  "getScheme")` returns `version` = 1, `updatedAt` (ms the scheme last changed, kept across
  restarts), `source` (`system`, `wallpaper`, or `custom` for a custom colour and Origami's own
  default blue) and an ARGB Int at `light.<role>` / `dark.<role>` for each role
  `toComposeColorScheme` sets (dark tertiaryContainer / onTertiaryContainer are left out).
  System is read through the last display context ThemeProvider saw, else the default display.
- On a change of accent, colour style, wallpaper / system palette or theme mode (debounced
  500 ms, sent only when a colour or the source really changed) Origami sends
  `dev.dawnofwar911.origami.action.COLORS_CHANGED` with `updatedAt`, by `setPackage`, to
  `dev.dawnofwar911.enhancedglance` and `dev.dawnofwar911.enhancedfeed`.

## Settings import (finished)

The one-time hand-over of the removed built-in Glance and feed's settings and sign-ins to the
apps (Enhanced Glance `import_settings` over the launcher API, Enhanced Feed's `import_settings`
content provider) ran on Alex's phone in December 2026 and has been removed from Origami; Origami
no longer calls either importer. What it left behind (old Glance keys, encrypted sign-ins and
their Keystore keys, the `fold_feed` store and caches, the old Glance API's `fold_glance_api`
prefs) is deleted once by
`util/LegacyGlanceFeedCleanup.kt` (log tag `OrigamiCleanup`), and a feed provider still saved as
the old built-in feed moves to Enhanced Feed (or the stock default).

## Tests

`fold/tests/test` (`OrigamiLogicTest`, `GlanceWideTest`, CI step "Unit tests") covers Origami's side: the
glance-wide decisions against origami-core's shared fixtures, the
provider fallback and auto-select rules, the EG-only hosting settings (`EgGlanceGatingTest`), the old feed provider id, what the cleanup leaves alone,
and the release-key pins (`EnhancedAppPinsTest`: current OR release-1, never CI). Glance and feed behaviour is tested in Enhanced Glance and Enhanced
Feed, each with its own regression cases.
