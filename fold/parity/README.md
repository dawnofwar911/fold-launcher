# Parity golden fixtures

Shared test data for the logic Origami, Enhanced Glance and Enhanced Feed each carry a copy of
(see [docs/PARITY.md](../../docs/PARITY.md)). Every app keeps a **byte-identical** copy of
`fixtures/*.json` and checks its own code against them, so a change in one app that alters
behaviour fails until the others (and the fixtures) follow.

| File | Code under test | Sections |
|---|---|---|
| `fixtures/glance_notices.json` | `GlanceNotices` (Origami, Enhanced Glance) | `walletAppName`, `classifyWallet`, `flightCodeIn`, `parcelState` |
| `fixtures/now_playing_match.json` | `NowPlayingMatch` (Origami, Enhanced Glance) | `sameTrack`, `why` |
| `fixtures/feed_ranker.json` | `FeedRanker.rank` with `StoryClusterer` (Origami, Enhanced Feed) | `cases` |

## Format

- Plain JSON, UTF-8, 2-space indent, one trailing newline. No comments, no app-specific types.
- Each section is a list of cases. A case holds its inputs and `expect`, the answer as plain JSON:
  enum names as strings (`"BOARDING_PASS"`), `null` for "none", feed cards as
  `[leadId, otherId, …]`.
- A missing optional input means null / false / empty list.
- `expect` is what Origami answered when the fixture was written (29 Dec 2026, origami `main`
  f28c0d7). The same files were run against Enhanced Glance `glance-parity` c1216d8 and Enhanced
  Feed `feed-parity` 92901cd with no differences.

## Running them

Origami: `fold/parity/test/app/lawnchair/parity/ParityFixtureTest.kt` (JUnit 4; the `test` source
set and `testImplementation libs.junit` are set up in `build.gradle`, with `fixtures/` on the test
classpath):

```
./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests 'app.lawnchair.parity.*'
```

CI runs this before building the APK (`Parity unit tests` step in `.github/workflows/fold.yml`); a
failure fails the build. The `Parity test summary` step prints the test and case counts.

Enhanced Glance / Enhanced Feed: copy `fixtures/*.json` to `app/src/test/resources/`, and copy
`ParityFixtures.kt` + `ParityFixtureTest.kt` with the package and imports renamed
(`app.lawnchair.smartspace.glance` → `dev.dawnofwar911.enhancedglance.smartspace.glance`,
`app.lawnchair.feed` → `dev.dawnofwar911.enhancedfeed.feed`; drop the sections the app doesn't
have). The runner parses JSON with kotlinx-serialization-json, so add
`testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:…")` (no plugin needed). Don't
parse with `org.json` in a JVM unit test: Android's stub returns defaults under
`isReturnDefaultValues = true`, so every case would silently compare empty values.

## Changing a fixture

Change behaviour in all apps together: update the code, regenerate or edit `expect`, and copy the
same bytes to every repo in the same set of PRs. Never edit `expect` just to make one app pass.
