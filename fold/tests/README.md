# Origami unit tests

JVM unit tests for Origami's own pure logic (JUnit 4; the `test` source set and
`testImplementation libs.junit` are set up in `build.gradle`):

- `OrigamiLogicTest`: the At a Glance provider rules (auto-select Enhanced Glance from Built-in,
  fall back to the built-in cards while Enhanced Glance can't supply them), a feed provider still
  saved as the removed built-in feed, what the one-time cleanup of the old Glance/feed data leaves
  alone, and the Enhanced Feed / Enhanced Glance release-key pins.
- `EgGlanceGatingTest`: Origami's Enhanced Glance hosting settings (placement, Glance height,
  2-row plate) apply only while Enhanced Glance is the Glance source (chosen and usable); with any
  other source the upstream Lawnchair layout is used (pinned, 1 row, no plate) and the stored
  values come back unchanged; a drop while Enhanced Glance is still chosen settles first
  ([docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md)).
- `GlanceReflowTest`: moving the home screen out of the built-in Glance's way when its size changes
  (`GlanceReflow`): a page with room shifts as a whole (down when the Glance grows, up when it
  shrinks); otherwise only the items in the way move, to a free cell, the next page with room or new
  pages, in reading order; nothing is deleted or resized, nothing lands in a Glance row or on another
  item; a size no page can take moves nothing. Also the inner-screen-only settings (`ScreenOnly`:
  one shared value, shown while editing the inner screen, the old inner copy promoted once).
- `ScreenEditStateTest`: which screen Settings edits with separate settings for the cover and the
  inner screen (follows the hinge, a peek at the other screen ends on the next fold or when
  Settings is opened again) and when the Cover / Inner pill's dot is lit
  ([docs/PER_SCREEN_SETTINGS.md](../../docs/PER_SCREEN_SETTINGS.md)).
- `FoldStabilityTest`: the launcher hidden for a per-screen rebuild on a fold is always shown
  again (`RevealGate`: first signal or the 1.5 s timeout, once), the Glass & blur maximum
  opacity cap that is applied live (`GlassOpacity`), and the DIY fine grid leaving the layout
  alone when nothing changed (`FineGridPlan`: no whole-cell rounding without a real grid
  migration, no conversion or backup at the same precision).
- `ReplyCloserTest`: the live wallpaper capture service (Glass & blur, Shizuku) closes each
  frame only on the binder thread that returned it, after its reply is written, so an
  overlapping call (an old and a new glass stream across a fold) never closes a frame still
  waiting to be sent (`ReplyCloser`; the build 278 "HardwareBuffer has been closed" crash).
- `BackupFileNamesTest`: new backups are named `Origami_Backup <date>.origamibackup`, and
  backups made before the rename (`.lawnchairbackup`) are still recognised as restorable.
- `SystemColorSchemeTest`: accent System reads the system palettes with shade = 1000 - 10 x tone
  (the same mapping as Enhanced Glance / Enhanced Feed), and two reads of the same palette are
  equal, so a re-read on resume or a configuration change only redraws when the colours changed.

- `LauncherColorsSchemeTest`: the "Use launcher's colours" getScheme payload (origami-core
  `LauncherColors` v1): `version`, `updatedAt`, `source`, and an ARGB Int at `light.<role>` /
  `dark.<role>` for exactly the roles the settings scheme sets (dark leaves tertiaryContainer /
  onTertiaryContainer out), equal to the colours Origami's settings draw with; the change
  signature moves only when a colour or the source changes.
- `UpdateChannelTest`: the updater's update channel: Stable is the default (and the value for a
  missing or unknown stored choice), which releases are stable (not draft, not pre-release, tag
  `v*`; never `fold-nightly`), Stable picks the highest build, the build number comes from the
  APK name or the release notes, "No stable release yet", and no downgrade (on Stable with a
  newer build installed it is "ahead of the latest stable release"), and a stable release's APK
  name without a commit (`Origami-1.0.0-270.apk`, commit from the release's target).
- `OrigamiVersionTest`: a stable release names itself by its version only ("1.0.0", release
  link, no commit hash), nightlies keep "0.1.0-<sha> (build)", and "Latest build" follows the
  update channel (Stable: newest stable release or `/releases/latest`, Nightly: `fold-nightly`).

- `GlanceWideTest`: glance-wide v1 ([docs/contracts/glance-wide-v1.md](../../docs/contracts/glance-wide-v1.md)),
  driven by origami-core's shared fixtures (`core/fixtures/glance-wide-v1/*.json`, the same files Enhanced Glance
  tests against): which layout the inner screen gets (off, API v1, cover, narrow, no payload, Dashboard too short,
  size mismatch), the tiles for each front card (next, pinned, a card's own tile ids), each detail panel capped to
  the room (rows with a second line, bars, labels, highlight, marker, stats, chips), truncation and wrong types,
  the exact setHostSpace keys, sub-dp jitter is no space change, the geometry never overlaps or leaves the Glance.

```
./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests 'app.lawnchair.origamitests.*'
```

CI runs this before building the APK (`Unit tests` step in `.github/workflows/fold.yml`); a
failure fails the build. The `Unit test summary` step prints the test counts.

Glance and feed logic, and its tests, live in Enhanced Glance and Enhanced Feed. See
[docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md).
