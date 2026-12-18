# BentoBar 2.4: the holiday edition

## The request (Alex, 2026-12-12)

> Let's make a holiday edition. Update the app icon to have xmas cheers on it, maybe a little bubble or some snow and
> snowflakes. Then can we add a new option into Bentobar which puts a little snowflake into the status bar (just like
> our other options) and when clicked has a menu of holiday cheers. One can be making it snow across the screen but
> mostly on the side and putting a little bit of snow accumulating on top of the bottom edge of the screen? Second
> option should be a little elf which climbs up the sides of the screen and walks across the bottom edge and/or if we
> can detect the top edge of the taskbar. […] Maybe come up with one or two more ideas for holiday cheers and fun.

The design was shown as a board and approved with these answers: one release with everything in it, using Android's
"Display over other apps" permission; the bauble icon, for the season only; snow at the sides only; the elf is called
**Thomas**; string lights and New Year's confetti are in.

## What 2.4.0 is

1. **The holiday icon.** The launcher icon gets snow on its compartments, a red bauble with a gold cap hanging under the
   ‹ over the tall compartment, and a few flakes around the box. Only the launcher icon changes: its themed
   (monochrome) layer, the settings window's mark, About, the ‹ menu's `ic_bentobar` and the tile stay the usual ones.
   An update in early January puts the usual icon back (not part of this release).
2. **Holiday cheer**, a new item (type `holiday`, group Tools, symbol `Sym.AC_UNIT`): a snowflake in the bar with the
   days to Christmas, whose menu holds the cheers below. One per bar.
3. **Snow in the bar**: flakes drifting through the item's own strip, behind its items. No new window, no permission.
4. **Snow down the sides**: snow falling at the screen's left and right edges, settling in a drift on the taskbar's top
   edge, with Light, Steady and Heavy.
5. **Thomas the elf**: walks along the taskbar's top edge, climbs the screen's sides, waves, slides down and naps; a
   visit lasts ten minutes.
6. **String lights**: a strand twinkling slowly under the status bar, over the wallpaper.
7. **Confetti at midnight**: on 31 December the item counts down to midnight, and at twelve confetti bursts from it.

4 to 7 draw over other apps and need the "Display over other apps" access (approach B on the board). The accessibility
service, its disclosure and Play's accessibility declaration do not change: the service reads nothing new, and it draws
none of these.

## The season

From 1 December to 6 January, by the device's clock and time zone (`util/Now`):

