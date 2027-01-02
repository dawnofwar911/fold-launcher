# Origami changelog

Newest first. Builds ship on the fold-nightly; a stable tag only after Alex tests on his device.

## Unreleased

### Glance
- **Wide Glance swipes as one page** (inner screen): each card and its detail panel are now one
  page that moves as a single widget, so the next card always comes in with its own panel beside
  it. The small tiles for the other cards stay still during the swipe; once it settles only the
  tile that changes (the card you left takes the new card's place) crossfades in place. Swipes
  that start on the tiles still change the card, and a tap on a panel never opens the card.
- Text on a wide card is no longer cut: a headline too long at its smallest size wraps onto a
  second line when there is room, a supporting line drops whole pieces (never half a word), a
  match card drops the crests rather than showing "Man C…", and a panel's figures (Home / Sunday
  / Away) and the hours' labels shrink together to fit their columns instead of "Ma… 4:3… Sp…".

### Settings
- The header at the top of a settings page no longer changes colour when the page scrolls. It
  keeps the page's background, status bar included, on the cover and in both panes of the
  unfolded inner screen, so the open page's top always matches the list beside it.

### Feed
- Enhanced Feed's "Glass and texture · Set in Origami" opens Look › Glass & blur directly:
  `OPEN_GLANCE_SETTINGS` takes section `glass`, and the feed's glass extras say so with
  `glass.settings_link` = true (origami-core v0.6.0; pin v0.5.0 -> v0.6.0).

## 1.0.0 (2 January 2027)

The first stable release of Origami, a foldable-first launcher for the Galaxy Z Fold built on
Lawnchair 16. It installs over any earlier Origami or Fold Launcher build and keeps your home
screen and settings.

### Home & layouts
- **Separate home screens for the cover and inner screen**, like One UI: turn off Home screen ›
  Foldable screens › Inner screen uses cover home, then Copy cover home (pages, folders, apps and
  widgets) or Start fresh. Each screen keeps its own pages, fine grid, editing and Glance room.
- Inner screen uses cover grid and icons: one switch for the same or separate grid, icons, labels
  and dock on each screen.
- New apps go in the first free space under the Glance instead of on a new page.
- DIY Home free placement (fine grid, free sizes for apps, folders and widgets), widget stacks,
  folder styles and opening animations, glass blur, and importing a layout from a file.
- Backup & restore previews show both screens from the layout itself.

### Glance
- At a Glance and the -1 screen come from the Enhanced Glance and Enhanced Feed apps; Origami
  draws their cards in its own Glance (1 or 2 rows, top of the first page, every page, or
  move anywhere).
- Glance height per screen, set on Glance & Feed › Size and position with one live preview on
  your wallpaper before you Apply; overflowing apps move to the next page, with Undo.
- The wide Glance on the inner screen uses its space: a larger detail panel, a big countdown for
  a single timer, a player panel for now playing, and swipes that follow your finger.
- Timer buttons: Stop stands out. Wide Glance tiles follow Frosted glass.

### Dock
- Origami Dock: open it from the bottom strip or a side handle; it follows the keyboard without
  sliding across it.
- Home dock styles, with previews on your own wallpaper.
- Pixel-style search: swipe up and type straight away; results for apps, shortcuts, settings,
  contacts, a calculator and Google.

### Settings
- Redesigned Settings with search, a live preview of the app drawer and Glance, and connected
  choice buttons that never cut a label short.
- Rows that don't apply now hide instead of greying out, and come back with your choice kept.
- Phones that don't fold only see their own settings.
- Updates in one place (About & troubleshooting › Updates): a Stable or Nightly channel, a daily
  check, and readable notes in the Updates sheet, which opens once at full height.
- Developer options are hidden until you turn them on; Home screen dialogs match Settings.

### Fixes
- Moving a widget straight after resizing it no longer crashes home.
- Widgets no longer go blank after their app updates.
- Home no longer goes blank after folding, and glass keeps blurring when Shizuku stops.
- Folders open straight into their final look.
- Foldables are always recognised as foldables, so fold settings never go missing on a Fold.

## Detailed notes before 1.0.0 (test bundles, 27 Dec 2026 – 2 Jan 2027)

Every change that went into 1.0.0, newest first, as written when it was made.

### Glance size: no Cover / Inner chips (draft #117, 2 Jan 2027)
- Glance & Feed › Size and position no longer has the Cover / Inner chips above Height. While the
  screens keep their own Glance height, Height changes the screen you're editing (the one you're
  holding, or the one the Cover/Inner pill shows), which is also the screen the preview shows.
  The grey "Cover x · Inner y" line stays on Height; each screen's height and Undo work as before.

### Home screen › Foldable screens, clearer switches (draft #117, 2 Jan 2027)
- "Same home screen on both screens" is now **Inner screen uses cover home**, at the top of Both
  screens, with no grey line under it. While it's off, **Copy cover home** (pages, folders, apps
  and widgets) and **Start fresh** (dock and an empty page) sit right under it; Undo is as before.
- "Same settings on both screens" is now **Inner screen uses cover grid and icons**, with the grey
  line "Also labels and dock".
