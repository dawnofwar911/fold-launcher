# Origami

**Origami for foldables.** A foldable-first Android launcher built for the Samsung Galaxy Z Fold:
the cover screen and the inner screen each get a home screen that fits them.

Origami is a fork of [Lawnchair 16](https://github.com/LawnchairLauncher/lawnchair), which is
itself based on Launcher3, Android's own home app.

## What it adds

- **Foldable first.** Made and tested on the Galaxy Z Fold, for both the narrow cover screen and
  the wide inner screen.
- **Per-screen settings.** Optionally keep separate settings for the cover and the inner screen:
  icon sizes, grid, dock, folders, Glance look and more
  ([details](docs/PER_SCREEN_SETTINGS.md)).
- **Enhanced Glance and Enhanced Feed apps.** At a Glance and the -1 screen come from the separate
  [Enhanced Glance](https://github.com/dawnofwar911/enhanced-glance) and
  [Enhanced Feed](https://github.com/dawnofwar911/enhanced-feed) apps (shared logic in
  [origami-core](https://github.com/dawnofwar911/origami-core)). Pick **Enhanced Glance** under
  Settings → At a Glance → At a Glance provider, and **Enhanced Feed** under Settings → Home
  screen → Feed provider. Origami draws their cards in its own Glance (1 or 2 rows, top of the
  first page, a movable widget or every page) and sends its glass look to the feed. Without them,
  At a Glance and the -1 screen work as in Lawnchair (built-in date, weather, battery, Now
  Playing; Google Discover or another feed app). Apps that post cards (Home Assistant,
  Tasker) post them straight to Enhanced Glance. How Origami talks to the two
  apps: [docs/ENHANCED_APPS.md](docs/ENHANCED_APPS.md).
- **DIY Home.** Good Lock "Home Up" style free placement: a fine grid, free canvas and sizes for
  apps, folders and widgets ([details](docs/DIY_GRID.md)).
- Plus folder styles, glass blur, Pixel-style drawer search, widget stacks and importing a home
  screen layout from a file.

## Install

Download the latest APK from the
[**fold-nightly** release](https://github.com/dawnofwar911/origami/releases/tag/fold-nightly)
on your phone and install it. Every change merged into `main` is built and published there, and
each build installs over the previous one. You can also point
[Obtainium](https://github.com/ImranR98/Obtainium) at that release to get updates automatically.

Then set Origami as your home app (Settings → Apps → Default apps → Home app).

**Upgrading from Fold Launcher:** Origami is the same app under a new name. It keeps the package
name `dev.dawnofwar911.foldlauncher`, and its signing key rotates from Fold Launcher's (APK Signature
Scheme v3, see [`fold/signing`](fold/signing/README.md)), so it installs over Fold Launcher in place, with your home screen layout and settings intact. It also installs beside Lawnchair
rather than replacing it.

## Building

CI builds the signed APK on every pull request and push to main (`.github/workflows/fold.yml`),
when the change can reach the app: a docs-only change gets a quick check with no Gradle, and a
tests-only change (`fold/tests`) runs the tests without making an APK or a new fold-nightly
(`.github/scripts/classify_changes.py` lists the only paths that don't build: docs/, *.md,
LICENSE, NOTICE, issue templates and test sources; everything else builds). Release signing is
APK Signature Scheme v3 only, with the private `origami-release-2` key and a proof-of-rotation
lineage (`fold-ci` → `origami-release` → `origami-release-2`), all from GitHub Actions secrets; no
key is in the repo. How and why is in [`fold/signing/README.md`](fold/signing/README.md).
A local Gradle build is debug-signed and won't install over a CI build.

```
./gradlew assembleLawnWithQuickstepFoldRelease
```

The Origami branding (launcher icon and the app name inside Lawnchair's strings) lives in
`fold/res`, which only the fold build uses. Every translated language gets the same names swapped
inside its own translation. After merging upstream Lawnchair or a translation sync, regenerate them
with `python3 fold/tools/generate_locale_overrides.py`.

**Updates:** Settings → About & troubleshooting → Updates → Check for updates installs the newest
build on your **update channel** over the installed one. With Check for updates daily on the same
page (on by default), Origami checks once a day and posts a notification when a new build is out;
tap it to install.

Update channel on that page picks which releases it offers:

- **Stable** (the default, also for installs that never chose): the newest
  [release](https://github.com/dawnofwar911/origami/releases) that is not a draft or a
  pre-release and whose tag starts with `v` (`v1.0.0`, `v1.1.0`, ...). Until the first one is out
  it says "No stable release yet".
- **Nightly**: the rolling `fold-nightly` pre-release, rebuilt on every push to `main`.

Builds are ordered by their **build number**, the CI run number of the Origami build workflow. It
is in the APK's name (`Origami-main-253-1acb462.apk` is build 253 of commit `1acb462`), in the
release notes ("Build 253 from 1acb462") and in About ("0.1.0-1acb462 (253)"). The Android
`versionCode` stays at Lawnchair's fixed value so every build installs over the last one, so it
can't order builds. Nothing older than the installed build is ever offered: on Stable with a newer
nightly installed, Origami says "You're ahead of the latest stable release" and offers nothing
until a stable release with a higher build number is out. Switching channel checks the new one
straight away. Settings → About → Latest build follows the channel too (Stable: the newest stable
release, Nightly: `fold-nightly`).

**Stable releases** are built by [`fold-release.yml`](.github/workflows/fold-release.yml), never by
the nightly workflow. Push a tag `v<major>.<minor>[.<patch>]` (for example `git tag v1.0.0 <commit>`
then `git push origin v1.0.0`), or run "Origami stable release" from the Actions tab with an
existing tag. It builds the tagged commit with `versionName` exactly the tag without `v` (`1.0.0`,
also settable locally with `-PorigamiVersionName=1.0.0` or `ORIGAMI_RELEASE_VERSION=1.0.0`), so
`BuildConfig.IS_STABLE_RELEASE` is true and the app shows just "Version 1.0.0": no commit hash in
About, the update section, the changelog or the debug logs. Its build number is the nightly build
number of the tagged commit, so it orders with the nightlies. It is signed and verified exactly
like the nightly and published as a normal (not pre-release) release with the APK
`Origami-<version>-<build>.apk` (`Origami-1.0.0-270.apk`). Nightlies and pull request builds keep
their build number and commit.

## Credits and licence

Origami is based on [Lawnchair](https://lawnchair.app) by the Lawnchair team and contributors,
and on Launcher3 by The Android Open Source Project. Thank you to both. Lawnchair and Launcher3
are credited in Origami under Settings → About → Credits.

Origami is licensed under the Apache License 2.0, like Lawnchair and Launcher3: see
[LICENSE.txt](LICENSE.txt). Original copyright and licence notices are kept in the source files.
Origami is not affiliated with or endorsed by Lawnchair, Google or Samsung.
