# DIY fine grid (Good Lock "Home Up" style)

Settings → Home screen → Layout → **Fine grid (DIY)**, with **Precision** Free, 2×, 3× or 4×
(default 4× from Settings; DIY mode defaults to Free). **DIY Home** (home screen long-press menu,
the button in the home screen edit mode, or an item's long-press popup) is the Good Lock Home Up
style editor described in [DIY Home editor](#diy-home-editor-dec-2026), on the free canvas
described in [DIY mode: free canvas](#diy-mode-free-canvas).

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
| Per-item size, z order, rotation, lock, group | table `fold_item_style(item_id, icon_scale, hide_label, widget_scale, z_order, widget_aspect, rotation, locked, group_id)` in the same file (columns after `widget_scale` are added with `ALTER TABLE` to older tables) |
| DIY Home stickers | table `fold_stickers(_id, page, x, y, w, h, rotation, z, type, payload, action_component, locked, group_id)` in the same file; place and size in whole cells (REAL) |
| DIY Home toggles | shared prefs `fold_diy_mode`: `joystick_x`/`joystick_y` (joystick position, fraction of the screen); `pref_foldDiyOverlapAnimation` (Animate overlapping items on launch) |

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
- ~~The every-page Glance fades out while the DIY bar shows~~ - undone (Dec 2026, DIY Home): the Glance stays at full opacity in DIY Home; see below.

## DIY Home editor (Dec 2026)

Alex's ask: DIY mode rebuilt as a faithful replica of Good Lock Home Up's **DIY Home** editor
(sources: sammyguru.com "How to master DIY Home in Home Up", Good Lock Terrace tip 224), as far
as a Launcher3 fork allows. It replaces the old top bar and the tap-to-resize icon frame.

### Entry

- Home screen long-press menu → **DIY Home** (was "DIY mode").
- **Home screen edit mode** (long-press menu → Edit home screen, or a **two-finger pinch in** on
  the home screen, `FoldDiyEntry`) shows a white **DIY Home** pill at the top right.
- **DIY Home** in the long-press popup of apps (`FoldDiyHomeShortcut`), folders
  (`FolderLongPress`) and widgets/stacks (`FoldWidgetLongPress`): enters and selects that item.
- Entering saves the pre-DIY backup (Restore stays in Settings), switches to the DIY precision
  (Free by default) and shows a dashed outline on every item, the bottom toolbar and the joystick.

### Touch (`FoldDiyTouch`, from `DragLayer.dispatchTouchEvent` via `FoldDiyGestures`)

While DIY Home is on, a touch that starts on a desktop item of a free-canvas page (hit-tested top
to bottom with each item's rotation, `FoldDiyItems.itemAt`) or on a selection handle is taken
before any child sees it. **That is the widget/stack fix**: before, a widget's RemoteViews got the
tap and opened its app, because only icons went through `ItemClickHandler`. Nothing launches in
DIY Home; touches on empty space still reach the workspace (page swipes, long-press menu); the
dock is untouched.

- **Tap** an item: add it (and its group) to the selection, or take it out. **Tap empty space**:
  clear the selection.
- **Drag** an item: moves the whole selection (a drag on an unselected item first selects only
  it, as in Good Lock). The selection's bounds snap to the alignment guides (`FoldSnap`, as
  before, incl. multi-selection bounds); positions are clamped to the page (no leaving the top or
  bottom, below the Glance rows) and the outline turns **red** while clamped. A single item held
  at the screen's left/right edge for 0.65 s moves to the next page and the drag carries on there.
- **Corner handles** scale the selection about the opposite corner (snapping edges to guides when
  unrotated); the **rotate handle** on a stem above the box turns it; **two fingers** on the
  selection (or anywhere once something is selected) pinch-scale and rotate about its centre.
  Rotation clicks to multiples of 45° within 4° with a tick.
- **Edge handles** (one widget, stack or sticker): resize without scaling the contents (the widget
  relayouts at its new cells, stopping at the provider's minimum), red at a limit.
- Scaling: apps and folders scale their icon (40–250 %) and footprint; widgets and stacks keep
  their layout box and scale their contents (30–300 %, the existing scale-to-fit); stickers scale
  freely. A limit or the page edge turns the outline red. Locked items flash red and don't move.

Every gesture is one Undo step.

### Selection and outlines (`FoldDiySelection`, drawn by `FoldDiyOverlay`)

Ids (stickers negative), one page at a time. The outlines are drawn by `FoldDiyOverlay`, a
full-size, touch-transparent view added to the drag layer above the workspace (and below the
toolbar, joystick, panels and hints). Each footprint is rotated with its item in page space and
mapped into the overlay through the drag layer, so it sits above every widget's own drawing and
hardware layer and follows page scale. It redraws on every selection or item change, on workspace
scroll (`OnScrollChangedListener`) and layout, and every frame while a page is settling.

- Unselected items: faint dashed white outline over a faint dark one.
- Selected items: solid white 2 dp rounded outline over a 4 dp soft dark stroke (shows on light
  and dark wallpapers); red at a limit.
- Several selected: each outlined, plus a dashed bounding box around them all.
- Handles: four white corner circles with a grey ring and a small shadow, the rotate handle on a
  stem above the top edge, and edge handles for a single widget, stack or sticker. None on a
  locked selection; locked items get a padlock badge.
- The Glance rows get a faint dashed outline.

The first version drew inside `CellLayout.dispatchDraw` and checked DIY mode through the page's
context, which is a theme wrapper, not the Launcher, so nothing was drawn (Alex, 29 Dec).

### Rotation

`fold_item_style.rotation` (degrees, -180..180], applied with `View.setRotation` in
`FoldItemStyles.apply` (called from `CellLayout.addViewToCellLayout` for every desktop child,
widgets and stacks included). The pivot is the footprint's centre: the default view pivot for
icons and widgets (a scaled-to-fit widget's centring translation puts its pivot on the cells'
centre), and `FolderIcon.updateFoldPivot` uses the centre for a rotated folder. Outlines and
hit-testing rotate the footprint about its centre; guides and alignment use rotated bounds.
Items moved to the dock or a folder are drawn unrotated (`apply(view, false)`).

### Floating joystick (`FoldDiyJoystick`)

A white circle, draggable (position kept); tap cycles **none → D-pad → actions → none**.

- **D-pad**: nudges the selection by one sub-cell per tap (≈3–4 dp at Free; 1 sub-cell at
  2×–4×), repeating every 70 ms after 380 ms held; one Undo step per burst.
- **Actions**: **Lock/Unlock** (locked items can't be moved, resized or turned; padlock badge),
  **Remove**; with several selected also **Group/Ungroup** (same `group_id`: always selected and
  moved together) and **Match size** (all take the largest one's size about their centres).
- **Layer up/down** (shown in both sets when the selection overlaps an unselected item): one step
  past the next overlapping item above/below; long press goes to the top/bottom. Z orders on the
  page are renumbered 1..n in drawing order.

Only the circle and visible buttons take touches (`FoldDiyMode.chromeHit`).

### Bottom toolbar

**Sticker**, **Arrange**, **Group**, **Remove**, **Undo**, **Redo**, **⋯**, **Done**
(long-press a button for its name). Arrange opens a panel:

- **Align** left / centre / right / top / middle / bottom - to each other when several units are
  selected, to the canvas (the page's item area) when one is. Grouped items count as one unit.
- **Position on page**: a 3 × 3 grid (top-left … bottom-right, centre) moving the selection as a
  block.
- **Distribute** horizontally / vertically (3+ units, ends stay), **Tidy into a grid**
  (√n columns, 8 dp gaps, from the selection's top-left), **Match size**, **Reset size** (apps
  and folders back to one cell at 100 %, widgets unscaled), **Reset rotation**.

**⋯** holds what the old bar had: precision Free / 2× / 3× / 4×, **Snap** and **Grid** (dots, now
off by default). **Done** deletes removed items for real and leaves.

### Undo / Redo (`FoldDiyUndo`)

50 steps each way. An entry is every touched item's `FoldDiyItems.State` (page, cell, spans,
style incl. rotation/lock/group/z) from before the operation plus the items it hid or showed;
applying it captures the current states as its inverse, so Redo is the same code. Covers moves,
nudges, scale, rotate, edge resize, align/distribute/tidy, match/reset size, reset rotation,
layers, lock, group, remove, sticker add, and the launcher's own drag and widget resize frame.
**Remove hides** the item (`View.GONE`, cells freed) until Done, so Undo brings back even a
widget; a precision change or leaving DIY Home deletes them. Not undoable: changing a sticker's
action.

### Stickers (`FoldStickers`, `FoldStickerView`, `FoldStickerInfo`)

Sticker → a panel with **Emoji** (32), **Text** (typed label, white with a shadow, fitted to its
box), **Shape** (rounded square or circle; 8 colours; opacity) and **Image** (gallery via
`ACTION_GET_CONTENT`, copied to `files/fold_stickers/` at most 1024 px). A new sticker lands in
the middle of the current page, on top, selected. With one sticker selected the panel shows
**Sticker action**: pick an app (`ACTION_PICK_ACTIVITY`) it opens when tapped outside DIY Home
(with a small press bounce), or clear it. The panel follows the selection and keeps its tab.

A sticker is a `FoldStickerView` in the page's item container (so it layers with apps and widgets)
tagged with a `FoldStickerInfo` (an `ItemInfo` with id = -row id, container desktop, item type
1001 that no launcher code acts on). It takes no cells (`markCells` false), never reorders
(`canReorder` false) and is bound after every workspace bind (`Launcher.finishBindingItems`).
Its style (rotation, z, lock, group) lives in its row; `FoldItemStyles` holds it in memory and
saves it through `foreignSaver`.

### Animate overlapping items on launch

Settings → Home screen → Layout → **Animate overlapping items on launch** (off by default, One UI 8
Home Up). Opening an app from a free-canvas page makes the items drawn above its icon that overlap
it slide 14 dp away and fade (160 ms), coming back after 0.9 s (`FoldDiyLaunchAnim`, from
`ItemClickHandler`).

### Glance and hints in DIY Home

- The every-page Glance stays visible at full opacity in its normal place; its rows stay reserved
  (items are clamped below them) and DIY Home draws a faint dashed outline around them. Nothing
  of DIY Home sits over them: the toolbar is at the bottom, the edit-mode pill only exists outside
  DIY Home, and the joystick can't be dragged above the bottom of the Glance rows.
- Hints ("Select an item first", Nothing to undo, a button's name on long press, the first-run
  explainer, the Free placement Undo) are a white pill drawn above the toolbar (elevation 12 dp
  over the bar's 6 dp), 12 dp above the bar or an open panel, centred on the pressed button, or
  12 dp above a joystick button (`FoldDiyMode.hint`). No Snackbar or Toast in DIY Home.

### Limits and risks

- DIY touch handling is wrapped so an exception logs (`FoldDiy`) and passes the touch on instead
  of crashing the home screen; sticker binding and the outline layer are guarded the same way.
- Not run on a device (CI build only). Riskiest: touch routing in `FoldDiyTouch` (a touch taken
  on DOWN never reaches `BaseDragLayer`, which then cancels its stale state on the next DOWN),
  rotated widgets (RemoteViews hosts under `setRotation`), and the edge-dwell page move.
- The finest nudge is one sub-cell (≈3–4 dp at Free), not 1 dp: positions are sub-cells.
- Stickers on a page that only has stickers keep the page while the launcher runs, but the model
  drops empty pages on reload; such stickers stay in the table and aren't shown.
- Long-press on an item in DIY Home doesn't start the launcher's drag (folders, dock and other
  pages: drag with the edge dwell, or leave DIY Home).
