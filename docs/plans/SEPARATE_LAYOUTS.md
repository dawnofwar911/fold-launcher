# Separate home screens for the cover and the inner screen

Plan only, no code. **Version 2, 31 Dec 2026.** v1 was written against `main` at 81f3241; v2
folds in the external review Alex agreed with (31 Dec) and was checked line by line against
`origin/main` at 1618356 (dock split speed-ups, #91). Section "Review check" at the end lists
what the review got right, what it got wrong, and what checking it turned up besides.

## What changed in v2

- **Option C2 approved.**
- **Inner screen in separate mode is one wide page** (panel count 1). Two-panel pairing stays
  exactly as it is while "Same home screen on both screens" is on. Migration pairs today's pages
  (0+1 → inner page 0, 2+3 → inner page 1) onto the wide grid.
- **Linked widgets stay linked across their own positions and sizes.** Resizing never unlinks.
  Only "Make separate" / "Reconfigure for this screen" does, with a bind fallback that does not
  assume `bindAppWidgetIdIfAllowed` succeeds.
- **Widget stacks** are in the migration remap and in the widget reference check.
- **Shared model rules** written out: background tasks change both layouts, UI callbacks only the
  shown one, writes go to the item's table; page order, new page ids, empty-page clean-up and
  free-space search are per layout; widget view reuse on a fold detaches and resizes.
- **Glance height becomes per screen** in separate mode (it is shared today; v1 was wrong).
- **Fine grid** converts both tables. **New apps go to the screen in use**, stamped when queued.
- **Estimate: about 18-25 working days** (was 13-17).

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
  (`DeviceProperties.isTwoPanels`, `Workspace.getPanelCount() == 2`): pages 0+1, 2+3 side by
  side, paired by `ModelCallbacks`. The cover shows the same pages one at a time.
- **The Glance seam.** A full-width inner Glance (`GlanceOverlay`, `Workspace.getPairedGlanceSlot`)
  keeps its rows free on page 1 too, so the right panel stays clear. On the cover, page 1 is its
  own page, so those rows show as empty space at the top (`GlancePlacement.reservedRows`).
- **Dock.** One ordered list of dock items. Each screen shows as many as its own count fits
  (`HomeDockStyle`); the database keeps enough slots for the larger screen.
- **Folding is a bind from memory, not a reload.** Since build 278 a fold binds home from the
  loaded model (`LauncherModel.rebindForDeviceProfileChange`, `FoldHomeReload`). A full load takes
  5-6 s on Alex's phone, so anything that reads the database on a fold is not acceptable.
- **Fine grid (DIY)** multiplies the grid into sub-cells and converts rows in place
  (`FineGridDb`, multiplier kept in `fold_meta`); it is global.
- **Widget stacks** (`WidgetStackInfo`) are stored like folders: an `ITEM_TYPE_WIDGET_STACK` row
  holds position and span, and each widget in it is an `ITEM_TYPE_APPWIDGET` row whose
  `container` is the stack's id. `WidgetStackUsage` keeps tap counts by `appWidgetId`.
- **Shared settings that matter here** (`SettingScopes.SHARED`): the grid and dock keys,
  `glance_placement`, `glance_height_rows`, `pref_add_icon_to_home`, `workspace_screen_order`.
- **Safety nets already in place:** `FoldLayoutBackup` (table copy before DIY or precision
  changes), `SafetyBackups` (whole backup before restore or import, with widget ids kept alive for
  Undo), `GlanceReflowUndo`, grid migration that never deletes widgets (77f6bb7).

The external review (31 Dec) said to keep the shared model because the alternative is a deep fork
of the model. That holds for a full second model. It does not hold for the option chosen below,
which keeps one model.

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
  change has to reach both models. Doubling it means forking Dagger wiring,
  `ModelLauncherCallbacks`, `ItemInstallQueue`, `LoaderTask`, the binder, and the widget host
  lifecycle.
- Highest effort and the widest rebase surface against Lawnchair. Two loads at start.
- **Rejected:** most cost, most drift, and two models drifting apart is its own data risk.

### C. One database, one model, each item tagged with its screen

Keep one file and one model. Every item belongs to a layout: **cover** or **inner**. The model
loads both; binding shows only the layout of the screen in use. A fold binds the other layout
from memory, exactly as today's fold binds the same layout from memory.

| | C1: `layout` column on `favorites` | C2: a second table, `favorites_inner` |
|---|---|---|
| Schema | new column; needs `SCHEMA_VERSION` bump or ALTER | same schema as `favorites`, new table in the same file |
| Older Origami build (downgrade, or restoring this backup on an old build) | sees both layouts as one, items overlap, the loader's placement check **deletes** the overlaps | ignores the table; the cover layout loads untouched |
| Launcher3 grid migration, restore, ghost-widget clean-up | must learn the column everywhere | only touch `favorites`; inner table handled by our code |
| Backup | carried in the file | carried in the file |

### Status quo, with smaller fixes

Patching the seams only (for example, moving items off the cover's empty page-1 rows) moves home
items, still caps the grid at one size, and does not give independent pages. Not enough.

## Decision: Option C2 (approved 31 Dec)

Behind a switch, off by default.

- **Same home screen on both screens** (on by default): today's behaviour, only `favorites` is
  used, the inner screen keeps its two-panel pairing. It sits next to **Same settings on both
  screens** at the top of Settings, as its own switch, since Alex keeps settings separate and may
  want layouts mirrored, or the other way round.
- **Off:** the cover uses `favorites`, the inner screen uses `favorites_inner` as **one wide
  page**.
- Turning it back on shows the cover's layout on both screens (inner back to two panels) and
  **keeps** the inner table as it is. Turning it off again later offers the inner layout as it was,
  or a fresh copy of the cover. Nothing is deleted by the switch, in either direction.

## Inner screen: one wide page

In separate mode the inner home is a single page across the whole screen, like One UI's main
screen. Alex can still lay it out as if it were two halves; nothing stops him. One wide page
removes the seam for widgets across the middle, the DIY free canvas, the full-width Glance and the
cover-only dock width.

**How, in code.** The review suggested `isTwoPanels = isTablet && isMultiDisplay &&
!separateLayouts`. Checked against main, that is the wrong switch: `isTwoPanels` (computed in
both `DeviceProfile` and `DeviceProperties`) also picks `InvariantDeviceProfile.DisplayOptionSpec`
(inner hotseat, all-apps, folder and workspace specs, `numShownHotseatIcons`,
`numAllAppsColumns`), the two-pane widget picker (`WidgetsTwoPaneSheet`,
`WidgetRecommendationsView`), `DropTargetBar`, `FoldDrawerLayout`, `OverviewState` and the layout
importer. Turning it off would change the inner drawer, folders, dock and widget picker too.

Instead `isTwoPanels` stays as it is (it describes the device), and the home workspace gets its
own question, `DeviceProfile.isWideHome()` (inner screen and separate layouts on):

- `Workspace.getPanelCount()` / `isTwoPanelEnabled()` return 1 / false when it is true;
- `ModelCallbacks` stops pairing pages (the `isTwoPanels` checks at its page-pair and
  default-page paths);
- the inner `CellPosMapper` is the plain one, since `favorites_inner` stores real wide
  coordinates (x from 0 to the inner column count). Launcher3's own `FOLDABLE_SINGLE_PAGE` debug
  flag shows every place that has to agree (`Workspace`, `ModelCallbacks`, `Launcher`,
  `WorkspaceStateTransitionAnimation`); we follow those spots with our runtime check, but not the
  flag's `TwoPanelCellPosMapper`, which still stores two half pages;
- Origami code that assumes the pair drops it on a wide page: `GlanceOverlay`'s paired slot,
  the page-1 Glance reservation, the DIY free-canvas seam, page indicators.

The result the review asked for holds: panel count 1 in separate mode, two-panel pairing
untouched with Same home screen on.

## What changes in the code

- **Item ownership.** `ItemInfo` gets a `layout` (cover / inner). The loader reads both tables
  into one `BgDataModel`. Ids stay unique across both tables: `DatabaseHelper.generateNewItemId`
  and the max-id query read both.
- **Writes routed by `item.layout`.** Every write goes through `ModelWriter` →
  `ModelDbController` (insert, update, `deleteItemsFromDatabase`), which today hardcodes
  `Favorites.TABLE_NAME`. Each call picks the table from the item's layout. New items take the
  layout of the screen in use.
- **Background tasks change both layouts; UI callbacks only the shown one.** Keeping one
  `BgDataModel` means an app install, update, removal or shortcut change already reaches items in
  both layouts: `PackageUpdatedTask` walks every item (`updateAndCollectWorkspaceItemInfos`),
  removals go `ModelTaskController.deleteAndBindComponentsRemoved` →
  `ModelWriter.deleteItemsFromDatabase` (also used by `SessionFailureTask`), and
  `ShortcutsChangedTask`, `CacheDataUpdatedTask`, `PackageInstallStateChangedTask` update items in
  place. Their database writes go through the routed `ModelWriter`. The UI callbacks they send
  (`bindItemsUpdated`, `bindItemsAdded`, `bindWorkspaceComponentsRemoved`) skip items whose
  layout is not the one shown; the hidden layout picks up the change on its next bind from memory.
- **Per-layout page bookkeeping.** Both tables use screen ids 0, 1, 2..., so everything that
  talks about pages is scoped to one layout:
  - page order: `workspace_screen_order` (`LauncherPrefs.WORKSPACE_SCREEN_ORDER`, shared today)
    gets an inner twin, `workspace_screen_order_inner`, read by `WorkspaceData` and written by
    `ModelWriter.persistWorkspaceScreenOrderSync`;
  - new page ids: `DatabaseHelper.getNewScreenId()` (via `ModelDbController.getNewScreenId`;
    `MAX(screen)` over `favorites` today) takes a layout and reads that table. Its callers
    (`WorkspaceItemSpaceFinder`, `GlancePlacementMigration`, `GlanceReflowUndo`) pass one;
  - empty-page clean-up (`Workspace.removeExtraEmptyScreen` / `stripEmptyScreens`) and the
    default page work on the shown layout only;
  - free-space search: `WorkspaceItemSpaceFinder` looks only at items and pages of the target
    layout, with that layout's grid and Glance rows.
- **Grid per layout.** The inner grid gets its own keys (`pref_foldInnerWorkspaceRows`,
  `pref_foldInnerWorkspaceColumns`, inner-only scope). `InvariantDeviceProfile` keeps both grids;
  each `DeviceProfile` takes its own when it is built. View code reads the grid from the
  `DeviceProfile` instead of `inv.numColumns` / `inv.numRows` (82 reads in 22 files on current
  main); model code asks for the grid of a layout (`idp.gridOf(layout)`).
- **Model state stays still on a fold.** `toModelState()` must hold both grids and both dock sizes,
  so a fold never reads as a model change. If it did, Launcher3 would reload from the database.
- **Database file name pinned.** In separate mode the file name no longer follows the cover's grid
  or dock count (the stored `DB_FILE` is kept). Grid or dock size changes for either screen are
  done in place by our own reflow, so Launcher3's file-to-file grid migration never runs on one
  layout while carrying the other.
- **Placement check per layout.** `LoaderCursor.checkItemPlacement` and the loader's occupancy are
  computed per layout, with that layout's grid and Glance rows. This is the line that would delete
  inner items if it judged them against the cover's grid. It is the first thing to test.
- **Empty database.** `FineGridDb.onEmptyDbCreated` drops `fold_meta`, item styles and the
  `FoldLayoutBackup` tables when `favorites` is created empty. With C2 it must decide
  `favorites_inner` too: drop it only when the whole file is new, never when only `favorites` was
  reset.

## Widgets

One widget host (`LauncherWidgetHolder`), as now. What changes is who owns each `appWidgetId`.

- **Widgets added on one screen** get their own `appWidgetId`, bound and configured as now. They
  exist only in that screen's layout.
- **Widgets copied by the migration** start **linked**: the inner row uses the same
  `appWidgetId` as the cover's. Only one screen is shown at a time, so only one host view exists,
  which is what happens today (one widget, resized on each fold). Linked widgets keep their setup,
  need no bind prompt and add no extra updates.
- **Linked widgets keep their own position and size on each screen.** Each table stores its own
  cell, `spanX` and `spanY`; on every bind the view gets the shown screen's size
  (`WidgetSizes.updateWidgetSizeRanges`, as `Launcher`, `Workspace` and `AppWidgetResizeFrame`
  already do). Moving or **resizing a linked widget on one screen never unlinks it** and never
  changes the other screen's copy. (v1 said a resize unlinked; that would wipe the setup of every
  widget the moment Alex widens it on the new inner grid.)
- **Unlinking only on request:** "Make separate" or "Reconfigure for this screen" in the widget's
  menu. That screen's row gets a new id: `allocateAppWidgetId`, then `bindAppWidgetIdIfAllowed`
  with the same provider, user and size options. Origami is not a system app, so that bind
  returns false unless Alex has granted Origami the bind permission before; the code never assumes
  it succeeds. On false it does what `LayoutImporter.insertWidget` does: keep the allocated id,
  mark the row `FLAG_ID_NOT_VALID | FLAG_ID_ALLOCATED`, and show it as "Tap to finish setup", which
  asks for the permission with `ACTION_APPWIDGET_BIND` (as `ImportLayoutViewModel` and
  `LauncherWidgetHolder` do) and then opens the widget's setup. Android cannot copy a widget's own
  setup to a new id, so a widget that needs setup asks for it once; widgets whose setup is
  optional are simply bound. The other screen keeps the old id and its setup. If anything fails,
  the row keeps the linked id: unlinking never leaves a widget with no id.
- **Widget stacks.** A stack's children are widget rows with `container` = the stack's id, so the
  migration remaps stack children exactly like folder children (new ids, `container` pointing at
  the new stack row, children's `appWidgetId`s linked). A stack is edited per screen (add, remove,
  reorder, auto-rotate) like a folder. Removing a widget from a stack goes through
  `ModelWriter.deleteWidgetInfo` and then `WidgetStackUsage.forget`; both go through the reference
  check below, so removing a stack member on one screen never kills the other screen's member or
  its tap history. (`WidgetStackController`'s other two `deleteAppWidgetId` calls drop an id it
  has only just allocated for a stack that went away; they go through the check too, which lets
  them through because no row refers to the id.)
- **Deleting: one reference check.** An id is deleted from the host, and forgotten by
  `WidgetStackUsage`, only when no row in `favorites`, `favorites_inner`, the `FoldLayoutBackup`
  tables, or a reserved safety backup refers to it. Every `deleteAppWidgetId` in our build goes
  through it: `ModelWriter.deleteWidgetInfo`, the `Launcher` removal paths,
  `DatabaseHelper.removeGhostWidgets` (it must read `favorites_inner` and the backup tables, or it
  deletes the inner screen's widgets on the next load), `WidgetHostViewLoader`,
  `LauncherWidgetHolder`, `WidgetStackController`, `RestoreDbTask` and `LayoutImporter`.
- **Lookups by id.** Code that finds a widget by `appWidgetId` and stops at the first match must
  not assume one row per id. In the model that is fine today (no such loop in `BgDataModel` or
  `PackageUpdatedTask`). The ones that matter: `Workspace.removeWidget` /
  `getWidgetForAppWidgetId` (view level, only the shown layout has views: correct as is, kept), and
  `RestoreDbTask.restoreAppWidgetIds` (system restore), which remaps ids in `favorites` only and
  **deletes the new id when no `favorites` row matched**. It must remap both tables and check both
  before deleting, or an inner-only widget dies on the next phone restore.
- **View reuse on a fold.** Host views stay in `LauncherWidgetHolder.mViews`, one per id. On a fold
  the bind reuses the view for a linked id (`attachViewToHostAndGetAttachedView` /
  `recycleExistingView`) instead of inflating a new one. Before it is added to the new
  `CellLayout` it is removed from its old parent, and it gets `updateWidgetSizeRanges` for the new
  screen's spans straight away, so it never draws at the old shape. The built-in Glance is a
  custom widget and is not recycled through the host, as now. Separate ids on the hidden screen
  still receive updates; their views are kept, not drawn.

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

## New apps ("Add new apps to home")

**Decision (31 Dec, later answer wins):** an installed app's icon goes on the **screen in use**
only, like One UI with mirroring off. (Alex first said both screens; after reading the review he
agreed with screen in use.)

- `ItemInstallQueue` stamps the layout of the screen in use **when the item is queued**, not when
  the queue is flushed, so folding before the flush does not move it. The queue is persisted
  (`PersistedItemArray("apps_to_install")`), so the stamp is stored with each entry; old entries
  without a stamp go to the cover.
- The flush (`AddWorkspaceItemsTask` → `WorkspaceItemSpaceFinder`) places it in that layout.
- `pref_add_icon_to_home` stays one setting for both screens.

## Glance

- Reserved rows are worked out per layout: `GlancePlacement.reservedRows(layout, screenId)`.
- **Inner (one wide page):** a full-width Glance is one item across the wide page 0. No pair, no
  `GlanceOverlay` paired slot, no reserved rows on a second page.
- **Cover:** reserves only what the cover's own placement asks for (page 0, or every page). The
  empty rows on the cover's second page go away. Nothing moves: those rows become free cells.
- **Glance height per screen (new in v2).** `glance_height_rows` and `glance_placement` are shared
  today (`SettingScopes.SHARED`) because both screens shared one table; v1 wrongly said height was
  already per screen. In separate mode each layout has its own rows, so both become per screen
  (for example 1 row on the cover, 3 on the inner screen). With Same home screen on they stay
  shared. A height change runs the existing Glance reflow (with `GlanceReflowUndo`) on that
  screen's table only. Done in M2 (reserved rows) and M5 (the settings).
- `GlancePlacementMigration` and the "Move anywhere" Glance widget run per table; each layout can
  hold its own free Glance.

## Dock

- Each layout has its own dock rows (container hotseat in its own table), so the cover and inner
  dock counts are independent. The rule that the database keeps enough slots for the larger
  screen is no longer needed in separate mode.
- `HomeDockStyle` works on each layout's own list. Lowering a count still never deletes: items past
  what fits stay stored and hidden, as now.

## Fine grid (DIY)

- The multiplier stays one value for the file (`fold_meta`). `FineGridDb.ensure()` converts
  **both** `favorites` and `favorites_inner` in the same exclusive transaction as the multiplier
  write, each with its own rows × columns and its own `GlancePlacement.reservedRows(layout,
  screenId)` when converting down. If either table fails, neither changes.
- `prepareForGridMigration` and `markWholeCells` take a table.

## Backup, restore and import

- **Backups** (`.origamibackup`) copy the database file, so `favorites_inner` comes along. The
  switch's state and the inner page order go with the settings.
- **Restoring a backup made before separate layouts** gives one layout. A safety backup is taken
  first (as now), the switch goes back to Same home screen, and "Undo last restore" brings the
  separate layouts back.
- **Restoring on an older build** loads the cover layout only (C2), nothing lost.
- **`FoldLayoutBackup`** copies both tables (`favorites_inner_fold_backup`) and restores both.
- **Restore's widget re-binding** (`RestoreDbTask`, the restore fixes) handles ids in both tables,
  including linked ids shared by two rows (see Widgets: it must not delete an id that only the
  inner table uses).
- **Import layout** asks for a target: Cover, Inner or Both. Alex's One UI cover layout
  (`fold/layouts/oneui-cover-example.json`, renamed in #50) goes to Cover. The import's Undo
  snapshot covers the table it writes.

## Migration (turning separate layouts on)

Behind the switch; nothing runs until Alex turns Same home screen off.

1. **Snapshot.** A `SafetyBackups` backup (reason "separate layouts") and a `FoldLayoutBackup`
   table copy. If either fails, nothing changes and the switch stays on.
2. **Copy, in one exclusive transaction.** Create `favorites_inner` and copy every row of
   `favorites` with new ids:
   - **Dock and folder/stack contents:** copied as they are, with folder and widget-stack children
     remapped to the new container ids.
   - **Desktop pages, paired onto the wide grid:** the inner grid starts at today's rows and
     **twice today's columns**. Each pair of pages the inner screen shows today (the same pairs
     `ModelCallbacks` makes: an even page and the page after it) becomes one wide page: the left
     page keeps its cells, the right page's cells move right by today's column count (times the
     fine-grid multiplier when DIY is on). Pages 0+1 → inner page 0, 2+3 → inner page 1, and so on;
     an unpaired last page fills the left half. The inner page order is written to
     `workspace_screen_order_inner`.
   - **Full-width Glance:** becomes one item across inner page 0.
   - **Widgets copied linked** (same id); styles and stickers copied with the new ids and pages.

   `favorites` itself is not written: the cover's layout is byte for byte what it was.
3. **Check.** Count items per type in both tables (apps, shortcuts, folders, folder children,
   widgets, stacks, stack children, dock); they must match. No two items on an inner page may
   overlap. If anything is off, roll back and log under `FoldHome`.
4. **Switch.** The inner screen binds `favorites_inner` as one wide page. Because of the pairing it
   looks exactly as it did the moment before. The cover's empty Glance rows on page 1 are now free
   cells.
5. **Undo.** "Cover and inner screen now have their own home screens. OK / Undo." Undo turns the
   switch back on and clears `favorites_inner` (it is only a copy; linked widget ids stay because
   the cover still uses them). After the first change on either screen, Undo stays in Backup &
   restore as **Restore home from before separate layouts**, which uses the snapshot from step 1.

**Why pairing, not 1:1.** Copying page for page would make every half page a whole wide page,
half empty, double the inner page count and change what Alex sees on the first unfold. Pairing
keeps the screen exactly as it was, cannot overlap (the halves never shared cells), and needs no
placement decision, so nothing can be dropped. 1:1 is only simpler in code by one x offset.

Changing either screen's grid later is an in-place reflow of that table: snapshot first, items
keep their order, anything that doesn't fit goes to the next free spot or a new page, never
deleted, with Undo.

## Fold speed

- **Target:** a fold is no slower than build 390 today. No database read on a fold, the bind on
  the main thread no more than one frame (16 ms) slower than today for Alex's layout, and no widget
  inflated again on a fold for a widget already shown since start.
- **How it stays instant:**
  - both layouts are loaded at start and stay in `BgDataModel`;
  - model state doesn't change on a fold (both grids in `toModelState`), so the fold takes the
    existing bind-from-memory path;
  - per-layout item lists are kept ready, so the bind doesn't filter the whole model;
  - widget host views are reused by id, detached and resized as above;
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

| Risk | Guard |
|---|---|
| Loader judges inner items against the cover's grid and deletes them | placement and occupancy per layout; test with a smaller cover grid than inner |
| Ghost-widget clean-up deletes the inner screen's widget ids | one reference check across both tables, backup tables and reserved ids |
| Deleting a linked widget (or stack member) on one screen kills the other | delete the id, and forget its stack usage, only when no row refers to it |
| Resizing a linked widget wipes its setup | resizing never unlinks; only "Make separate" does |
| Unlinking fails because the bind isn't allowed | keep the new id as "Tap to finish setup" via `ACTION_APPWIDGET_BIND`; on any failure keep the linked id |
| System restore deletes inner-only widget ids | `RestoreDbTask` remaps and checks both tables |
| Pages of the two layouts mixed up (same screen ids) | page order, new page ids, empty-page clean-up and free-space search per layout |
| Background task updates the hidden layout's views or writes to the wrong table | callbacks filtered by layout; writes routed by `item.layout` |
| Launcher3 grid migration runs on a file holding both layouts | file name pinned in separate mode; our own per-table reflow |
| Fine grid converts one table and not the other | both in one transaction with the multiplier |
| `favorites` recreated empty takes the inner table with it | `onEmptyDbCreated` keeps `favorites_inner` unless the whole file is new |
| Downgrade | C2: older builds ignore `favorites_inner` |
| Fold mid-drag writes into the wrong layout | cancel and return the item before binding |
| Migration half done | one transaction, counts and overlap checked, rollback |
| Bulk operation drops items silently | a guard compares item counts per table before and after every bulk write (migration, reflow, import, restore, fine grid conversion) and aborts with a log line if anything is missing |

Other risks: more memory for the hidden screen's widget views (small for Alex's layout; measured in
M7); upstream rebase surface in the 22 files that read the grid and the `ModelCallbacks` /
`Workspace` single-page checks (mechanical, commits of their own).

## Tests

- **JVM unit tests** (`fold/tests`, pure Kotlin, like the existing ones):
  `LayoutCopyTest` (every row copied, ids remapped, folder and widget-stack children, styles,
  original untouched), `WidePagePairingTest` (0+1 → 0, 2+3 → 1, odd last page, fine-grid offset,
  no overlaps, full-width Glance), `WidgetRefCountTest` (linked, unlinked, deleted on one screen,
  stack member removed on one screen, ghost clean-up, `WidgetStackUsage.forget`),
  `WidgetUnlinkTest` (resize keeps the link; "Make separate" with bind allowed / refused / failed),
  `LayoutRoutingTest` (writes land in the right table), `PageScopeTest` (screen order, new page id,
  empty-page clean-up and free-space search per layout), `GlanceReservedRowsTest` per layout (the
  cover's page 1 reserves nothing; per-screen height), `DockPerLayoutTest`, `LayoutReflowTest`
  (grid shrink never deletes), `FineGridBothTablesTest`, `InstallQueueLayoutTest` (stamped at
  queue time, survives a fold and a restart), `SeparateLayoutsMigrationTest` (snapshot, copy,
  Undo, restore), `ModelStateFoldTest` (a fold never changes model state).
- **Linked ids through the model tasks (M1 and M4):** with one widget linked in both tables,
  `PackageUpdatedTask` OP_UPDATE / OP_ADD (provider ready) updates both rows and binds only the
  shown one; OP_REMOVE / OP_UNAVAILABLE and `SessionFailureTask` (both through
  `deleteAndBindComponentsRemoved`) remove both rows and delete the id once, after the last row.
  M1 tests the model and routing side (written against the extracted logic in `fold/tests`), M4 the
  UI-callback and reference-check side, and both run again in Robolectric (Stage G).
- **Robolectric** (Stage G, approved 31 Dec): the real `DatabaseHelper` and loader on golden
  database files: Alex's current layout, a fine-grid layout, one with work-profile folders, one
  with a free Glance, one with a widget stack. Load, migrate, fold, unfold, check every item is
  still there.
- **Downgrade test:** a database with `favorites_inner` opened by the build 390 loader code path
  loads the cover layout with every item.
- **On the phone** (Alex): turn separate on and check nothing moved; resize a widget on the inner
  screen and check it kept its setup on both; "Make separate" one widget; change the inner grid;
  fold and unfold 30 times quickly; add, move and delete a widget and a stack member on each
  screen; install an app while unfolded, then fold before it lands; restore an old backup and Undo;
  send a debug log after first start.

## Milestones

Effort in working days, CI as the compiler. Each stage is its own `fold/*` branch and draft PR
into main; nothing reaches users until the switch is shown.

| Stage | What | Effort |
|---|---|---|
| M0 | Baseline fold timings on Alex's phone; golden database files (incl. widget stack); guard (item counts) | 0.5-1 |
| M1 | Storage: `favorites_inner`, shared id generator, `ItemInfo.layout`, loader reads both, `ModelWriter`/`ModelDbController` writes routed; per-layout screen order and new page ids; `onEmptyDbCreated`; linked-id model-task tests; hidden developer switch only | 3-4 |
| M2 | One wide inner page (`isWideHome`, panel count 1, pairing off, plain cell mapper, Origami pair assumptions); bind per layout with filtered UI callbacks; grid per layout in `DeviceProfile` (22 files); placement check, free-space search and empty-page clean-up per layout; dock and Glance reserved rows per layout | 5-6.5 |
| M3 | Migration: snapshot, copy with pairing onto the wide grid, folders and widget stacks remapped, linked widgets, counts and overlap check, Undo, restore path; switch in Settings | 2.5-3 |
| M4 | Editing per screen: drag and drop, folders, stacks, pages, install queue (stamped at queue time), widget add/delete with the reference check, "Make separate" with bind fallback, view reuse detach + resize, fold mid-drag; linked-id callback tests | 2.5-3.5 |
| M5 | Inner grid and dock settings; per-screen Glance height and placement; in-place reflow on grid change; fine grid for both tables | 2-2.5 |
| M6 | Backup, restore (`RestoreDbTask` both tables), import target, `FoldLayoutBackup` for both tables | 1.5-2 |
| M7 | Speed: widget view reuse, unfold animation content, memory check; device test round | 1.5-2.5 |

**About 18-25 working days** of work plus Alex's test rounds (v1 said 13-17). The increase is the
one wide inner page (M2), the per-layout page bookkeeping and callback filtering (M1, M2), widget
stacks and unlinking with a bind fallback (M3, M4), and both-table restore and fine grid (M5, M6).
M1 and M2 are the risky ones; M2 touches the most files.

## Decisions (Alex, 31 Dec 2026)

1. **Option C2** approved (after the review, ~22:15).
2. **Inner layout:** one wide page in separate mode (22:09; "either is fine", apps can still be
   placed as if two pages). Two-panel pairing unchanged with Same home screen on. Migration pairs
   pages onto the wide grid.
3. **Copied widgets:** stay linked (same widget, same setup) across their own positions and
   sizes. Resizing never unlinks; only "Make separate" / "Reconfigure for this screen" gives that
   screen its own copy. (22:09 default, sharpened by the review.)
4. **New app installs:** icon goes on the **screen in use** only, stamped when queued. Alex said
   "both screens" at 22:09, then agreed with the review's "active screen only"; the later answer
   wins.

## Review check (review of 31 Dec, checked against origin/main 1618356)

**Right, folded in:** do not unlink on resize; `bindAppWidgetIdIfAllowed` can return false for a
non-system launcher, fall back like `LayoutImporter` (`FLAG_ID_NOT_VALID | FLAG_ID_ALLOCATED`,
tap to set up, `ACTION_APPWIDGET_BIND`); widget stacks missing from migration and the delete
guard; `WidgetStackUsage.forget`; `workspace_screen_order` is shared (`SettingScopes.SHARED`);
writes are hardcoded to `favorites`; `glance_height_rows` is shared, so v1's "already per screen"
was wrong; `FineGridDb.ensure()` must convert both tables; stale layout path (now
`fold/layouts/oneui-cover-example.json`); widget view reuse by id in `LauncherWidgetHolder.mViews`;
the estimate.

**Wrong or off, corrected here:**

- **`isTwoPanels = ... && !separateLayouts`:** the outcome (one wide page) is right, the switch is
  not. `isTwoPanels` also chooses the inner screen's display spec (dock, drawer, folder and
  workspace specs), the two-pane widget picker, the drop target bar and the drawer layout. The plan
  keeps it and adds a home-only `isWideHome()` instead (see "Inner screen: one wide page").
- **`DeletePackageItemTask` does not exist** in this tree. Removals go through `PackageUpdatedTask`
  (OP_REMOVE / OP_UNAVAILABLE) and `SessionFailureTask` into
  `ModelTaskController.deleteAndBindComponentsRemoved`. The tests target those.
- **"Loops that break on the first `appWidgetId` match" in `BgDataModel`, `PackageUpdatedTask`,
  `AppWidgetsRestoredReceiver`:** none there. `BgDataModel` has no id lookup, `PackageUpdatedTask`
  walks every item, and `AppWidgetsRestoredReceiver` only stores the old→new id map. The
  first-match lookups are `Workspace.removeWidget` / `getWidgetForAppWidgetId`, which only see the
  shown layout's views, so they are correct. The real landmine is next door:
  `RestoreDbTask.restoreAppWidgetIds` remaps `favorites` only and deletes the new id when no
  `favorites` row matched. Added to Widgets, Risks and M6.
- **`DatabaseHelper.generateNewScreenId()`** is `DatabaseHelper.getNewScreenId()` (via
  `ModelDbController.getNewScreenId`). Same point, right name.
- **"Origami already has the persistent bind grant" path:** true but rare on a fresh install;
  the plan treats refusal as the normal case.

**Found while checking, not in the review:**

- `FineGridDb.onEmptyDbCreated` drops the Origami tables when `favorites` is created empty; it must
  not take `favorites_inner` with it unless the file is new.
- `ItemInstallQueue` persists its queue (`apps_to_install`), so the screen stamp is stored with
  each entry.
- Upstream's `FOLDABLE_SINGLE_PAGE` debug flag already marks every place a single wide page has to
  agree; it is the map for M2 (its `TwoPanelCellPosMapper` is not reused).
- The built-in Glance is a custom widget and is never recycled through the widget host; view reuse
  leaves it as it is.
- Grid reads on current main: 82 in 22 files (v1 said about 86 in 24).
