# DIY fine grid (Good Lock "Home Up" style)

Settings → Home screen → Layout → **Fine grid (DIY)**, with **Precision** 2×, 3× or 4× (default 4×).

With it on, every cell of the home screen grid is split into N × N invisible sub-cells. Apps,
folders and widgets snap to sub-cells while dragging, widgets resize one sub-cell at a time, and a
faint dot grid (brighter dots where whole cells meet) shows while something is dragged or a
widget's resize frame is open, with a light haptic tick on every new sub-cell. Long-press an app
or folder → **Resize** for its own icon size (60–160 %), label on/off and (fine grid only) how many
sub-cells it takes. Long-press a widget and let go → **Scale contents** (70–130 %) for widgets
that don't resize nicely.

It is one global setting: cover screen and inner screen share one grid (Launcher3 keeps one
database for both), so each inner panel uses the same multiplier. Per-page grids were rejected as
fragile (drag between pages, two-panel pairs, grid migration all assume one grid size).

## How it is stored

| What | Where |
| --- | --- |
| Setting | `pref_foldFineGrid` (1 = off, 2–4 = multiplier), `pref_foldFineGridLast` (precision to restore) |
| Grid in use | `InvariantDeviceProfile.numColumns/numRows` = logical × N (sub-cells); `foldGridMultiplier` = N; `getLogicalColumns()/getLogicalRows()` = the grid set in Settings |
| Item positions | the normal `favorites` table, `cellX/cellY/spanX/spanY` in sub-cells for desktop items |
| Multiplier the rows were written with | table `fold_meta` (`grid_multiplier`) in the **same database file** |
| Per-item size | table `fold_item_style(item_id, icon_scale, hide_label, widget_scale)` in the same file |

The database **file name** (`launcher_<rows>_<cols>_<hotseat>.db`) and the grid-migration state
(`migration_src_workspace_size`, `DeviceGridState`) use the **logical** grid only, so turning the
fine grid on or off is never seen as a new grid: no Launcher3 grid migration runs and nothing is
reset. Both side tables live in the launcher database file, so Backup & restore (which copies that
file) carries them along.

## Conversion

`FineGridDb.ensure()` runs in `LoaderTask` on the model thread, right after the default layout is
loaded and before the Glance placement pass and the items are read. If the stored multiplier
differs from the grid's, every **desktop** row is converted inside one exclusive SQLite
transaction that also writes the new multiplier, so a crash can't convert twice. Dock and folder
contents are never touched. Previews (sanitizeData = false) never convert.

Rules, from multiplier a to b (scale = b / a):

- **Up (1 → N)**: exact. `x·N, y·N, spanX·N, spanY·N`. An app 1×1 becomes N×N, a widget w×h
  becomes wN×hN. Disjoint items stay disjoint; nothing moves visually.
- **Down (N → 1, or N → M)**: rounded to the nearest cell, spans at least 1, clamped into the grid
  and below the Glance rows. Then items are placed again, widgets first and biggest first: an item
  whose rounded spot is taken goes to the nearest free spot of its size on the same page, or to the
  first new page with room. With **Allow widget overlap** on, widgets keep their spot (they may
  overlap, as the user built it) and icons only avoid other icons.
- **Widget stacks**: the stack row is converted; its member widgets take the stack's new span.
- **Glance**: reserved rows become rows × N (`CellLayout`, loader occupancy, auto-placement,
  `GlancePlacementMigration`, the "Move anywhere" widget's spans).
- **No meta table** (a database restored or copied without it): the stored value is assumed to be
  1; if the rows don't fit the grid at that multiplier, the smallest multiplier they fit is used.

Visual position is exact because the sub-cell border equals the normal border: a sub-cell is
`(cell − (N−1)·border) / N` wide, so N sub-cells plus N−1 borders = one cell.

### Grid size changes, import, defaults

- **Changing rows/columns with the fine grid on**: before Launcher3's grid migration reads the old
  database, `ModelDbController` converts it to whole cells (`prepareForGridMigration`); the migrated
  database is marked whole-cell and the next load converts it up again. Sub-cell positions are
  rounded in the process (same rules as turning it off).
- **Empty database / default layout**: `DatabaseHelper.createEmptyDB` drops both side tables; the
  default layout (AutoInstallsLayout, logical grid) is written in whole cells and converted up.
- **Import layout**: plans in whole cells; rows are written in sub-cells (positions and spans × N,
  auto-placement prefers cell-aligned spots). The undo snapshot records the multiplier and restores
  it, so undo after toggling still converts correctly.

## Drag and drop

`Workspace` adapts an icon-like item's spans to the layout it is over: N×N (or its own footprint,
if it started on the desktop) over the desktop, 1×1 over the dock; on drag end anything that left
the desktop goes back to 1×1. New items from installs, "Add to home", shortcuts and Lawndeck take
N×N. New folders take the footprint of the icon they replace. `ModelWriter.moveItemInDatabase`
now also writes spans (icons in the dock/folders are written 1×1). Folder-creation radius and
visual centre are measured on the icon's whole footprint.

## Sizes shown to the user

The grid counts sub-cells, so widget provider spans and resize spans are in sub-cells too. Every
size the user reads is shown in whole cells (`FineGrid.displaySpan`: sub-cells ÷ N, rounded up,
at least 1): the widget picker and its "Add" sheet (`WidgetCell`, text and content description),
the resize frame's spoken "resized to" announcement (only when the whole-cell size changes) and
the widget list of Import layout. The widget stack edit sheet shows no sizes. The only place
sub-cells are shown is the **Resize** sheet's footprint slider, where that is the point.

## Per-item size

Stored per favorites id in `fold_item_style`, cached in memory (`FoldItemStyles`), pruned for
deleted ids on every load. Applied in `CellLayout.addViewToCellLayout` (desktop only, so an icon
moved to the dock is drawn normally):

- App icons: `BubbleTextView.setFoldIconScale()` changes the drawn icon size; label off via
  `shouldTextBeVisible()`.
- Folders: the whole folder icon is scaled around its centre (label scales with it); label off via
  `FolderIcon.setTextVisible`.
- Icons whose size, label or footprint differ from one cell are centred vertically in their area.
- Widgets: `DeviceProfile.getAppWidgetScale()` multiplies the scale-to-fit, so the widget is laid
  out at its cells ÷ s and drawn at s (bigger s = bigger contents). Not offered for widget stacks.

Styles don't follow an item through a rows/columns change (Launcher3's migration copies only the
favorites table).

## Known limits / untested

- Not run on a device yet (CI build only).
- Down-conversion is lossy by nature (sub-cell offsets are rounded); turning it back on restores
  whole-cell positions, not the earlier sub-cell ones.
- Hybrid-hotseat education (Pixel predictions moving dock icons to the desktop) still writes 1×1.
- 4× on a grid with large borders makes very narrow sub-cells; widget minimum sizes still resolve
  correctly but dragging feels finer than needed — 2×/3× are there for that.
