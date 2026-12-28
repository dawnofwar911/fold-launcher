# DIY fine grid (Good Lock "Home Up" style)

Settings → Home screen → Layout → **Fine grid (DIY)**, with **Precision** Free, 2×, 3× or 4×
(default 4× from Settings; DIY mode defaults to Free). Home screen long-press → **DIY mode** is
the Good Lock style free canvas described in [DIY mode: free canvas](#diy-mode-free-canvas).

With it on, every cell of the home screen grid is split into N × N invisible sub-cells. Apps,
folders and widgets snap to sub-cells while dragging, widgets resize one sub-cell at a time, and a
faint dot grid (brighter dots where whole cells meet) shows while something is dragged or a
widget's resize frame is open, with a light haptic tick on every new sub-cell. Long-press an app
or folder → **Resize** for its own icon size (40–250 %), label on/off and (fine grid only) how many
sub-cells it takes. Long-press a widget and let go → **Scale contents** (70–130 %) for widgets
that don't resize nicely.

It is one global setting: cover screen and inner screen share one grid (Launcher3 keeps one
database for both), so each inner panel uses the same multiplier. Per-page grids were rejected as
fragile (drag between pages, two-panel pairs, grid migration all assume one grid size).

## How it is stored

| What | Where |
| --- | --- |
| Setting | `pref_foldFineGrid` (1 = off, 2–4 or 24 = multiplier; 24 is "Free"), `pref_foldFineGridLast` (precision to restore) |
| DIY mode toggles | shared prefs `fold_diy_mode`: `snap`, `grid`, `precision` (last DIY precision, default 24) |
| Grid in use | `InvariantDeviceProfile.numColumns/numRows` = logical × N (sub-cells); `foldGridMultiplier` = N; `getLogicalColumns()/getLogicalRows()` = the grid set in Settings |
| Item positions | the normal `favorites` table, `cellX/cellY/spanX/spanY` in sub-cells for desktop items |
| Multiplier the rows were written with | table `fold_meta` (`grid_multiplier`) in the **same database file** |
| Per-item size and z order | table `fold_item_style(item_id, icon_scale, hide_label, widget_scale, z_order)` in the same file (`z_order` is added with `ALTER TABLE` to older tables) |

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

## DIY mode: free canvas

Alex's ask (Dec 2026): Good Lock's free canvas - drop icons and widgets anywhere with no grid you
can see or feel, overlap freely, resize each one freely - but still able to line things up.

### Free precision and how free positions are stored

Free is not a separate coordinate system: it is the same fine grid with **N = 24**
(`FineGrid.FREE`). A cover-screen cell is about 80–110 dp, so a sub-cell is about 3–4.5 dp:
below what the eye reads as snapping, and positions still live in `favorites.cellX/cellY/spanX/
spanY` (sub-cells) with no side table of pixel offsets. Why 24 and not a pixel table:

- every existing path (loader, conversion, backups, import, widget spans, Glance rows) already
  speaks sub-cells, so Free needed no new storage and converts like any precision;
- 24 is divisible by 2, 3, 4 (and 6, 8): 2×/3×/4× layouts convert **up** to Free exactly, and
  whole-cell widgets keep their exact size both ways;
- pixel offsets would differ between the cover and inner screens (one database, two cell sizes);
  sub-cells scale with the cell like everything else.

Grid sizes at Free: a 5 × 6 cover grid is 120 × 144 sub-cells per page (17,280 cells; a
`GridOccupancy` is 17 KB of booleans per page, two per CellLayout).

### Exact pitch geometry (all fine precisions)

Launcher3 lays cells out with an **int** cell width plus the border. At 24× that breaks twice:
the sub-cell `(cell − 23·border) / 24` is ≤ 0 with a 16 dp border, and int truncation drifts by up
to a pixel per sub-cell (more than 100 px across the page). With the fine grid on, the workspace
`CellLayout` now uses the exact **pitch** `p = (width + border) / count` (a float):
position `x·p`, size `span·p − border`, both edges rounded (`CellLayout.cellToRect`,
`pointToCellExact`, `CellLayoutLayoutParams.setupFoldPitch`, `ShortcutAndWidgetContainer`, the dot
grid, the resize frame's steps). `DeviceProfile.getFoldPitch()` gives the same numbers for widget
sizes (`WidgetSizes.getWidgetSizePx`) and provider spans (`LauncherAppWidgetProviderInfo`, with a
1e-3 tolerance so a float 24.0001 doesn't round a span up). N·p − border = one cell exactly, so
a widget keeps its exact pixel size at 2×, 3×, 4× and Free. Widgets' default and max spans still
round to whole cells (the F1 stack fix). `MultipageCellLayout` (the unused single-page foldable
layout) keeps the upstream geometry.

### Free canvas behaviour

`CellLayout.isFoldFreeCanvas()` is true on desktop pages at Free, or at any fine precision while
DIY mode is on. Then:

- **No reorder, overlap allowed.** `findNearestArea`, `performReorder`, `createAreaForResize`,
  `isNearestDropLocationOccupied`, `hasReorderSolution`, `isOccupied`, `isRegionVacant`
  short-circuit to O(1): the item goes where it is. The upstream search is O(cells²) (it pushes a
  `Rect` per cell and checks it against every earlier one) and would stall a 17k-cell page.
  Glance rows stay reserved (clamped). The item container stops clipping and hit-tests top-most
  first (`ShortcutAndWidgetContainer.getChildAt`, visible children only).
- **Loader**: with the fine grid on, overlapping desktop items are accepted (upstream deletes the
  second one). Converting Free → 2–4× rounds positions but keeps overlaps; only converting to whole
  cells (fine grid off) moves overlapping items apart, as before.
- **Z order**: last moved on top. A drop calls `FoldItemStyles.bringToFront` and
  `CellLayout.foldApplyZ` (child order changed with `detachViewFromParent/attachViewToParent`, so
  widgets aren't re-attached). Bind inserts each item at its z (`foldIndexForZ`). **Bring to
  front / Send to back** are in the long-press popup of apps, folders, widgets and stacks on a
  free-canvas page.
- **Folders** still form: an app held over another app or folder (its footprint) gets the usual
  folder-creation feedback; otherwise the drag is a free placement.
- The dot grid at Free shows quarter-cell dots (a dot per 3 dp would be a haze and ~17k circles a
  frame); the per-sub-cell haptic tick is off (only snap ticks).

### Alignment guides (`FoldSnap`)

While dragging (`Workspace.foldFreeDragOver`), resizing a widget or stack (`AppWidgetResizeFrame`
free path) or resizing an icon (`FoldIconResizeFrame`), the item's footprint (page pixels) snaps
per axis, within 7 dp on screen (divided by the page's spring-loaded scale), to the closest of:

- left / centre / right and top / middle / bottom of every other item on the page;
- the page margins (the item area below the Glance rows) and the screen's centre lines (the drag
  layer's centre mapped into the page);
- equal spacing: the gap to the nearest neighbour in the same row/column matching a gap between
  two adjacent other items, or sitting exactly halfway between both neighbours;
- resizing: another item's width or height.

Alignments win ties over spacing/size. The page draws 1 dp accent lines (every alignment that holds
after the snap, so three icons in a row show one line through all), spacing markers with end ticks
on both gaps, and size markers on both items. One light `CLOCK_TICK` haptic plays when a new snap
engages. The lifted drag view jumps onto the guide (`DragView.setFoldSnapOffset`) and the drop
lands exactly on the snapped cell (`CellLayout.setFoldFreeTarget`, read by every find-nearest
call during that drag, so acceptDrop/onDrop agree with what was shown). Holding a **second
finger** down (`FoldDiyGestures.secondFingerDown`, tracked in `DragLayer.dispatchTouchEvent`) or
turning **Snap** off in the bar places freely. Cost: O(n²) in the items on a page (gap pairs), a
few thousand float compares per move.

### Free resize

- **Apps and folders**: in DIY mode a tap selects (instead of launching) and shows
  `FoldIconResizeFrame` - an outline with four corner handles. Dragging a handle scales the icon
  uniformly (40–250 %) about the opposite corner, the move projected on the diagonal; the footprint
  follows (`round(span·k)`), so the label stays under the icon. A two-finger **pinch** on an icon
  does the same about its centre (`FoldDiyGestures`, which cancels the touch for the children so no
  long press or scroll fires). Saved as `icon_scale` and the spans/position on release.
- **Widgets and stacks**: the resize frame (only from Resize in the popup) moves in sub-cell steps,
  from a quarter cell to the whole page, ignoring the provider's min/max. `foldApplyScale` keeps
  the user's Scale contents unless the widget's laid-out size (cells ÷ scale) would leave the
  provider's range: smaller than its minimum → drawn smaller, bigger than its maximum → drawn
  bigger (`widget_scale`, 30–300 %; the Scale contents sheet keeps 70–130 % unless set further).

### DIY bar and Undo

Precision **Free / 2× / 3× / 4×** (stored, the layout is converted), **Snap** on/off, **Grid**
(dots) on/off, **Undo** and **Done**. `FoldDiyUndo` keeps the last 10 moves and resizes (and z
changes) of the session: place, spans and style before the change; undo works across pages and
skips items that were removed or put in a folder. It is cleared when the precision changes or DIY
mode ends. Done leaves everything where it is (the precision stays). Turning the fine grid off in
Settings asks first: free placement is rounded to whole cells and overlapping items moved apart.

### Widget long-press pre-drag (Dec 2026 fix)

On fold/diy-grid only the `DragController` part is here; the widget popup (`FoldWidgetLongPress`)
lives in test bundle 2.

Long-pressing a widget or stack shows its popup at once (`FoldWidgetLongPress`). The drag used to
start once `DragController`'s distance passed the deep-shortcut threshold, but that distance is the
*path length* of every touch move, so a finger held still with natural jitter crossed it after a
second: the popup vanished, the workspace went spring-loaded and the widget was dropped a few rows
away. The pre-drag now measures the straight-line distance from the long-press position
(`DragController.getFoldDistanceFromPreDragOrigin`) against max(16 dp, 2.5 × touch slop), and
never starts on its own (`shouldStartDrag(0)` is false; a second long-press callback can't start a
drag while one is in progress, `ItemLongClickListener.canStartDrag`). Lifting leaves the popup
open; a tap outside closes it.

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

- Not run on a device yet (CI build only). The free canvas is the riskiest part: touch routing of
  the icon frame and pinch, z order after rebinds, and drag offsets at spring-loaded scale.
- External drops (from all apps / widget picker) on a free canvas land under the finger with
  snapping shown while dragging, but aren't brought to the front.
- Free → 2–4× rounds free positions (whole-cell widgets keep their size exactly; a freely resized
  widget rounds to the nearest step).
- `MultipageCellLayout` (single-page foldable flag, off) isn't a free canvas.
- Down-conversion is lossy by nature (sub-cell offsets are rounded); turning it back on restores
  whole-cell positions, not the earlier sub-cell ones.
- Hybrid-hotseat education (Pixel predictions moving dock icons to the desktop) still writes 1×1.
- 4× on a grid with large borders makes very narrow sub-cells; widget minimum sizes still resolve
  correctly but dragging feels finer than needed — 2×/3× are there for that.

## Test bundle 2 fixes (Dec 2026)

- **Icons vanished after resizing a widget in DIY mode.** The free-canvas branch of
  `CellLayout.createAreaForResize` called `setUseTempCoords(true)`, switching *every* item on the
  page to its temp cell. On a free canvas no reorder solution is ever copied into the temp cells,
  so they were 0,0 for anything bound since the last reorder: all icons and folders were drawn
  piled at the top left, under the Glance, until the next rebind. The rows were never written from
  the temp cells (no `commitTempPlacement` on a free canvas), so the database was intact and a
  reload brings everything back. Now only the resized view uses temp coords; new layout params
  start with temp = real cell; `CellLayout.foldResetTempCoords()` clears leftovers after a free
  resize and when DIY mode ends; Done closes an open resize frame first so it commits on the free
  canvas.
- **Backup and recovery (`FoldLayoutBackup`).** Before DIY mode is entered and before every
  precision conversion, `favorites` (and `fold_item_style`) are copied to `favorites_fold_backup`
  (and `fold_item_style_fold_backup`) in the same file, with `backup_multiplier` / `backup_time`
  in `fold_meta`. A layout that already looks broken never overwrites a backup. Settings → Home
  screen → Layout → **Restore layout from before DIY** copies it back and reloads (the loader
  converts it to the grid in use). Once per database (`fold_meta.diy_pile_recovery`), the load
  checks for desktop items off the grid, apps/folders in the Glance rows, or piled up (2+ on the
  page's top-left spot, 3+ on any spot) and puts each back from the backup when it has a good spot
  for it, else in the first free cell-aligned spot in id order (or a new page); every move is
  logged under the `FoldDiy` tag.
- **Widget resize in DIY keeps contents readable.** The frame stops at the widget's (or stack's)
  minimum size unless Scale contents is already on for it. Outside its size limits the widget
  keeps the layout box it had when the resize began and is drawn at one uniform scale that fits
  its cells, centred (`fold_item_style.widget_aspect` = the box's aspect ratio, unitless so it
  survives precision changes; `FoldItemStyles.fitWidgetScale`). Scale contents → Reset drops it.
- **Long-press on a widget stack started a drag while holding still.** The stack disallows
  interception on ACTION_DOWN (to page), so the drag layer never saw the gesture and the drag
  controller's long-press position was where an earlier gesture ended: the first jitter measured
  hundreds of px from it. The drag layer now reports every dispatched touch to the drag controller
  (`foldOnDispatchTouch`), the pre-drag starts from that position, and the popup's pre-drag hands
  the gesture back to the drag layer.
- **The every-page Glance fades out while the DIY bar shows** (`GlanceOverlay`).