- Only the names and order change: on still means the inner screen follows the cover, and nothing
  stored changes.
- The group is now called **Foldable screens**. On a phone that doesn't fold (or with Developer
  options › Act as a phone that doesn't fold) the group and its search entries are hidden, home is
  the cover's one layout and the Glance uses one height, even if a backup from a foldable had
  separate home screens; the inner layout and its settings are kept.

### Use GestureNavContract API back in Developer options; foldables always found (2 Jan 2027)
- Use GestureNavContract API (Android's enhanced animations with gesture navigation) is untested on
  Origami, so it has left Look › Motion for Developer options › Experimental, where it sat before
  (System › Advanced, upstream's Experimental features). Your setting is kept and still applies;
  search finds it while Developer options is shown, and old links open it there.
- Whether the phone folds no longer hangs on the hinge angle feature alone: a hinge sensor, a
  foldable device state, a folding feature on the unfolded screen, or seeing both the cover and the
  inner screen's sizes also count, and once a phone has been seen to fold it stays a foldable. A
  foldable taken for a phone hid every fold setting (Look › Fold animations said "Folders open like
  a sheet" on a Fold8). Each decision goes to the debug log under the new Foldable log tag.

### One Glance preview (2 Jan 2027)
- Settings › Glance & Feed no longer opens with a "Preview" card. The Glance's only preview is now
  the live one on Glance & Feed › Size and position. Everything else on the page is unchanged. The
  Glance's own settings, opened from the Glance on the home screen, still show their preview.

### No new build for changes that don't reach the app (2 Jan 2027)
- A change that only touches docs (docs/, any .md, LICENSE, NOTICE, issue templates) or only tests (fold/tests: tests,
  fixtures, screenshot goldens) no longer makes a new APK or fold-nightly. Tests-only changes still
  run the unit and screenshot tests; docs-only changes get a quick check with no Gradle. So
  "Check for updates" only offers a new nightly when the app itself changed, and the nightly's
  build number can skip numbers. Only those paths are listed
  (.github/scripts/classify_changes.py); any other change builds as before.
- A stable tag on a docs or tests-only commit takes its build number from the last nightly built
  from the same app code, and fails clearly if there isn't one.

### Phones that don't fold only see their own settings (2 Jan 2027)
- On a phone or tablet that doesn't fold, Settings no longer shows anything meant for folding
  phones: Same settings on both screens and the screens line under the search, Fold-aware layout
  and Compact rows on the cover screen, the inner screen's Dock style, Glance width on the inner
  screen, Unfold animation, and the unfold and screen rows in Developer options. Settings search
  leaves them out too, no row says "Inner screen" or "Cover screen", and Origami Dock (which works
  on inner-screen-sized screens) is only listed on a tablet. Fold animations says "Folders open
  like a sheet" there. Nothing you set is changed: a backup from a foldable keeps everything.
- A phone that doesn't fold uses one set of settings, even if a backup from a foldable had
  separate settings for each screen turned on.
- Developer options › Act as a phone that doesn't fold (foldables only): shows Origami as it looks
  on other phones, for testing.

### Settings that don't apply now hide instead of greying out (2 Jan 2027)
- These rows now slide away while they don't apply, and come back with your choice kept when they
  do: Dock › Over the keyboard (now under Hide over the keyboard, shown while that is on);
  Home screen › Add new apps to Home (now under Lock layout, shown while the layout is unlocked);
  Glance & Feed › Size and position › Background plate (shown on a Glance 2 or 3 rows tall).
  Settings search leaves them out while they're hidden.
- Rows that wait on something outside their page now stay, with a short grey reason and a tap to
  fix it, instead of sitting greyed out: Glance & Feed › Show feed with no feed app says
  "Needs Enhanced Feed · Get it" and opens the download (or "Open it" when Enhanced Feed is
  installed but not connected); Developer options › Force screen profile says it needs separate
  settings for each screen and takes you to Settings, where Inner screen uses cover grid and icons is.
- About › Updates › Update channel uses the same connected buttons as Origami's other choices,
  with the line on what each channel gets under them.
- Connected choice buttons never cut a label short ("Autom…"): when a label wouldn't fit at the
  screen's width and text size (the cover screen, large text), the row becomes a list choice
  instead: its title, the chosen value in grey, and a tap that opens the choices. Shorter labels so
  they fit on the cover: Dock › Trigger Left / Right, Auto-hide after Off, Search bar width Icons,
  Glance time format System / 12-hour / 24-hour, Developer › Force screen profile Auto.
- Dock › Over the keyboard: the grey line only shows for Side handle and no longer repeats it.

### Dock strip size hides for an edge handle (2 Jan 2027)
- Settings › Dock: when the dock opens from the left or right edge, Strip height and Strip width
  now slide away instead of staying greyed out, like other rows that don't apply, and come back
  when you switch to Bottom. Your strip size is kept. Settings search leaves them out too while an
  edge handle is chosen.

### Glance size page: one live preview (2 Jan 2027)
- Glance & Feed › Size and position now has one live preview at the top: the real At a Glance on
  your wallpaper, with a dimmed row of your apps under it. It stays at the top while you scroll
  and shows the height and width you pick straight away, before Apply, and the background plate
  as it is set. The two "Now" / "After" drawings that appeared between the controls are gone.
- Placement is three choices on the page (Top of first page, Every page, Move anywhere) instead
  of a row that opened a dialog.
- Height and Width use the same connected buttons as Origami's other choices (App drawer › Apps
  screen), instead of chips.
- Unchanged: picking a new height still shows what moves and waits for Apply (apps move, Undo on
  home), Cancel keeps everything, and the grey "Both screens" / "Inner screen" hints, the Full
  width line and the Move anywhere note stay.

### Glance height per screen (draft #117, 1 Jan 2027)
- With **Same settings on both screens** off, the At a Glance height is now set for each screen:
  Glance & Feed › Glance size › Height shows "Cover 1 · Inner 2", with a Cover screen / Inner
  screen choice, the preview and Apply for the screen you pick. With Same settings on, one height
  for both, as before. Width is still for the inner screen only.
- Nothing changes when you update: both screens start at the height you have now (a settings
  backup, "before Glance height per screen", is saved first).
- With separate home screens, each screen's apps and widgets make room for that screen's own
  Glance. With one home screen for both, the layout keeps room for the taller of the two Glances,
  so nothing ever sits under the Glance on either screen and folding never moves anything; the
  screen with the shorter Glance has a little empty space under it.
- Undo (the snackbar, or Undo last Glance resize) puts back only the screen you resized.

### Wide At a Glance uses its space (2 Jan 2027)
- On the unfolded inner screen, the wide Glance's detail panel now grows with the Glance: its text
  is the usual size on a 1-row Glance and grows evenly up to 1.4x on a 2-row Glance (236 dp and
  taller), with figures, hours and steps spread across the whole panel and the panel centred in its
  box. Lists still show only whole rows.
- The card beside the panel uses the big 2-row style (eyebrow, large headline, supporting line)
  as soon as its box is about 80 dp tall and the block fits, so a 1-row wide Glance no longer shows
  one small line with a big gap above the pips. The pips sit 4 dp under the card's text. When a
  card keeps buttons (or the background plate is on) and the block can't fit, it stays the 1-row
  card. On a short box the headline shrinks first, then an empty progress track goes, then the
  small lines shrink to their text.
- A list panel with exactly one timer shows it as a big ticking countdown with the timer's name
  above it; the timer's buttons stay on the card.
- A player card (now playing) with no panel from Enhanced Glance gets one: the album art on the
  left, the title and artist, and its Prev / Play / Next buttons (as sent), read out by TalkBack
  like the card's buttons. The card itself then leaves out the art and buttons.
- An hourly forecast that is too short for its caption drops the caption instead of cutting the
  hours.

### Wide At a Glance swipes follow your finger (1 Jan 2027)
- On the unfolded inner screen, swiping the wide At a Glance now slides the cards with your finger
  and settles them with a fling or snap, like a normal page. Before, cards faded in place, the
  whole strip could go blank for a moment in the middle of a swipe and then the next card snapped
  in, and half see-through cards were drawn on top of each other.
- The detail panel and the small cards beside the card slide with it: the next card's panel and
  tiles are ready before they come into view, so no frame is empty. When the next card has a
  different shape (with or without a panel), its side changes halfway through the swipe instead,
  still without fading.
- Updates from Enhanced Glance that arrive mid-swipe wait until the swipe settles, so the strip is
  never rebuilt under your finger. A card change that was still fading finishes when you start
  swiping.
- With more cards than pips, the pips keep their place and only the active pip moves; the row
  only shifts when you reach its end. Before, every pip jumped on every card.
- The 2-row Glance on the cover screen (not wide) keeps its fade between cards.
- When a new card takes the front, it now starts fading in at once under the old one (there was a
  100 ms pause that left the Glance almost empty between cards), on both screens. When the card
  in front is the same card (only rebuilt), it changes without any fade.
- Debug logs (Glance): "glance pager:" lines when an update is held mid-swipe and applied, when a
  rebind during a swipe was avoided, and where each swipe settled.

### Folders open straight into their final look (1 Jan 2027)
- Opening a folder no longer finishes and then, a moment later, switches its background to a
  more see-through look. The blur of the icons behind the panel used to be turned off while the
  folder opened (to keep the animation smooth) and back on once it had settled; it is now worked
  out once when the folder starts opening and moves with it, so the panel looks the same from its
  first frame to rest. Closing no longer flicks back to the flatter look as it starts, either.
- Fold log (Folder): each open and close says when the background was frozen and when it went
  live again.

### Origami Dock handle no longer slides across the keyboard (1 Jan 2027)
- Right after switching apps, if the keyboard came up while the dock's hint pill was showing, the
  pill floated diagonally across the keyboard to the right edge. The trigger now jumps straight to
  its side handle above the keyboard (and back to the bottom strip when the keyboard closes)
  instead of being slid there by Android, and the pill from the old place is cleared.
- The open dock still moves up and down with the keyboard, never sideways.
- Debug logs: new FoldDock lines for every dock and trigger position change, with the reason.

### Wide Glance tiles follow Frosted glass (1 Jan 2027)
- On the inner screen, the small cards of the wide At a Glance (Dashboard, Card + tiles) no longer
  draw frosted glass when **Frosted glass** is off. They follow that screen's Glance backdrop:
  with Background plate and Frosted glass off they are a light see-through tint with no blur; with
  the plate on they sit as a light tint on the soft plate; with Frosted glass on the plate behind
  is the one frosted layer (and each card is frosted only when that plate isn't drawn).

### Home screen dialogs match Settings (1 Jan 2027)
- The folder "Add to <folder>" list no longer shows neon pink buttons and plain grey checkboxes:
  it now has Settings' look, with a rounded surface, your accent colour on Cancel / Add and on
  the ticked boxes, and quiet grey for the rest.
- The same look is used for every dialog Origami opens itself from the home screen: folder colour,
  Glance button confirmations, Pause app, the "app not installed" and "update this app" prompts,
  and the sheets opened from home (customise an app or folder, gesture permission prompts).
  Android's own dialogs (app info, uninstall, allow widget) are unchanged.

### Updates sheet opens once, at full height (1 Jan 2027)
- Tapping **Download and install** now loads the list of changes first (a small spinner on that
  row, for at most 3 seconds), then opens the Updates sheet once at its full height. It no longer
  slides up with a springy overshoot; it slides up and stops.
- After the daily update check (which doesn't fetch the changes), the sheet used to say
  "Couldn't load updates" even when online; it now loads them on the tap. Opening the sheet again
  is instant. If GitHub doesn't answer in time, the sheet opens with the last changes it loaded for
  your build (and says so), or says it couldn't load them; you can still download the update.

### New apps go under the Glance, not on a new page (1 Jan 2027)
- A newly installed app's icon now goes in the first free space on the home screen's first page,
  below the Glance (top to bottom, left to right), so with only the Glance there it lands at the
  far left of the row under it. Before, the first page was skipped while the Glance sat at its
  top, so every install made a new page. The Glance's own space is never used, whether it is at
  the top of the first page, on every page or moved anywhere as a widget.

### Fix: moving a widget right after resizing it crashed home (1 Jan 2027)
- Resizing a widget, then touching it to move it straight afterwards, crashed Origami (on either
  screen), and One UI then asked which home app to use. The resize frame now closes once and
  cleanly, so you can resize and move widgets as often as you like. Nothing on the home screen
  was changed by the crash; the size you set before it was kept.
- The debug zip keeps the log from before a crash: a very long crash trace is shortened instead of
  filling the log files.

### Separate home screens start fresh, like One UI (draft #117, 1 Jan 2027)
- Turning off **Same home screen on both screens** no longer copies the cover to the inner screen
  as linked items. The inner screen starts fresh: its own copy of the dock, an empty page and the
  Glance. Backups first; Undo puts it back.
- New under Home screen › Foldable screens while separate: **Copy cover home to inner screen** (every
  page, folder, app and widget as its own copy; widgets get their own ids, one "allow widgets"
  prompt at most, "Tap to set up" for widgets with their own set-up) and **Start inner screen
  fresh**. Each shows both screens as they'd be after, takes a safety backup and has Undo.
- Turning **Same home screen** back on has Undo too. Make separate only shows for widgets still
  linked from earlier test builds. "Tap to finish setup" on widgets now reads "Tap to set up".
- Debug logs: FoldLayout "copy cover home to inner screen: …", "start inner screen fresh: …",
  "inner layout: Undo …", "copy cover home: bind prompt …".
- New apps go in the first free space below the Glance on either screen's layout: the inner
  screen's pages while unfolded, the cover's while folded (same rule on both), not on a new page
  each time. Log FoldLayout "install queue: searched N pages of the cover/inner layout …".

### Backup and restore previews show both screens from the layout itself (1 Jan 2027)
- The restore screen showed an empty dark box: safety backups (Undo, Older safety backups) only
  ever held a plain placeholder picture, and the preview only drew that picture. Every preview is
  now drawn from the layout's own rows (icons, folders, widget boxes, dock): the cover and the inner
  screen side by side, each at its own shape and grid, with a small grey "Cover screen" /
  "Inner screen" under it, over the backup's wallpaper when it has one, else the theme background.
- Where it shows: Create backup (the home being saved), Restore backup (the home inside the file,
  also Undo last restore/import and each older safety backup), Undo import (layout file),
  Import layout's own Undo, Restore home from before the Glance resize, Restore layout from before
  DIY, Nova Launcher backup and Layout file imports (before you import). The Undo rows that had a
  text-only "are you sure" now show the home they put back above it.
- New backups keep a small preview-only still of the wallpaper when the wallpaper itself can't be
  saved (a live wallpaper); it is never restored.
- The Wallpaper switch says why when it can't be used: "Wallpaper can't be saved on this phone"
  (Create backup, live wallpaper) or "This backup has no wallpaper" (Restore).
- Debug logs: FoldBackupPreview "home preview: …" lines (grid, items, dock, pages per screen, icons).
- Separate home screens (test build #112): backups now keep the "Same home screen on both screens"
  switch and the inner grid, and restoring one brings them back. A backup from before separate
  home screens restores to the same home screen on both screens. Previews draw the inner screen's
  own home (one wide page) when the backup, or the home being saved, had separate home screens
  on; previews of copies that only put back the cover's home (Glance resize, DIY, Import layout
  and its Undo) show the inner home as it stays.

### Timer buttons on the Glance: Stop stands out (1 Jan 2027)
- With Enhanced Glance's timer buttons (its glance-nightly 235 or later), a ringing timer's **Stop**
  is drawn as a filled pill in your wallpaper's accent colour, so it is the obvious one to press; the
  button beside it (+1:00) stays quiet. Running and paused timers' buttons (Pause, Resume, Reset…)
  keep the usual quiet pills.
- Timer buttons get a small icon before their label (stop, pause, play, reset, +time…) and TalkBack
  says what they do ("Stop timer", "Add time to timer, +1:00"). Other Glance buttons are unchanged.

### Enhanced Feed matches Origami's glass texture (1 Jan 2027)
- Enhanced Feed now gets Origami's glass texture with the other glass settings: whether
  **Look › Glass › Texture** is on, its style (Film grain or Paper) and its intensity, so the
  feed's glass can carry the same grain. Changing any of them updates an open feed straight away.
- Shared core updated to origami-core v0.5.0 (glass keys version 2). The grain Origami draws is
  unchanged. The debug zip's glass keys line now shows texture and texture intensity.

### Updates sheet: readable notes instead of raw commits (1 Jan 2027)
- **Settings › About & troubleshooting › Updates › Download and install** opens the Updates sheet as
  before, but it no longer lists raw commits ("Merge pull request #N from …" and then every commit
  of that branch again).
- **Stable channel**: the release notes of each stable release between your build and the offered
  one, newest first, under its version ("1.1.0"): headings, bullets and bold as written in the
  changelog, links as plain text. The "Origami 1.1.0." line and the hidden build marker are left out.
- **Nightly channel**: one line per pull request merged into main, titled with the PR's title, and
  a grey "#116 · e39dea8 · 3h" under it (on a stable install without the commit). A commit made
  straight on main shows its first line. A PR's own branch commits, merges of main into a branch
  and release-version bumps are left out. Tap a line to open the PR (or the commit) on GitHub.
- Quiet styling: grey secondary text, no coloured tags. Offline or when GitHub's limit is reached,
  the sheet still says it couldn't load the updates and Download update still works.

### Developer options hidden by default (1 Jan 2027)
- Developer options are hidden until you tap Version in Settings › About & troubleshooting seven
  times quickly (as Android's build number); the row then appears under Troubleshooting. Phones
  that had it showing start hidden once too; seven taps bring it back with everything as it was.
- The taps keep up: one message at a time, each replacing the last, so "N taps away" is always the
  current count. "Developer options enabled" once; further taps say "already enabled" once, not
  once per tap. Tapping no longer jumps to the page.
- The switch at the top of the page is now Show developer options: turning it off hides the page
  again and goes back to About.
- While hidden, neither Settings search nor the home search finds the page or any of its rows, and
  its on-screen aids are off (slow unfold, rest check and frame stats toasts, the dock trigger
  strip, component names in Customise); their values come back when it is shown again. Log tags and
  the crash notification keep working, and Share debug logs, Updates and Run setup again stay on
  About & troubleshooting.

### Widgets no longer go blank after their app updates (1 Jan 2027)
- A widget whose app changed its widget (an app update, such as Health/Fitbit on 1 Jan) could go
  blank on home and stay blank until the app happened to send it again. The launcher was putting
  the change on screen from a background thread, Android 17 refused it, and the new content that
  came next was dropped. Widget updates are now always applied on the main thread, in order.
- The home check 2 s after home is shown now asks the system again for the content of any widget
  that has none (at most every 30 s a widget), and asks the widget's app to update when the system
  holds nothing. It never adds, removes, moves or resizes a widget.
- A widget whose app sends nothing after its widget changed (Health showed only its loading
  picture until resized) is asked 3 s later: the system's content, else the app is asked to update.
- The Health widget's leftover loading layout behind its real content (seen when resizing): an
  update half-applied off the main thread left the old content inside the widget. Now a widget
  holds one content view: any extra is dropped and its content applied again from scratch, when an
  update lands and at the home check ("widget content: … stale content view removed").
- A widget can no longer have a stale second view (its loading layout) left behind the live one:
  adding a widget's view to a page first takes any other view of the same widget off that page,
  and the home check removes any left over (views only; the widget stays). Logged as
  "widget content: … duplicate view removed".
- The widget resize frame no longer stays on home after a resize: it goes 2.5 s after you let go
  of a handle, when you touch anywhere but a handle (also on the widget itself), when home is hidden,
  and when the widget's view is replaced.
- Debug logs: FoldWidget "widget content:" lines name the widget (id and provider) and what
  happened; "resize frame: closed (…)" says why the frame went.

### System split into Backup & import and About & troubleshooting (1 Jan 2027)
- Settings no longer has a System entry. In its place, **Backup & import** (Backup, restore, other
  launchers): Backup, From another launcher and Undo, as in step 1.
- **About Origami** is now **About & troubleshooting** (the same name and layout as Enhanced
  Glance's): the app and its version, Updates (the same Updates page, now opened from here),
  Troubleshooting (Share debug logs, Run setup again, and Developer options once unlocked by
  tapping the version 7 times), Sister apps (Enhanced Glance and Feed with Open), and Credits and
  legal (Credits, Acknowledgements, Privacy policy, Source code).
- Updates and Share debug logs are each in one place now. Opening About no longer checks for
  updates (the daily check and the Updates page do).
- Links to the old pages (System, System › Updates, Developer options, Backup & restore, the
  update notification, the launcher's settings search) open the new page and row. On the inner
  screen the list lights the right entry, and Updates and Developer options open above About, so
  Back goes to About. No stored setting changes.

### System tidy-up, step 1 (1 Jan 2027)
- System: Backup (Create backup, Restore backup), From another launcher (Nova Launcher backup,
  Layout file) and Undo (one "Undo last import" row and Older safety backups, with one line on when
  safety backups are saved). The two undo rows for the same import are now one, and the Undo group
  is always there, so the page no longer changes shape after a restore or an import.
- Plain row titles (no accent colour on action rows).
- System › Advanced is gone: Use GestureNavContract API is in Look › Motion, and Developer options
  is on System only once unlocked (tap the version 7 times in About).
- Developer options no longer repeats Share debug logs (About has it) or Re-run layout import
  (System › From another launcher has it). Old links to those rows open where they are now.
- No stored setting changes.

### App drawer preview (1 Jan 2027)
- Settings › App drawer opens with a preview: a few rows of the drawer with your own apps and its
  search bar, on your wallpaper, for the screen you're editing. It redraws as you change columns,
  row height, icon size, labels and their size, two-line labels, compact rows on the cover and
  Fold-aware layout (the inner screen's two panes either side of the hinge). Drawer style Folders
  shows its folder tiles; Apps screen On Home shows the apps on a home page instead.
- The drawer's own background shows through: its colour and opacity, or glass over the blurred
  wallpaper.

### Inner screen settings on the cover (1 Jan 2027)
- Settings for one screen only are now shown and can be changed on both screens. On the cover,
  Origami Dock shows all its settings under "Applies to the inner screen" (it used to be an empty
  page), and rows like Dock style and its options, Fold-aware layout and Unfold animation say
  "Inner screen" in grey. On the inner screen, Compact rows says "Cover screen". A change made
  there is saved exactly as if you made it on that screen.
- Settings search finds them on either screen.

### Dock styles apply on home (1 Jan 2027)
- Home screen › Dock › Dock style now changes the inner screen's dock the way its picture shows:
  Extended row spreads the icons across the whole screen (it only added an icon), Split dock puts the
  search bar between your apps and the recent apps (it did nothing), and Two rows + pages shows only
  the page in view (the next page was drawn beside it, like one long row). Swipe-up tray unchanged.
  Dock items never move. The debug log says what home did ("dock style: applied ...").

### Updates in one place (1 Jan 2027)
- Settings › System › Updates is the one page for updates, laid out like the Enhanced apps': Update
  channel (Stable | Nightly as two buttons), Check for updates with what it found, then Download and
  install (the changes first, then the download's progress, then Android's install prompt), and the
  channel's latest build on GitHub. Automatic: Check for updates daily.
- System and About each have one Updates row with the same status line; About's own "Check for
  updates" text and Latest build link are gone. The update notification opens the Updates page.
- Your update channel and daily check keep their values.

### Dock style pictures and your wallpaper in previews (1 Jan 2027)
- Home screen › Dock › Dock style: each choice shows a small picture of the inner screen's dock in
  that style, with your own dock icons (and Split dock's recent apps) on your wallpaper.
- Settings' previews (Dock, Home screen grid, Icons, Backup) show your wallpaper. A live wallpaper
  used to show the wallpaper app's generic picture (a pink and orange gradient on One UI); now it
  is the frame home last showed (kept while the Shizuku live wallpaper capture runs), else the
  wallpaper's own colours, else the plain preview colour. The debug log says which
  ("preview wallpaper: source=...").

### Separate home screens, groundwork (M0, 31 Dec 2026)
- No change on screen. Each fold writes one "fold timing:" line to the debug log (how long the
  inner or cover home took to bind again and draw), the baseline for separate cover and inner
  home screens.
- A safety check on every bulk change to home (DIY fine grid conversion, Glance resize and its
  Undo, the pile-up recovery, restoring a layout copy, Import layout's Undo): if it would leave
  fewer apps, folders or widgets than it should, nothing is changed and the debug log says why
  ("home item guard").

### Home dock styles (31 Dec 2026)
- Home screen › Dock › Dock style (inner screen) has two more styles: **Swipe-up tray** (today's
  dock; swipe up on it or tap its handle for more dock apps, recent apps and your folders) and
  **Split dock** (your apps, the search bar in the middle, then recent apps).
- Extended row can put the search bar in the row (**Search bar in the row**), and Two rows + pages
  can **Rest at one row** and open with a swipe up.
- Every option starts off, so your dock looks as it did. Dock items keep their order; anything
  removed from the tray waits behind Undo first.
### Origami Dock stage 1 (31 Dec 2026)
- Pinned apps › Custom: your own list for the dock, chosen and ordered in Settings › Origami
  Dock › Choose pinned apps. The Home dock isn't changed; switching back shows it as before.
- App pairs: with two apps side by side, long-press the dock's divider (or an app › Save pair).
  The pair's icon opens both in split again; long-press it to remove it.
- Dragging an app: the half it will land in lights up softly with the app's icon in it.
- A small dot under apps that are open; brighter for the ones on screen (needs Shizuku for
  apps not on screen).
- A light tick when the dock opens and when a drag reaches a half (follows the system setting).
- The dock no longer stays stuck mid-screen after the keyboard closes: it moves with the
  keyboard and drops back down when it goes (also when the dock's drawer opens).
- "Taskbar on the phone" is gone from System › Advanced: it fought the Origami Dock. If it was
  on it is turned off once, after a settings backup (Developer options › Restore settings).

### Blank home after a fold, Shizuku drops (31 Dec 2026)
- Home can no longer stay blank after folding or unfolding: 1.5 s after every fold change it is
  checked, and anything still hiding it (a rebuild that never showed, the unfold pose, the -1 feed
  left half open, pages or dock left see-through, a missing first bind) is put back and logged
  ("home guard" in the debug log). Home items are never moved or removed by it.
- Folding or unfolding with the -1 feed open no longer leaves home shifted out and faded once the
  feed's window goes; home comes back at once.
- The unfold pose is no longer made again after it was dropped for being held too long.
- Shizuku dropping (wireless debugging, Auto Blocker) no longer leaves the dock without split
  until Origami restarts: the dock's shell service binds again by itself when Shizuku is back,
  and a dead service is noticed at once and retried with a growing wait. Glass's live capture
  rebinds the same way, and a quick Shizuku flap no longer rebuilds home twice.
- Glass & blur and Origami Dock show one quiet line when Shizuku isn't running (only while a
  setting that needs it is on), with Open Shizuku.

### Dock split after build 385 (31 Dec 2026)
- Dropping an app on a split that was in it a moment ago works again: the dock read only the
  first 20 open apps (the task list was cut at 16 KB), so an app further down, such as one
  another app had just replaced on a half, counted as "not open" and the dock gave up on it.
- The first split from one full-screen app no longer waits 2.5 s on a way that never worked here:
  an app that isn't open goes straight to opening it under the split cover.
- One failed try no longer stops the dock for that app for the rest of the session; a refusal is
  for that drop only. Launch behind is skipped on a phone only after it failed twice with a
  whole task list, and tried again after a system update.

### Review fixes (AI review, 31 Dec 2026)
- Folding straight back within 2 seconds of an unfold no longer leaves the cover with the inner
  screen's start-up-only settings (dock corner radius and the like) until the next fold: the
  rebuild is done once the 2 seconds are up, if the launcher was made for the other screen.
- An inner-screen folder grid equal to the phone default is no longer ignored on a grid with its
  own two-panel folder size (none of Origami's grids have one, so nothing changes on screen).
- Dock › Search bar position is shown for the cover only, like Dock width: on the inner screen's
  two pages the bar is always above the dock icons. Neither counts as a difference between screens.
- A launcher shutdown path no longer throws (DeviceProfileOverrides.close).

### Build 380 fixes on the inner screen
- The search bar's Customise opens Search › Search bar, with Search selected in the list on the
  left. Any page opened from outside Settings selects its own entry, a sub-page opens above its
  entry's page (Back goes there first), and the list follows Back and links between pages.
- The home screen's long-press menu (wallpapers, widgets, DIY Home, apps list, home settings) is
  the cover's width again instead of stretching across the inner screen.
- The Glance backdrop (Background plate, Frosted glass) is set per screen. First start: a backup,
  then both screens keep today's value.

### Fewer settings split between the screens (per-screen trim)
- With Same settings on both screens off, only sizes, grids, paddings tied to width, the folder grid
  and panel, the show-labels switches, the whole Dock page, the default page and the recents corner
  radius keep a value per screen (35 rows). Notification dots, gestures, Glass and blur, the search
  bar's look, folder and drawer look, status bar and wallpaper, Glance date and time, recents actions
  and the rest are one value for both screens (85 rows no longer show "Cover x · Inner y").
- First start: a backup, then one value per row (equal; else the screen changed since the last
  backup; else the cover's if the inner one is the default; else the inner screen's). "N settings now
  match on both screens" under Same settings has Undo; Developer options › Restore settings splits
  them again.
- Folder style presets set the folder grid on both screens; each screen can still change its own.

### Glass keeps blurring when Shizuku stops (PR #85, build 372)
- With a live wallpaper, glass (and the wide Glance's frosted plate on the inner screen) blurred
  only Shizuku's live frames, so the plate vanished whenever Shizuku's session closed. Glass now
  blurs a still of the live wallpaper (kept at most once a minute, per screen and wallpaper, or the
  wallpaper's preview) until Shizuku is back. No settings change.

### Settings home header scrolls with the list (build 372)
- The crane, "Settings · Origami" and the ⋮ were drawn over the list with no background, so the
  search bar and rows slid under them once the page scrolled. The header is now the first item
  of the list and scrolls away with it (One UI style); only an opaque strip stays behind the
  status bar, so nothing passes under the clock either. On the inner screen the ⋮ stays in the
  screen's top-right corner as before. No settings change.

### Settings home scrolls again (build 370)
- On the cover the Settings home couldn't scroll, so About Origami was cut off once Same settings
  on both screens became its first row. The crane header has no app bar to collapse, but the
  collapse behaviour was still attached and swallowed every upward drag; it is now attached only
  to pages with the standard top bar. Every other Settings page already scrolled. No settings change.

### Settings: moves, renames and values (stage F)
- Look: Unfold animation is a row in Motion (inner screen only), not a page; the "Look applies to
  both screens" line is gone; Glass and blur shows "On · Frosted"; Icon details shows its values.
- Home: Label colour sits with the labels (was Advanced); Allow larger grids is on Grid (was
  Advanced); Folders › Opening speed (was Look › Motion); Notification dots shows its value.
- Gestures: Sleep mode is "Lock method"; Show taskbar moved to System › Advanced › Experimental
  ("Taskbar on the phone"). Origami Dock: "Cover the split switch" is "Split preview".
- Same keys everywhere: nothing migrated, search finds every moved row on its new page.
- Look › Glass and blur is an Origami page: search lands on each of its rows, and with Same
  settings on both screens off its rows show "Cover x · Inner y" and open the two-value dialog
  like every other page (P21). Same keys, nothing migrated.

### Settings: Glance › Size and position (stage E)
- Glance & Feed: one "Size and position" row ("Every page · 3 rows · Full width") and one
  "Cards, layout and order · Set in Enhanced Glance" row (Allow access / Get kept), in place of
  Placement, Glance size, the Layout section, Card order and the Enhanced apps section. Feed keeps
  "Feed cards · Set in Enhanced Feed".
- Size and position page: Placement moved in; Width "Full width" now also means Enhanced Glance's
  wide layouts (the separate switch is gone); "Undo last Glance resize" sits here.
- One-time migration (backup first): `glance_wide_inner` follows Width (your Full width + wide
  layouts on stays exactly as it is). Restore settings in Developer options puts it back.
- Enhanced Glance's "Make Glance bigger" still opens this page and returns "not now"
  (`origami_opened_size_page`); its placement and layout links open it too.

### Settings: Dock and Search bar pages (stage D)
- Dock: Icons / Rows / Pages; "Search bar" (was "Search bar widget"); Position Below / Above dock;
  Width Dock / Home icons / Custom; "Search engine and look" shows the engine and opens Search ›
  Search bar. Colour and opacity reads "Glass" and opens Glass and blur when glass draws the dock.
- Search › Search bar (was Dock search bar): "In the dock" (opens the Dock page), then What it
  does: Search engine, Tapping it opens app search, Same buttons as the drawer bar (both moved from
  Search › App search; same settings, nothing re-keyed), then Look.

### Settings: Same settings on both screens is the first row of Settings (stage C)
- The switch moved from Home screen to the top of Settings (it changes six pages); its summary is
  "One layout for the cover and inner screen". The grey caption under the search is gone.
- Settings search finds it ("same settings", "mirroring").
- Folder style rows and colour rows (folder plate and panel colour, dock and drawer background,
  dot colours, search bar outline) now open the same two-value dialog as every other split row,
  instead of "Fold or unfold to change the other screen" (P20). Colour swatches sit in the dialog;
  a colour page opens for the screen of that half. Nothing is migrated (same keys).

### Settings: dock icons and drawer columns follow Same settings (stage B)
- With "Same settings on both screens" on, dock icons and drawer columns are one value used on
  both screens (like One UI's Cover screen mirroring); off, they show "Cover x · Inner y" and open
  a slider per screen. Turning the switch on with different counts asks Keep cover / Keep inner.
- One-time migration (backup first): with Same settings on, each takes the screen the last
  turn-on kept, else the inner screen's; the per-screen values stay stored (turning the switch off
  gives them back) and Settings offers Undo. No setting is reset.
- drawer_columns' unused inner copy is no longer treated as a setting (P2).

### Settings: Dock page fixes (stage A)
- Dock preview draws the dock as stored for the screen you're holding (icons, Dock style, rows,
  width, search bar) and redraws on every change.
- Dock style is the first row and shows its value ("Extended row · one row across the screen").
- Rows a Dock style decides are hidden (not greyed out), with one grey line saying so.
- Dock width only on the cover screen, where it does something.
- Margins only while Show background is on; Space below dock moved up to the Dock page.
- Developer options: the duplicate Run setup again row is gone (it stays in System); Force screen
  profile's note names "Same settings on both screens".
- No setting is re-keyed or reset in this stage.
