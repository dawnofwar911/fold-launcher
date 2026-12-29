# Glance and Feed parity: Origami vs Enhanced Glance / Enhanced Feed

Stage 1 of the shared-core plan: what the three apps share, where each copy lives, and whether
they still behave the same. No code moved to a shared library yet; this list and the golden
fixtures in [`fold/parity/`](../fold/parity/README.md) lock behaviour before anything does.

Compared on 29 Dec 2026 by reading the code side by side (package names, licence headers,
comments and log tags ignored):

| Repo | Branch | Commit |
|---|---|---|
| Origami (`dawnofwar911/origami`) | `main` | `f28c0d7` |
| Enhanced Glance (`dawnofwar911/enhanced-glance`) | `glance-parity` | `c1216d8` |
| Enhanced Feed (`dawnofwar911/enhanced-feed`) | `feed-parity` | `92901cd` |

Paths: Origami `O:` = `lawnchair/src/app/lawnchair/…`; Enhanced Glance `EG:` =
`app/src/main/java/dev/dawnofwar911/enhancedglance/…`; Enhanced Feed `EF:` =
`app/src/main/java/dev/dawnofwar911/enhancedfeed/…`. The commit after a file is the last commit
that touched it.

Status: **same** = same logic (code identical apart from package/comments, or the same rule
written differently); **differs** = a real behaviour difference; **missing** = only one side has
it; **by design** = the difference comes from being a launcher vs a widget app and is meant.

## Glance: notices, timers, ranking

