# BentoBar 2.5: Thomas's new acts, and the access up front, in numbers

Part of BentoBar 2.5 (`docs/design/2.5/thomas.md`). The design board's scene ("8 · Thomas's new tricks") plays these
acts number for number, and its `Component` is the reference state machine (every number a named constant, each act a
phase machine stepped by time), to be ported the way 2.4's Thomas was ported to `bar/ElfRules.kt`. The mocks of the
ask are its artboard 9. Decided on top of the design: Santa does not bring Thomas (he walks in as in 2.4); Play with
Thomas is in the menu all season; the menu's ask keeps the device's colours; the tricks use symbols the app has.

## Units and frame

| What | Rule |
| --- | --- |
| Lengths | Board px at 1.5 px per dp. A port multiplies every length and speed by `density / 1.5`, as `ElfRules` does. dp values are given in brackets. |
| Speeds | px/s on the board. |
| Times | Seconds of Thomas's own time (`e.t`). It stands still while the effects are paused. |
| Frame | x from the screen's left; y from the status bar's lower edge down. |
| Ground (`gy`) | The taskbar's top edge, or the screen's bottom without a taskbar (the `navigationBars` inset, as 2.4). One eased ground for everyone, at 2.4's DROP 260 px/s and HOP 180 px/s. |
| `lift` | Thomas's feet above the ground. On a side he keeps his absolute y while the ground moves (`lift += move`), as 2.4. |
| Windows | Unchanged from 2.4: two sides, the band and the lights strip. The sides are `min(17 % W, 300 dp)` wide, from the top down to the band. The band is 56 dp (84 px) above the ground. |

**Nothing new crosses the middle of the screen except inside the band.** The sleigh's path is the only thing that enters the middle from above, and it does so only within 9 px of the ground: on the prototype it is 5.9 px at 1280 wide, 9.0 at 1920 and 6.2 at 960. So the tallest thing on it (Santa's hat, 58 px over the runners) stays under the band's top edge.

Every character is drawn by each window it overlaps, as Thomas is in 2.4. A window is up only while something is drawn in it (`HolidayLayerRules.up`).

Frame rates follow 2.4 (30, 8 or 2 frames a second):

- 30 while anything moves: Thomas, the reindeer, the sleigh, a rolling ball, the shovel or the clumps.
- A standing snowman alone counts like the drift, which melts at 2 frames a second.

## Sharing the stage

These rules hold for every act.

**One act at a time.** `m.act` is `null` or one of `deer`, `shovel`, `snowman` or `santa`.

**When an act may start:**

- He must be on the ground: lift 0, the round's leg is a walk or a stand, the ground is settled (not easing), and `EDGE ≤ x ≤ W − EDGE`, so not while he walks in.
- The reindeer may also start while he waves from a side (the wall variant).
- **Never** during a climb, a slide, a sit or a nap, and never once Santa is on his way (`leaving`).

**Afterwards** the round goes on with the leg that was interrupted. A walk walks on to its target. The wall variant goes on waving, then slides as usual.

**Santa ends any act kindly:**

- A reindeer turns and leaves by its nearer edge.
- The shovel goes back in his pocket at once.
- A snowman in the making stays as built. A first ball of 4 px radius or more becomes the base. A second ball is left lying beside the base, and melts with it.
- A Thomas up a side slides down first. A Thomas sitting or napping stands up for 0.5 s.

**The clocks** run on his own time and are set by `arrive()` at the start of each visit:

| Act | When |
| --- | --- |
| Reindeer | Every 240–420 s; the first also 240–420 s in. |
| Snowman | First at 180–360 s; then 480–720 s after the last one started, and only while none stands. |
| Shovel | Not before 60 s; 240 s after the last; then with chance 0.4 as a walk starts over a deep stretch. |

**When the ground moves** (the taskbar hides or shows):

- Everyone on the ground drops or rises with the one eased ground: Thomas, the reindeer, the sleigh and the snowman. The snowman goes down whole.
- The drift falls away in puffs, as 2.4. A shovel act therefore ends at once: its stretch is gone.
- Thomas on a side holds on where he is. A climb goes on to the same height from the top.
- Thomas shows his slide pose while the ground is still moving (2.4).

