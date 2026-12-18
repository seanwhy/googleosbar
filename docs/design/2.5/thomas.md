# BentoBar 2.5: more for Thomas, a game, and the access asked up front

## The request (Alex, 2026-12-12)

After trying 2.4.0 on a Googlebook: a reindeer should come now and then and chase Thomas; when Thomas is sent home,
Santa should come with his sleigh to pick him up; Thomas should shovel snow away and sometimes build a snowman; there
should be options for these; Thomas should become a little puzzle game when that is switched on, of the kind where
walkers keep walking and you give them jobs to bring them home; and "it wasn't clear we need to enable over other apps,
can you ensure we ask the user for that permission up front".

Asked where the game should play, he chose **its own window** (way B): the effects drawn over other apps never take a
click, as in 2.4. "Go ahead and then deploy to Play and the XPS."

## What 2.5.0 is

1. **The reindeer drops by.** Now and then, while Thomas visits, a reindeer trots in along the taskbar and chases him
   up a side; it gives up and trots off, and he slides down again.
2. **Santa picks Thomas up.** Every visit ends with Santa's sleigh: it comes down a side, along the taskbar to Thomas,
   he hops in, and it flies off up the other side. This replaces walking off a side.
3. **Thomas shovels the drift.** Now and then, with a drift on the taskbar, he clears a stretch of it with a shovel.
4. **Thomas builds a snowman.** Now and then he rolls one up on the taskbar; it stays after he has gone home and melts
   slowly.
5. **Play with Thomas** (hidden from 2.5.1: nothing in the app opens it; see game.md), a small puzzle game of our own in its own BentoBar window, opened from Holiday cheer's menu:
   elves drop in and keep walking, and you give single elves jobs so that enough of them reach Santa's sleigh.
6. **The access asked up front.** Adding Holiday cheer asks for "Display over other apps" at once, the bar's menu leads
   with the ask whenever it is missing, and allowing it switches the main effects on so that something shows.

1 to 4 run in the 2.4 effect windows, with the same rules: edges only, no click, opacity 0.8, each window up only while
something is drawn in it, paused for a full-screen app, a panel, the keyboard, Presenting and No animations. 5 is an
ordinary app window; it needs no access and draws nothing over other apps. Nothing changes for the accessibility
service, its disclosure or Play's declaration.

## Thomas's new acts

Their numbers, state machines, drawings and strings are `docs/design/2.5/acts.md`. In short:

- **One act at a time**, and only while Thomas stands or walks on the ground away from the edges (the reindeer also
  while he waves from a side); never during a climb, a slide, a sit or a nap, and never once Santa is coming. After an
  act his round goes on with the leg it interrupted.
- **Their clocks are Thomas's own time**: they stand still while the effects are paused, so nothing fires the moment
  they come back. Reindeer every 4 to 7 minutes; the first snowman 3 to 6 minutes into a visit, then 8 to 12 minutes
  after the last and only while none stands; shovelling not in a visit's first minute, at most every 4 minutes, and
  only over a stretch of drift deeper than 4 dp.
