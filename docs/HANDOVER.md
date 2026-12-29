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
copy of something only when **this run** sent it and the app reported it as `applied` or
`unchanged` (`HandoverMapping.deletableAfter`); an earlier run's success never lets a later run delete
(a restored backup is handed over again first):

- A Glance setting only Enhanced Glance uses now: sent and confirmed by Enhanced Glance. Settings
  Origami still uses for its stock Glance (date, time, battery, torch, Now Playing, bold plate) and
  the GLANCE_POST key and switches (the relay uses them) are never deleted.
- A credential store (no-backup file and its Keystore key): readable here and every credential it
  sent confirmed. One that decrypts to nothing goes once Enhanced Glance imported; one Origami
  couldn't decrypt, or half a Google Home sign-in, is kept.
- The old Glance card and network caches and posted cards: Enhanced Glance imported in this run.
- The `fold_feed` store and the feed caches: Enhanced Feed imported in this run, the store sent was
  **not empty**, every key sent was confirmed (`known_defaults` travels with `sources` and only must
  not be refused) and no stored value was left unsent. An import of only the glass settings never
  deletes the feed store.
- The followed football teams: confirmed by both apps in the same run.
- Anything reported `kept` (the app kept a different value of its own), `invalid`, `unknown`, or not
  reported at all stays in Origami, and isn't retried automatically.

Enhanced Glance's report comes back through a `ResultReceiver` in the options Bundle. It must be a
plain `android.os.ResultReceiver` (Origami passes its receiver through a Parcel round trip): a
Parcelable in a Bundle is written with its class name, and Enhanced Glance can't load an Origami
subclass, so it couldn't read the receiver and its report never arrived ("no report", builds before
this fix). The call and the report each time out (20 s / 15 s), and the status says why a hand-over
didn't go through: refused (untrusted launcher), too old, timeout, no report or call failed.

When an app isn't installed, isn't trusted, is too old or Origami isn't allowed to read Enhanced
Glance yet, nothing is deleted; it is tried again on every launch, when the app is installed or
updated, and when Origami connects to Enhanced Glance. Settings → At a Glance shows where each
hand-over stands until both are done; Settings → About → Debug has "Hand over settings again" and
the last result. A restored old backup is handed over again on the next launch.

The -1 page moves to Enhanced Feed at once when it is installed, else the first time it is
(unless you choose another provider meanwhile). Origami no longer sends a backdrop opacity, so
Enhanced Feed's own setting wins.