**When the effects pause** (an app full screen, a panel open, Presenting or No animations):

- Nothing is drawn and nothing steps (2.4's `inSlices` and the layer's hiding). Everything comes back as it was: a chase mid-run, a sleigh mid-swoop, a half-built snowman.
- The act clocks don't move meanwhile, so no act fires the moment the effects come back.
- A snowman melts only while it is drawn.

**When a visit ends:**

- **Thomas unticked, or his time up:** the end goes to Santa when the layer shows and the access is given.
- **Otherwise:** Thomas is let go at once and nobody sees it, exactly as 2.4's `sendHome`.
- **During the pickup:** the Thomas line's detail says "Going home", and the switch stays on until the sleigh has gone (2.4's `elfLeft`).
- **Ticked again during the pickup:** the pickup finishes first. Then he walks in from the left as in 2.4.

## 1 · Reindeer drops by

- **Option:** `deer`, default on.
- **Menu:** "Reindeer drops by", under Thomas.
- **Natural start:** the clock is due, and he is walking toward the nearer side within `min(0.25 W, 450 px [300 dp])` of it. The reindeer then comes from the far side, behind him, and the chase is short.
- **Wall variant:** the clock is due and he is waving from a side. He clings; it waits below and leaves.
- **Debug hook:** `holiday stage deer` starts it at the next ground or wave moment.

### Thomas: `notice → run → climb → cling → down`

| Phase | What happens | Ends |
| --- | --- | --- |
| notice | Surprised pose facing the reindeer (or cling if he is up a side): arms 2.5 / −2.3 rad, legs ±0.28, a startle hop of 3.5 px over 0.3 s. A "!" bubble over his head. | After 0.7 s (`NOTICE_S`). |
| run | 92 px/s [61 dp/s], twice his walk, to 13 px from the nearer side. Legs ±0.95 rad, arms ±1.0, bob 2 px, lean 0.16 rad forward. The stride's phase goes at 16 rad/s. | At the side. |
| climb | 70 px/s [47 dp/s], phase 15 rad/s. | When his feet are at `min(0.45 H from the top, ground − 80 px)`. Already higher: straight to cling. |
| cling | Legs (1.05, 0.7), arms (π−0.8, π+0.5), head tilted back 0.22 rad. | When the reindeer is leaving and is 0.35 W from his side. |
| down | Slides at 150 px/s. | On the ground. The act is done and his leg resumes. |

In the wall variant the act ends at cling's end. He goes on waving, then slides.

**The "!" bubble:**

- A white disc of r 6.4 px [4.3 dp] at (x + 2·facing, y − 60 px), outlined `#16302D` 1 px, with a small tail toward him.
- The mark is `#D23A44`: a stroke 2.1 px wide from −3.6 to 0.8, and a dot of r 1.15 at +3.3.
- It pops in over 0.3 s (scale 0 → 1.25 → 1).
- Its top, 66 px above his feet, is inside the band.

### The reindeer: `come → wait → leave`

| Phase | What happens |
| --- | --- |
| come | From 50 px outside the far edge, at `max(140 px/s [93 dp/s], W / 6 s)`. While Thomas is within its reach (lift < 80 px [53 dp]), it stays 90 px [60 dp] behind him plus its 24 px nose. It stops with its nose 6 px [4 dp] from his side's edge. |
| wait | 4.4 s in all: look up 0.6 s (head −0.6 rad, eased) · paw 0.55 s twice (a front hoof scrapes, and 4 snow puffs if the drift there is over 1 px) · a puff of breath 1.1 s (3 puffs from the muzzle, r 1.3 → 3.9, rising and fading) · stare up 0.9 s · shake its head 0.7 s (±0.28 rad at 26 rad/s, damping, and its head comes down 70 %). |
| leave | It turns and canters off the far edge at the same speed. It is gone 50 px past it. |

On 1280 px the whole chase takes about 15 s.

### Drawing (px; hooves at 0,0, facing right)

About 40 long [27 dp] and 44 tall to the antlers [29 dp].

