# glance-wide v1: At a Glance full width on a wide screen

Contract between **Origami** (the launcher, host) and **Enhanced Glance** (`dev.dawnofwar911.enhancedglance`, the
card provider) for drawing At a Glance across the whole home screen width on an unfolded Fold's inner screen
(or any screen ≥ 600 dp wide). Constants: origami-core **v0.3.0** (`GlanceWide`, `GlanceHost`, `LauncherApi.VERSION = 2`,
AIDL method 9). Fixtures: origami-core `fixtures/glance-wide-v1/*.json`.

Status: v1, 30 Dec 2026. Additive to launcher API v1 (`docs/LAUNCHER_API.md` in enhanced-glance); nothing in v1 changes.

## 0. Who decides what (agreed by Alex, 30 Dec 2026 22:54)

| Enhanced Glance decides **WHAT** | Origami decides **WHERE and HOW BIG** |
| --- | --- |
| which cards, their order, the front card | placement (top of page, widget, every page) |
| the wide layout: A Wide card / B Card + tiles / C Dashboard | width and height of the Glance, rows it spans (1 or 2) |
| tiles: next cards or pinned first, or an explicit list per card | folded vs unfolded, which screen is active |
| each card's detail panel and chart | whether it may draw wide at all ("Wide layouts on the inner screen") |

So Origami **tells** Enhanced Glance the space it has (section 2), Enhanced Glance **answers** with what to show
in that space (section 4), and Origami draws it with its own views, glass and colours (section 5). Size and row
options live **only in Origami** while Origami hosts; Enhanced Glance keeps its size options for its own standalone
widget and hides them while hosted (section 3.3).

## 1. Approach: structured data, not RemoteViews

**Chosen: Enhanced Glance sends plain typed data (Bundles of rows / figures / chart series); Origami renders.**
Rejected: Enhanced Glance renders the wide panels as RemoteViews that Origami hosts.

| | Structured data (chosen) | RemoteViews hosted by Origami |
| --- | --- | --- |
| Glass & blur | the tiles and boxed figures use Origami's `GlassDrawable` home-backdrop glass (`BlurTokens.GlanceWideTileBackground`, Widgets switch) | a RemoteViews tree can't use Origami's glass; it would draw EG's own plate, a second look on the same screen |
| Typography & colours | Origami's text colour over the wallpaper, its double-shadow text and fonts (`DoubleShadowTextView`, FontManager), the system accent like the rest of the Glance | RemoteViews only resolve the provider's resources; no Origami fonts, no `LauncherColorsProvider` scheme without EG re-rendering on every theme change |
| Animation | the existing pager (swipe, shared-axis drift, rolling digits, Pixel hand-off) keeps working; panels change with the card in front | RemoteViews re-inflate on every update: no shared transitions, ticking only via Chronometer/TextClock |
| Fold continuity | Origami keeps the card in front across the fold (process-wide memory) and re-lays out instantly from the size it measured; no IPC on unfold | a new sized RemoteViews per screen; tiles can't follow paging (EG's own README: "the app is never told where a StackView stopped") |
| Size limits | one wide payload, a few KB (limits in 4.4; ≤ 64 KB) | every update carries all sized trees × 8 page slots; bitmaps count against the binder's ~1 MB and the widget bitmap cap |
| Samsung / One UI | nothing special: plain views in Origami's process | AppWidgetHost inflation on the main thread during the unfold animation, the frame drops Alex already chased in builds 273-281 |
| Cost | two renderers (EG widget, Origami); kept in step by the typed contract + shared fixtures | one renderer |

EG's wide widget code already builds exactly this data (`widget/wide/GlanceWide.Detail`: Rows, Stats, Hourly,
Steps, Note, Chart), so the wire format below is a 1:1 Bundle encoding of it. No free HTML, no layout, no bitmaps
(except an optional `Icon` per forecast hour).

## 2. Host space (Origami → Enhanced Glance)

### 2.1 Call

