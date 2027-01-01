# Home screen dock

Settings → Home screen → Dock. The dock along the bottom of the home screen (Launcher3's hotseat)
and its search bar. (The Origami Dock over apps is a different thing: Settings → Origami Dock.)

## Search bar width

Dock › Search bar › **Search bar width**: Dock / Home grid / Custom (40-100 % slider).

- **Its own setting.** Dock icons, Dock rows, Dock pages and Dock width don't change it, and it
  doesn't change them: the dock items are never touched.
- **Dock**: as wide as the dock icons (Launcher3's own width).
- **Home grid**: from the outer edge of the first home column's icon to the last's. On the inner
  screen's two-page home, across both pages.
- **Custom**: that share of the width inside the home screen's side padding; 100 % is the full
  width (on the inner screen both pages and the gap between them). The bar stays centred.
- **Per screen**, like the dock's other looks (`fold_dock_search_width_factor`, its inner copy
  `__inner` with separate settings on), so the inner screen can have a wide bar and the cover a
  narrow one.
- **Not set** (the default), each layout keeps what it always had: the home grid on one panel (the
  cover), the dock's width on two panels (the inner screen). Settings shows that as the selected
  choice; picking the choice already shown stores nothing, so it is never a difference between
  the screens. Earlier stored values mean the same as before (-1 = Home grid, 0.6-1 = Custom).
- Not used with an inline search bar, the landscape side bar, fixed landscape or the taskbar
  (Launcher3's own geometry there).

Stored value (`app.lawnchair.dock.DockSearchWidth`): -3 not set, -2 Dock, -1 Home grid,
0.4-1 Custom. `DeviceProfile.getFoldHotseatQsbWidthPx()` measures it; `Hotseat.onMeasure` uses it.
Tests: `DockSearchWidthTest`.

## Dock page (Settings › Home screen › Dock)

Order: Show dock and the preview · Layout (Dock style on the inner screen, Icons, Rows, Pages,
Dock width on the cover, Show labels) · Search bar · Background (Colour and opacity, Corner radius
and Margins only while Show background is on) · Position (Space below dock).

- **Preview = the stored dock of the screen you're holding.** It is drawn by Launcher3's preview
  renderer for this window (one panel on the cover, two on the inner screen), so it shows that
  screen's Dock icons, Dock style, rows, Dock width and the search bar's position and width; it
  redraws when any of them changes.
- **Dock width** only appears on the cover (and on phones): on two panels Launcher3 keeps its own
  geometry (`DeviceProfile.isFoldDockWidthApplied`), so the row did nothing on the inner screen.
- **Search bar** (Origami / Google / Off), **Position** (Below dock / Above dock) and **Width**
  (Dock / Home icons / Custom) are here: where the bar sits. What it does and how it looks
  (engine, what tapping it opens, the drawer bar's buttons, accent, corners, opacity, outline) is
  Search › Search bar, linked both ways ("Search engine and look" here, "In the dock" there).
- **Colour and opacity** reads "Glass" and opens Look › Glass and blur while the glass dock
  surface is on, since glass replaces the dock's colour (`BlurTokens.DockBackground`).
- **Margins** are insets of the background plate (`Hotseat.setUpBackground`), so the link is only
  shown while Show background is on. **Space below dock** works either way and moved up from the
  Margins page to the Dock page.

## Dock style (inner screen)

Dock › Layout › **Dock style** (first row; its summary is the chosen style and what it decides,
e.g. "Split dock · apps · search · recents"): Standard / Extended row / Swipe-up tray / Split dock /
Two rows + pages (the dock-extend mockups A–D). Inner screen only: one value
(`pref_foldHomeDockStyle`, in `ScreenOnly.INNER`), its row shown while Settings edits the inner
screen; the cover's dock is always its own Dock icons / rows / pages. Each style's own options sit
right under it, only while that style is chosen, and are inner-only too.

| Style | Inner screen's dock | Derived from the Dock settings | Its options |
|---|---|---|---|
| Standard | exactly Dock icons, rows, pages (today's dock) | nothing | none |
| Extended row (A) | one row spread across both pages of the inner screen | icons: at least 6; rows: 1; width: full | **Search bar in the row** (off): the search bar sits at the start of the row (Launcher3's inline search bar) instead of above the dock |
| Swipe-up tray (B) | Dock icons in one row at rest, a small accent handle above it; swipe up on the dock or tap the handle for the tray | rows: 1; pages: 1 | **Apps in the tray** (10, 0–10), **Recent apps in the tray** (on), **Folders in the tray** (on) |
| Split dock (C) | one row: the pinned apps (Dock icons) from the grid's left edge, the search bar centred on the screen, a divider, the recent apps up to the grid's right edge, each with a small accent dot | rows: 1; pages: 1 | **Recent apps in the dock** (3, 0–5) |
| Two rows + pages (D) | two rows; swipe sideways in the dock for more pages | rows: 2; pages: at least 2 | **Rest at one row** (off): the dock shows its first row; swipe up on it (or tap the handle) to see both rows and every page in the tray |

**The picker's pictures** (`OrigamiDockStylePicker`): each choice in the Dock style sheet shows a
band along the bottom of the inner screen with the dock in that style, drawn from the same layout
the dock uses (`HomeDockPreviewSpec.of` → `HomeDockStyle.inner`, with the stored inner Dock icons,
rows, pages and the style's options): the dock's own icons in their ranks (`HomeDockPreviewItems`,
read once from the launcher model; folders as a plain tile, empty ranks as a faint ring), the
search bar where it sits (above/below, in the row, or centred for Split dock), Split dock's real
recent apps with their dot, the tray handle and page dots. One accent (the theme's peach) for the
handle, the current page dot, recents' dots and the chosen picture's outline; the rest is grey.
The wallpaper behind is Settings' preview wallpaper (`PreviewWallpaper`, below). Tests:
`HomeDockPreviewSpecTest`.

**Preview wallpaper** (`app.lawnchair.wallpaper.PreviewWallpaper`, every Settings preview through
`WithWallpaper`): a live wallpaper gave Lawnchair's preview `WallpaperInfo.loadThumbnail()`, the
wallpaper service's own generic picture (on One UI's live/video wallpaper a pink/orange gradient),
never the wallpaper set. Sources now, best first: static = `getDrawable`/`getFastDrawable` with
access, else `getWallpaperFile`; live = the frame home last showed (kept ≤720 px wide per wallpaper
and screen while the Shizuku capture runs, from HomeBackdrop's still keeping; deleted with glass's
stills when the capture is turned off), else a Shizuku capture now (a black capture is refused),
else glass's blurred still (#85); then a gradient of the wallpaper's colours; else nothing (the box's
theme colour). Never the service thumbnail. One log line per load: `preview wallpaper: source=...`
(FoldGlass). Tests: `PreviewWallpaperTest`.

The options' defaults are what each style did before it had them, so no stored dock changed when
they were added (`HomeDockStylesBuildTest.defaultOptionsChangeNothingForTheExistingStyles`).

**Applying a style** (`HomeDockApply`, found on the Fold on 1 Jan 2027: "not all the docks seem to
change"). Picking a style rebuilds the dock straight away (the pref reloads the grid); what home then
does matches the style's picture:

- **Extended row**: the icons spread across the whole inner screen. The gap between dock icons is
  no longer capped at the hotseat spec's largest gap for a full-width row (it was, so the row stayed
  at the usual width with one more icon). With Search bar width not set, the search bar keeps the
  width of as many home columns as dock icons instead of stretching with the row.
- **Split dock** / Extended row's **Search bar in the row**: the bar goes into the row on any grid,
  not only Launcher3's scalable grids (where it sat above the icons and Split dock did nothing); the
  hotseat's widths are worked out for these styles on any grid too. Standard, Swipe-up tray and Two
  rows keep Launcher3's sizing exactly as before.
- **Two rows + pages**: a paged dock draws only the page in view (it drew the next page beside the
  current one, which looked like one long row with items twice). Sideways clip only.
- **Swipe-up tray** already applied (the small accent handle above the dock, swipe up for the tray).
- One log line per dock laid out (FoldHomeDock): `dock style: applied <style> icons= rows= pages=
  fullWidth= search=row|above|below|off split= tray= gap= width= scalableGrid=`, plus `notApplied=`
  naming anything of the style this screen couldn't do. No dock item is moved, renumbered or deleted.

Tests: `HomeDockApplyTest`.

**The tray** (B, and D at one row; `HomeDockTray`, Launcher3's bottom sheet): swipe down, tap
outside, Home or opening an app closes it. B shows Folders (the home screen's folders; tap one to
show its apps in the tray), Recent (with Clear), the search bar (opens app search), then the dock
items past the row and an All apps button. D shows the open dock, both rows and every page, each
item where it is without Rest at one row. The swipe that opens it must start on the dock and be
more up than sideways (`TrayGesture`); a swipe anywhere else on Home still opens the drawer, and
a sideways swipe on the dock still pages it. "Add to dock tray" in an app's long-press menu (Home
or the drawer) adds a copy at the tray's first free rank, with Undo; long-press an item in the
tray for **Remove from dock**, which waits behind an Undo snackbar: nothing leaves the database
until the snackbar goes without Undo.

**Recent apps** (C, and B's Recent row; `HomeDockRecents`) are read-only and never dock items:
Origami Dock's own recents list merged with Usage access's last 24 h when that is granted
(Settings shows one grey line under Recent apps in the dock while it isn't), newest first, never
an app already in the dock. Clear only hides what is there now (a time in `origami_home_dock`
prefs); Origami Dock's list is untouched.

**Derived, never stored.** A style doesn't write Dock icons, rows, pages or width: what it needs is
worked out when the dock is laid out (`HomeDockStyle.inner`, from `DeviceProfile` for the inner
screen's two-panel profile). So it is never a difference between the screens (no differs dot, not
counted in "N settings differ"), and going back to Standard gives every stored value back as it
was. On the inner screen, a row the style fixes is hidden instead of greyed out (Extended row hides
Rows and Pages, Two rows + pages hides Rows), with one grey line under Layout saying so; a slider
with a minimum starts there and keeps the stored value until it's moved.

**Dock items: stability first.** The dock is one ordered list (each item's rank, Launcher3's
hotseat `screenId`), wrapped into rows and pages in reading order:
rank r → page r / (icons × rows), then row and column.

- Switching style or a count never renumbers, moves or deletes an item in the database. The
  layout changes; the ranks don't.
- An item past what a screen's dock shows (fewer icons, rows or pages there) is kept in the
  database and not drawn on that screen; it's drawn again as soon as the count or style lets it
  fit. Before this, such an item could be drawn on top of another one on the current dock page
  (`WorkspaceLayoutManager.addInScreen` fell back to the current page); it is now skipped and
  logged (`Hotseat item kept hidden`).
- The cover and the inner screen show the same items in the same order, each as many as its own
  count fits.
- The dock database holds every rank either screen can show
  (`HomeDockStyle.databaseSlots`): an item dropped on the larger dock is never past its end.
  Before, the database was sized from the cover's icons × rows × pages, so an item dropped into
  the inner screen's second row or page could be skipped on the next load.
- The inner screen's icons per row are its own Dock icons (and style), no longer the database
  size: before, with 2 rows or 2+ pages the inner dock showed icons × rows × pages in one row.
- Changing the dock's size doesn't run a grid migration (the database file is the same), so
  Launcher3's migration never trims dock items here.
- Undo: after a style change the row offers **Undo**, which puts back the previous style and the
  stored Dock icons / rows / pages as they were (a snapshot taken before the change), until the
  page is left.

- The tray's ranks (B: Apps in the tray after the row; D at one row: the rest of the open dock)
  are part of the database's size (`HomeDockStyle.Layout.reach`), so a tray item is never past
  its end and Launcher3's loader keeps it; the dock draws only the row and skips the rest
  (`Hotseat item kept hidden`), exactly as for a smaller count.

Search bar width with the bar in the row: Extended row's inline bar takes the row's remaining
width (Launcher3's own inline geometry, Search bar width doesn't apply); Split dock's bar is as
wide as fits centred between the pinned apps and the divider, and Search bar width's Custom caps
it. With no room for the bar at its minimum, the recents go first (`HomeDockSplit`), never a
pinned app.

Not built (from the mockups): dragging the row's edge to resize (A's end grip), dragging a recent
app across the divider to pin it (C) and C's "Fill empty slots with suggestions", folders opening
in place in the tray (B shows a folder's apps in the tray instead), and the tray following the
finger (it slides in on its own).

Tests: `HomeDockStyleTest`, `HomeDockStylesBuildTest` (each style's layout, the tray's ranks,
Rest at one row keeping every item in its place, the Split dock geometry, the tray gesture, the
read-only recents, the options being inner-only).