| Part | Shape | Colour |
| --- | --- | --- |
| Body | Ellipse at (0, −17.5), 13.5 × 6.8 | Coat `#8A5A3B` |
| Belly | (1, −13.4), 8.6 × 2.2 | `#E6C9A3` |
| Tail | (−13.6, −21.2) | `#E6C9A3` |
| Legs | 13 long from y −13, 2.5 wide over a 4.1 outline, at x 10 and −8 (near, coat) and 8 and −10 (far) | Far legs `#6E4530` |
| Hooves | Ellipses | `#3B2B1C` |
| Neck and head | The neck turns at (9, −20). Head (8, −10.6) 5.6 × 4 rot 0.32 | Coat |
| Muzzle | (12.2, −8.4) | `#E6C9A3` |
| Nose | (14.6, −8.9) r 1.2 | `#2A1E1A`. A dark nose, deliberately not a red one. |
| Eye | (8.6, −11.9) r 0.85 | `#16302D` |
| Collar | Across the neck, with a bell r 1.5 | `#D23A44`, bell `#E8B64A` |
| Antlers | Four tines each, to y ≈ −44 | Near `#C9A06A`, far `#A8834F` |
| Harness band (the sleigh team only) | 3.4 × 13.6 at x 1.6 | `#D23A44`, gold dot |

- **Gaits:** trot ±0.5 rad, bob 1.2 px, phase `speed × 0.085` per second. Fly: front legs forward (1.25 / 1.0), hind legs back (−1.05 / −0.85).

## 2 · Santa takes him home

Every end of a visit, as above. About 6 to 9 seconds.

### The sleigh: `in → stopped → out → gone`

- **Sides:** it comes down the side farther from Thomas (`from`) and leaves up the other one. `d = −from` is its heading.
- **The stop:** `sx = clamp(thomas.x − d·SEAT, …)`, so the whole team is on screen:
  - heading right: `[TEAM_BACK + 4, W − TEAM_FRONT − 4]` = [34, W − 128];
  - heading left: mirrored.
  - If he cannot be met where he stands (near an edge), he walks to the seat.