`IGlanceProvider.setHostSpace(in Bundle space)`, transaction **code 9**, launcher API **v2**. Origami calls it only
when `getVersion() >= 2` (an older binder doesn't know code 9):

1. on connect, after `registerListener`, **before** the first `getTargets()`;
2. whenever the space changes, debounced 250 ms (fold / unfold, resize, Origami's Glance height or placement, font
   scale). Sizes are compared to the whole dp, so sub-pixel jitter is no change.

Enhanced Glance stores the last space per host package, re-renders if its wide payload would change, bumps
`generation` and calls `onTargetsChanged`. It must not block; do the work on its own thread.

### 2.2 Keys (`GlanceWide.KEY_*`)

| Key | Type | Meaning |
| --- | --- | --- |
| `version` | int | `1` |
| `host` | String | the launcher's package (`dev.dawnofwar911.foldlauncher`) |
| `hosting` | boolean | Origami draws this app's cards (provider = Enhanced Glance and At a Glance on) |
| `wideAllowed` | boolean | Origami's "Wide layouts on the inner screen" is on (one value, inner screen only). `false`: Origami never draws wide; EG may skip the wide payload |
| `spaceGeneration` | long | bumped on every change; EG echoes it in its wide payload |
| `surfaces` | ArrayList&lt;Bundle&gt; | ≤ 3, one per screen Origami has seen (inner, cover); exactly one `active` while home is visible |

Surface Bundle:

| Key | Type | Meaning |
| --- | --- | --- |
| `surface` | String | `inner` (smallestScreenWidthDp ≥ 600), `cover`, or `main` (a phone or tablet that doesn't fold; Origami sends `inner`/`cover` today) |
| `active` | boolean | on screen now |
| `widthDp`, `heightDp` | float | the Glance's drawable area in dp: between the first and the last icon column's icon edges, inside vertical padding |
| `rows`, `columns` | int | grid rows the Glance spans (Origami's height setting: 1 or 2) and the grid's columns |
| `cellWidthDp`, `cellHeightDp` | float | one grid cell |
| `densityDpi` | int | display density |
| `fontScale` | float | system font scale |
| `posture` | String | `unfolded` / `folded` / `unknown` |
| `displayId` | int | informational |

Example (`fixtures/glance-wide-v1/host-space.json`):

```json
{ "version": 1, "host": "dev.dawnofwar911.foldlauncher", "hosting": true, "wideAllowed": true, "spaceGeneration": 7,
  "surfaces": [
    { "surface": "inner", "active": true,  "widthDp": 828.0, "heightDp": 236.0, "rows": 2, "columns": 6, "cellWidthDp": 138.0,
      "cellHeightDp": 118.0, "densityDpi": 420, "fontScale": 1.0, "posture": "unfolded", "displayId": 0 },
    { "surface": "cover", "active": false, "widthDp": 380.0, "heightDp": 96.0, "rows": 1, "columns": 4, "cellWidthDp": 95.0,
      "cellHeightDp": 96.0, "densityDpi": 420, "fontScale": 1.0, "posture": "folded", "displayId": 1 } ] }
```

## 3. "Hosted by Origami" signal

Enhanced Glance's settings run while Origami isn't bound, so the binder alone can't tell them. Three signals:

### 3.1 Provider call (authoritative, any time)

`ContentResolver.call(Uri.parse("content://dev.dawnofwar911.foldlauncher.glancehost"), "getHost", null, null)`
(`GlanceHost.AUTHORITY`, `METHOD_GET_HOST`). Exported, read-only, **no permission** (no personal data). Reply:

| Key | Type | |
| --- | --- | --- |
| `version` | int | `GlanceHost.VERSION` = 1 |
| `contract` | String | `glance-wide` |
| `contractVersion` | int | `1` |
| `hosting` | boolean | as in 2.2 |
| `wideAllowed` | boolean | as in 2.2 |
| `updatedAt` | long | epoch ms of the last change |
| `surfaces` | ArrayList&lt;Bundle&gt; | the last space (2.2 surface Bundles); empty until home has drawn since Origami started |

On a cold process the reply is built from Origami's settings (hosting / wideAllowed) with no surfaces yet.
Example: `fixtures/glance-wide-v1/host-info.json`. EG needs `<queries><package android:name="dev.dawnofwar911.foldlauncher" /></queries>`
(Android 11+ package visibility) to reach the provider.

### 3.2 Change broadcast and binder flag

- `dev.dawnofwar911.origami.action.GLANCE_HOST_CHANGED` (`GlanceHost.ACTION_HOST_CHANGED`), explicit to
  `dev.dawnofwar911.enhancedglance` (`setPackage`), extra `updatedAt`, debounced 1 s, on any change of hosting,
  wideAllowed or the space. Re-read `getHost` on it (and on every settings resume).
- `setHostSpace.hosting` while bound.

**EG rule:** hosted = Origami is the default home app (`resolveActivity(ACTION_MAIN + CATEGORY_HOME)`) **and**
`getHost` answers `version == 1` with `hosting == true`. No answer, another version, or Origami not home: not hosted.
The stored preferences never change; only what is shown.

### 3.3 Enhanced Glance options to hide while hosted

These only size or style EG's own standalone widget; while Origami hosts, Origami owns them (its Glance height,
placement, glass, paging). Hide them while hosted **and no Enhanced Glance widget is placed**
(`AppWidgetManager.getAppWidgetIds` for `GlanceWidgetProvider` is empty). If a widget is placed too, keep them but
group them under "Enhanced Glance widget" with the note "Only for the Enhanced Glance widget; Origami's At a Glance
uses Origami's settings".

| EG setting (Appearance) | Pref key | Why |
| --- | --- | --- |
| Widget › Height (placed widgets' 1-row / 2-row status, Add) | (status row, `SettingsStatus.height`) | Origami's Glance height (1 or 2 rows) |
| Widget › Plate | `pref_foldGlanceBoldPlate` | Origami's own "Glance background plate" and glass |
| Widget › Plate opacity | `glance_plate_opacity` | as above |
| Widget › Text colour | `glance_text_color` | Origami draws in its workspace text colour |
| Moving between cards › Paging (Taps / Stack swipe) | `glance_widget_paging` | Origami pages with its own pager (swipe, tap the dots) |
| Moving between cards › Rotate automatically | `glance_auto_rotate` | Origami doesn't auto-rotate |
| Moving between cards › Rotate interval | `glance_rotate_seconds` | as above |
| Wide screens › Tile plates | `glance_wide_plate` | Origami draws the tiles' backdrop itself, from its own per-screen Background plate / Frosted glass (since 1 Jan 2027: frosted only with Frosted glass on) |
| Health check: "No widget placed" problem | (status) | not a problem while hosted: Origami shows the cards |

**Keep** (they decide WHAT): Wide screens › Wide layout (`glance_wide_layout`), Tiles show (`glance_wide_tiles`),
Pinned cards (`glance_wide_pinned`), every card / source setting, Header › Date & time, units, colours.

## 4. Wide payload (Enhanced Glance → Origami, in `getTargets()`)

Sent only once a host has called `setHostSpace` with `wideAllowed = true` and an `inner` (or `main`) surface at
least 600 dp wide. `getTargets()`'s top-level `version` becomes `2` when it may carry `wide`. A host ignores
unknown keys; keys are never repurposed or removed.

### 4.1 Feed level: `wide` Bundle

| Key | Type | |
| --- | --- | --- |
| `version` | int | `1` |
| `spaceGeneration` | long | the host space it was built for |
| `layouts` | ArrayList&lt;Bundle&gt; | ≤ 3; one per surface EG wants wide. **A surface without one is drawn as today's card** |

Layout Bundle:

| Key | Type | |
| --- | --- | --- |
| `surface` | String | `inner` / `main` |
| `layout` | String | `card` (A), `tiles` (B), `dashboard` (C). Unknown: host draws `tiles` if `tileCount > 0`, else `card` |
| `forWidthDp`, `forHeightDp` | float | the space it was built for |
| `tileCount` | int | 0..4 (A 0, B 3, C 4). Host clamps: B 1..3, C 1..4; absent: 3 / 4 |
| `tileMode` | String | `next` (default) or `pinned` |
| `heroShare` | float | B: the hero's share of the width (default 0.6); C: of the height (default 0.625). Clamped 0.4..0.8 |
| `room` | Bundle | optional: the most the hero's panel shows. int `rows`, `stats`, `hours`, `chips`, `bars`, `chartStats`. Absent: A/C full `5/4/7/3/48/2`, B compact `4/3/4/2/24/0` (EG's `ROOM_FULL` / `ROOM_COMPACT`) |

EG decides the layout from the space with its own `GlanceWide.kindFor` (width ≥ 600 dp; Dashboard from 250 dp tall).

### 4.2 Target level: `wide` Bundle on each target

| Key | Type | |
| --- | --- | --- |
| `detail` | Bundle | the detail panel (4.3). Absent / unknown type: no panel, the card fills the hero |
| `pinned` | boolean | this card's source is pinned (`tileMode = pinned` puts pinned cards first) |
| `tileTitle`, `tileSubtitle` | CharSequence | the tile's two lines. Default: the header action's title / subtitle; an empty date-card title becomes the date ("Tue 12 Jan") |
| `tileIds` | ArrayList&lt;String&gt; | ≤ 8 target ids the tiles show while this card is in front, in order. Wins over `tileMode`; unknown ids and the front card are skipped, the usual order fills the rest |
| `panel` | String | informational: `agenda`, `f1_standings`, `timers`, `tasks`, `travel`, `hourly`, `energy_prices`… |

### 4.3 Detail panel Bundle

`type` (String) and `caption` (CharSequence, optional) plus:

| `type` | Keys | Origami draws |
| --- | --- | --- |
| `rows` | `rows`: ArrayList&lt;Bundle&gt; (row below) | a list: stripe, lead, title / sub, trailing or a ticking countdown, checkbox, level bar. Agenda, timers, tasks, standings, birthdays |
| `stats` | `stats`: ArrayList&lt;Bundle&gt; (stat), `chips`: ArrayList&lt;String&gt;, `boxed`: boolean | side-by-side figures (boxed = on glass boxes) and pills. Travel, leave by, flight, football, countdowns, devices |
| `hourly` | `hours`: ArrayList&lt;Bundle&gt; (hour) | the next hours (needs ≥ 2) |
| `steps` | `steps`: ArrayList&lt;String&gt;, `current`: int | a progress strip (parcel), needs ≥ 2 |
| `note` | `title`, `body`: CharSequence, `chips`: ArrayList&lt;String&gt; | a few lines (warning, posted card) |
| `chart` | `chart`: Bundle (chart), `stats`: ArrayList&lt;Bundle&gt; | a chart drawn on Origami's canvas, figures above it (or beside a ring) |

Row: `title` CharSequence (required), `sub`, `lead`, `trailing` CharSequence; `stripe` int ARGB; `accent`,
`trailingAccent`, `check` boolean; `endsAt` long epoch ms (trailing countdown ticks to it); `fraction` float 0..1.

Stat: `value` CharSequence (required), `label`, `sub` CharSequence, `accent` boolean.

Hour: `label`, `temp` CharSequence (required), `icon` android.graphics.drawable.Icon (optional, resource icons in
EG's package; weather icons are in colour, drawn untinted), `iconName` String (optional symbolic fallback:
`clear_day`, `clear_night`, `partly_cloudy`, `cloudy`, `fog`, `drizzle`, `rain`, `heavy_rain`, `snow`, `sleet`,
`thunder`, `wind`), `extra` CharSequence, `now` boolean.

Chart: `kind` String (`level_bars` prices / carbon coloured by `low` / `high`, `bars` rain, `scale` UV, `arc`
golden hour: values = [golden-hour start, now] as fractions of sunrise→sunset, `ring` battery: values[0] = percent),
`values` float[] (`putFloatArray`), `labelIndices` int[] + `labelTexts` ArrayList&lt;String&gt; (parallel, evenly spaced
from 0), `highlightFrom` / `highlightTo` int (inclusive bar range), `marker` int (now), `low`, `high`, `min`
(default 0), `max` float. Colours are tones, never sent: Origami picks them for light or dark text.

### 4.4 Limits (the host truncates, never rejects a card)

| | Max |
| --- | --- |
| surfaces / layouts | 3 |
| tiles | 4 (`tileIds` 8) |
| rows | 8 (then the room: rows with a `sub` ≤ 3) |
| stats | 4 · chips 4 · hours 12 · steps 6 |
| chart values | 48 · labels 12 |
| any text | 80 characters (longer: cut to 79 + "…") |
| whole wide payload, marshalled | 64 KB (aim for a few KB) |

Numbers may arrive as any numeric type (int / long / float / double): hosts read them as numbers. A wrong type
(e.g. a String where an int belongs) reads as absent. Out-of-range chart indices are dropped.

### 4.5 Example (one target, layout B)

```json
"wide": { "version": 1, "spaceGeneration": 7, "layouts": [
  { "surface": "inner", "layout": "tiles", "forWidthDp": 828.0, "forHeightDp": 236.0, "tileCount": 3, "tileMode": "next", "heroShare": 0.6,
    "room": { "rows": 4, "stats": 3, "hours": 4, "chips": 2, "bars": 24, "chartStats": 0 } } ] },
"targets": [ { "id": "calendar", "rank": 0, "headerAction": { "title": "Design review", "subtitle": "In 12 min · Room 3" },
  "wide": { "panel": "agenda", "detail": { "type": "rows", "caption": "Rest of today", "rows": [
    { "title": "Lunch with Sam", "sub": "The Old Bell", "lead": "12:30", "stripe": -16738680, "accent": true } ] } } } ]
```

## 5. What Origami draws (host behaviour)

Code: `lawnchair/src/app/lawnchair/smartspace/glance/wide/` (`GlanceWideModel` pure rules, `GlanceWideBundles`,
`GlanceHostSpace`, `GlanceHostProvider`, `GlanceWideViews`) and `smartspace/BcSmartspaceView.kt`.

1. **Decision** (`GlanceWideModel.decide`), first match wins → today's card unless noted:
   Origami's "Wide layouts on the inner screen" off · app API < 2 · no space · cover screen · width < 600 dp · no wide
   payload · no layout for this surface · (view-level) preview, right-to-left, Glance shorter than one card,
   cards that aren't the app's (built-in fallback). Otherwise the layout: `card` → A, `tiles` → B, `dashboard` → C,
   **C under 250 dp tall → B** with 3 tiles and the compact room.
2. **Size mismatch**: a layout built for a width or height more than 15 % off the current one is still drawn (logged
   `size mismatch`) until EG answers the new space; Origami re-caps the panel to the room it was given.
3. **Geometry** (`GlanceWideModel.geometry`, gap 12 dp): A: card 50 % | panel. B: hero `heroShare` of the width
   (card 55 % | panel 45 % inside it), tiles stacked in the rest. C: hero `heroShare` of the height (card | panel
   50/50), tiles in a row under it. No panel: the card takes the hero. No other cards: no tiles, the hero takes all.
   Everything stays inside the Glance's own cells: widgets beside or under it are never covered (Widget overlap
   unchanged) and home is never hidden; any exception drops that Glance back to the usual card (`wide: drawing failed`).
4. **Card in front**: the existing pager (swipe; in wide, a tap on the dots shows the next card). A sideways
   swipe anywhere on the wide Glance (card, panel, tiles, plate) pages the cards (host-only, 31 Dec 2026); taps on
   panel rows and tiles still open them, and up/down swipes are left to home. The panel and tiles
   follow the card in front. The tiles are computed by `GlanceWideModel.tiles` (EG's `GlanceWide.tiles` + `tileIds`).
   A tile tap opens that card's own target (its header tap, else base).
5. **Fold continuity**: the card you paged to stays in front on the other screen for 10 minutes, while EG's own front
   card is unchanged. The cover screen is never drawn wide.
6. **Look**: Origami's workspace text colour, double-shadow text and fonts, the system accent (as the eyebrow), tile and
   boxed-figure plates on Origami's glass (Widgets surface) or a soft neutral plate without glass; charts are drawn on a
   canvas (no bitmaps).
7. **Logs** (tag `FoldGlance`, in fold.log): `wide: space inner 828x236 dp, 2 rows (gen 7)`, `wide: setHostSpace
   (connected) gen 7 …`, `wide: payload v1 for space gen 7: inner=tiles`, `wide: tiles (app layout tiles), 3 tiles,
   panel Rows`, `wide: back to the usual card (…)`, `wide: host state hosting=true wideAllowed=true`.

8. **Size comes from the user** (v1.1, 31 Dec 2026): the space is always the Glance's real size; Origami
   never stretches it by itself. On a two-panel Fold the built-in Glance is one panel (~400 dp) unless
   "Glance width on the inner screen" is Full width (both panels, ~830 dp; the second page's Glance rows are
   kept free), and 1-3 rows tall ("Glance height"). A size change is sent with `setHostSpace` as soon as the
   Glance is laid out at the new size. Below 600 dp Origami logs
   `wide: none (narrow: N dp, wide needs the Glance at least 600 dp wide …)`.

9. **Using the space** (2 Jan 2027, host-only, no wire change; `GlanceWideSpace`): panel text scales with the
   panel's height (1.0x at 88 dp → 1.4x at 236 dp and up, 0.05 steps), figures / hours / steps spread across the
   panel's width, the panel centred vertically; rows stay whole (FitColumn). The card uses the bold 2-row block
   when its box is ≥ 80 dp and the block fits at its smallest (buttons reserved or the plate on can keep it
   1-row); pips 4 dp under the block. A `rows` panel with exactly one row with a future `endsAt` draws that row as
   a big ticking countdown (title as label, `sub` under it; other rows follow while whole rows fit). An `hourly`
   `caption` is dropped when caption + hours don't fit the panel's height. A `FEATURE_MEDIA` / `_RESUME` card
   with no `wide.detail` is drawn as a now-playing panel from its `bold.visuals[0]`, title, artist and
   `glanceButtons` (same styles, roles and TalkBack text as the card's); the card then omits art and buttons.
   `room` (4.1) is provider-computed: hosts cap to what they are sent.

## 6. Versioning and compatibility

| Origami | Enhanced Glance | Result |
| --- | --- | --- |
| new (v0.3.0 core) | old (API v1) | `setHostSpace` never called; no `wide`; today's 1-/2-row card exactly as before |
| old | new (API v2) | EG never gets a space, so never sends `wide`; old Origami ignores unknown keys anyway |
| new | new | wide on the inner screen per EG's layout; cover unchanged |

A breaking change gets a new contract version (`glance-wide` 2, `GlanceHost.VERSION` 2) and new keys, never a changed
meaning. Hosts must ignore unknown keys and unknown `type` / `layout` / `kind` values as described above.

## 7. Fixtures and tests

`origami-core/fixtures/glance-wide-v1/` (JSON mirrors of the Bundles; Origami reads them from the `core` submodule):

| File | What it pins |
| --- | --- |
| `01-tiles-next.json` | B, tiles = next; rows / hourly / chart / steps capped to the compact room; setting off, API v1 and cover → none |
| `02-dashboard.json` | C at 300 dp (4 tiles, full room); at 236 dp → B (3 tiles, compact, size mismatch) |
| `03-tiles-pinned.json` | pinned-first tiles and a card's own `tileIds` (unknown ids and the front card skipped) |
| `04-card-full.json` | A on a 1-row Glance, full room; note, boxed stats, ring, scale; an unknown panel type → no panel |
| `05-no-wide.json` | no payload → none |
| `06-mismatch-narrow.json` | mismatch still drawn; 560 dp split screen → none; a surface without a layout → none |
| `07-limits.json` | truncation, wrong types, clamped room, dropped indices, skipped stats, a 1-hour forecast → none |
| `host-space.json`, `host-info.json` | the exact setHostSpace and getHost Bundles |

Each fixture has `space` (setHostSpace), `feed` (getTargets) and `cases` (settingOn, providerVersion, optional
`activeSurface` / `space` override, and `expect`: `kind`, `tileCount`, `heroShare`, `sizeMismatch`, `tiles` per front
card id, `panels` per card id with `type`, `count` and capped sizes). Origami: `fold/tests/.../GlanceWideTest.kt`.
Enhanced Glance should (a) build its Bundles from the fixtures' `feed` inputs and compare its own `GlanceWide`
decisions (`kindFor`, `tiles`, `capped`) with `expect`, and (b) serialise its real payload to the same JSON shape in a
JVM test so it stays within 4.4.

## 8. What Enhanced Glance implements

1. Pin origami-core **v0.3.0**; `getVersion()` and the `API_VERSION` meta-data → **2**; top-level `version` → 2.
2. `setHostSpace(Bundle)` (code 9): store per host, decide each surface's layout with `GlanceWide.kindFor(widthDp,
   heightDp, glance_wide_layout)`, re-render, bump `generation`, `onTargetsChanged`. Don't block the binder thread.
3. `getTargets()`: the feed-level `wide` (4.1) for the surfaces it wants wide (with `forWidthDp/forHeightDp`,
   `tileCount`, `tileMode` from `glance_wide_tiles`, `heroShare`, `room`), and each target's `wide` (4.2): its
   `GlanceWide.Detail` encoded per 4.3, `pinned` from `glance_wide_pinned`, `tileTitle`/`tileSubtitle` where the
   header isn't a good tile line. Only when the host's `wideAllowed` is true; within 4.4.
4. "Hosted by Origami" (3.1-3.2): `<queries>` for Origami's package, read `getHost` on settings resume and on
   `GLANCE_HOST_CHANGED`; hide the options in 3.3 while hosted (and no own widget placed).
5. Tests against the fixtures (section 7). Changelog entry in `docs/LAUNCHER_API.md` ("v2: setHostSpace + wide").

## Changelog

- **v1.3 (2 Jan 2027)**: no wire change. Host rendering notes 5.9 (Origami uses the space: scaled panel text,
  bold card from 80 dp, single-timer countdown, now-playing panel, hourly caption dropped when short);
  origami-core v0.5.1 marks fixture 01's `room` as provider-computed.

- **v1.2 (31 Dec 2026)**: no wire change here. glance-settings v1 (`glance-settings-v1.md`) adds
  `settingsVersion` + `hostSettings` to the getHost reply (section 3.1), a `getHostSettings` call, and sends
  `GLANCE_HOST_CHANGED` on Origami's Glance size / look changes too.

- **v1.1 (31 Dec 2026)**: no wire change. Origami: "Full width when unfolded" renamed "Wide layouts on the
  inner screen" and made one value (inner screen only); "Glance width on the inner screen" (Normal / Full
  width) and a 3-row Glance height decide the space (section 5.8).

- **v1 (30 Dec 2026)**: first version. origami-core v0.3.0 (`GlanceWide`, `GlanceHost`, AIDL `setHostSpace` = 9,
  `LauncherApi.VERSION` 2). Origami: inner-screen wide Glance, "Full width when unfolded" (default on, under
  At a Glance › Enhanced Glance), `glancehost` provider.