- **Santa ends every visit** that is seen (sent home from the menu, or the visit's time running out); a visit nobody
  would see ends at once, as in 2.4. While he is on his way the Thomas line says "Going home" and stays ticked until the
  sleigh has gone. Santa ends any other act kindly (the reindeer turns back, the shovel goes, a half-built snowman stays
  as it is).
- **Everything stays inside the 2.4 windows**: the sleigh comes down a side, along the 56 dp band just above the ground
  (its tallest point stays under the band's top), and up the other side. The snowman stands 0.11 of the width from a
  side, never over the taskbar's middle third, and melts over 20 minutes once Thomas has gone or the snow stops, only
  while it is drawn. A ground that moves carries everyone on it.
- **Options**: "Reindeer drops by", "Shovels the drift" and "Builds a snowman", each on by default, under Thomas in
  the menu (while he is on) and in the item's options (always, with a line of help each).

### Where they live (pure, unit-tested, no Android types)

- `bar/ElfRules.kt`: Thomas gains the acts' phases and poses (run, surprised, cling, hop, ride, cheer, push, pack,
  lift, reach, shovel), the act clocks, and the hooks the others call (`goHome` now waits for the sleigh).
- `bar/ReindeerRules.kt` (the chasing reindeer), `bar/SleighRules.kt` (Santa's sleigh, its team and its path),
  `bar/SnowmanRules.kt` (the balls, the build, the melt): each a small state machine stepped in the same 0.05 s slices.
- `bar/SnowRules.kt`: the drift gives up snow where a shovel or a rolling ball takes it (`take(from, to, keep)`).
- `bar/HolidayPaint.kt` draws the new characters; `bar/HolidayLayer.kt` makes and steps them and gives their boxes to
  `HolidayLayerRules` (a window is up while any of them is drawn in it; 30 frames a second while any moves, a standing
  snowman alone like the drift).
- Debug builds: `holiday stage deer|santa|shovel|snowman` start each act now (as 2.4's `nap`).

## Play with Thomas

**Hidden from 2.5.1**: the menu line and the options' button below are gone; the code stays, and a debug build's
`./bento debug holiday game` opens it (game.md).

Its own spec is `docs/design/2.5/game.md`: the rules, the eight levels as data, the controls, the window, the
strings and the order to cut in. Where it meets the rest of BentoBar:

- **Opened** by Holiday cheer's menu line **Play with Thomas** (last before the note, `Sym.SPORTS_ESPORTS`) and by a button of the same words in the item's options, both only while
  the type is offered (1 December to 6 January). It is an activity of BentoBar's (`game/GameActivity`, not exported,
  its own task and `taskAffinity`, so it opens in a window of its own beside the settings window, titled "To the
  sleigh"), started in-process like every other launch (`Env.launch`); the bar's menu closes first.
- **Its look** is the settings window's (`SettingsTheme`, `Bento.colors`, `BentoButton`, `Keycap`); the level itself is
  drawn on a canvas.
- **Pure**: `game/GameRules.kt` and `game/Levels.kt` hold the rules and the levels with no Android types (unit tests in
  `app/src/test`); the window, the frame loop and the drawing are Android's (Compose tests in `testComposeTest`).
- **Frames** run only while the window is visible, focused and a round is running; losing the focus pauses the round.
  "No animations" keeps the game playable and drops its decorative snow and particles.

## The access, up front

Today every effect but the confetti starts off, and the ask is a line at the top of the bar's menu only once one of them
is ticked: easy to miss, and a ticked effect that shows nothing looks broken.

- **On adding.** When Holiday cheer is added in the settings window (the library's +, a drop from the library onto the
  list or the preview) while Android has not given "Display over other apps", the new item is selected and the panel
  turns to its options, as a click on its row would; the options lead with the amber access notice (`NoticeLine`, its
  one `ButtonKind.WARN` button "Allow", `Accesses.open(…, Access.OVERLAY)`). An item added any other way (a pasted
  layout, a restore, the debug hook) turns nothing.
- **Whenever it is missing.** `HolidayItem.wantsNow(item, Access.OVERLAY)` is true whenever the access is missing, not
  only while an effect that needs it is on: the item's options and the bar's menu both lead with the notice and Allow,
  in the season. Setup's row stays as it is.
- **Allowing does something.** Holiday cheer's own Allow (in the options or the menu) sets `HolidayChoices.asked` (the
  device's, never in a layout). When the access is next found given (the settings window's `SetupState`, or the
  layer's `decide`) while `asked` is set and none of snow in the bar, snow down the sides, Thomas and the lights is on,
  it switches on **Snow down the sides** and **Thomas the elf**, once, and clears `asked`; with anything on already it
  only clears it. Found given without that press (Setup's own row, Android's settings), nothing is switched on. The
  item leaving the layout clears `asked`. Details and strings: `acts.md`, "The ask up front".

## What is kept, and where

The new switches are the device's, beside 2.4's in `holiday.json` (`data/HolidayChoices.kt`), with defaults that keep a
copied layout from turning anything on: `deer = true`, `shovel = true`, `snowman = true`, `asked = false` (they only act while Thomas
visits, which is off by default). The game keeps which levels are done, on this device only, in the no-backup directory
(`game.json`, beside `holiday.json`); nothing else of a game is kept, nothing is sent, and it makes no sound.

## Not in it

- No act, sleigh or snowman leaves the edge windows; nothing crosses the middle of the screen.
- No sound, no network, no score sent anywhere, no screen-reader play of the game (its window's own controls are
  reachable and labelled; the playing field is a picture).
- The game is not on the screen's edges and takes no input from over other apps.
- No new access, no change to the accessibility service.

## On a device before release (docs/RELEASING.md gains these)

- The reindeer chase, Santa's pickup (sent home from the menu, and a ten-minute visit running out), shovelling and the
  snowman on a Googlebook with the taskbar shown and auto-hidden; the snowman still standing and melting after Thomas
  has gone.
- Play with Thomas: opens from the menu in its own window, resizes, pauses when it loses the focus, levels 1 to 3 won
  with the mouse and with touch; progress kept across a restart.
- A fresh install: adding Holiday cheer turns to its options with Allow; allowing switches on snow down the sides and
  Thomas.

## As built

Where 2.5.0 differs from this file, `acts.md` and `game.md`, one line each.

**Thomas's acts, the rules (`bar/`)**

- The act clocks, the one-act rule, the four acts' phase machines, `goHome` and `stage` are `bar/VisitRules.kt`'s
  `Visit` (with `Act`, `Tricks` and `Drift`), not `ElfRules.kt`, which keeps his round, his poses and the moves the
  visit tells him.
- `Elf.goHome` brings him down from a side (or up from a sit or a nap) and leaves him `ready` for the sleigh; he no
  longer walks off a side by himself.
- The sleigh's way out is shifted outward from the swoop in (by `heading · max(0, heading · (lead − foot))`), so the
  team always leads it.
- A stopped sleigh keeps its stop when the ground moves (the prototype let it drift).
- A staged snowman (`holiday stage snowman`) replaces one that stands, so the stage always shows a build.
- The build takes about 17.7 s from the first ball to the end of admiring, plus his walk to it ("about 19 s" counts
  part of the walk).

**Thomas's acts, on screen (`bar/HolidayLayer.kt`, `HolidayPaint.kt`, `ActsPaint.kt`)**

- The new characters are drawn by a file of their own, `bar/ActsPaint.kt` (the reindeer, the sleigh with Santa, his
  team and their reins, Thomas riding, the snowman, the acts' puffs and clumps), which `HolidayPaint.acts` calls;
  `HolidayPaint` keeps Thomas, his new poses, his shovel and the "!".
- `holiday stage deer|santa|shovel|snowman` are the layer's stages, like 2.4's `drift`, `nap` and `midnight`, and not
  in the item's `stages` (the menu doesn't change); each switches Thomas on, and `shovel` also snow down the sides and
  Settle, and fills the whole drift rather than the nearer corner.
- A pickup paused by hiding (a full-screen app, a panel, Presenting, No animations) finishes when the layer shows
  again, the line saying "Going home" meanwhile; sending him home while a sleigh is on its way does nothing.
- Thomas's box is 36 board px a side and 70 up (2.4: 26 and 66), for the loaded shovel's scoop and the "!".
- The reins are drawn with round caps (the board's are flat).

**The ask (`items/`, `ui/`)**

- The library turns to the options for every type with an access missing now (`BarEdit.turnsToOptions`), as `acts.md`
  words it: Mirror, Focus, Brightness and Notification icons turn too, not only Holiday cheer.
- A keyboard on the library's + goes to the new row when the panel turns (the + leaves with the library).
- `afterAllow` is also applied in `HolidayItem.askAccess` (the item's sample every 5 s in the season, and the menu
  opening), so access given while the settings window is shut switches the effects on before the layer reads it.
- Unticking Thomas switches him off at once, as in 2.4: the line says "Going home" unticked while the sleigh comes;
  only a visit whose time ran out stays ticked until the sleigh has gone.
- The options' notice takes its words through three `ItemType` hooks, `explain`, `allow` and `onAllow`, so
  `ItemOptions` names no type.
- The tricks' symbols: `Sym.AVG_PACE` (the reindeer), `Sym.HANDYMAN` (the shovel), `Sym.SEVERE_COLD` (the snowman).
- `holiday stage noaccess` no longer switches the lights on: the ask shows whatever is on.
- `afterAllow` in `Setup.refresh` applies only with Holiday cheer in the layout, as in the layer's `decide`, and
  `Store.update` clears `asked` as the item leaves the layout, not at the next tick (which waits while nothing shows
  items): access given from Setup's row after the item went switches nothing on, then or when it is added again.

**Play with Thomas (`game/`)**

- `GameActivity.open` starts the window from the context it is given, with `FLAG_ACTIVITY_NEW_TASK`, not through
  `Env.launch` (whose application is the first one made, a stale one in tests).
- There is no `GameLoop` or `GameView`: the frame loop is `withInfiniteAnimationFrameNanos` in `GameScreen.kt`'s
  `GameWindow`, not a Choreographer callback; the drawing is `GamePaint.kt` on a Compose `Canvas`; `GameSession`,
  `GameKeys`, `GameEffects` and `GameModel` are in `GameActivity.kt`.
- The keys are taken at the window, in `GameActivity.dispatchKeyEvent` (press and release, before any view), and each
  acts once, on the first press: the content's root holds the focus, so the first Space out of touch mode is not spent
  on focusing the header's Start, nor one after a tap.
- Space after a round's end does nothing; Enter presses the end card's focused button.
- A key with Ctrl, Alt or Meta held is not the game's, and a held key's repeats do nothing.
- The window's widths count in text sizes above the standard one, as `windowLayout` does; the header is one row, with
  the tools' keycaps, from 1000 dp, and two rows below that.
- The job bar takes its form from its own room and its texts as measured at the text size in use
  (`game/JobBarRules.kt`), not from the window's width: names and keycaps, names, then the counts alone (the name in
  what each button says), each beside the end button's words, and at last the end button's symbol. At the standard
  text size that was (2.5.0) the counts below about 980 dp, names from there, keycaps from about 1110; from 2.5.1 a
  stacked form (the name and count under the disc) comes before the counts, from the window's least width at the
  standard text size (game.md has the widths). The measure
  counts "None here", every count a level gives and both of the end button's words, so the form stays put as a count
  goes down or the end button asks again.
- The level list's tiles say "Level N" over the level's name, not "N · name" (there is no string for that).
- The window follows the settings window's palette in light and in dark; the design shows only light.
- The plurals' arguments are positional (`%1$d`) where the strings table writes `%d`.
- "Enough are home" shows while `home >= need` and someone is still about or yet to drop, so not as the round ends.
- `GameLevelsTest` plays the prototype's scripted moves as they are: level 2 builds twice and level 4 makes two
  climbers, where the level table names one; both still win.
- The window's Compose tests are in `compose.game` (`GameScreenTest`, `GameKeysTest`), since the Compose test task
  runs only `compose.*`.

## 2.5.1: a click on Thomas

Thomas walking or standing on the ground takes a click or a tap, and does the next of three things: he **turns
around**, he **jumps**, he **gets his shovel out**, then around again. While he is busy, a click on him reaches the app
beneath. As built:

**The rules (`bar/VisitRules.kt`, `bar/ElfRules.kt`, pure; `PokeRulesTest`)**

- `Visit.pokeable`: not going home, not gone, no act on, not mid-jump, and on the ground as `Visit`'s acts mean it
  (not up a side, the ground settled, his round walking or standing, between the sides' feet). `Visit.whyNot` says
  which of those is missing, in a debug line's words.
- `Visit.poke()` does the next of `Poke.TURN`, `JUMP`, `SHOVEL` and says which (null, and nothing changes, while not
  pokeable). The order is the visit's: a new visit starts with a turn. With the shovel trick off a shovel's turn is a
  turn, and the order goes on from there.
- **Turn**: he faces the other way at once and stands for 0.25 s (`Elf.TURN_S`), then walks on from the next walk leg
  of his round, from the one he is on, whose target lies the way he now faces; at a side's foot facing it, where no
  walk leads that way, he climbs it. He doesn't turn back by himself: the leg he walks is one that way.
- **Jump**: 22 board px up and down again over 0.55 s (`Elf.JUMP_UP`, `JUMP_S`) on a half sine through `Elf.hop`, in
  the HOP pose (arms up); his round is paused meanwhile and goes on exactly where it was. No act starts mid-jump.
- **Shovel**: toward where he faces, if `stretch()` finds a deep stretch that way, the shovel act as it is (`GO`, `OUT`,
  `SCOOP`, `AWAY`); otherwise a short one where he stands: the shovel out, three scoops (`Visit.POKE_SCOOPS`), each
  flicking a clump of the act's least size and taking whatever drift is under the blade (none, often), the shovel
  away. Either way it counts as the shovel act for `shovelDue`, and his round goes on after it.

**The window (`bar/HolidayLayer.kt`, `bar/HolidayGeometry.kt`; `HolidayLayerRulesTest`, `HolidayGeometryTest`,
`PokeGestureTest`, the Compose tests' `HolidayLayerTest`)**

- A sixth window, **"BentoBar Thomas"** (`Win.THOMAS`), an app overlay through the same window context at 0.8, with
  `FLAG_NOT_FOCUSABLE` and without `FLAG_NOT_TOUCHABLE`: the only one of the layer's that takes a touch.
- **Where**: his box (`HolidayGeometry.THOMAS`) grown by 4 dp on every side (`THOMAS_MARGIN_DP`; 8 in the first
  build, trimmed after the review: his box already holds the "!" and the shovel), held inside the
  screen below the status bar (`thomasWindow`); in a jump it holds the whole jump from his feet on the ground, so it
  doesn't move for it. Moved with `updateViewLayout` only when it moved or changed size by a pixel; never added or
  removed for a frame. In 2.5.1 it moved with him in every frame; from 2.5.2 it moves in steps (below).
- **When** (`HolidayLayerRules.thomas`): up only while a click on him can do something and the layer shows: he walks
  or stands on the ground between the sides' feet (`Visit.pokeable`), or a click's turn or jump is under way
  (`Elf.tricking`). Busy (an act, sitting, napping, the ground moving, Santa on his way), at a side's foot, up a side,
  sliding down one or riding he has none, and is drawn as in 2.5.0, by the windows he overlaps (the band, mostly), so
  a click there reaches the app beneath. The first build kept the window up all the while he was on the ground, so for
  the length of an act (up to 20 s) a click there did nothing and reached nothing (the review's I1).
- **Drawn**: once his own window has drawn him (`Scene.ownShown`) he is drawn in it alone, with what the board draws in
  front of him (the ball in the making, the sleigh's team, the acts' clumps and puffs, the confetti: `HolidayPaint.front`),
  and the other windows draw what is behind him and leave his window's place out of the rest (`clipOutRect`), so the
  board's order holds and nothing is drawn twice over one point. Until it has drawn him, the windows he overlaps draw
  him as before; handed back to them (busy, or off the ground), his own stays up where it was until each window that
  has him then has drawn a frame since the hand-back (`HolidayLayerRules.lingers`, `HandBack`: each window counts its
  frames), so he never blinks out. Coming back into his own, the frame the two both draw him shows him once over
  himself.
- **A known look**: his window lies at 0.8 over the band's 0.8, and the band still draws the drift, the snow and what
  is behind him under it, so about a sixth of the drift or a snowman shows through his body where they meet (in 2.5.0
  one canvas painted him over them before the window's 0.8). Left as it is in 2.5.1 (the review's M5): the cure would
  be his window drawing everything in its place and the others leaving that place out.
- **On top**: a window added while his own is up would lie over it (Android stacks a new window over the older ones of
  its kind) and draw the drift over his boots; his own is put up again over it, and the one it was goes once the new
  one has drawn him (it is drawn every frame meanwhile). A window added while the one it was still waits to go puts
  him on top once it has gone. From 2.5.2 only while his window stands still and that window is still up (`above`).
- **Touches**: no two *untouchable* windows that are up together overlap (Android adds up one app's untouchable windows'
  opacity over a point and drops a touch through them above 0.8); his own may lie over them, since it passes no touch on.
  A click is `PokeGesture`: down and up within the touch slop and before the long-press time, a mouse's primary button
  and a finger alike; a drag, a hold, another button, a second finger or a cancel come to nothing. Every press on it is
  its own; beside it, a press goes through as before. Nothing of a click is logged.
- **The pointer** over it is the hand (`PointerIcon.TYPE_HAND`) while a click would do something, else the default.
  `importantForAccessibility` is no on every one of the layer's windows: they are decoration that moves all the time.
- **The window list**: Android lists a window that takes touches, so this one is in the accessibility window list
  (as a system window), and tells of every move it makes. `BarService.look` finds it by where the layer put it lately
  (`HolidayGeometry.thomasListed`: a listed window, no accessibility overlay, with the top edge and width of one of
  the last 16 places within 2 px, its bottom no lower than that place's; the listed box is the window's own
  touchable region in its frame) and leaves it out of the windows and facts it reads, so it is never taken for a
  panel over the snow; its events are passed over by id. A window like his that matched none of his places
  (`thomasLike`: over one of them, at most twice his window's size) is left out of what the effects judge too
  (`forEffects`: no panel, no taskbar, no home screen), and makes the look a miss; a list that has no such window yet
  is no miss, since it lags a little behind an add. Every look keeps the ids it saw. An event of a window no look has
  seen yet, coming or moving while his is up, brings a light look 150 ms later that finds his (at most every 2 s after
  a miss), and its moves don't put off a quick look already on its way; any other window's events are as in 2.5.0
  (`HolidayGeometry.thomasEvent`).
- **Debug builds**: `./bento debug holiday poke` clicks him and prints `turn`, `jump`, `shovel` or `nothing: <why>`;
  `holiday-layer` prints `thomas=[l,t][r,b]` (or `down`) and `pokeable=`.

## 2.5.2: his window in steps

On a Googlebook his window, moved in every frame, cost system_server 27 to 30% of one core while he walked (a release
build, `top`), against about 2% with him up a side, where he has no window of his own; BentoBar's own process went from
12.5% to 19.5%. Each move is a relayout, and since the window takes touches, a new accessibility window list and a
`TYPE_WINDOWS_CHANGED` to every service, BentoBar's own included. As built:

- **Where** (`HolidayGeometry.thomasWindow` with `lead`, `THOMAS_LEAD_DP`): his box and its 4 dp margin, and 32 dp more
  ahead of him as he walks; no lead while he stands, turns or jumps (a jump keeps its room above him). At the screen's
  edges the lead is cut, never his box: the window is not pushed back onto the screen for it. None of him on the screen
  is no window, whatever of the lead would be.
- **When it steps** (`HolidayLayerRules.Steps`, pure; `HolidayLayerRulesTest`): it stands still while his box and margin
  are inside it and its lead is ahead of him (or he doesn't walk), and steps to his box with the lead ahead once they
  would leave it, or as he walks the other way. At his walk (46 board px a second) that is about once a second: 8
  moves in 10 s of a walk in the rules' run at 1.5 and 3 px per dp, 9 on Robolectric's window manager (the Compose
  tests' `HolidayLayerTest.hisOwnWindowMovesInSteps`, which counts each `updateViewLayout` and each change of the
  window's place); none while he stands. A click's turn is one step as he walks off the other way (none in the turn's
  stand); a click's jump one into the jump's window, which holds all of it, and one as he walks on.
- **No jump at a step.** Android may show a window's new place and its new picture in different frames, so the window
  never draws him while it moves. A step goes `STILL` → `HANDING` → `MOVING` → `BACK` → `STILL`: handing, he is handed
  to the windows he is in (`Scene.elfInOthers`; the band comes for it if nothing else has it up), and his window draws
  him where it is until they have drawn him (`HolidayLayerRules.handed`, `HandBack`), then nothing; once it has drawn
  nothing it is moved, once; once it has drawn a frame where it is now it draws him again, and once it has drawn him
  the others leave him out. In each frame one or the other draws him (`aStepNeverShowsHimDisplacedNorLosesHim`; 2.5.3 makes it exactly one, below). A
  step takes four frames, 133 ms at 30 a second. What the board draws in front of him is drawn by the others too while
  his window draws nothing.
- **A click** is taken all along: the window is where it is, and the poke is the visit's (`HolidayLayer.poke`), wherever
  he is in it. The lead takes clicks too: a click up to 32 dp ahead of him, and in the margin, pokes him and does not
  reach the app beneath.
- **On top**: the band that comes for a step and goes after it lies over his window meanwhile; it draws him too then,
  so nothing is amiss, and his window is put up again over a window added after it only once it stands still and that
  window is still up (`above`), not for each step.
- **Debug builds**: `holiday-layer` adds `step=` (`still`, `handing`, `moving`, `back`, or `none` without a window) and
  `moves=`, the window's moves since the layer started.

## 2.5.3: a hand-over in one frame

What the owner saw on a Googlebook with 2.5.2: "Thomas jumps a little when I click on him or in front of him". A
recording of the emulator's screen at 60 frames a second, his outline measured in each frame, showed why: at every step
of his window (about once a second while he walks, and at each click) he was drawn twice for 2 or 3 frames, twice a
step: handing, the band and his own window both drew him until the band had; back, both until his own had. Each window
is at 0.8, so he went darker, and the two copies came from different frames, a 2 to 3 px ghost (his hat's pompom
twice). 2.5.1's hand-overs did the same (his window lingering after he left it for the shovel or a climb, and put up
anew). The windows' frames reach the screen on their own, and the overlap was there so that no frame was blank. As
built:

- **One frame of every window** (`FrameSync`, in `HolidayLayer.kt`): Android's `SurfaceSyncGroup` (API 34, the minSdk).
  Each window that is up is added with its `rootSurfaceControl` and a runnable that has it draw again, after the step's
  rules have said who draws him; `markSyncReady` then applies their next frames in one transaction, with no overlap and
  no gap. An empty `SurfaceControl.Transaction` added to the group with a listener for its commit says when that frame
  is on the screen; there is no other callback. A window's own next frame is heard of the same way, by such a
  transaction handed to `applyTransactionOnDraw` just before the frame is drawn (`FrameSync.next`).
- **Only to a window that has shown a frame of its own** (`Pane.shown`, from its first frame and from its first after a
  move): a new window's first frame is shown by the window manager, not by the group. So a window that comes for a
  hand-over is up without him first: the band on bare ground for a step, his own window put up anew (also when a window
  added over it puts it up again on top: `Steps.stack`, a step whose move is a new window). Every window in a swap must
  have shown one: their first frames come in any order (the band and his window coming up together as the layer is shown
  again, a side's window he rises into in a jump near its foot, one he steps into in the very frame of a swap), so a
  swap is asked for only once his window and each of the others he is in have shown a frame (`Facts.ownShown`,
  `Facts.othersShown`), and one the layer still can't make is asked for again in a later frame (`Steps.notYet`).
- **Put up again on top** only for a window that lies over his (`HolidayLayerRules.covered`): the lights under the bar
  or a side far from him leave it be, as a new window of his is a step and a new window list for every accessibility
  service. The window it was stays meanwhile, drawing nothing, and takes a click on him until the new one has him
  (`oldThomas`: Android passes a touch to a window only once it has shown a frame, so a click there would reach the app
  beneath); it goes at `STILL`.
- **A step** (`HolidayLayerRules.Steps`, pure; `Hold` says who draws him, `Swap` asks the layer for a swap, `committed`
  tells the rules its frame is on the screen): once the windows he'll be in are up and have shown a frame
  (`Facts.othersShown`, `HolidayLayerRules.ready`), they take him and his window lets go, in one frame (`HANDING`); once
  that is committed his window, empty, is moved (`updateViewLayout`; nothing shows); once it has shown a frame at its new
  place (`MOVING`, `Facts.ownShown`) it takes him back, in one frame with them (`BACK`); once that is committed it stands
  (`STILL`), and a band that came only for the step may go. Leaving his window (busy, up a side, riding) is the same swap
  to the others, then the window goes (`LEAVING`); coming back it is put up empty, shows a frame, and takes him in a
  swap. The layer carries out what the rules say in the same frame (`HolidayLayer.swap`), and a commit runs the next
  frame's rules at once.
- **Never lost, never stuck**: where a window can't be added to the group (`add` returns false), or a window's frame, a
  swap or its commit isn't had within `Steps.WAIT_MS` (0.5 s) of the hand-over's start, it is 2.5.2's overlap
  (`Hold.BOTH`): both draw him until the one taking him has drawn a frame since, then the other lets go. A commit heard
  only after that counts for nothing.
- **Tests**: `HolidayLayerRulesTest` runs the rules on a model of the screen with each of the layer's windows on its own,
  whose frames show one to three frames late, each window's in order, and a synced frame once the earlier ones of each
  window in it have (`onAScreenThatShowsEachWindowLateHeIsInExactlyOneWindowInEveryFrame`, from 16 random starts and
  with the others always later than his window and the other way round: exactly one of his window and the others shows
  him in every frame, at 1.5 and 3 px per dp, his window never moves with him in it, no fallback, two synced hand-overs
  a step at least; `hisWindowAndTheBandComingUpTogetherHandHimOverOnceBothHaveShown`,
  `aJumpIntoASidesWindowWaitsForItsFirstFrame`, `aSwapTheLayerCantMakeYetIsAskedAgainAndOnlyLateTheOverlap`,
  `onlyAWindowOverHisPutsHisUpAgain`); with
  the swap refused, never committed or nothing heard, he is in one window at least in every frame and nothing waits
  (`withoutASwapInOneFrameHeIsNeverLostAndNothingWaitsForEver`). Robolectric draws the windows but commits nothing, so
  the Compose tests' `HolidayLayerTest` gives the layer a `FrameSync` that counts a frame as on the screen once its
  window has drawn it: the steps, the click and the window on top run as on a device, every swap of a walk on bare
  ground is of his window and the band, and none falls back; with Android's own sync there (`withAndroidsOwnSyncHereEachHandOverIsTheOverlapAndNothingWaits`)
  every hand-over is the overlap, two a step, and nothing waits. With first frames shown 150 ms late, the window his own
  was takes a click until the new one on top has him (`putUpAgainOnTopTheOneItWasTakesAClickUntilTheNewOneHasHim`); a
  window's frame listener lives for one frame, also when asked for before the window was attached
  (`aWindowsFrameListenerGoesAfterItsFrame`). That Android's group and its commit listener do what is
  said above is the device's to show (docs/RELEASING.md: a recording, and `synced=` and `fallbacks=`).
- **A turn's stand that a jump cut short** (`Elf.tricking`) kept his window up through the shovel a third quick click
  brought, since an act doesn't run his round; it counts only while no act is on
  (`thomasHasHisOwnWindowExactlyWhileAClickCanAct`).
- **Unchanged**: the window steps about once a second while he walks and never while he stands, a click is taken
  throughout, and a step costs the system one move. **Debug builds**: `holiday-layer` adds `synced=` and `fallbacks=`,
  and `step=` can say `leaving`.
