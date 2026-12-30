# Fold animations

Settings > General > Motion > **Fold animations** (`pref_foldAnimations`, on by default, shared by
both screens). Off as well whenever system animations are off (animator duration scale 0).

- **Unfold paper-crease reveal** (about 350 ms): when the inner screen comes on after the cover,
  the left half of home swings in like a turning page with a soft shadow, a thin crease line on
  the hinge glows in the accent colour then fades, and the icons settle up into place. With the
  two-panel inner workspace the left page really turns about the hinge (rotationY); with one wide
  page the turn is drawn as a shade sweeping to the hinge. Time-based (the hinge angle is not
  followed live).
- **Folders open like a sheet**: the folder scales in vertically from its middle crease with a
  slight tilt; closing reverses it. Classic folder animation only (not the expressive spring one).

Code: `lawnchair/src/app/lawnchair/foldmotion/` (`FoldMotion`, and the pure curves and trigger in
`FoldMotionTimeline`, unit tested by `FoldMotionTest`). Hooks: `Launcher.updateDeviceProfile` and
`bindComplete`, `LawnchairLauncher.onResume` / `onPause`, `Folder.animateOpen` / `animateClosed`.

Stability: it never touches a launcher view's alpha or visibility (the dim and crease are drawn
in the root view's overlay), never runs while a per-screen rebuild has home hidden
(`ScreenScope.isHiddenForRebuild`), outside the normal home state or with a folder/popup open,
and every transform is saved and put back on end, cancel, pause, fold and a 1.2 s hard timeout.
