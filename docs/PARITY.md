# Glance and Feed: where the logic lives

**Since this change, the Glance and feed logic lives only in the Enhanced Glance and Enhanced Feed
apps**, with what they share in [origami-core](https://github.com/dawnofwar911/origami-core)
(the `core` submodule: launcher API AIDL, wire constants, signing pins, and the golden fixtures in
`core/fixtures/`). Origami no longer carries a copy, so there is nothing left in Origami to keep in
parity with them.

Decided by Alex on 29 Dec 2026: Enhanced Glance (`dev.dawnofwar911.enhancedglance`) and Enhanced
Feed (`dev.dawnofwar911.enhancedfeed`) are the only extended Glance and feed. Origami's built-in
Glance sources and built-in -1 feed were removed, and At a Glance and the -1 screen fall back to
upstream Lawnchair's stock behaviour.

## What Origami keeps (the host side)

| Part | Where | What it does |
|---|---|---|
| At a Glance provider picker | `ui/preferences/destinations/SmartspacePreferences.kt` `SmartspaceProviderPreference` | Upstream's picker (Built-in, Google, Google Search, Smartspacer, each with its own availability) plus **Enhanced Glance**, enabled while it is installed, signed by a pinned key and speaks launcher API v1+. Upstream's "Lawnchair" option is shown as **Built-in**. |
| Enhanced Glance client (app mode) | `smartspace/glance/app/EnhancedGlanceAppClient.kt`, `EnhancedGlanceAppCards.kt` | Binds the app's `IGlanceProvider` (AIDL from origami-core) while home is in view and draws its cards, in its order, in Origami's Glance view. Host key handover (`__host__` / `set_host_key`). Trust: `EnhancedAppIdentity` + `EnhancedAppPins`. |
| Fallback | `smartspace/provider/SmartspaceProvider.kt` | While Enhanced Glance is chosen but has no cards to give (not installed, untrusted, too old, not allowed, failed, silent) the stock sources are drawn: upstream's `SmartspaceWidgetReader` (date and Google weather), `BatteryStatusProvider`, `TorchProvider`, `NowPlayingProvider`, `OnboardingProvider`, unchanged from Lawnchair 16-dev. The picker's summary says "Enhanced Glance (unavailable, showing Built-in)". The choice is kept, so the app's cards come back by themselves. |
| Glance drawing (host layout) | `smartspace/BcSmartspace*.kt`, `smartspace/glance/GlanceBold*.kt`, `GlanceButtons.kt`, `GlanceSubtitleRow.kt`, `GlanceRollingDigits.kt`, `GlanceCrestContrast.kt`, `GlancePlacement*.kt`, `GlanceOverlay.kt`, `GlanceWidget.kt` | 1 or 2 rows, the bold 2-row layout and its background plate, card buttons, pager pips; placement on the first page, as a widget or on every page. Used for both Enhanced Glance's cards and the stock cards. |
| Open cards API (compatibility) | `smartspace/glance/GlanceApi.kt`, `GlancePostReceiver.kt`, `ui/preferences/destinations/GlanceApiPreferences.kt` | Broadcasts sent to Origami (`dev.dawnofwar911.foldlauncher.action.GLANCE_POST/REMOVE`) are checked as before and forwarded unchanged to Enhanced Glance with Origami's key (its host key there). Origami no longer shows posted cards itself. |
| Feed provider | `FeedBridge.kt`, `ui/preferences/components/FeedPreference.kt`, `com/google/android/libraries/launcherclient/*` | Upstream's picker: any app with a `com.android.launcher3.WINDOW_OVERLAY` service that passes the trust check: Enhanced Feed by certificate pin (release key, retired CI key while `ACCEPT_LEGACY_ENHANCED_FEED_CERT`), the others by upstream's whitelist (Google, Neo Feed, HomeFeeder, AIDL Bridge, Smartspacer…). Each listing is logged under `FoldFeed`. |
| Glass keys and overlay | `feed/FeedGlassExtras.kt`, `feed/FeedStore.kt`, `nexuslauncher/OverlayCallbackImpl.kt` | `dev.dawnofwar911.glass.*` in the overlay attach bundle (style, radius, opacity, tint, wallpaper capture, dark), re-sent on change. `FeedStore` keeps only the backdrop opacity (Settings → Home screen → Feed backdrop opacity). |
| Migration | `feed/FeedMigration.kt` + `FeedProviderMigration.kt`, `EnhancedGlanceAppClient.maybeAutoSelect` + `GlanceSourceMigration.kt` | See below. |

Origami's unit tests (`fold/parity/test`, CI step "Parity unit tests") now cover only this host
logic: the provider fallback and auto-select rules, the feed provider migration and the signing
pins (`OrigamiLogicTest`).

## Moved out of Origami

All of these now exist only in Enhanced Glance / Enhanced Feed (checked against Enhanced Glance
`main` fff6163 and Enhanced Feed `main` 5d56c61 on 29 Dec 2026; every one has its counterpart
there):

- **Glance sources:** calendar countdowns, leave-by, rain soon, flights, Wallet passes, parcels
  (with the "Delivered today at 10:42" rule), next alarm and its app filter, phone timers, Google
  Home speaker timers, earbud battery, F1, football and tracked teams, Octopus Energy, birthdays,
  Met Office warnings, cards posted by other apps, house-wide Now Playing (Google Cast, Home
  Assistant) and the phone's own Now Playing buttons.
- **Glance engine:** front-card ranker ("Most important first"), timer dedupe, card cache / cold
  start, preview cards, notice classifier, `NowPlayingMatch`.
- **Feed:** the -1 screen itself (`FeedScreen`, header and greeting, wall clock, Undo), ranker and
  story clustering, sources and topics, learning, images, strip (scores, F1, weather), view
  memory, diagnostics.
- **Golden fixtures** (`glance_notices.json`, `now_playing_match.json`, `feed_ranker.json`): in
  `core/fixtures/` and the Enhanced apps' tests.

## Migration of saved settings

- **Feed provider.** `pref_feedProvider` set to the built-in feed (`dev.dawnofwar911.foldlauncher.feed`),
  or blank on Origami (which meant the built-in feed), becomes Enhanced Feed when it is installed
  and trusted. Otherwise the old id is cleared to blank, upstream's default, and a blank stays blank.
  Any other provider is left alone. Runs in the launcher's `onCreate` before the overlay client
  reads it; the blank case is handled once. The built-in feed's own saved data (stories, strip and
  image caches, sources, weights, hidden stories) is deleted once; its backdrop opacity is kept.
  Logged under `FoldFeed`.
