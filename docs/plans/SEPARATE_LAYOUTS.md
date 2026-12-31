# Separate home screens for the cover and the inner screen

Plan only, no code. Written 31 Dec 2026 against `main` at 81f3241 (test bundle 5 merged).

## What Alex asked for

Home screens like One UI with Cover screen mirroring turned off:

- the cover and the inner screen each have their own grid (rows and columns);
- no empty Glance rows on the cover's second page;
- each screen has its own number of dock icons, with no cap tied to the other screen;
- each screen has its own pages, icons, folders and widgets.

Settings are already split per screen (docs/PER_SCREEN_SETTINGS.md). This plan is about the home
layout itself: what is where.

## How it works today

- **One database, one grid.** Home lives in one SQLite file,
  `launcher_<rows>_<cols>_<hotseat>.db` (`DeviceProfileOverrides.DBGridInfo`), named from the
  cover's rows, columns and dock count. Both screens read the same `favorites` table.
- **Paired pages on the inner screen.** The inner screen is Launcher3's two-panel layout
  (`TYPE_MULTI_DISPLAY`): pages 0+1, 2+3 side by side (`CellPosMapper.TwoPanelCellPosMapper`).
  The cover shows the same pages one at a time.
- **The Glance seam.** A full-width inner Glance (`GlanceOverlay`) keeps its rows free on page 1
  too, so the right panel stays clear. On the cover, page 1 is its own page, so those rows show as
  empty space at the top (`GlancePlacement.reservedRows`).
- **Dock.** One ordered list of dock items. Each screen shows as many as its own count fits
  (`HomeDockStyle`); the database keeps enough slots for the larger screen.
- **Folding is a bind from memory, not a reload.** Since build 278 a fold binds home from the
  loaded model (`LauncherModel.rebindForDeviceProfileChange`, `FoldHomeReload`). A full load takes
  5-6 s on Alex's phone, so anything that reads the database on a fold is not acceptable.
- **Fine grid (DIY)** multiplies the grid into sub-cells and converts rows in place
  (`FineGridDb`); it is global.
- **Safety nets already in place:** `FoldLayoutBackup` (table copy before DIY or precision
  changes), `SafetyBackups` (whole backup before restore or import, with widget ids kept alive for
  Undo), `GlanceReflowUndo`, grid migration that never deletes widgets (77f6bb7).

The external review (31 Dec) said to keep the shared model because the alternative is a deep fork
of the model. That holds for a full second model. It does not hold for the option recommended
below, which keeps one model.

## Options

### A. Two database files, switch and reload on each fold

A cover file and an inner file. On a fold, point `ModelDbController` at the other file and reload.

- Smallest change to the model: Launcher3 already reloads when `dbFile` changes.
- Every fold reads the database again: 5-6 s for a full load on Alex's phone, with home first
  bound after roughly 1 s. Widgets are torn down and inflated again each time.
- Grid migration, restore and backup each see two files; ids can collide between them.
- **Rejected:** it undoes the fold-speed work and brings back the reload bugs fixed in bundle 5.

### B. Two models, both loaded

Two `LauncherModel` / `BgDataModel` / `LoaderTask` stacks, one per file, both kept in memory.

- Instant folds, since both are loaded.
- Every app install, update, removal, shortcut change, work-profile change and widget-provider
  change has to reach both models. Launcher3 holds the model as an app singleton; doubling it means
  forking Dagger wiring, `ModelLauncherCallbacks`, `ItemInstallQueue`, `LoaderTask`, the binder,
  and the widget host lifecycle.
- Highest effort and the widest rebase surface against Lawnchair. Two loads at start (slower
  first start).
- **Rejected:** most cost, most drift, and two models drifting apart is its own data risk.

### C. One database, one model, each item tagged with its screen

Keep one file and one model. Every item belongs to a layout: **cover** or **inner**. The model
loads both; binding shows only the layout of the screen in use. A fold binds the other layout
from memory, exactly as today's fold binds the same layout from memory.

Two ways to store the tag:

| | C1: `layout` column on `favorites` | C2: a second table, `favorites_inner` |
|---|---|---|
| Schema | new column; needs `SCHEMA_VERSION` bump or ALTER | same schema as `favorites`, new table in the same file |
| Older Origami build (downgrade, or restoring this backup on an old build) | sees both layouts as one, items overlap, the loader's placement check **deletes** the overlaps | ignores the table; the cover layout loads untouched |
| Launcher3 grid migration, restore, ghost-widget clean-up | must learn the column everywhere | only touch `favorites`; inner table handled by our code |
| Backup | carried in the file | carried in the file |

- **Recommended: C2.** Downgrade can never cost an item, and every Launcher3 path that already
  touches `favorites` keeps doing exactly what it does now.

### Status quo, with smaller fixes

