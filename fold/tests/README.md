# Origami unit tests

JVM unit tests for Origami's own pure logic (JUnit 4; the `test` source set and
`testImplementation libs.junit` are set up in `build.gradle`):

- `OrigamiLogicTest`: the At a Glance provider rules (auto-select Enhanced Glance from Built-in,
  fall back to the built-in cards while Enhanced Glance can't supply them), a feed provider still
  saved as the removed built-in feed, what the one-time cleanup of the old Glance/feed data leaves
  alone, and the Enhanced Feed / Enhanced Glance release-key pins.
- `FoldStabilityTest`: the launcher hidden for a per-screen rebuild on a fold is always shown
  again (`RevealGate`: first signal or the 1.5 s timeout, once), the Glass & blur maximum
  opacity cap that is applied live (`GlassOpacity`), and the DIY fine grid leaving the layout
  alone when nothing changed (`FineGridPlan`: no whole-cell rounding without a real grid
  migration, no conversion or backup at the same precision).

```
./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests 'app.lawnchair.origamitests.*'
```

CI runs this before building the APK (`Unit tests` step in `.github/workflows/fold.yml`); a
failure fails the build. The `Unit test summary` step prints the test counts.

Glance and feed logic, and its tests, live in Enhanced Glance and Enhanced Feed. See
[docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md).