- **At a Glance provider.** "Built-in" (stored `lawnchair`, which was Origami's own Glance) becomes
  Enhanced Glance once, the first time a usable Enhanced Glance is seen with home in view (keyed
  apart from the earlier auto-select, so people who had gone back to the old built-in Glance are
  moved too). Google, Google Search, Smartspacer and an existing Enhanced Glance choice stay. A
  stored Enhanced Glance choice is never reset when the app goes away: the stock cards are drawn
  until it is back.
- **Old keys.** The removed sources' DataStore keys (house Now Playing, calendar, timers, flights,
  Wallet, parcels, alarm, earbuds, app cards, F1, football, Octopus, birthdays, Met Office, rain,
  leave-by, `smartspace_single_line`) are no longer read; unknown keys are ignored, so old saved
  data and old backups restore without errors.

## What the Enhanced apps need before this ships

1. **Enhanced Glance: accept forwarded posts without a second switch.** Its open receiver only
   takes posts while its own "Allow apps to post" is on (default off) and "Use the launcher's key"
   is on (default on). Posts forwarded by Origami with its host key are dropped until the user
   turns on "Allow apps to post" in Enhanced Glance. Suggested: accept the host key while a trusted
   launcher handed it over, whatever the app's own switch.
2. **Now Playing subtitle fallback** (minor, Enhanced Glance): no package-label fallback when a
   session has no artist and no notification label. Origami used the app's label there.
3. **Host key trust** (Enhanced Glance `HostKeyPolicy`): pinned to Origami's retired `fold-ci`
   certificate and works through the v3 rotation lineage; adding the `origami-release`
   certificate's hash makes it explicit.

Everything else Origami's built-in Glance and feed did is already in the Enhanced apps.