Keep one shared layout and only patch the seams (for example, hide the cover's empty page-1 rows
by moving items). That moves home items, still caps the grid at one size, and does not give
independent pages. Not enough for what Alex asked.

## Recommendation

Option C2, behind a switch, off by default.

- **Same home screen on both screens** (on by default): today's behaviour, only `favorites` is
  used. It sits next to **Same settings on both screens** at the top of Settings, as its own
  switch, since Alex keeps settings separate and may want layouts mirrored, or the other way round.
- **Off:** the cover uses `favorites`, the inner screen uses `favorites_inner`.
- Turning it back on shows the cover's layout on both screens and **keeps** the inner table as it
  is. Turning it off again later offers the inner layout as it was, or a fresh copy of the cover.
  Nothing is deleted by the switch, in either direction.

### What changes in the code

- **Item ownership.** `ItemInfo` gets a `layout` (cover / inner). The loader reads both tables
  into one `BgDataModel`. Ids stay unique across both tables: `DatabaseHelper.generateNewItemId`
  and the max-id query read both.
- **Writes.** `ModelWriter` routes each insert, update and delete to the table of the item's
  layout. New items take the layout of the screen in use.
- **Binding.** The binder filters workspace and dock items by the active layout. Page lists
  (`collectWorkspaceScreens`), empty-page removal and the default page are per layout.
- **Grid per layout.** The inner grid gets its own keys (`pref_foldInnerWorkspaceRows`,
  `pref_foldInnerWorkspaceColumns`, inner-only scope). `InvariantDeviceProfile` keeps both grids;
  each `DeviceProfile` takes its own when it is built (the two-panel choice in `DisplayOptionSpec`
  is the natural place). View code reads the grid from the `DeviceProfile` instead of
  `inv.numColumns` / `inv.numRows` (about 86 reads in 24 files); model code asks for the grid of a
  layout (`idp.gridOf(layout)`).
- **Model state stays still on a fold.** `toModelState()` must hold both grids and both dock sizes,
  so a fold never reads as a model change. If it did, Launcher3 would reload from the database.
- **Database file name pinned.** In separate mode the file name no longer follows the cover's grid
  or dock count (the stored `DB_FILE` is kept). Grid or dock size changes for either screen are
  done in place by our own reflow, so Launcher3's file-to-file grid migration never runs on one
  layout while carrying the other.
- **Placement check per layout.** `LoaderCursor.checkItemPlacement` and the loader's occupancy are
  computed per layout, with that layout's grid and Glance rows. This is the line that would delete
  inner items if it judged them against the cover's grid. It is the first thing to test.

## Widgets

One widget host (`LauncherWidgetHolder`), as now. What changes is who owns each `appWidgetId`.

- **Widgets added on one screen** get their own `appWidgetId`, bound and configured as now. They
  exist only in that screen's layout.
- **Widgets copied by the migration** start **linked**: the inner copy uses the same
  `appWidgetId` as the cover's. Only one screen is ever shown, so only one host view exists at a
  time, which is what happens today (one widget, two sizes, resized on each fold). Linked widgets
  keep their setup, need no bind prompt and add no extra updates.
- **Unlinking.** When a linked widget is reconfigured or resized on one screen, or Alex picks
  "Make separate" in its menu, that screen gets a new id: `allocateAppWidgetId`, then
  `bindAppWidgetIdIfAllowed` with the same provider and options. Android has no way to copy a
  widget's own setup to a new id, so a widget that needs setup shows "Tap to finish setup" (from
  the restore fixes) until it is set up. Widgets whose setup is optional
  (`WIDGET_FEATURE_CONFIGURATION_OPTIONAL` / reconfigurable) are simply bound.