- **in:**
  - The path is a cubic swoop down the side, then a straight line along the band to `sx`. In side widths from the edge and px of height, the swoop's points are:
    - P0 = (−0.5 side, 60 px above the top);
    - P1 = (0.3 side, 0.25 of the ground's height);
    - P2 = (0.15 side, ground − 3);
    - P3 = (1.15 side, ground − 3).
  - Top speed is `max(300 px/s [200 dp/s], W / 3.2 s)`. Within 110 px of the stop it slows as `top·√(left / 110)`, never under 14 px/s.
  - It is rebuilt each frame from the eased ground, so a ground move mid-swoop is followed.
- **stopped:** until Thomas is in and the goodbye is over.
- **out:**
  - From `sx` along the band to the other side, up its swoop (mirrored and reversed), and out above the top.
  - It speeds up to `max(420 px/s [280 dp/s], W / 2.6 s)` over 0.9 s.
  - It is gone 30 px past the swoop's end, out of sight.
- **The team on the path:**
  - The sleigh's middle is at `s`, the near reindeer at `s + 54`, the lead at `s + 100` (px).
  - Each is tilted to the path's tangent, never past 0.5 rad.
  - The reindeer fly above the band, gallop on it at 9 rad/s, and stand when stopped. The runners are 3 px above the ground.
  - Reins are `#3B2B1C`, 0.9 px, sagging 3 px: from the sleigh's dash (23, −13) to the near reindeer's harness, and from it to the lead.
- **Timing at 1280 px:** in about 3.4 s, hop 0.55 s, goodbye 1.5 s, out about 2.2 s, so 7.6 s. Add up to 1.6 s if he slides down a side first.

### Thomas: `(down | up | ready) → hop → bye → off`

| Phase | What happens |
| --- | --- |
| down | If he is up a side, he slides at 150 px/s. |
| up | If sitting or napping, he stands for 0.5 s. |
| ready | Walks (46 px/s) to the seat point `sx + d·SEAT` (SEAT 9 px [6 dp]). Waits facing the coming sleigh, looking up 0.22 rad. |
| hop | Once the sleigh has stopped and he is at the seat: 0.55 s. Lift eases to SEAT_UP 13 px [9 dp], plus an arc of 20 px [13 dp] (sine). Legs (0.95, 1.3), arms up (π−0.55, π+0.65). Then he is drawn by the sleigh, in his sit pose at (SEAT, −10) of its frame, behind its side. |
| bye | 1.5 s. Santa waves his front arm (π−0.75 ± 0.35 rad at 10 rad/s, 10 px long) and Thomas waves too. |
| off | When the sleigh is gone, the visit is over (`elfLeft`). |

### Drawing (px; runners' middle at 0,0, facing right)

The sleigh with Santa is 57 long [38 dp] and 57 tall to his hat [38 dp]. The whole team is 154 px [103 dp].

| Part | Shape | Colour |
| --- | --- | --- |
| Body | Path `M-27,-6 L17,-6 Q24.5,-6 24.5,-12 Q24.5,-17.5 19,-17.5 L6,-17.5 Q0,-17.5 -4,-21 L-17,-31 Q-24,-35.5 -27.5,-28.5 Q-29.5,-20 -27,-6 Z` | `#A8232D` |
| Trim | A line at y −10 and a curl, 1.5 px | Gold `#E8B64A` |
| Runner | `M-26,0 L22,0 Q30.5,0 30.5,-6.5 Q30.5,-11.5 25.5,-11` with two struts, 2.2 px over a 3.9 px outline | Gold |
| Santa: suit | From (−20.5, −37) to (−5.5, −18), with a fur stripe | `#D23A44`, fur white |
| Santa: belt | | `#2B2522`, gold buckle |
| Santa: head | (−12.5, −42.5) r 6.3 | `#F1C7A1` |
| Santa: beard and moustache | | `#F4F6F8` |
| Santa: nose | r 1.3 | `#E8A08C` |
| Santa: hat | Tip at (−28, −50), fur pompom r 2.3 | `#D23A44` |
| Santa: arms | 3 px over a 4.6 px outline | Suit colour, gloves `#F4F6F8` |
| Sack | Behind him | `#9A7650` |
| Gift | | `#0B6660`, gold ribbon |

## 3 · Shovels the drift

- **Option:** `shovel`, default on.
- **Menu:** "Shovels the drift", under Thomas.
- **Needs** a drift, so Snow down the sides with Settle on the taskbar on.

**Start:** as a walk leg starts, if its clock is due, with chance 0.4, when there is a stretch along the walk:

- It runs from the first column deeper than 6 px [4 dp] (`SHOVEL_DEEP`) to where the drift is under 1 px, reaches a snowman, or has run a third of the width.
- It must be at least 36 px [24 dp] long.
- At the foot of a side it runs on to the edge.
- Snow falls only down the sides, so in practice it is the outer sixth by one side.
- The debug hook `holiday stage shovel` fills the nearer corner's drift if needed and starts at the next walk.

### `go → out → scoop × n → away`

| Phase | What happens |
| --- | --- |
| go | Walks (46 px/s) to 20 px (BLADE[0]) behind the stretch's start, kept within `[EDGE, W − EDGE]`, facing along it. |
| out | 0.5 s. The shovel grows in his front hand (scale 0 → 1). |
| scoop | 0.9 s each; see the next table. |
| away | 0.4 s. The shovel shrinks away. The walk goes on, and the clock is set to `e.t + 240`. |

One scoop:

| p | What happens |
| --- | --- |
| 0–0.35 | Push: he steps 16 px [11 dp], eased. The blade's tip skims the ground 20 to 26 px ahead of his feet. |
| 0.38 | Each drift column between 20 and 16 + 26 px ahead keeps 15 %. The snow it took rides on the blade as a ball of r = `min(4.4, 1.8 + 0.3·√load)`. |
| 0.35–0.55 | Lift. |
| 0.72 | The flick. The scoop leaves the blade backward over his shoulder: vx −facing·(40–70) px/s, vy −(55–80) px/s, gravity 300 px/s². After 0.32 s it falls apart into 6 puffs of r 0.8–2.1, which fall at 160 px/s² and fade over about 0.6 s. |
| 0.8–1 | Back. |

Scooping ends when the blade's tip passes the stretch's end, or when the next step would take him within EDGE (13 px) of a side.

**Pose keyframes** (`shovelPose`, eased between them):

| p | Front arm (rad) | Handle θ (rad) | Lean (rad) |
| --- | --- | --- | --- |
| 0 | 1.0 | 0.9 | 0.10 |
| 0.35 | 1.1 | 0.95 | 0.12 |
| 0.55 | 1.6 | 1.35 | 0.06 |
| 0.8 | 2.9 | 3.55 | 0 |
| 1 | 1.0 | 0.9 | 0.10 |

- The hand is at the front arm's end: `(3.2 + 9 sin a, −19.5 + 9 cos a)`.
- The blade's tip is 19 px along the handle. The grip is 8 px back, and the back arm reaches for it.

**The shovel:**

- Handle `#A0703F`, 1.6 px over `#16302D` 3.1 px. The crossbar grip is `#16302D`, 2 px.
- Blade `#C8323C`, 5.5 px long and 6.4–7.2 px wide, outlined 0.9 px.

## 4 · Builds a snowman

- **Option:** `snowman`, default on.
- **Menu:** "Builds a snowman", under Thomas.
- **Start:** the clock is due, no snowman stands, and he is on the ground.
- **Spot:** 0.11 W from the side nearer to him. That is never in the taskbar's middle third, and clear of the nap spot at 0.2 W. `d` points toward the middle. He faces −d while he works.

### `go → make → roll1 → back → make2 → roll2 → lift → pack → place → dress → step → admire`

| Phase | Time | What happens |
| --- | --- | --- |
| go | walk | To `spot + d·141`. |
| make | 0.6 s | A ball grows 0 → 3 px at his feet. Pack pose: lean 0.12, hands at it. |
| roll1 | 130 px at 34 px/s [23 dp/s] | He pushes it toward the side. Its radius grows 3 → 12 px [8 dp], and it turns as it rolls. Each drift column it first rolls over keeps 40 %, which is the snow it takes up. |
| back | walk | To the second ball's start, `spot + d·(21.5 + 80) + d·11`. |
| make2 | 0.6 s | |
| roll2 | 80 px | Radius 3 → 8.5 px [5.7 dp]. |
| lift | 1.2 s | First half: it rises to 34.5 px, over his head; his arms reach for its underside. Second half: it moves onto the base and settles into its seat. He steps along with it. |
| pack | 0.8 s | A head grows 0 → 6 px [4 dp] in his hands. |
| place | 0.7 s | A hop of 9 px, and it goes on top. |
| dress | 0.4 s each | Eyes, nose, mouth, buttons, arms, then a scarf (55 %) or a hat (0.6 s). Each appears halfway through its time. He hops 6 px for the ones above 34 px. |
| step | 36 px at 30 px/s | He backs off, facing it. |
| admire | 1.8 s | A standing wave. |

About 19 s in all. With the hat it stands 56 px tall [37 dp], inside the band.

### Melting

It melts over 1200 s, but only while it is drawn and either Thomas has gone home or no snow falls. So a snowman stands for as long as Thomas visits in falling snow. It never keeps a window up for longer than the visit plus 20 minutes.

At melt `m`:

- the radii shrink by `1 − 0.5m`, the heights by `1 − 0.32m`, and the widths grow by `1 + 0.14m`;
- the upper balls lean toward the middle by `0.3m` of their height;
- the eyes and mouth slide down 1.4 and 1.2 px·m, and the nose droops 3.5 px·m;
- the arms droop 0.55 rad·m, and the hat tilts 0.12 + 0.45m rad;
- at m = 1 it is gone.

### Drawing

| Part | Colour |
| --- | --- |
| Snow | `#F8FBFD`, rim `rgba(70,100,130,0.6)`, a shade arc `rgba(120,150,180,0.28)` |
| Coal | `#16302D` |
| Carrot | `#EE8A2E`, pointing toward the middle |
| Twigs | `#6B4A2E`, 1.4 px |
| Scarf | `#D23A44` with white stripes |
| Hat | `#22292B` with a red band |

## Thomas's new poses (`rig`)

These sit beside 2.4's walk, stand, climb, wave, slide, sit and nap. Angles are in rad from straight down, + forward.

| Pose | Legs | Arms | Other |
| --- | --- | --- | --- |
| run | ±0.95 | ±1.0 | bob 2, lean 0.16 |
| surprised | ±0.28 | 2.5, −2.3 | |
| cling | 1.05, 0.7 | π−0.8, π+0.5 | head 0.22 |
| hop | 0.95, 1.3 | π−0.55, π+0.65 | |
| ride | sit | sit, or a wave | |
| cheer (standing wave) | 0.1, −0.1 | wave, −0.15 | |
| push | ±0.4 | reach for a point | lean 0.2 |
| pack | 0.25, −0.05 | reach for a point | lean 0.12 |
| lift | ±0.25 | reach for a point | |
| reach | 0.12, −0.12 | front arm reaches | |
| shovel | from the keyframes | from the keyframes | |

Arms that reach aim from the shoulders (±3.2, −19.5) at a point given in his own frame (`aimAt`).

## Strings (US English, sentence case; `strings_holiday.xml`)

| Name | Text |
| --- | --- |
| `holiday_deer` | Reindeer drops by |
| `holiday_deer_help` | Now and then; Thomas hides up a side until it trots off |
| `holiday_shovel` | Shovels the drift |
| `holiday_shovel_help` | He clears a stretch where the snow is deep |
| `holiday_snowman` | Builds a snowman |
| `holiday_snowman_help` | Now and then; it melts after he goes home |
| `holiday_play` | Play with Thomas |
| `holiday_elf_going` | Going home (the Thomas line's detail while Santa is on his way) |
| `holiday_ask` | Snow down the sides, Thomas the elf, string lights and confetti draw over the edges of other apps, so Android asks you to allow that once. |
| `common_allow` | Allow (exists) |

- The help texts go on the options' SwitchRows (`help`). The menu lines have none.
- The British files need no copy: none of these spells differently.

## The ask up front (`Ask.dc.html`)

**(a) Options.**

- `HolidayItem.wantsNow(item, OVERLAY)` is true whenever the item is in the layout in the season, not only once an effect is on. So `ItemOptions`' existing NoticeLine shows whenever the access is missing:
  - `stacked = true`;
  - the text is `holiday_ask`, not `access_overlay_explain`;
  - the button is `common_allow`, of kind WARN.
- When the library's + adds a type whose `needs` has an access that is missing now, the panel turns to the new item's options (`BarEdit`), instead of staying on the library with "Added".

**(b) Menu.** `HolidayMenu` leads with the same note and Allow whenever `!allowed`; `wantsOverlay` no longer gates it. In the popup it keeps the device's colours (`MenuNote` and `MenuEntry`, as 2.4), not the settings window's amber.

**(c) Switch-on.** Allow from either place sets a flag on the install: `HolidayChoices.asked`. It is the device's, and is never in a layout.

- One pure rule (`HolidayRules.afterAllow(state, granted)`), applied wherever the access is read again (the settings window's `SetupState` and the layer's `decide`): when the access is found given while `asked` is set and every effect is off, it sets `sides = true` and `elf = true`, once, and clears `asked`. "Every effect" means `barSnow`, `sides`, `elf` and `lights`; confetti is ignored because it is on by default.
- If anything was on already, only `asked` is cleared.
- `asked` is cleared too if the item leaves the layout.

**The new lines.**

- **Menu:** the three tricks are indented by `UNDER` (28 dp) under Thomas, and shown while he is on.
- **Options:** the same three switches are indented under "Thomas visits for", always shown, and on by default.
- **Play with Thomas:** one menu line, last before the note, throughout the season whether Thomas is on or not (`Sym.SPORTS_ESPORTS`, string `holiday_play`); the game is `docs/design/2.5/game.md`.
- **Symbols for the three tricks:** existing ones in `util/Sym.kt` only (no new glyphs): the nearest fit for each, chosen when building.