| When | The bar says |
| --- | --- |
| 1 to 23 December | `13 days` (to Christmas Day; "1 day" on the 24th is never shown, see below) |
| 24 December | `Christmas Eve` |
| 25 December | `Merry Christmas` |
| 26 to 30 December | `5 days to 2027` (the coming year's number) |
| 31 December | `6 h to 2027`, and in the last hour `42 min to 2027` |
| 1 January | `Happy 2027` |
| 2 to 6 January | the snowflake alone |
| 7 January to 30 November | nothing: the item draws nothing, and the library doesn't offer the type |

Show as works as for every item (symbol, text, or both). The spoken description says the same in full words. Outside the
season every effect stops and draws nothing; the choices are kept for next December.

## The item's menu

`MenuCard(Sym.AC_UNIT, "Holiday cheer", <the countdown in words>)`, then, in this order (ticks at the end of a line, as
the right-click menu has them; `MenuEntry(checked = …)`):

- **Snow in the bar** ✓
- **Snow down the sides** ✓ (while falling, the minutes left as its detail: `14 min`), and while it is on: a
  `ChoiceLabel` "How much" over a `MenuSegment` Light / Steady / Heavy.
  - indented: **Settle on the taskbar** ✓
  - indented: **Sweep the drift away**, only while there is a drift.
- **Thomas the elf** ✓ (while he visits, `8 min left` as its detail; "Until you send him home" when the visit has no end)
- **String lights** ✓
- **Confetti at midnight** ✓ (detail: `New Year's Eve`)
- A `MenuNote`: "Pauses while an app is full screen or a panel is open. The season ends on 6 January."

While the "Display over other apps" access is not given and one of 4 to 7 is switched on, the menu says so as the
Brightness item does (`MenuNote(Accesses.explain(...))`, then `MenuEntry(…allow…)` that opens Android's setting). The
choice stays on, and the effect starts once the access is given (Setup's state is observed).

While No animations or the system's animator scale is off (`Motion.off`), or Presenting is on, the effect lines are
disabled (`enabled = false`) and a note says why ("Paused: No animations is on" / "Paused while presenting").

## The item's options (the settings window)

The same choices on the window's own rows (`SwitchRow`, `ChoiceRow`), so nothing new to learn, after the usual Show as:

- Snow in the bar (switch)
- Snow down the sides (switch) · How much snow: Light / Steady / Heavy · Snow falls for: 15 minutes / An hour / Until I stop it
- Settle on the taskbar (switch, under the sides)
- Thomas the elf (switch) · Thomas visits for: 10 minutes / Until I send him home
- String lights (switch) · Light colors: Classic / Warm white / BentoBar mint
- Confetti at midnight (switch)
- A note: "These belong to this device: a layout copied to another one turns nothing on. Effects pause while an app is
  full screen or a panel is open, in Presenting mode and with No animations; removing the item ends them, and the
  season ends on 6 January."
- While the access is missing and an effect that needs it is on: the access line with its button, as the other
  accesses have it in an item's options.

## What is kept, and where

- **One state per device, outside the layout** (`data/HolidayChoices.kt`, like `MeetingChoices`): a JSON file in the
  no-backup directory, `holiday.json`, read once, changed in memory at once and written on a background thread. A
  copied or pasted layout and a restored backup turn nothing on. Fields: `barSnow`, `sides`, `amount` (light, steady,
  heavy), `settle`, `snowFor` (15m, 1h, always), `elf`, `elfFor` (10m, always), `lights`, `lightColors` (classic, warm,
  mint), `confetti`. Unknown or missing values read as the defaults. **Defaults: everything off**, amount steady, settle
  on, snowFor 15m, elfFor 10m, lightColors classic, confetti on.
- **What runs** is in memory only: when the snow stops (an elapsed-time deadline), when Thomas's visit ends, the drift,
  the flakes and where Thomas is. A restart of the process starts the drift empty.
- Snow down the sides switched on starts its time; when it runs out, `sides` turns off (and is written) and the drift
  melts. Thomas's visit likewise turns `elf` off when it ends, after he has walked off a side.
- **Removing the item** (`settle(Settle.LEFT_LAYOUT)`) turns off `sides`, `elf`, `lights` and `barSnow` (Undo brings the
  item back, not the effects). The other choices stay.
- One item of the type per bar: the library's + for it is not offered while the layout has one (it says "In your bar").

## How the effects are drawn (bar/HolidayLayer.kt and friends)

### Windows

`HolidayLayer` belongs to `BarController` (made in `start`, ended in `stop`, so it lives exactly as long as the bar). It
adds plain `TYPE_APPLICATION_OVERLAY` windows through the service context's `WindowManager`, each:

- `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_HARDWARE_ACCELERATED`, `PixelFormat.TRANSLUCENT`,
  **`alpha = 0.8f`** (Android lets touches through an untrusted overlay only at that opacity or below), an exact size and
  place (never `WRAP_CONTENT`), and a title: "BentoBar snow left", "BentoBar snow right", "BentoBar snow ground",
  "BentoBar lights", "BentoBar confetti".
- drawn by a plain `View` on Android's `Canvas` (no Compose: these draw every frame), from what the pure rules say.
- there only while something is drawn in it: added when an effect starts, removed when nothing of it is left (the last
  flake fallen and the drift melted, Thomas gone, the lights off, the confetti landed). Play Protect looks for
  overlays that show nothing.
- never added while `Settings.canDrawOverlays` is false; an add that throws (the access taken back) is caught, logged
  without detail, and counts as not allowed.

The windows, with the screen's bounds `S` (`WindowManager.currentWindowMetrics`), the status bar's height `top`
(`statusBars` inset) and the ground `g` (below):

| Window | Where | Holds |
| --- | --- | --- |
| snow left | `x 0`, `y top`, width `side = min(17% of S.width, 300 dp)`, down to `g - band` | flakes; Thomas climbing the left side |
| snow right | the same at the right edge | flakes; Thomas climbing the right side |
| snow ground | `x 0`, full width, `band = 56 dp` tall, its bottom at `g` | the drift, flakes landing, Thomas walking and napping |
| lights | `x 0`, full width, 28 dp tall, at `y top` | the strand |
| confetti | the whole screen below `top`, for 8 s | confetti |

Thomas is drawn by every window he overlaps, each translating him into its own coordinates, so he crosses from one
to the next without a seam.

### The ground

`g = S.bottom - navigationBars inset` (`getInsets(WindowInsets.Type.navigationBars())`, visible ones only), read from
the window metrics whenever the bar is checked, on a configuration change and when the layer's window gets new insets.
On the Googlebook we probed the taskbar's inset is 56 dp high while its window is about twice that, so the window list
is not used for the ground. With no inset (the taskbar hidden or absent) the ground is the screen's bottom.

When the ground moves, the drift falls away (a few puffs, then empty) and settles anew on the new edge, and Thomas drops
or hops to it. On a display change (size, density) the drift is let go and the windows are placed again.

### When the effects show

All of these, else every effect window is removed (the effects' clocks go on; they come back as they were, but no
frames are drawn meanwhile):

- the bar's strip is on view (`BarController.check` decided to show it and a strip is shown): so never with a full-screen
  app, the lock screen, the screen off, a big system panel over the bar, or "Show in status bar" off;
- no app window lies under the bar (`BarNeighbours`' under-the-bar window: a full-screen app that kept the bar);
- the keyboard is not up (`ime` inset);
- no listed window of kind SYSTEM, other than the status bar's, lies over a snow window's place (a panel from the bar);
- not Presenting, and not `Motion.off`;
- within the season.

This is one pure rule, `HolidayRules.layerShows(facts)`, unit-tested with the cases above; `BarController` passes it the
facts it has from `check` (it reads nothing new).

**String lights** also hide while an app window lies against the bar's lower edge (maximized, or snapped:
`BarNeighbours`' against-the-bar window), so they never cover an app's title bar; they fade out over 300 ms and in again
when it leaves.

BentoBar's own popups and strips are accessibility overlays, above every app overlay, so the effects never cover them.

### Frames

One `Choreographer` callback drives every window, and only while one is up and something moves: 30 frames a second for
snow and a walking or climbing Thomas, 8 while Thomas naps or only the lights twinkle, none at all while nothing moves
(a drift alone, after the snow stopped and before it melts, steps at 2 a second). The layer logs nothing per frame.

### The pure rules (unit-tested, no Android types)

- `items/HolidayRules.kt`: the season, the bar's words by date and time (above), the countdown, and `layerShows`.
- `bar/SnowRules.kt`: flakes spawn at the outer edges (82% within the side windows, falling off toward the middle: a
  flake's x is `side * rnd^1.4` from either edge), rates 12 / 32 / 80 a second for Light / Steady / Heavy, at most
  50 / 130 / 300 in flight; sway and a slow wind; a flake fades out over the last 36 px before a side window's inner edge
  and dies there. Those that reach the ground build a heightmap of 4 px columns, capped at 12 dp with a soft uneven top
  (`cap * (0.62 + 0.2 sin(i * 0.21) + 0.18 sin(i * 0.047 + 1.3))`), spilling to the neighbours at a slope over 1.1;
  it melts at 0.9 px a second when the snow stops or Settle is off; Sweep clears it left to right with puffs. A
  `Random` is passed in, so a test is repeatable. The same rules with no ground and a small field make snow in the bar.
- `bar/ElfRules.kt`: Thomas's route as a state machine, in px and seconds: walk in from the nearer side, along the ground
  to the right edge, climb to 42% of the side's height, wave 2.4 s, slide down, walk to the middle, stand, walk to the
  left edge, climb to 30%, wave, slide, walk to 20% of the width, sit, nap 6 s, stand, and round again. Walk 46 px/s,
  climb 28, slide 150 (all × density / 1.5 for a 160 dp screen's look). He never naps over the taskbar's corner: the
  nap spot is 20% of the width from the left. When his visit ends he walks off the nearer side and is gone. A ground
  that moves under him: he slides or hops to it at 260 / 180 px/s.
- `bar/ConfettiRules.kt`: at 00:00:00 on 1 January local time, only if the layer shows at that moment (nothing is
  saved up for later): 220 bits burst from the item's place in the strip, then three seconds of rain, gone after 8 s.
- `bar/LightsRules.kt`: bulbs every 32 dp on a sagging wire (a span of 160 dp, sag 9 dp), each twinkling slowly in its
  own time (0.5 to 1.4 rad/s), never flashing; Classic (red, green, gold, blue), Warm white, BentoBar mint (the icon's
  greens).

### How things look

- Flakes: white (#F6F9FC) with a thin rim `rgba(70,100,130,0.6)` of 0.8 dp, so they show on a white page; larger ones
  are six-armed stars. The drift is #F8FBFD with the same rim along its top.
- Thomas (drawn in code, about 32 dp tall, as on the board): red hat with a white pompom and fur band, green tunic,
  red-and-white striped legs, brown shoes, outline #16302D. Poses: walk, stand, climb, wave, slide, sit, nap (with
  z's). The board's `elf()` drawing is the reference, ported to `Canvas` paths.
- Snow in the bar: small flakes in the strip's text color (`look.fg`) at 55 to 85% alpha, behind the items, drifting
  down at about 12 dp a second; with no animations, none.

## Setup and the access

- `Access.OVERLAY` ("Display over other apps"), given by `Settings.canDrawOverlays`, opened with
  `ACTION_MANAGE_OVERLAY_PERMISSION` and the package's URI. Holiday cheer's `needs` names it, so Setup has its row
  like the other accesses: "Lets Holiday cheer draw snow, Thomas the elf, string lights and confetti over the edges of
  your screen. They never take a touch, and they go when you switch them off."
- The manifest gains `android.permission.SYSTEM_ALERT_WINDOW`; `ManifestTest` pins it.

## Test hooks (debug builds)

`./bento debug holiday` prints the choices and what runs (never more). `holiday stage barsnow|sides|drift|elf|nap|lights|midnight|noaccess|off`
stages each for a look or a menu test; with `now +…` (util/Now) every date of the table can be seen. The type's
`stages` lists what the menu test composes.

## Not in it

Snow on windows' tops (a window missing from the list may only be behind a dialog); an elf that follows the pointer
(BentoBar never watches the pointer); sound; an advent calendar.

## On a device before release (docs/RELEASING.md gains these)

Snow down the sides on a Googlebook with the taskbar shown and hidden; Thomas's full round; the drift on the taskbar's
top edge; nothing drawn while a full-screen app, a panel, the keyboard or the lock screen is up; touches pass through
the snow to an app at the screen's edge; Play Protect quiet after a night with snow on; the frame cost (gfxinfo, battery)
with Heavy snow and Thomas.

## As built (2.4.0)

Where the build differs from the plan above, or says more than it:

- **The drift's melt.** Once the snow stops, a full drift melts over twenty minutes (`SnowField.MELT_S`) with Settle on;
  with Settle off it goes in about twenty seconds (0.9 px a second at 1.5 px per dp), not at 0.9 px a second always.
- **Confetti** is at most 450 bits in flight (`ConfettiRules.MOST`), with the rain after the burst inside that count.
- **The holiday icon** has snow on the bar's compartment only, not on every compartment; the bauble and flakes as
  planned.
- **31 December in the bar.** The hours are rounded up until 23:00, so the last of them says `2 h`; from 23:00 it says
  the minutes, rounded up (`60 min` in that first minute, then 59 down to 1), so `1 h` never shows and neither does 0.
  The words change on the first tick of each minute; in the last two minutes of the year and the first minute of the
  new one the item is asked every second, so `Happy 2027` comes in the same second as the confetti
  (`HolidayRules.refreshMs`).
- **Thomas enters from the left** edge, always; he leaves by the nearer side.
- **Each window only while something is drawn in it.** The ground's band comes when the first flake falls that far, a
  drift stands or Thomas or a puff is in it; a side when a flake or Thomas is in it (`HolidayLayerRules.snow` and `up`,
  by the painter's reach of each flake). Frames run while snow falls even before a flake has reached a window.
- **A full-screen app.** A look with the taskbar listed remembers the home screen's window, the app window lying under
  the bar then (`HolidayGeometry.home`); a later look with the taskbar listed and no such window forgets it. An app is
  full screen when no taskbar is listed and some listed app window other than the remembered home screen lies under the
  bar (`HolidayGeometry.fullScreenApp`). So the bare desktop with the taskbar hidden shows the effects, a full-screen
  app with a popup of its own on top hides them, and a floating app over the home screen with the taskbar shows them.
- **Confetti and the access.** Confetti stays on by default and bursts at midnight whenever the access is given. Only
  from 26 December 00:00 to 1 January 23:59 does it count as asking for Display over other apps (the menu's access
  line, the item's ask); snow down the sides, Thomas and the lights ask on any date (`HolidayRules.wantsOverlay`).
  Setup has the access's row only while Holiday cheer is offered (the season) or in the layout.
- **The tick and the frames.** The layer's tick runs once a second only while the effects show, or within two minutes
  of New Year's midnight with the confetti on; else once a minute (`HolidayLayerRules.tickMs`). Each frame is asked for
  half a refresh early of when its rate says it is due, so 30, 8 and 2 frames a second hold on a display of 60, 90 or
  120 Hz (`nextDue`, `askIn`); a frame makes no object.
- **Android's notification.** While any effect's window is up, Android shows its own silent notification, "BentoBar is
  displaying over other apps" (importance MIN). It is the system's, not BentoBar's, and goes with the last window.
