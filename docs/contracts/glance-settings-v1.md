# glance-settings v1: At a Glance settings across Origami and Enhanced Glance

Contract between **Origami** (launcher, host) and **Enhanced Glance** (`dev.dawnofwar911.enhancedglance`, EG) so the
Glance's settings make sense together: while Origami hosts EG there is **one** place to set the Glance (Origami's
Glance & Feed page), EG's own settings show Origami's part read-only with "Change in Origami", and a layout that
won't fit the Glance says so and offers a one-tap **Make Glance bigger** that Origami confirms. Without Origami,
EG's settings stand alone.

Status: v1, 31 Dec 2026. Additive to glance-wide v1 (`docs/contracts/glance-wide-v1.md`); nothing there changes
meaning. Constants: Origami `GlanceSettingsContract` (its own copy) = origami-core `GlanceSettings` (core PR, not
tagged; Origami doesn't need a new core to ship). No AIDL change.

## 0. Who owns what (unchanged rule: EG decides WHAT, Origami decides WHERE and HOW BIG)

| Setting | Owner | Screens | Origami page (hosted) | EG settings (hosted) | EG settings (not hosted) |
| --- | --- | --- | --- | --- | --- |
| Show At a Glance, provider | Origami | both | At a Glance | – | – |
| Placement (top of page / every page / Move anywhere) | Origami | both | row | read-only + Change in Origami | – |
| Height 1-3 rows | Origami | **both** (one home layout) | Glance size sheet | read-only + Change in Origami | EG widget's own height |
| Width Normal / Full | Origami | **inner only** | Glance size sheet | read-only + Change in Origami | – |
| Background plate, Frosted glass | Origami | both (one value since this build) | Glance size sheet › Look | read-only + Change in Origami | EG widget plate / opacity |
| Wide layouts on the inner screen | Origami | inner only | Layout, first row | read-only + Change in Origami | – |
| Wide layout (Wide card / Card + tiles / Dashboard) | EG | inner | Layout (from EG's schema) | editable, fit marks, Make Glance bigger | editable, fits EG's own widget |
| Tiles show (next / pinned), pinned cards | EG | inner | Layout (from EG's schema) | editable | editable |
| Cards, sources, order, header date & time, units | EG | both | link rows into EG | editable | editable |
| EG widget-only (paging, auto-rotate, text colour, tile plates) | EG | – | – | hidden (glance-wide 3.3) | editable |

## 1. Approach: a typed schema Origami renders natively (deep links only for the big screens)

Chosen: EG publishes the few options that interact with the Glance's size as a **typed schema** (choice / switch /
link / info, values, and per option the size it needs); Origami renders them with its own controls next to its
size and look, writes them back with `setSetting`. Everything else (cards, sources, order) stays in EG behind
`link` items that deep-link into EG's own screens.

Rejected: deep links only. That is today's bouncing between apps (Alex's 31 Dec video): Origami can't show the
layout next to the size, can't say "Dashboard needs 3 rows", and EG can't tell what Origami will draw.
Rejected: AIDL methods. The binder is only up while home shows the Glance; both settings screens run without it.

## 2. EG → Origami: EG's settings provider

`content://<EG package>.glancesettings` (Origami uses the package it binds to). `ContentResolver.call` only.
EG **must** check the caller: `Binder.getCallingUid()` → package → signed by an Origami release pin
(`SigningPins`, release-2 or release-1), else return null. Exported, no read permission needed beyond that check
(`call()` isn't covered by `readPermission`).

### 2.1 `getSettings`

Extras: `version` = 1, `host` = Origami's package. Reply:

| Key | Type | |
| --- | --- | --- |
| `version` | int | 1 |
| `contract` | String | `glance-settings` |
| `contractVersion` | int | 1 |
| `revision` | long | bumped on every value change |
| `sections` | ArrayList&lt;Bundle&gt; | ≤ 6 |

Section: `id` String (`layout` is drawn with Origami's wide switch; others become their own group), `title`,
`summary` CharSequence, `items` ArrayList&lt;Bundle&gt; (≤ 12).

Item: `key` String (EG's pref key, required), `type` (`choice` / `switch` / `link` / `info`; others skipped),
`title` (required, ≤ 80 chars), `summary` (≤ 160), `enabled` boolean (default true), `screen` (`both` / `inner`
/ `cover`, the tag Origami shows; default both), and:

- `choice`: `value` String, `options` ArrayList&lt;Bundle&gt; (≤ 6): `value`, `title`, `summary`, `requires`
  Bundle (`minWidthDp`, `minHeightDp` floats, `surface` `inner`), `fallback` String (the option EG draws while
  `requires` isn't met; Dashboard → `tiles`). A value that isn't an option reads as the first option.
- `switch`: `value` boolean (required).
- `link`: `target` String (EG section id for `OPEN_GLANCE_SETTINGS`; default the key).
- `info`: text only.

Wide layout example (fixtures: origami-core `fixtures/glance-settings-v1/`):

```json
{ "version": 1, "contract": "glance-settings", "contractVersion": 1, "revision": 4, "sections": [
  { "id": "layout", "title": "Layout", "items": [
    { "key": "glance_wide_layout", "type": "choice", "title": "Wide layout", "screen": "inner", "value": "dashboard",
      "options": [
        { "value": "card", "title": "Wide card", "requires": { "minWidthDp": 600 } },
        { "value": "tiles", "title": "Card + tiles", "requires": { "minWidthDp": 600 } },
        { "value": "dashboard", "title": "Dashboard", "fallback": "tiles", "requires": { "minWidthDp": 600, "minHeightDp": 250 } } ] },
    { "key": "glance_wide_tiles", "type": "choice", "title": "Tiles show", "screen": "inner", "value": "next",
      "options": [ { "value": "next", "title": "Next cards" }, { "value": "pinned", "title": "Pinned cards first" } ] },
    { "key": "cards", "type": "link", "title": "Cards and order", "target": "cards" } ] } ] }
```

### 2.2 `setSetting`

Extras: `version` 1, `host`, `key`, `value` (String for a choice, boolean for a switch), `revision` (the one
shown). Reply: `ok` boolean, `error` (`unknown_key` / `bad_value` / `not_allowed`), plus the whole refreshed schema
(same keys as 2.1) so Origami redraws in one round trip. A stale revision is not an error (last write wins).

### 2.3 Change broadcast and deep link

- `dev.dawnofwar911.enhancedglance.action.GLANCE_SETTINGS_CHANGED`, explicit to Origami's package, extra
  `revision`, on any change of a schema value (also from EG's own screens). Origami re-reads on it and on resume.
- `dev.dawnofwar911.enhancedglance.action.OPEN_GLANCE_SETTINGS`, extra `section`: opens EG's settings at that
  section (`layout`, `cards`, …). Older EG: Origami opens its APPLICATION_PREFERENCES / launch intent.

## 3. Origami → EG: host settings (additive to glancehost v1)

`getHost` (glance-wide 3.1) gains `settingsVersion` = 1 and `hostSettings` Bundle; `getHostSettings` returns
the Bundle alone. Keys: `version` 1, `rows` int 1-3, `maxRows` 3, `width` `normal` / `full`, `placement`
(`pinned` / `everyPage` / `free`), `plate`, `plateFrosted`, `wideAllowed` booleans, `canResize` (false for Move
anywhere: sized with its handles), `isDefaultHome`, `screens` Bundle (`rows`→`both`, `width`→`inner`,
`placement`/`plate`/`plateFrosted`→`both`, `wideAllowed`→`inner`). The values are the user's stored ones
(they apply while EG is the source). `GLANCE_HOST_CHANGED` now also fires when any of them changes.

### 3.1 `dev.dawnofwar911.origami.action.OPEN_GLANCE_SETTINGS` ("Change in Origami")

Extra `section`: `size` / `look` / `placement` / `layout` (Glance › Size and position), or `glass`
(Look › Glass & blur, `GlanceSettings.SECTION_GLASS`, origami-core v0.6.0; Enhanced Feed's "Glass and
texture · Set in Origami"). Missing or unknown: Glance & Feed at the size row
(`GlanceSettingsLinkActivity.pageFor`). A caller sends `glass` only when the overlay's glass extras carry
`dev.dawnofwar911.glass.settings_link` = true (`GlassKeys.KEY_SETTINGS_LINK`, see docs/ENHANCED_APPS.md,
Enhanced Feed); without it (an older Origami) it opens Origami's settings home
(`Intent.ACTION_APPLICATION_PREFERENCES`).

### 3.2 `dev.dawnofwar911.origami.action.REQUEST_GLANCE_SIZE` ("Make Glance bigger")

`startActivityForResult`. Extras: `minWidthDp` / `minHeightDp` (preferred) or `rows` / `width`, and `reason` (the
layout's name). Origami works out the smallest size that fits (more rows first, then Full width; never smaller,
never another placement) and **always** shows a confirmation saying what changes and on which screens (height is
both screens). Only "Make bigger" applies it; then home reflows (page shifts down, overflow to the next page,
full copy kept) and offers Undo. `RESULT_OK` with `rows` / `width`, else `RESULT_CANCELED` (declined, already big
enough, can't fit, Move anywhere, or EG isn't the Glance source). Never resizes silently.

## 4. States

| | Origami page | EG settings |
| --- | --- | --- |
| **a** Origami home, EG source (hosted) | Provider, Placement, Glance size; Layout = wide switch + EG schema with fit marks; Content links | Host part read-only + Change in Origami; layout editable with fit marks + Make Glance bigger; widget-only options hidden (glance-wide 3.3) |
| **b** Origami home, built-in Glance | Provider + built-in Glance content only; no EG rows (PR #64) | not hosted → c |
| **c** EG without Origami (other launcher, EG widget) | – | standalone: its own widget options, layout fits its own widget size, no host rows |
| **d** Origami installed, not default home | as a/b plus a note "Origami isn't your home app" (when EG is the source) | not hosted → c; optional one-line hint that Origami can host the Glance |

Hosted = Origami is the default home **and** getHost `hosting` = true (glance-wide 3.2, unchanged).

## 5. Fit (both apps compute it the same way)

Inner Glance size from the last measured inner surface (glance-wide 2.2): width as measured for that width
setting (doubled for Full / halved for Normal when the other was measured), height + one `cellHeightDp` per
extra row. Unmeasured: Normal ≈ 400 dp, Full ≈ 820 dp, 100 dp a row (so Dashboard's 250 dp = 3 rows, as on a
Fold). An option fits when its `requires` holds. Otherwise: wide layouts off → "Turn on Wide layouts"; Move
anywhere → "Resize the Glance on the home screen"; bigger than 3 rows Full → "Too big"; else **Needs N rows /
Full width** with Make Glance bigger, and for the chosen option "Showing Card + tiles until then" (its
`fallback`). Origami: `GlanceSettingsModel` (`fit`, `grow`, `requested`, `shownNow`).

## 6. Compatibility

| Origami | EG | Result |
| --- | --- | --- |
| new | old (no provider) | Origami shows its own rows + "Layout and cards" link into EG (today's behaviour) |
| old | new | no `hostSettings` in getHost: EG keeps glance-wide v1 behaviour (hide host options when hosted, no Make bigger; "Set the Glance size in Origami" text + APPLICATION_PREFERENCES link) |
| new | new | unified as above |

A breaking change is `glance-settings` v2 (new `version`); hosts ignore unknown keys, item types and screens.

## Changelog

- **v1 (31 Dec 2026)**: first version.
- **v1, additive (2 Jan 2027)**: `OPEN_GLANCE_SETTINGS` section `glass` (origami-core v0.6.0), advertised by
  the overlay glass key `settings_link`. No version change.
