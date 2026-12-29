# Moving from the built-in Glance and feed to Enhanced Glance / Enhanced Feed

Origami no longer has its own Glance sources or -1 feed. On the first launch of a build without
them, Origami hands everything over to the Enhanced apps so nothing has to be entered again
(`app.lawnchair.handover`, log tag `FoldHandover`). Each app is handled on its own, with
`overwrite = false`: what you already set in the app is kept.

| To | How | What |
| --- | --- | --- |
| Enhanced Glance | `performActionWithOptions("__host__", "import_settings", …)` over the launcher API (needs Origami's READ_GLANCE permission), enhanced-glance `docs/LAUNCHER_API.md` §12 | Every Glance setting Origami ever wrote (41 keys: sources, football teams, Home Assistant / Cast filters, Octopus thresholds, warnings region, Leave by, alarm app, date/time, bold plate), the decrypted Octopus key + account, Home Assistant URL + token, Google Home sign-in, and the GLANCE_POST "allow apps to post" switch + trusted packages |
| Enhanced Feed | `contentResolver.call(content://dev.dawnofwar911.enhancedfeed.import, "import_settings", …)`, enhanced-feed `docs/LAUNCHER_INTEGRATION.md` §6 | The built-in feed's `fold_feed` store (sources, known defaults, learning weights, hidden and liked stories, strip switches, backdrop opacity), the glass settings and the followed teams |

Only an app signed by its pinned key gets anything (also in debug builds). Origami deletes its own
copy of an app's data only after that app answered "imported":

- Enhanced Glance imported: the Glance settings only it uses now, the three credential stores
  (no-backup files and their Keystore keys), the old card and network caches and the posted cards.
  Settings Origami still uses for its stock Glance (date, time, battery, torch, Now Playing, bold
  plate) and the GLANCE_POST key and switches (the relay uses them) stay.
- Enhanced Feed imported: the whole `fold_feed` store and the feed caches.
- Both imported: the followed football teams.
- Anything an app reported as `invalid`, and a credential Origami couldn't decrypt, is kept.

When an app isn't installed, isn't trusted, is too old or Origami isn't allowed to read Enhanced
Glance yet, nothing is deleted; it is tried again on every launch, when the app is installed or
updated, and when Origami connects to Enhanced Glance. Settings → At a Glance shows where each
hand-over stands until both are done; Settings → About → Debug has "Hand over settings again" and
the last result. A restored old backup is handed over again on the next launch.

The -1 page moves to Enhanced Feed at once when it is installed, else the first time it is
(unless you choose another provider meanwhile). Origami no longer sends a backdrop opacity, so
Enhanced Feed's own setting wins.
