# Origami Dock (over apps) — stage 1 additions

Settings › Origami Dock. The dock that slides up over apps on the inner screen
(`lawnchair/src/app/lawnchair/dock/`), not the home screen's hotseat (docs/HOME_DOCK.md).
Pure logic: `DockStage1.kt`, tests `OrigamiDockStage1Test`.

## Pinned apps: Home dock or Custom
- **Home dock** (default): the hotseat's apps, in its order (`DockApps.load`).
- **Custom**: its own list, `pref_origamiDockCustomApps` (flattened components, main profile,
  up to 12, `DockCustomPins`). Settings › Origami Dock › Choose pinned apps: drag the handle to
  reorder, × removes, "Add apps" lists the rest. Switching never writes the hotseat or this list.
  An app that's uninstalled stays in the stored list and simply isn't shown.

## App pairs
- Save: with a split on screen, long-press the dock's divider (the gap between groups), or an app's
  long-press menu › Save pair. Both halves come from the window list (`DockSplitCheck.packageOnSide`).
- Stored in `pref_origamiDockPairs` ("left|right" lines, up to 4, `DockPairs`); the same two
  apps saved again take the new halves. Shown after the pinned apps as one composited icon
  (`DockPairIcon`), counted as pinned slots.
- Tap: `DockPairOpen.plan` — the first app in front → the other goes to its half through the
  existing split route (`DockSplitter.split`, Shizuku WMShell way with its fallbacks); neither in
  front → launch the left app, wait for it in front (≤ 4 s), 350 ms settle, then split the right.
  Half of it already on a split → the other half replaced in place.
- Remove: long-press the pair › Remove pair, or Settings › Origami Dock › App pairs ×.

## Drop preview
While dragging, the half the app will land in gets a soft peach wash and fine rim with the app's
icon large (96 dp) in its middle (`DockDropPreview`, `DockDragView.drawPreview`). Full screen and
pop-up targets light in the same peach (the blue accent is gone).

## Running dots
A 4 dp peach dot under dock icons: bright = on screen, dim = has a task (`DockRunning`). The app
in front is known at once; the rest come from `am stack list` through Shizuku
(`DockSplitter.readTasksForDots`, read-only, its own thread, never the split worker or WMShell).
Without Shizuku only the app in front gets a dot.

## Haptics
One light tick when the dock opens (unless the swipe's commit point already ticked), a segment
tick when a drag crosses into the left or right half. Origami Dock › Haptics and Android's touch
feedback setting (`HAPTIC_FEEDBACK_ENABLED`) both have to be on (`DockHaptics`).

## Keyboard
`DockImeFollow.inset` gives the dock's inset from the keyboard as it is now; every keyboard
change in the window list (`scanWindows`) and every drawer open/close moves the open dock (and
its drawer) there with a 220 ms decelerate (`DockOverlay.followKeyboard`). The dock window also
listens for the keyboard's own WindowInsetsAnimation and follows it frame by frame when Android
sends it IME insets (an accessibility overlay sits above the keyboard and may never get them;
the window-list path covers that).
The dock only moves vertically for the keyboard; its x is never changed (`DockDockMove`). The
trigger never slides between places: a change of kind (bottom strip <-> side handle) or a sideways
move removes and re-adds its window (`DockTriggerMove.how` = READD) and clears a showing hint pill;
every dock window also sets PRIVATE_FLAG_NO_MOVE_ANIMATION (`noMoveAnimation`). Before this,
Android's window move animation slid the strip's window (and the hint pill shown after an app
switch) diagonally to the side handle. Every position change logs a `FoldDock` line with its reason.

## Taskbar on the phone
Removed from System › Advanced › Experimental. `TaskbarOffMigration` (once, marker
`fold_taskbar_off_migrated`): if `enable_taskbar_on_phone` is stored true, back up every
settings store (files/settings_backup/, note "before Taskbar on the phone off"), then set it
false. Developer options › Restore settings restores the newest backup.

## Kept as they were
1.5 s WMShell gap, 15 s block on moving tasks of a just-closed split, SystemUI pid checks, never
moving a task that is only in recents.
