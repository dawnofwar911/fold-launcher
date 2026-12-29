# Origami unit tests

JVM unit tests for Origami's own pure logic (JUnit 4; the `test` source set and
`testImplementation libs.junit` are set up in `build.gradle`):

- `OrigamiLogicTest`: the At a Glance provider rules (auto-select Enhanced Glance from Built-in,
  fall back to the built-in cards while Enhanced Glance can't supply them), a feed provider still
  saved as the removed built-in feed, what the one-time cleanup of the old Glance/feed data leaves
  alone, and the Enhanced Feed / Enhanced Glance release-key pins.

```
./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests 'app.lawnchair.parity.*'
```

CI runs this before building the APK (`Parity unit tests` step in `.github/workflows/fold.yml`); a
failure fails the build. The `Parity test summary` step prints the test counts.

The shared Glance and feed golden fixtures (`glance_notices.json`, `now_playing_match.json`,
`feed_ranker.json`) moved out of Origami with the logic they test: they live in
[origami-core](https://github.com/dawnofwar911/origami-core) (`core/fixtures/` here) and are
checked by Enhanced Glance and Enhanced Feed. See [docs/ENHANCED_APPS.md](../../docs/ENHANCED_APPS.md).
