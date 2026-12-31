# Sample home databases (tests)

Anonymised `favorites` rows (Launcher3's columns: `_id`, `container`, `screen`, `cellX`, `cellY`,
`spanX`, `spanY`, `itemType`, `appWidgetId`, `appWidgetProvider`, `profileId`, `rank`, ...) shaped
like Alex's Origami home on the cover screen, for tests of anything that reads or rewrites home
(separate-layouts plan, docs/plans/SEPARATE_LAYOUTS.md, M0 onwards).

Made by `python3 fold/tools/generate_layout_fixtures.py` from `fold/layouts/oneui-cover-example.json`.
Don't edit by hand; change the script and run it again.

| File | What |
|---|---|
| `alex-cover-5x7.json` | 5x7 grid, 5 dock icons, Glance on every page (2 rows), 2 pages, 10 folders (one work profile), 7 widgets |
| `alex-cover-5x7-fine-x24.json` | the same with the DIY fine grid at Free (x24), one widget nudged over Chrome (build 332) |
| `alex-cover-5x7-widget-stack.json` | page 2's 4x2 widget as a stack of two |
| `alex-cover-5x7-free-glance.json` | Glance set to Move anywhere: a 5x2 custom widget row, no reserved rows |

No package, app name, folder name or widget from the phone is in them: apps are `fixture.app.aNNN`,
widgets `fixture.widget.wNN`, folders `Folder A`... Positions, spans, counts, containers and profiles
are real.
