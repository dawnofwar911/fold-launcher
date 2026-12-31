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
