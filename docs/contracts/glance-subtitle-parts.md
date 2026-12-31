# Glance subtitle parts (additive, launcher API 2)

Status: Enhanced Glance sends it from PR #40 (merge `afcc387`, glance-nightly 201); Origami fits it from
branch `fold/glance-subtitle-parts`. Source of truth: Enhanced Glance `docs/LAUNCHER_API.md` section 4
"Fitting a subtitle" and its changelog entry "Subtitle parts (2026-12-31)". Constants are local to each
app for now (worth adding to origami-core `GlanceBundles` later).

## Wire

| Where | Key | Type |
| --- | --- | --- |
| action Bundle (header / base) | `subtitleParts` | `ArrayList<Bundle>`? |
| bold Bundle | `supportParts` | `ArrayList<Bundle>`? |

Part Bundle: `text` (String), `short` (String?), `priority` (int: 1 detail, 2 worth showing, 3 point of
the card, 100 never dropped). Joined with `" · "` the parts are exactly the full line.

The plain `subtitle` / `support` keys are still sent. While a card has parts they arrive **pre-fitted**
for a conservative narrow Glance (and `subtitle` may be absent when nothing fits after the 2-row title
rest). A launcher that reads the parts ignores them and fits from the parts; an old launcher shows them.

## Fitting rule

1. Every part in full. While wider than the room, take the lowest-priority part still shown (the later
   one on a tie): use its `short` if not used yet, else drop it whole.
2. Never drop the last remaining part; never ellipsize inside a part (a lone part still too wide is shown
   and the view's end ellipsis is the last resort).
3. Put back what still fits: dropped parts, highest priority first (short form when they have one), then
   full text for any shortened part, highest priority first.
4. 2-row layout: support = `titleRest · subtitle`. Keep the title rest, measure it first and fit
   `subtitleParts` into the width left after it (all parts may go). `supportParts` on the bold Bundle
   replace this.
5. Title: never split; may shrink one text step (1-row 18 → 16 sp; the bold headline's own auto-size
   floor) before it ellipsizes.

Measure with the TextView's own paint against its real width (after icon, visuals, buttons), and refit
when the width changes.

## Examples

- Weather warning, title "Yellow warning · Snow from Fri 3 am", `subtitleParts`
  `[{text:"<region>", priority:1}]` (+ `{text:"+N more", priority:2}`). 2-row on the cover:
  "Snow from Fri 3 am". Before: "Snow from Fri 3:00 am · London & South…".
- Commute, title "Leave now for work", `subtitleParts`
  `[{text:"1 h 6 min to work", short:"1 h 6 min", priority:3}, {text:"dark till 8:05 am", short:"dark till 8:05", priority:1}]`:
  "1 h 6 min to work · dark till 8:05 am", "… · dark till 8:05", or "1 h 6 min to work" as room shrinks.
  Before: "1 h 6 min drive to <postcode> · dark until 8…".

Origami tests: `fold/tests/test/app/lawnchair/origamitests/GlanceSubtitleTest.kt`.