| Behaviour | Origami | Enhanced | Status | Note |
|---|---|---|---|---|
| Wallet pass classifier (boarding pass / ticket / pass; promo, payment and offer filters; promo channels; soft promo words need a pass's details or an ongoing pass) | `O:smartspace/glance/GlanceNotices.kt` (1514705) | `EG:smartspace/glance/GlanceNotices.kt` (a2c10e5) | same | Code identical. Golden fixture `glance_notices.json` (24 classifier cases) passes on both. |
| Flight code from a boarding pass ("BA0031" → "BA 31") | `GlanceNotices.flightCodeIn` | same file | same | In the fixture. |
| Parcel state (out for delivery / delivered / not delivered) and carrier apps | `GlanceNotices.parcelState`, `PARCEL_APPS` (this PR: new `DELIVERED_DONE` rule) | same file | differs until EG follows | Fixture `glance_notices.json` v2. Origami now checks a finished delivery (`was/has been/have been/got delivered`, `delivered [today/yesterday] at 10:42 / 2pm`, `delivered yesterday`, `delivered today` not followed by by/before/between/from/until/after or `?`) after the not-delivered check and before the arriving pattern, so "Delivered today at 10:42" is DELIVERED. "Delivery today" (none), "Arriving today", "Out for delivery", "will be delivered today" and "Delivered today by 6pm" are unchanged. EG must take the same rule and fixture bytes. |
| Wallet pass cards (score 10.2 boarding / 6 other, max cards) | `O:smartspace/provider/WalletPassProvider.kt` (1514705) | `EG:smartspace/provider/WalletPassProvider.kt` (a2c10e5) | same | Only the plumbing differs (notification flow vs widget snapshot). |
| Parcel cards (arriving today, delivered kept 2 h) | `O:smartspace/provider/ParcelProvider.kt` (1514705) | `EG:smartspace/provider/ParcelProvider.kt` (a2c10e5) | same | Origami re-emits on expiry; EG schedules a redraw at the expiry. |
| Timer rules (state, rounding up, most urgent, phone/speaker dedupe within 3 s, score 10.5, ringing grace 10 min) | `O:smartspace/glance/GlanceTimers.kt` (1514705) | `EG:smartspace/glance/GlanceTimers.kt` (a2c10e5) | same | Extra keys `foldGlanceTimerEndsAt` / `foldGlanceTimerFromSpeaker` match. |
| Timer countdown drawing | `O:…/provider/TimerProvider.kt` ticks every second | `EG:…/provider/TimerProvider.kt` + `GlanceTimers.chronometerFormat`, `EXTRA_TITLE_FORMAT` | by design | A widget can't redraw every second, so EG hands the title to a Chronometer. `chronometerFormat` is missing in Origami (not needed there). |
| Front-card ranker (hysteresis margin 0.75; timer / low battery take over at once; front card lifted 0.01) | `O:smartspace/glance/GlanceRanker.kt` (1514705) | `EG:smartspace/glance/GlanceRanker.kt` (7cf7e44) | same | EG adds `frontId` and a constructor seed so the front card survives between widget updates (persisted in prefs). Same picks. |
| Card list after sources (timer dedupe, single-line ranker, setup card first) | `O:smartspace/provider/SmartspaceProvider.kt` (f28c0d7) | `EG:smartspace/provider/SmartspaceProvider.kt` (4632232) | same | EG sorts by score itself when not single-line; Origami leaves that to BcSmartspaceView. Same order. |
| Score span in bold scores ("2–1") | `O:smartspace/glance/GlanceBold.kt` `ScoreSpan` (tnum, weight 720, rounded flex font) | `EG:smartspace/glance/GlanceBold.kt` (bold + RelativeSizeSpan) | by design | RemoteViews can't carry a MetricAffectingSpan with font variations. Same scale. |
| Card cache across restarts | `O:…/GlanceCardCache.kt` (`fold_glance_cards_v1.json`) | `EG:…/GlanceCardCache.kt` (`glance_cards_v1.json`) | same | File name only. |

## Glance: Now Playing, Cast and Home Assistant

| Behaviour | Origami | Enhanced | Status | Note |
|---|---|---|---|---|
| Same-track match (normalize to lowercase letters/digits; artists agree, missing, or one contains the other) | `O:smartspace/glance/NowPlayingMatch.kt` (this PR; was inline in `NowPlayingProvider.phoneMatch` and `GlanceHomeAssistant.sameAsPhone`, f28c0d7) | `EG:smartspace/glance/NowPlayingMatch.kt` (ed7a4bc) | same | This PR pulls Origami's inline rule out into the same pure object EG already has, unchanged, so it can be tested. Fixture `now_playing_match.json`. |
| Phone ↔ house player merge reasons (same track; remote session names the cast app / the device / same package; only device playing) | `O:smartspace/provider/NowPlayingProvider.kt` → `NowPlayingMatch.why` | `EG:smartspace/provider/NowPlayingProvider.kt` → `NowPlayingMatch.why` (c1216d8) | same | 15 golden cases pass on both. |
| One card for the phone's own playback (house card kept when it has Play/Pause, else phone card + "on device"; Cast beats HA for the same device; max 3 house cards) | `NowPlayingProvider` internalTargets (f28c0d7) | `NowPlayingProvider.targets` (c1216d8) | same | EG takes the merged card's tap intent from the session (`phone.intent`); Origami from the phone card's header action. Same value (notification content intent, else session activity). |
| Phone media buttons (Play/Pause follows state; Next only while playing and if the session can skip; no declared actions = can play/pause) | `O:…/provider/MediaListener.java` `canPlayPause`/`canSkipNext`, `NowPlayingProvider.phoneButtons` | `EG:…/glance/PhoneMediaRules.kt` (c1216d8), `MediaListener.kt` | same | Origami's copy is Java on PlaybackState; EG's is pure Kotlin with the same bit values. Not in the fixtures yet (Origami's lives on Android types). |
| Paused card kept 60 s (then not brought back by the same pause) | `MediaListener.java` `PAUSED_KEEP_MS = 60_000` (f28c0d7) | `PhoneMediaRules.PAUSED_KEEP_MS`, `pausedKeep` (c1216d8) | same | |
| Phone media button press | `O:…/glance/PhoneMedia.kt` (session token → transport controls) | `GlanceButton.MediaCall(packageName)` → `NowPlayingProvider.press` | by design | A widget PendingIntent can't carry a session token, so EG finds the controller by package. |
| Tap on the phone card with no intent and no launcher activity | `onClick` Runnable → `playPause()` | `GlanceActionReceiver` CODE_MEDIA_TOGGLE | by design | Same effect. |
| Subtitle fallback when the track has no artist | notification app name, else package label | notification app name only (`sbnAppName`) | differs (minor) | EG skips the package-label fallback. Only shows when a session has no artist and no notification label. |
| Cast receivers: discovery, channel, players, commands | `O:smartspace/glance/GlanceCast.kt` (1514705), `googlehome/*` | `EG:smartspace/glance/GlanceCast.kt` (52e9957), `googlehome/*` | same | Only the prefs plumbing differs. |
| Home Assistant players, coverage by Cast, buttons (`media_play_pause`, `media_next_track`) | `O:smartspace/glance/GlanceHomeAssistant.kt` (1514705) | `EG:smartspace/glance/GlanceHomeAssistant.kt` (ed7a4bc) | same | Prefs plumbing only; both now delegate normalize/sameAsPhone to `NowPlayingMatch`. |
| Cast / HA card text and buttons (device first when merged; Pause/Play/Next rules; score just under phone media) | `NowPlayingProvider.castTarget/houseTarget` | same functions | same | |

## Glance: open API, launcher API, buttons

| Behaviour | Origami | Enhanced | Status | Note |
|---|---|---|---|---|
| Open cards API (GLANCE_POST / GLANCE_REMOVE broadcasts, `.permission.POST_GLANCE`, key check, card fields, expiry) | `O:smartspace/glance/GlanceApi.kt`, `GlancePostReceiver.kt` (1514705) | `EG:…/GlanceApi.kt`, `GlancePostReceiver.kt` (9873f21) | same + EG extra | EG also accepts `dev.dawnofwar911.enhancedglance.action.GLANCE_POST/REMOVE` and a second accepted key (the launcher's host key). Origami's actions (`dev.dawnofwar911.foldlauncher.action.*`) work on both. |
| Card buttons from the API (`actionN_label/url/confirm`, https only, max 2, JSON round trip) | `O:smartspace/glance/GlanceButtons.kt` (f28c0d7) | `EG:…/GlanceButtons.kt` (51cff82) | same | Confirm UI differs by design: Origami shows a dialog; EG's widget opens a confirm activity (`confirmed` flag). Origami also has app buttons (`AppButton`) for cards from the Enhanced Glance app. |
| Launcher API v1 (AIDL `IGlanceProvider` / `IGlanceListener`, action `…enhancedglance.action.GLANCE_PROVIDER`, `READ_GLANCE` permission, API_VERSION 1 meta-data) | `O:smartspace/glance/app/EnhancedGlanceAppClient.kt` (f28c0d7), `lawnchair/aidl/…` | `EG:launcher/GlanceProviderService.kt`, `GlanceBundles.kt` (ed7a4bc), `app/src/main/aidl/…` (5d5f7df) | same | AIDL files identical. Constants match on both sides. |
| Who Origami trusts as Enhanced Glance (launcher API provider) | `O:…/glance/app/EnhancedGlanceAppClient.kt` `discover()` → `isTrustedProvider` (this PR; before, any package exposing the action was used) | `EG:` release key 08:48:D5:3C…16:D7; today's builds are signed with the public `ci.p12` (A5:F4:3E:A9…A1:44) | same | Providers not signed by the release cert, or by the CI cert while `ACCEPT_LEGACY_ENHANCED_GLANCE_CERT = true`, are ignored as if not installed, so the current unrotated EG keeps binding. Debug builds of Origami trust any signer. Logged under `FoldGlance`. |
| Host key handover (`__host__` / `set_host_key`, extras `dev.dawnofwar911.glance.host_key` / `host_name`, host name "Origami") | `EnhancedGlanceAppClient` | `GlanceProviderService`, `HostKeyPolicy`, `GlanceHostTrust` (ed7a4bc) | same | EG trusts Origami by cert SHA-256 of `fold-ci` (C7:77:03…). The trust check uses `hasSigningCertificate`, which follows a v3 rotation lineage, so the key rotation in #34 keeps working; adding the new cert's hash to `HostKeyPolicy.TRUSTED` would make it explicit. |

## Feed

| Behaviour | Origami | Enhanced | Status | Note |
|---|---|---|---|---|
| Feed ranker (recency half-life 14 h, 4-day cut-off, picture bonus, topic/source/publisher weights, hidden cards, coverage bonus, one card per event, entity cap 2 in first 15, no 3 same-topic cards in a row, same-headline dedupe) | `O:feed/FeedRanker.kt` (1514705) | `EF:feed/FeedRanker.kt` (3d9e954) | same | Code identical. Fixture `feed_ranker.json` (4 cases) passes on both. |
| Story clustering (titles/entities, size cap, siblings) | `O:feed/StoryClusterer.kt` (1514705) | `EF:feed/StoryClusterer.kt` (3d9e954) | same | Code identical; covered through the ranker fixture. |
| Feed models, parser, store, learning, images, view memory | `O:feed/FeedModels.kt`, `FeedParser.kt`, `FeedStore.kt`, `FeedLearning.kt`, `FeedImages.kt`, `FeedViewMemory.kt` | `EF:feed/…` same names | same | Identical apart from package. |
| Strip (football, F1, weather) | `O:feed/FeedStrip.kt` (1514705) | `EF:feed/FeedStrip.kt` (3d9e954) | same | Prefs plumbing only. `GlanceF1`, `GlanceFootball`, `GlanceFootballTeams` identical in all three. EF's `GlanceNet` lacks EG's offline mode (EF only fetches online). |
| Header date ticks over at midnight (and on DATE_CHANGED / TIME_SET / TIMEZONE_CHANGED, and when the feed is shown again) | `O:feed/FeedScreen.kt` `rememberWallClock` + `O:feed/FeedClock.kt` (this PR; replaces `rememberToday`) | `EF:ui/WallClock.kt` `rememberWallClock` + `FeedClock.millisUntilNextHour` (646e32f) | same | Both tick just after every full hour (1 s slack), on the clock broadcasts and on each open. |
| Header greeting (morning 5–11, afternoon 12–17, evening) changes on the hour | `FeedHeader` reads the hour from `rememberWallClock`; rule in `FeedClock.greeting` (this PR) | `rememberWallClock` ticks every full hour | same | Fixed in this PR: the hourly tick catches 05:00 / 12:00 / 18:00 while the feed stays open. Unit tested in `OrigamiLogicTest`. |
| Undo snackbar (hide / not interested) dismissed when the feed closes | `FeedScreen`: `LaunchedEffect(panel.shown)` dismisses `currentSnackbarData` (this PR) | `FeedScreen`: `LaunchedEffect(host.shown)` (1e3f4b9) | same | Before this PR Origami's Undo could still be showing the next time the feed opened. |
| Feed palette tint from the host | `rememberFeedPalette(look, dark, opacity)` | `rememberFeedPalette(…, tint)`, `FeedDarkness.resolve` | by design | EF honours the host's `glass.tint` and `glass.dark`; Origami is the host and sends tint 0. |
| Diagnostics / debug report | `O:feed/FeedDiagnostics.kt` (1514705) | `EF:feed/FeedDiagnostics.kt`, `FeedDebugReport.kt` (0350aa2) | by design | EF needs its own report; log tag differs. |

## Overlay protocol and glass keys

| Behaviour | Origami | Enhanced | Status | Note |
|---|---|---|---|---|
| Overlay AIDL (`ILauncherOverlay`, `ILauncherOverlayCallback`, `windowAttached2(Bundle, cb)`) | `lawnchair/aidl/com/google/android/libraries/launcherclient/*.aidl` (72d1569) | `EF:` `app/src/main/aidl/com/google/android/libraries/launcherclient/*.aidl` (e620c65) | same | Identical. Origami binds through `FeedBridge.kt` (action `com.android.launcher3.WINDOW_OVERLAY`). |
| Who Origami trusts as Enhanced Feed (overlay provider) | `O:FeedBridge.kt` `CustomBridgeInfo.isSigned` → `O:util/EnhancedAppIdentity.kt`, pins in `O:util/EnhancedAppPins.kt` (this PR) | `EF:` signs with `feed-release` (51:D5:68:8B…A1:8C) via a v3 lineage from the public `ci.p12` (53:43:1B:B1…99:25) (1e3f4b9) | same | `hasSigningCertificate(…, CERT_INPUT_SHA256)` with the release cert; the retired CI cert (was matched as `Signature.hashCode()` 0xa5fc8e14) is still accepted while `ACCEPT_LEGACY_ENHANCED_FEED_CERT = true` (TODO: turn off one release after EF's rotated build ships). Decisions logged once per package under `FoldFeed`. |
| Glass keys in the attach bundle: `dev.dawnofwar911.glass.version/enabled/style/radius/opacity/tint/wallpaper_capture/dark`, styles `standard`/`liquid`, VERSION 1 | `O:feed/FeedGlassExtras.kt` (1514705) | `EF:overlay/HostGlass.kt` (646e32f) | same | Same names and types (Int/Boolean/String/Float). EF also accepts `liquid_glass`, clamps radius 0–500 and opacity 0–1, and reads tint 0 as "no tint", matching what Origami sends. |

## Real differences found

1. **Feed greeting** (Origami): ~~reads the hour once per recomposition~~ Fixed in this PR with an hourly wall clock matching EF's `WallClock`/`FeedClock`.
2. **Now Playing subtitle fallback** (EG): no package-label fallback when a session has no artist and no notification label. Minor; align when the Now Playing pilot moves to core.
3. **Parcel "Delivered today at 10:42"**: fixed in Origami in this PR (`DELIVERED_DONE`, fixture v2 with 8 new cases). Enhanced Glance still gives ARRIVING_TODAY until it takes the same rule and fixture bytes.
4. **Open API** (EG superset): EG also listens on its own GLANCE_POST/REMOVE actions and accepts the host key. Not a drift, but anything moved to core should keep both.
5. **Host key trust** (EG): pinned to the `fold-ci` cert. Works through the #34 rotation lineage; adding the new cert hash is a one-line follow-up in EG.

Everything else in the lists above is the same logic, or differs only because a widget app and a
launcher draw differently.

## Golden fixtures

`fold/parity/fixtures/*.json` (plain JSON, UTF-8, 2-space indent, trailing newline) hold inputs and
the answers Origami gives today. Origami's runner: `fold/parity/test/app/lawnchair/parity/`.
See [`fold/parity/README.md`](../fold/parity/README.md) for the format and how to run them.