- **Deleting.** An id is deleted from the host only when no row in either table, no backup table,
  and no reserved safety backup refers to it. Every `deleteAppWidgetId` path in our build goes
  through one reference check: `ModelWriter` removal, `Launcher` removal paths,
  `DatabaseHelper.removeGhostWidgets` (it must read `favorites_inner` and the backup tables, or it
  will delete the inner screen's widgets on the next load), restore clean-up, and
  `WidgetHostViewLoader`.
- **Updates and memory.** Host views stay in `LauncherWidgetHolder.mViews` by id. On a fold the
  bind reuses a detached view for the same id instead of inflating a new one. Separate ids on the
  hidden screen still receive updates; their views are kept, not drawn.

## Drag and drop

- A drag stays within the screen in use. Drops from the drawer, the widget picker and pinned
  shortcuts go into that screen's layout.
- **Folding mid-drag:** the drag is cancelled and the item goes back where it came from, in its own
  layout, before the fold binds the other layout. Nothing is written for a drag that did not drop.
  Today's behaviour is checked first; if Launcher3 commits instead, that is changed.
- Spring-loaded new pages and "remove empty page" act on the layout in use.
- Later, optional: an item's menu gets **Copy to inner screen** / **Copy to cover screen**.

## Folders

- A folder and its contents live in the same table. Copying a folder copies the folder row and
  every child with new ids, and remaps the children's `container`.
- Editing a folder on one screen (rename, add, remove, reorder) changes only that screen's folder.
- Per-item styles (`fold_item_style`) are keyed by item id, and ids are unique across tables, so
  one style table serves both. Stickers are keyed by page, so they get an inner twin table
  (`fold_stickers_inner`).

## Glance

- Reserved rows are worked out per layout: `GlancePlacement.reservedRows(layout, screenId)`.
- **Inner:** a full-width Glance reserves its rows on inner pages 0 and 1 (the pair), as now.
- **Cover:** reserves only what the cover's own placement asks for (page 0, or every page). The
  inner pair never reserves anything on the cover, so the empty rows on the cover's second page
  go away. Nothing moves: those rows simply become free cells.
- `GlancePlacementMigration` and the "Move anywhere" Glance widget run per table; each layout can
  hold its own free Glance.
- The Glance's height and width settings are already per screen; nothing changes there.

## Dock

- Each layout has its own dock rows (container hotseat in its own table), so the cover and inner
  dock counts are independent. The rule that the database keeps enough slots for the larger
  screen is no longer needed in separate mode.
- `HomeDockStyle` works on each layout's own list. Lowering a count still never deletes: items past
  what fits stay stored and hidden, as now.

## Backup, restore and import

- **Backups** (`.origamibackup`) copy the database file, so `favorites_inner` comes along. The
  switch's state goes with the settings.
- **Restoring a backup made before separate layouts** gives one layout. A safety backup is taken
  first (as now), the switch goes back to Same home screen, and "Undo last restore" brings the
  separate layouts back.
- **Restoring on an older build** loads the cover layout only (C2), nothing lost.
- **`FoldLayoutBackup`** copies both tables (`favorites_inner_fold_backup`) and restores both.
- **Restore's widget re-binding** (`RestoreDbTask`, the restore fixes) handles ids in both tables,
  including linked ids shared by two rows.
- **Import layout** asks for a target: Cover, Inner or Both. Alex's One UI cover layout
  (`fold/layouts/alex-oneui-cover.json`) goes to Cover. The import's Undo snapshot covers the
  table it writes.

## Migration (turning separate layouts on)

Behind the switch; nothing runs until Alex turns it off (Same home screen off).

1. **Snapshot.** A `SafetyBackups` backup (reason "separate layouts") and a `FoldLayoutBackup`
   table copy. If either fails, nothing changes and the switch stays on.
2. **Copy, in one exclusive transaction.** Create `favorites_inner`, copy every row of
   `favorites` (home, dock, folder contents) with new ids and remapped folder containers; copy item
   styles and stickers; widgets are copied linked (same id). `favorites` itself is not written:
   the cover's layout is byte for byte what it was.
3. **Check.** Count items per type in both tables; they must match. If they don't, roll back and
   log under `FoldHome`.
4. **Switch.** The inner screen binds `favorites_inner`. Its grid starts as today's grid, so it
   looks exactly as it did. The cover's empty Glance rows on page 1 are now free cells.
5. **Undo.** "Cover and inner screen now have their own home screens. OK / Undo." Undo turns the
   switch back on and clears `favorites_inner` (it is only a copy). After the first change on
   either screen, Undo stays in Backup & restore as **Restore home from before separate layouts**,
   which uses the snapshot from step 1.

Changing either screen's grid later is an in-place reflow of that table: snapshot first, items
keep their order, anything that doesn't fit goes to the next free spot or a new page, never
deleted, with Undo.

## Fold speed

- **Target:** a fold is no slower than build 390 today. Concretely: no database read on a fold,
  the bind on the main thread no more than one frame (16 ms) slower than today for Alex's layout,
  and no widget inflated again on a fold for a widget already shown since start.
- **How it stays instant:**
  - both layouts are loaded at start and stay in `BgDataModel`;
  - model state doesn't change on a fold (both grids in `toModelState`), so the fold takes the
    existing bind-from-memory path;
  - per-layout item lists are kept ready, so the bind doesn't filter the whole model;
  - widget host views are reused by id;
  - each screen's `DeviceProfile` is built ahead of time with its own grid, as settings already
    are, so no Activity recreate.
- **Measure first:** M0 records today's fold timings from `FoldHome` and `FrameTiming` logs on
  Alex's phone, so each later stage is compared with a real number.
- **The unfold animation** (Paper Unfold) draws the inner home as it opens. With separate layouts
  the inner content differs from the cover's; the animation must draw the inner layout and not
  assume the same items. Checked in M7.

## Risks

Alex's top rule: **never delete, shrink or move home items without a snapshot and Undo.**

Past losses and near-losses this plan has to respect:

- Test bundle 2: a free-canvas resize piled every item at (0,0) under the Glance (`FoldLayoutBackup`
  recovery).
- Grid changes deleting widgets with the fine grid on (`getMinSpans` vs
  `GridSizeMigrationDBController`, fixed in 77f6bb7).
- Restore re-binding live widgets and losing their setup; work-profile folders emptied; old
  backups wiping per-screen settings (restore fixes, in main).
- Glance reflow moving items (`GlanceReflowUndo`).

Where this plan could lose items, and the guard for each:

| Risk | Guard |
|---|---|
| Loader judges inner items against the cover's grid and deletes them | placement and occupancy per layout; test with a smaller cover grid than inner |
| Ghost-widget clean-up deletes the inner screen's widget ids | one reference check across both tables, backup tables and reserved ids |
| Deleting a linked widget on one screen kills the other | delete the id only when no row refers to it |
| Launcher3 grid migration runs on a file holding both layouts | file name pinned in separate mode; our own per-table reflow |
| Downgrade | C2: older builds ignore `favorites_inner` |
| Fold mid-drag writes into the wrong layout | cancel and return the item before binding |
| Migration half done | one transaction, counts checked, rollback |
| Bulk operation drops items silently | a guard compares item counts per table before and after every bulk write (migration, reflow, import, restore, fine grid conversion) and aborts with a log line if anything is missing |

Other risks: more memory for the hidden screen's widget views (small for Alex's layout; measured in
M7); upstream rebase surface in the 24 files that read the grid (mechanical, one commit of its own).

