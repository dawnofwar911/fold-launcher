# Origami

**Origami for foldables.** A foldable-first Android launcher built for the Samsung Galaxy Z Fold:
the cover screen and the inner screen each get a home screen that fits them, with the things you
check most built in.

Origami is a fork of [Lawnchair 16](https://github.com/LawnchairLauncher/lawnchair), which is
itself based on Launcher3, Android's own home app.

## What it adds

- **Foldable first.** Made and tested on the Galaxy Z Fold, for both the narrow cover screen and
  the wide inner screen.
- **Per-screen settings.** Optionally keep separate settings for the cover and the inner screen:
  icon sizes, grid, dock, folders, Glance look and more
  ([details](docs/PER_SCREEN_SETTINGS.md)).
- **Enhanced Glance.** A richer At a Glance: calendar countdowns and leave-by times, rain soon,
  flights, parcels, Wallet passes, alarms, timers (including Google Home speakers), earbud battery,
  F1 and football, Met Office warnings, house-wide Now Playing, and cards posted by other apps
  ([cards API](docs/GLANCE_API.md), [house Now Playing](docs/HOUSE_NOW_PLAYING.md)).
- **Enhanced Feed.** A built-in -1 screen feed: your topics and sources, stories that learn from
  "more like this" and "less like this", with no Google app needed.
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

CI builds the signed APK on every pull request (`.github/workflows/fold.yml`). Release signing uses
key rotation: v1/v2 with the retired `fold-ci` key, v3 with the private `origami-release` key and a
proof-of-rotation lineage; how and why is in [`fold/signing/README.md`](fold/signing/README.md).
A local Gradle build is signed with `fold-ci` only and won't install over a CI build.

```
./gradlew assembleLawnWithQuickstepFoldRelease
```

The Origami branding (launcher icon and the app name inside Lawnchair's strings) lives in
`fold/res`, which only the fold build uses. Every translated language gets the same names swapped
inside its own translation. After merging upstream Lawnchair or a translation sync, regenerate them
with `python3 fold/tools/generate_locale_overrides.py`.

**Updates:** Settings → About → Check for updates installs the newest `fold-nightly` build over the
installed one. With Settings → General → Check for updates automatically (on by default), Origami
checks once a day and posts a notification when a new build is out; tap it to install.

## Credits and licence

Origami is based on [Lawnchair](https://lawnchair.app) by the Lawnchair team and contributors,
and on Launcher3 by The Android Open Source Project. Thank you to both. Lawnchair and Launcher3
are credited in Origami under Settings → About → Credits.

Origami is licensed under the Apache License 2.0, like Lawnchair and Launcher3: see
[LICENSE.txt](LICENSE.txt). Original copyright and licence notices are kept in the source files.
Origami is not affiliated with or endorsed by Lawnchair, Google or Samsung.
