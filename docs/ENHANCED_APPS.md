# Origami ↔ Enhanced Glance / Enhanced Feed: the contract

At a Glance's extended cards and the -1 feed come from two separate apps:
[Enhanced Glance](https://github.com/dawnofwar911/enhanced-glance) (`dev.dawnofwar911.enhancedglance`)
and [Enhanced Feed](https://github.com/dawnofwar911/enhanced-feed) (`dev.dawnofwar911.enhancedfeed`).
Origami is only the host. Everything the three apps share on the wire (AIDL, constants, signing
pins) is in [origami-core](https://github.com/dawnofwar911/origami-core), the `core` submodule
(`core-protocol`), pinned to a tag. Origami has no Glance sources or feed of its own any more
(removed December 2026, decided by Alex on 29 Dec 2026).

## Trust

Origami talks to an Enhanced app only when it is signed by that app's **release key**
(`SigningPins.ENHANCED_GLANCE_CERT_SHA256` / `ENHANCED_FEED_CERT_SHA256`; `util/EnhancedAppPins.kt`,
`util/EnhancedAppIdentity.kt`). On Android 9+ this is `PackageManager.hasSigningCertificate(…,
CERT_INPUT_SHA256)`, which matches an APK v3 rotated build through its lineage; one signer only.
A build signed only with an app's retired public CI key is rejected (the legacy pins are no longer
accepted). On Android 8 the v1/v2 signer is hashed, which on a rotated build is still the retired
key, so the apps aren't trusted there. Debug builds of Origami skip the check for the Glance
provider and the feed picker. Each decision is logged once under `FoldGlance` / `FoldFeed`.

## Enhanced Glance (At a Glance provider)

- **Discovery and binding** (`smartspace/glance/app/EnhancedGlanceAppClient.kt`): a service with
  `LauncherApi.ACTION_GLANCE_PROVIDER`; meta-data `API_VERSION` (Origami needs **launcher API v1**
  or later; later versions only add), `PERMISSION`, `PACKAGE`. Origami holds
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
- **Host key**: `performAction("__host__", "set_host_key", …)` (`HostKey`) hands Origami's old
  Glance API key (kept in `fold_glance_api`, `smartspace/glance/GlanceHostKeyStore.kt`) to the app,
  so automations set up with it keep posting; with no key kept it hands over "" (cleared). Origami
  no longer shows, makes or changes a key.
- **Cards API**: lives in Enhanced Glance (its README and docs). Apps post straight to it
  (`dev.dawnofwar911.enhancedglance.action.GLANCE_POST` / `GLANCE_REMOVE`, package
  `dev.dawnofwar911.enhancedglance`); Home Assistant does this. Origami's old GLANCE_POST relay
  (`dev.dawnofwar911.foldlauncher.action.GLANCE_POST`, the POST_GLANCE permission and the
  "Cards from other apps" settings) was removed on 29 Dec 2026; its "Allow apps to post" and
  trusted-apps settings are deleted once (a key never handed over goes with them).

## Enhanced Feed (-1 screen)

- **Provider** (`FeedBridge.kt`, `ui/preferences/components/FeedPreference.kt`): upstream's picker
  of `com.android.launcher3.WINDOW_OVERLAY` services. Enhanced Feed is trusted by its release-key
  pin; the others by upstream's signature whitelist. Each listing is logged under `FoldFeed`.
- **Glass keys** (`feed/FeedGlassExtras.kt`, `GlassKeys`): `dev.dawnofwar911.glass.*` (version 1,
  enabled, style standard / liquid, radius, tint, wallpaper capture, dark) in the
  `ILauncherOverlay.windowAttached2` bundle, re-sent when they change. No opacity: the feed's own
  backdrop setting wins.

## Settings import (finished)

The one-time hand-over of the removed built-in Glance and feed's settings and sign-ins to the
apps (Enhanced Glance `import_settings` over the launcher API, Enhanced Feed's `import_settings`
content provider) ran on Alex's phone in December 2026 and has been removed from Origami; Origami
no longer calls either importer. What it left behind (old Glance keys, encrypted sign-ins and
their Keystore keys, the `fold_feed` store and caches) is deleted once by
`util/LegacyGlanceFeedCleanup.kt` (log tag `OrigamiCleanup`), and a feed provider still saved as
the old built-in feed moves to Enhanced Feed (or the stock default).

## Tests

`fold/tests/test` (`OrigamiLogicTest`, CI step "Unit tests") covers Origami's side: the
provider fallback and auto-select rules, the old feed provider id, what the cleanup leaves alone,
and the release-key pins. The Glance and feed behaviour itself, and the golden fixtures in
`core/fixtures/`, are tested in Enhanced Glance and Enhanced Feed.