## Tests

- **JVM unit tests** (`fold/tests`, pure Kotlin, like the existing ones):
  `LayoutCopyTest` (every row copied, ids remapped, folder children, styles, original untouched),
  `WidgetRefCountTest` (linked, unlinked, deleted on one screen, ghost clean-up),
  `LayoutRoutingTest` (writes land in the right table), `GlanceReservedRowsTest` per layout (the
  cover's page 1 reserves nothing), `DockPerLayoutTest`, `LayoutReflowTest` (grid shrink never
  deletes), `SeparateLayoutsMigrationTest` (snapshot, copy, Undo, restore), `ModelStateFoldTest`
  (a fold never changes model state).
- **Robolectric** (Stage G, approved 31 Dec): the real `DatabaseHelper` and loader on golden
  database files: Alex's current layout, a fine-grid layout, one with work-profile folders, one
  with a free Glance. Load, migrate, fold, unfold, check every item is still there.
- **Downgrade test:** a database with `favorites_inner` opened by the build 390 loader code path
  loads the cover layout with every item.
- **On the phone** (Alex): turn separate on and check nothing moved; change the inner grid; fold
  and unfold 30 times quickly; add, move and delete a widget on each screen; install an app;
  restore an old backup and Undo; send a debug log after first start.

## Milestones

Rough effort in working days, CI as the compiler. Each stage is its own `fold/*` branch and draft
PR into main; nothing reaches users until the switch is shown.

| Stage | What | Effort |
|---|---|---|
| M0 | Baseline fold timings on Alex's phone; golden database files; guard (item counts) | 0.5-1 |
| M1 | Storage: `favorites_inner`, shared id generator, `ItemInfo.layout`, loader reads both, writes routed; hidden developer switch only | 2-3 |
| M2 | Bind per layout; grid per layout in `DeviceProfile` (the 24 files); placement check per layout; dock and Glance per layout | 3-4 |
| M3 | Migration: snapshot, copy, linked widgets, counts check, Undo, restore path; switch in Settings | 2 |
| M4 | Editing per screen: drag and drop, folders, pages, install queue, widget add and delete with the reference check, fold mid-drag | 2 |
| M5 | Inner grid and dock settings; in-place reflow on grid change; fine grid for both tables | 1.5-2 |
| M6 | Backup, restore, import target, `FoldLayoutBackup` for both tables | 1-1.5 |
| M7 | Speed: widget view reuse, unfold animation content, memory check; device test round | 1-2 |

About 13-17 days of work plus Alex's test rounds. M1 and M2 are the risky ones; M2's grid change
is mostly mechanical but touches the most files.

## Questions for Alex

1. **Inner screen shape.** Keep the inner home as two pages side by side (today, with its own
   grid per panel), or one wide page across the whole screen like One UI's main screen? Two pages
   is less work; one wide page drops the pairing entirely.
2. **Copied widgets.** When separate layouts start, should copied widgets stay linked (same
   widget, keeps its setup, like today) until you change one, or become separate straight away
   (some will ask to be set up again)? I'd keep them linked.
3. **New apps.** When an app is installed and "Add new apps to home" is on, put its icon on both
   screens, or only the screen you're using?
