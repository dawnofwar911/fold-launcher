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

## Dock style (inner screen)

Dock › Icons › **Dock style**: Standard / Extended row / Two rows + pages. Inner screen only: one
value (`pref_foldHomeDockStyle`, in `ScreenOnly.INNER`), its row shown while Settings edits the
inner screen; the cover's dock is always its own Dock icons / rows / pages.

| Style | Inner screen's dock | Derived from the Dock settings |
|---|---|---|
| Standard | exactly Dock icons, rows, pages (today's dock) | nothing |
| Extended row | one row spread across both pages of the inner screen | icons: at least 6 (the slider starts at 6); rows: 1; width: full (Dock width shown disabled) |
| Two rows + pages | two rows; swipe sideways in the dock for more pages | rows: 2 (Dock rows shown disabled); pages: at least 2 |

**Derived, never stored.** A style doesn't write Dock icons, rows, pages or width: what it needs is
worked out when the dock is laid out (`HomeDockStyle.inner`, from `DeviceProfile` for the inner
screen's two-panel profile). So it is never a difference between the screens (no differs dot, not
counted in "N settings differ"), and going back to Standard gives every stored value back as it
was. While editing the inner screen, a row the style sets shows the derived value with a short
reason (a fixed one is disabled); a slider with a minimum starts there and keeps the stored value
until it's moved.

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

Not in this build (designs in the dock-extend mockups): Extended row with the search bar inline in
the row (the search bar stays above or below the dock, sized by Search bar width), Two rows +
pages resting at one row and dragged open, the swipe-up **Tray** (B) and the **Split dock** with
recents (C).

Tests: `HomeDockStyleTest`.
