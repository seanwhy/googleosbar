# Changelog

## 2.5.3 (2026-12-14)

- **Thomas no longer flickers when his window steps after him or when you click him** (docs/design/2.5/thomas.md,
  "2.5.3: a hand-over in one frame"). Each window's frames reach the screen on their own, so a hand-over of Thomas
  between his own window and the ones he is in overlapped them for safety, and for two or three frames at each step of
  his window (about once a second as he walks), and at each click, both drew him: at 0.8 each he went darker, with a
  2 to 3 px ghost from two different frames. Now he changes hands in one frame of every window that is up, applied
  together with Android's `SurfaceSyncGroup` (API 34, the minSdk; `FrameSync`), and only to a window that has shown a
  frame of its own, since a new window's first frame is the window manager's to show: a window that comes for a step
  (the band on bare ground) is up without him first, and his own window put up anew is up empty first. A step: the
  others take him in one frame; once that is on the screen his window, empty, is moved; once it has shown a frame there
  it takes him back in one frame with them; once that is on the screen a band that came for the step may go. Leaving
  his window (busy, up a side, riding) is such a swap, then the window goes; a window added over his puts his up again
  on top in a step of its own. Where a frame can't be had together (a window Android won't add, a frame or a commit
  not heard of within 0.5 s) it is 2.5.2's overlap, so he is never lost and nothing waits for ever. The pure part is
  `HolidayLayerRules.Steps` (`hold`, `swap`, `committed`), and `HolidayLayerRulesTest` runs it on a screen that shows
  each window's frames one to three frames late: exactly one window shows him in every frame. A swap waits until his
  window and every window he is in have shown a frame, whichever first frame comes first (the band and his window coming
  up together, a side's window he rises into in a jump near its foot), and one the layer can't make yet is asked for
  again (`Steps.notYet`), so neither falls back to the overlap. Put up again on top, the window his own was stays and
  takes a click until the new one has him (Android passes a touch to a window only once it has shown a frame), and only
  a window that lies over his puts it up again (`HolidayLayerRules.covered`: not the lights, nor a side far from him;
  each time is a new window list for every accessibility service). A window's frame listener lives for one frame, also
  when asked for before the window was attached. `./bento debug holiday-layer` adds `synced=` and `fallbacks=`. A turn's stand that a jump cut short no longer keeps his window up
  through the shovel a third quick click brings. Nothing else changes for a person.

## 2.5.2 (2026-12-13)

- **Thomas's window moves in steps: far less work for the system while he walks** (docs/design/2.5/thomas.md, "2.5.2:
  his window in steps"). In 2.5.1 "BentoBar Thomas" was moved with him in every frame, and each move is a relayout and,
  since the window takes touches, a new window list for every accessibility service: on a Googlebook system_server
  took about 28% of a core while he walked, against 2% with him up a side. Now the window is his box, its 4 dp margin
  and 32 dp more ahead of him as he walks (`HolidayGeometry.THOMAS_LEAD_DP`, cut at the screen's edges, never his box);
  it stands still while his box and margin are inside it and steps only when they would leave it, or as he walks the
  other way (`HolidayLayerRules.Steps`): about once a second while he walks (8 moves in 10 s of a walk in the rules'
  run, 9 on Robolectric's window manager), none while he stands. At a step he is handed to the windows he is in; his
  own draws nothing of him before it is moved and until it has drawn a frame where it is now, and then he is handed
  back, so he is never drawn where the window was. The window still takes a click throughout. A window added during
  a step puts his own up again only once it stands still and that window is still up, so the band that comes for a
  step and goes does not. `./bento debug holiday-layer` gives `step=` and `moves=`. Nothing else changes for a person.

## 2.5.1 (2026-12-13)

- **Thomas takes a click** (docs/design/2.5/thomas.md, "2.5.1: a click on Thomas"): while he walks or stands on the
  ground, a click or a tap on him makes him turn around, jump or get his shovel out, in turn (`Visit.poke`, `Poke`;
  `Visit.pokeable` says when a click does something: not up a side, mid-jump, during an act or going home). A sixth
  effects window, "BentoBar Thomas", Thomas's box grown by 4 dp and moved with him, is the one that takes touches, and
  it is up only while a click on him can do something (`pokeable`, or a click's turn or jump under way): busy, he is
  drawn by the band as in 2.5.0, and a click there reaches the app beneath. The rule the layer holds is now that no two
  untouchable windows overlap. The pointer is a hand over him while a click would do something. Android lists the
  window, since it takes touches: `BarService.look` leaves it out by where the layer put it, and a look for it runs
  only for a window no look has seen yet (`HolidayGeometry.thomasListed`, `thomasEvent`, `forEffects`).
  `./bento debug holiday poke` pokes as a click would.
- **The game is hidden** (docs/design/2.5/game.md): Holiday cheer's menu line and the button in its options are gone,
  and no text the app shows names it (`GameHiddenTest`). `game/`, its tests, `strings_game.xml` and the activity (not
  exported) stay as they were, and `holiday_play` is kept, unused, for when it comes back. A debug build's
  `./bento debug holiday game` opens it. About › Privacy's Holiday cheer paragraph (`holiday_privacy`) and the README
  drop the game and say that only Thomas takes a click or a tap.
- **An Undo keeps the Allow.** `Undo.Kept.asked` is `HolidayChoices.asked` from before the change, and `Undo.undo`
  sets it again when its step brings Holiday cheer back into the layout (the options' Undo, Ctrl+Z, a removed area's
  Undo), so an Allow pressed before the removal still switches snow down the sides and Thomas on once the access is
  given. A removal that is not undone still forgets it (`Store.update`), and so does an Undo that takes the item out.
- **The game's job bar** (hidden with the game): `JobBarRules` gets `JobForm.STACKED`, the name and the count under the
  disc, between the named row and the counts alone, measured as the others are; the end button's words give way
  before the names do (`BARE_SIDE`, `BARE`), and the counts alone show only where not even the stacked names fit
  beside its symbol. At 1x the names show from 640 dp (up to 2.5.0 the counts alone below about 980); `GameScreenTest`
  holds the form at 640, 760 and 900 dp at 1x and at 2x, with nothing cut.

## 2.5.0 (2026-12-12)

- **Thomas's acts** (docs/design/2.5/acts.md): a reindeer that chases him up a side, shovelling the drift, a snowman
  and Santa's sleigh, pure and unit-tested. `bar/VisitRules.kt`'s `Visit` owns the stage: one act at a time, only on
  the ground away from the edges (the reindeer also while he waves from a side), the act clocks on his own time (so
  nothing fires as the effects come back), the four acts' phase machines, `goHome` (Santa comes, and ends any act
  kindly) and `stage`. The characters are `bar/ReindeerRules.kt`, `SleighRules.kt` (its swoop down one side, along the
  band and up the other, its tallest point under the band's top) and `SnowmanRules.kt` (the build, and the melt over 20
  minutes while drawn and Thomas is gone or no snow falls); `ElfRules` gains the acts' poses, and his `goHome` waits
  for the sleigh; `SnowField.take` gives up the snow a shovel or a rolling ball takes. `HolidayLayer` steps one `Visit`
  and a `Snowman` that outlives it, in the same five windows: their boxes (`HolidayGeometry.Reach`, `actor`, `rein`;
  Thomas's grows to 36 board px a side and 70 up, for the shovel's scoop and the "!") count in `HolidayLayerRules.up`
  and the frame rate (30 while anything moves, 2 for a standing snowman alone). `HolidayPaint` draws Thomas's new
  poses, and the new `bar/ActsPaint.kt` the reindeer, the sleigh with Santa, his team and their reins, and the
  snowman. Santa ends every visit that is seen (sent home, or the time up), and a pickup paused by hiding finishes when
  the layer shows again; one nobody would see ends at once, as in 2.4. The Thomas line says "Going home" meanwhile
  (`HolidayRun.goingHome`). The switches `deer`, `shovel` and `snowman` are the device's, in `holiday.json`, on by
  default: under Thomas in the menu while he is on, and in the options always, with help.
- **Play with Thomas** (docs/design/2.5/game.md): "To the sleigh", a puzzle game in a window of its own, opened from
  Holiday cheer's menu and options in the season. `game/GameRules.kt` (the fixed-step rules, 30 steps a second, whole
  numbers) and `game/Levels.kt` (eight levels as data) are pure (`GameRulesTest`, `GameLevelsTest`, `GameMapsTest`);
  `game/GameActivity.kt` is the window (not exported, its own task and `taskAffinity`, `singleTask`, at least 640 x 520
  dp), its session and keys (1 to 5, Space, F, R, Esc, taken in `dispatchKeyEvent`, listed in the system's shortcut
  list), `GameScreen.kt` its controls and cards in `SettingsTheme` (the job bar in the form its room holds,
  `JobBarRules`), `GamePaint.kt` the level on a canvas, with nothing made from one frame to the next. It pauses on
  losing the focus; No animations drops its decorative snow and particles. `game/GameProgress.kt` keeps which levels
  are finished, `{"done":[…]}` in `game.json` in the no-backup directory, and nothing else. No sound, no network, no
  access.
- **The access asked up front.** `HolidayItem.wantsNow` asks for `Access.OVERLAY` whenever it is missing in the season,
  so the options (`holiday_ask`, Allow: `ItemType.explain`, `allow`, `onAllow`) and the menu lead with it.
  `HolidayChoices.asked` remembers the item's own Allow; `HolidayRules.afterAllow` (in `Setup.refresh` with the item
  in the layout, `HolidayItem.askAccess` and the layer's `decide`) switches snow down the sides and Thomas on once the
  access is found given, if no effect is on, and clears it; the item leaving the layout clears it too, at once
  (`Store.update`). `wantsOverlay` and
  `confettiAsks` are gone. The library's + and a drop from the library select a new item whose type needs an access
  Android has not given (`BarEdit.turnsToOptions`, any type), so the panel turns to its options, and a keyboard on
  the + goes to the new row.
- **Bar page.** A just-added or duplicated item stays selected in the frame before the collected layout has it: the
  let-go asks `Store.config` at the moment it acts.
- `./bento debug holiday stage deer|santa|shovel|snowman`, the layer's like `drift`, `nap` and `midnight`: each
  switches Thomas on (`shovel` also snow down the sides and Settle, and fills the drift) and starts its act at the next
  moment it may, Santa at once. `holiday-layer` says `visit=` and `snowman=` where it said `elf=`. `stage noaccess` no
  longer switches the lights on, and bare `holiday` also prints the three tricks, `asked` and `goingHome`.

## 2.4.0 (2026-12-12)

- **Holiday cheer** (`items/HolidayItem.kt`, type `holiday`, Tools, one per bar, offered 1 December to 6 January):
  the season's words in the bar (`HolidayRules.day`/`barText`: days to Christmas, Christmas Eve, Merry Christmas, the
  days, hours and minutes to the new year, Happy and the year), and a menu of cheers, each one switch
  (`HolidayMenu.kt`). Which cheers are on is the install's own, in `holiday.json` in the no-backup directory
  (`data/HolidayChoices.kt`), so no copied layout or backup turns one on; removing the item turns them off
  (`Settle.LEFT_LAYOUT`). What runs (the deadlines, the drift, Thomas) is in memory only (`HolidayRun`).
- **Snow in the bar**: flakes in the item's own strip, drawn behind the items in the strip's text colour (`BarSnow`).
- **Over the screen's edges**, with the new optional `SYSTEM_ALERT_WINDOW` (`Access.OVERLAY`, Setup's "Display over
  other apps"): snow down the sides settling in a drift on the taskbar's top edge (`SnowField`), Thomas the elf
  (`Elf`), string lights under the bar (`LightsStrand`) and confetti at midnight on New Year's Eve (`Confetti`,
  `ConfettiRules`), pure and unit-tested in `bar/*Rules.kt`, drawn by `HolidayPaint`. `bar/HolidayLayer.kt` holds
  their `TYPE_APPLICATION_OVERLAY` windows (alpha 0.8, untouchable, unfocusable, exact sizes, never two overlapping,
  each only while it draws); `HolidayGeometry` places them from the taskbar's `navigationBars` inset. The layer is fed
  only what `BarController.check` already has: the strip on view, a full-screen app under the bar, a system panel over
  a snow window, the keyboard, Presenting, No animations, the season. The accessibility service reads nothing new.
- **The icon** wears snow and a bauble for the season (`tools/logo.py`, `HOLIDAY`); the themed icon, the mark and the
  tile are unchanged.
- `./bento debug holiday [stage barsnow|sides|drift|elf|nap|lights|midnight|noaccess|off]`.

## 2.3.1 (2026-11-21)

- **A calendar read that fails keeps the last reading.** A query that throws or gives no cursor, and an attendee read
  that fails while there is a reading that had its attendees (up to the third such read in a row), now count as
  failures: `Calendar` keeps what it had and reads again in two
  minutes, and whoever waits in `whenLoaded` is told at once. Up to 2.3.0 such a read replaced a good one for 15
  minutes. The provider's changes are read once they settle (`items/ReadAgain.kt`: 2 s quiet, at most 10 s into a
  sync), the retry on the same delayed read. `Meetings.once` and `verdicts` take two occurrences as one event's copies
  only on two calendars and with the same call link where both have one. `CallLinks` drops a link over 2,048
  characters, and `Chips.update` survives a chip Android refuses.
- **`Refresher`:** a load asked for while one that a `forget` overtook was running still follows it (Track's ask
  after a new flight).
- **The status bar is SystemUI's.** `StatusBarScan.scan` fetches a candidate window's root alone and reads its tree
  only if its package is `com.android.systemui` (`BarRules.isStatusBarPackage`); another app's window in that shape is
  passed over while it is listed.
- **The bar's colours only while a strip is on view.** `ColorReader` counts a strip shown but not measured yet as
  nothing drawn, and the readings owed start 250 ms after the first strip is on view (`noteOnView`).
- **Configuration changes.** `BarRules.afterConfig`: a change of only the input devices or the SIM rescans the bar and
  leaves an open popup and the colours alone; anything else as before.
- **Cheaper placing.** `applyLook` and `Chips.update` run only when what they read of the layout changed
  (`BarRules.lookInputs`, `chipInputs`); a ‹ coming or going places the bar again from the reading it has; an
  invisible strip asks for a measure only when it has something to draw (`StripContent.measureAgain`); the trace
  string is built only while tracing. A main-thread call into SystemUI over 250 ms is logged by kind and length.
- **Pointers and keys.** `ClickGesture` keeps to the pointer whose press it is; a second finger is nothing to it.
  Delete, Backspace and Ctrl+D act once per press (`Binding.once`). `MenuMotion.blocks`: a divider that ends a card is
  a block of its own (`DropColumn` threw for it).
- **Kept text.** `Store.asideIds`: a layout set aside at `open` names its items until Put back or discard, and
  `ItemType.ids()` counts them, so no sweep deletes their notes or flights. `Undo.idsOf` reads the layout and Undo's
  hold under one lock, `undo` holds while it writes, and a change a sweep found unheld is not offered again
  (`lapsed`). A failed `meetings.json` write keeps the old file.
- **Online.** `AirRules.read` takes only finite numbers within range (a "NaN" in a reply threw in the menu).
  `HttpTransport.retryAfter` reads the header only on a 429 or a 503, a 429 with 0 holds the default 10 s, and one
  reply holds a service for an hour at most. `FlightRules.guessed` (loose times, not a timetable): landed and over by
  the service's state, by the clock only 14 hours (`GUESS_OFF`) past the usual three, the landed hour from `heardAt`. `FxRules`: four significant digits below 1.
- **Items.** `Fmt.percent` floors with a tolerance (29%, not 28%). `TimerClock.wheel`: down over no timer does
  nothing; `BrightnessRules.wheel` is null where the value would not change. Countdown `holds`. Screen time:
  `ScreenTimeRules.every` (10 minutes, 1 after a return), from API 35 `UsageEventsQuery` with the event types it
  counts. Notification icons: `NoticesRules.drawn`, a URI or data icon is the bell, never loaded. Sound caches the
  stream's maximum per showing; Heat samples the CPU only while its menu is open (`CpuLoad.current`). The microphone
  mute BentoBar holds is followed by a not-exported receiver of `ACTION_MICROPHONE_MUTE_CHANGED`. `ClockAnchor.stale`:
  a timer or keep awake from an earlier boot is anchored again once the new boot is five minutes old; `pause` and
  `add` check first.
- **Logs.** `Env.launch` logs an intent's action and scheme and an exception's kind; the ticker's failure lines carry
  a type's exception as its kind and frames only (`ItemGuard.forLog`).

## 2.3.0 (2026-11-16)

- **Which events are meetings, in one place** (`Meetings.judge`). Every event read gets one verdict, the first that
  applies: a hidden calendar, canceled (`Events.STATUS`, now read: a plain canceled event comes back from the
  provider's Instances like any other), declined, a task, all-day, a calendar the user can't change, a calendar
  unticked in Setup, someone else's, a word in its title, free, an invitation not answered, with others, and with
  only the user (never, with a call link, or always a meeting). The first four show nowhere; the rest show in the
  month view, and only "with others" and the chosen kinds of "only the user" are meetings.
- **Whose event it is.** The user is every account a calendar on the device is synced with; an own calendar (primary,
  or owned by its account) has the user on every event; a person is an attendee who is no resource by
  `ATTENDEE_TYPE` and no address of the calendar service's (a room whose type wasn't synced, a calendar invited as a
  guest). An event with other people that the user is not on (no own calendar, the user neither a guest nor the
  organizer) is someone else's: a colleague's meeting on a team calendar, a colleague's own block. Before, the user
  was taken to be the calendar's owner, which on a shared calendar is the calendar itself, so every attendee was
  someone else, and a call link skipped the attendee read altogether. Known limit: an event the user makes on a
  shared calendar without inviting themselves can't be told from a colleague's.
- **The user's own answer** (`Meetings.answer`, `Meetings.verdicts`). On a calendar not the user's own,
  `SELF_ATTENDEE_STATUS` is that calendar owner's answer: declined and not answered are read from the user's own
  attendee row (`ATTENDEE_STATUS`, now read), and where the event is also on an own calendar (the same start, end and
  title), that copy's verdict stands for the others, one that shows it nowhere too. So a meeting declined, not answered
  or marked free on the user's calendar no longer counts through its copy on a team or colleague's calendar the user
  can edit. On an own calendar an outside organizer is someone else only when the event has attendee rows: a booking
  added from a file (a train, a dentist, a concert) lists nobody and is an event with only the user, as in 2.2 (a
  webinar of that kind still counts by its call link).
- **The meeting inside a long one** (`Meetings.pick`). The one on now (of several, the one that began last), else the
  next; a next one that begins before the current one ends takes over at the lead (the item's "Show when", the
  chip's 15 minutes). Before, the first meeting that had begun stayed until it ended, so a 14:00 meeting inside a
  13:00 to 17:00 workshop never showed. The chip and Live activity pick from every meeting not ended, so a 03:05
  meeting gets its chip at 02:50. `Meetings.once` counts one meeting on two calendars once, the own calendar's copy.
- **Setup › Calendar events** (`data/MeetingChoices.kt`): the calendars (unticked ones are kept by account and owner,
  not by row id), events with only you, invitations not answered, events marked free (now off by default: a fix),
  and words that leave a title out (whole words, `Meetings.hasWord`; up to 20 of 80 characters, said under the field,
  and a longer one is dropped whole, never kept cut). One choice for the install, in the no-backup directory beside
  the online switches: no part of the layout, Copy settings or a backup; written on a background thread. A change is
  judged again from what was read; only a calendar ticked again reads the provider again, for its attendees. `CheckList` and
  `TextSetting` (saved once typing pauses for a second or the focus goes) are the window's new controls. The list of
  calendars follows the provider while it is shown and is read again when the window comes back.
- **Next meeting's options**: In the bar (title and time, or the time alone), Looks ahead (today, or any day: then a
  later day's meeting with its weekday or date, `EventText`), and a line that sends you to Setup for which events
  count (`LocalTurnTo`, in the window, never by an intent). Longest title shows only with a title in the bar. Live
  activity says a meeting as the first Next meeting item does (`EventText.live`): with the time alone, no title. Next
  meeting is now `discreet`: debug output says how long its text is, and a failure is logged by its kind.
- **The month view lists meetings** with Join and Directions; it left them out before.
- **Debug**: `./bento debug event stage NAME` (or `calendar stage NAME`; `demo`, `solo`, `room`, `shared`,
  `unanswered`, `free`, `workshop`, `link`, `allday`, `gone`, `words`) stages a made-up calendar through the real
  rules and choices, `event off` ends it, and `event check` reads today and tomorrow of the real calendar and prints
  what the rules made of it in counts, never a title, an address or a calendar's name. `./bento debug` prints an
  answer of several lines whole.
- The calendar's two failure lines log the exception's kind, not its message (it can quote a selection).

## 2.2.1 (2026-11-14)

- **CPU reads the real load** (#53). A core's idle counters grow only when it wakes, so a core that slept through a
  reading was counted as busy for it, and the reading it woke in, with more sleep than its own second, was clamped
  at 0: a quiet device read several times its load (36% beside the system's Task Manager's 13%; 17.7% where `/proc/stat` said
  2.0%). What a reading can't show is now owed to the next ones (`items/CpuLoad.kt`), so the readings add up to the
  counters (3.8% there). The CPU item, its menu, its "Show when" rule and Heat's CPU row read it.
- **Addresses in the Network menu** (#47). Under the totals: the IP address, the IPv6 address, the gateway, the DNS
  servers and Private DNS of the default network (Off, On, or On and its host), shortened to fit a row. Read when the
  menu opens and followed while a Network item is live; no new permission, nothing online, nothing of an address
  logged. `./bento debug network stage …` stages one for pictures.
- Kotlin 2.4.21, coroutines 1.11.0, kotlinx-serialization 1.12.0, Android Gradle Plugin 9.5.1, Gradle 9.9.0 (#55).

## 2.2.0 (2026-11-12)

- **Shelf and Value from a URL are gone.** A layout that has one is read without it, and what they kept on the device
  (a Shelf's texts and links, the addresses) is deleted at the first start. Five items go online again, each to a
  service named in the code: no request can go to an address that isn't written there, Setup › Online services has no
  "Your own addresses", and the strip takes no drops from other apps.
- **Remove deletes.** An item you remove (the options' button, Delete, a drop on the trash, the bar's right-click
  menu) is gone from the layout, whatever it was set to, and Undo brings it back as it was. Add items lists the types
  and nothing else: no remembered setups under a type, no Forget. A layout that is read (stored, pasted, imported)
  drops what an older version kept in Off, with no new layout version. A Flight's followed flight and a Prompter's
  notes are deleted once the removal can no longer be undone: at the next change to the bar, or when the settings
  window is closed, whichever comes first.
- **A bar starts in Left.** A fresh install has its four items in Left, after the clock. A new item goes to the first
  area in use of Left, Middle, Right (it was Right, Middle, Left), and when the status bar is short of room Left has
  it first, then Right, then the Middle (it was Right, Left, Middle). A bar that is already set up stays where it is,
  every item in the area it had. With items in several areas, what the bar has only once follows the new orders:
  Presenting's ‹, the empty capsule, the one strip shown when nothing has room and "Add to"'s first choice stand in
  the first area in use from the left (a bar in Right and Middle has them in the Middle, one in Right and Left in
  Left; both had them in Right). With items in Left too, the keyboard's "BentoBar menu" opens under Left's strip, and
  when room is short Left's items keep theirs before Right's do (it was the other way round).
- **A trash to drop on.** While you drag a row of your bar a strip comes up along the lower edge of the list, "Drop
  here to remove", at every window width; it turns red under the row, and letting go there removes the item (Undo
  brings it back). The list scrolls under a dragged row only above the strip. The panel no longer takes a drop:
  the library and an item's options stay as they are during a drag.
- **Remove an area.** With items in several areas each area's head ends in a trash: it removes the area and every
  item in it in one step, says what went ("Removed Left and its 3 items") with Undo, and the other areas take the
  room.
- **Notes with Undo stay three seconds.** "Removed…" in a row's place, the note for a closed or a removed area, the
  library's "Added" and Look's line go by themselves after three seconds, or wait while the pointer or the keyboard
  is on them. With a screen reader's touch exploration on they stay until the next change, as before. Ctrl+Z still
  takes the change back afterwards.
- **Remove is a red button.** "Remove from the bar" in an item's options is red words and a trash on a pale red
  ground, beside Duplicate and as tall, with no keycap; Delete still removes the selected item. Look's Discard and
  Setup's Remove key are the same button.
- From right to left a dragged row hangs under the pointer (it hung mirrored across the window).

## 2.1.0 (2026-11-11)

2.0.0 was only ever a test build; 2.1.0 is the release, without the Crypto and Clipboard items.

- **Left, Middle and Right.** Every item has an area (layout version 4; a version 3 layout moves each item into the
  area the strip was in). The bar is one bar in up to three windows; room goes to Right first, then Left, then Middle,
  and an area with no room keeps its items in the first strip's ‹ menu. Popups, the tooltip, the hover, keep awake and
  the colour reading work across the strips.
- **Settings, rebuilt.** One Bar page with the preview, the list and a panel that is either the item library or the
  selected item's options; drag and drop, click and keys for adding, moving and removing. No "off" items: one with a
  setup becomes a library line when removed, one without is gone. Look, Setup and About on the same controls; the
  accessibility disclosure is a page under Setup with the same words and two buttons; the bar's right-click menu says
  "Remove from the bar".
- **The 1.8 foundation.** Exchange rates moved to Frankfurter's `/v2/rates` and loads again; Hide, Show and Off change
  an item's section and never its place; a layout from a newer version is refused with a message; Compose tests have
  their own build type; dependency verification is on.
- **Sixteen new items.** Camera and mic, Mirror, Prompter, Shelf, Notification icons, Live activity, Focus,
  Brightness, Keyboard light, Headphones and output, Connection, Screen time, Day progress, Sunset, Break reminder
  and Value from a URL. Each has its device list in `docs/RELEASING.md`.
- **Six items go online, where five did.** Value from a URL asks one address you
  type and nothing else: HTTPS only, no name or password in it, no redirect followed, no reply over 64 KB, never more
  than once a minute. The address stays on this device, in no layout and no backup, and Setup › Online services has a
  switch for it, Your own addresses. Until now no request could go to an address that isn't written in the code; this
  is the one exception.
- **New access, each optional and each asked for by the item that needs it.** Camera for Mirror; Do Not Disturb access
  for Focus; Modify system settings for Brightness; and a second entry in Android's Notification access list, BentoBar
  notification icons, for Notification icons, which reads other apps' notifications while it is on screen and keeps
  none. Camera and mic's mute uses Modify audio settings, which Android gives without asking.
- **Usage access reads more with a Screen time item in the bar.** When the screen went on and off today, and, while
  its menu is open, which apps were in front and for how long. Until now BentoBar read only data use and storage with
  it. Nothing of it is stored or sent.
- **About › Privacy says all of it.** Notes for Notification icons, Mirror, Camera and mic, Screen time, Shelf and
  Prompter, and for Value from a URL; a backup leaves out a Prompter's notes, what a Shelf holds, the
  addresses of Value from a URL and a Focus session.
- **The Clipboard item is gone.** A layout that has one is read without it, and its pinned snippets go with it.

## 1.7.1 (2026-11-03)

- **About, Setup and Add name every online item.** They said three items go online; five do (Weather, Air quality &
  UV, Exchange rates, Flight and US stocks). About › Privacy now has an entry for Air quality & UV and for the
  Clipboard item, and External displays joins the items that send nothing.

## 1.7 (2026-11-03)

- **From Meridian11 LLC.** BentoBar is now made and published by Meridian11 LLC as `com.meridian11.books.bentobar`,
  a new app with its own signing key and Google Play listing. The code moved to github.com/Meridian11Labs/bentobar
  and the privacy policy to meridian11.com/privacy/bentobar. The items and settings are 1.6's.

## 1.6 (2026-10-15)

- **Clipboard and scratchpad.** Keep up to eight pinned snippets and your recent session clips one click away. Clicking a snippet copies it and, when enabled, pastes it straight into the active input field. Recent clips stay in memory only.
- **External displays.** Shows the resolution and refresh rate (`4K 60Hz`, `1440p 144Hz`) when an external monitor is plugged in, with each connected screen's resolution, refresh rate and HDR status in the menu, plus a **Keep awake while connected** switch for docked setups.
- **Air quality and UV.** US or European AQI and UV index from Open-Meteo for your city or **My location**, with $\text{PM}_{2.5}$, $\text{PM}_{10}$, Ozone ($\text{O}_3$) and daily peak UV in the menu, and a threshold to pop out when smoke, smog or UV is high.
- **Exchange rates.** Follow up to six currency pairs (`EUR/USD`, `USD/JPY`, `GBP/USD`, and 30+ currencies) rotating in the bar, with daily percent moves and an inline currency converter in the menu. Reference rates come from the European Central Bank via Frankfurter (no API key needed).

## 1.5 (2026-10-15)

- **US stocks.** Follow up to ten US stocks and ETFs: the bar shows one at a time (`AAPL 227.52 ▲1.2%`),
  each for 5 seconds or as long as you choose, and can pop out when one moves a lot in a day. Its menu has each stock's day and the market's hours.
  Prices come from Finnhub, with a free key of your own.

## 1.4 (2026-10-14)

- **Weather: My location.** The weather where you are, instead of a city you pick. BentoBar asks for
  Android's approximate location only when you choose it, and sends Open-Meteo that location rounded
  to about 10 km. It is kept in memory only, never in your layout.
- **Smoother ticks and lower background overhead.** App shortcuts and folders now load their icons
  and labels off the main thread with bounded caches; Flight file updates run in the background;
  battery status lookups are throttled while keeping 1 Hz power readings; and item states are never
  recomputed mid-frame while drawing.

## 1.3.1 (2026-10-08)

- **An open popup no longer keeps BentoBar busy.** While a popup sat open, it drew its window again 60 times a
  second with nothing changed: about a tenth of a CPU core for as long as it stayed open. Now it draws once a second
  (for its live values) and is otherwise still.

## 1.3 (2026-10-08)

- **Glass popups.** Every popup is frosted glass over a blur of what is behind it, with a thin white rim and
  rounder corners. Where the system has no blur (battery saver), a solid card with the same rim, corners and
  shadow. Text on the glass is tuned to stay readable over busy windows.
- **A shadow that sits straight.** The shadow under a popup no longer leans to one side or stops short at an edge:
  it falls straight down, lighter, and never shows through the glass.
- **Popups unfold from the bar.** A popup opens down from its item and folds back into it when it closes, quickly:
  about a quarter of a second to open, an eighth to close. Its contents arrive in turn, in reading order: the
  header's icon pops in, rows fade in, the sparkline draws itself, meters and bars fill, tiles and the calendar's
  days come in a diagonal wave, and a tracked flight's plane flies out along its route. Clicking another item hands
  over: the open popup dissolves while the new one unfolds; clicking an item again while its popup folds away turns
  it round.
- **One highlight that follows the mouse.** Moving the pointer across the bar, a single highlight glides from item
  to item, stretching across and gathering; it never drops out between items, and a click between two items goes
  to the one it is on. It stays on the item whose popup is open.
- **Three new choices in Look, all off unless you turn them on:**
  - **Switch popups on hover:** with a popup open, pointing at another item opens its popup, as in a menu bar. It
    never acts on items that do something on a click (Keep awake, a Shortcut).
  - **No animations:** popups appear and go at once, and the highlight jumps from item to item. (The system's
    "Remove animations" does the same.)
  - **Tint with system colors:** popups take a soft tint of your system's colors, which follow your wallpaper.

## 1.2 (2026-10-07)

- **Shortcut.** A new item: one click, one action. Screenshot, Report a bug (opens the Googlebook's
  Feedback app), lock, overview, all apps, notifications or Quick settings, shown as its icon, its name
  or both, like any item. Report a bug is offered only where the Feedback app is.
- **Weather: With conditions.** A new choice under Show puts a word for the sky beside the temperature
  ("72° · Partly cloudy", "54° · Light rain"). A strong wind where nothing falls is "Windy": whatever
  Show says, the icon is the wind's and the item says "Windy" to a screen reader; with this choice the
  bar says it too. The menu keeps the sky and gives the wind's speed.
- **Show when: no more blinking.** Network, CPU and Memory set to show when busy stay out for 20
  seconds after their reading drops below your line, so a download in bursts no longer pops the item
  in and out and shifts the bar each time. Items that end (a meeting, a timer) still go at once.
- **A seconds clock that doesn't stall.** A click on an item, or a fresh answer from a service, could
  hold a clock with seconds for a moment and then skip one.
- **Flight: fewer lookups after a failure.** A failed lookup for a flight more than ten hours away is
  tried again at the usual pace, every three hours, rather than within minutes. Without a connection
  nothing is sent and the wait doesn't grow.
- **Settings: typing.** A folder's, timer's or countdown's name, a label or a Text item's words no
  longer change under the cursor (an emptied folder name came back as "Apps"), and a field stops at
  the longest text the item keeps instead of cutting it afterwards. A field can't carry what you typed
  into the next item you pick.
- **Duplicate** keeps "Show when" and "Show as", and puts the copy next to the original.
- **Undo** after deleting an item is offered for as long as its message shows, also when the window
  is resized; it is no longer offered again when you open settings later.
- **A layout from a later version opens.** A setting this version doesn't know falls back to its
  default instead of the whole layout being reset; a layout that can't be read at all is kept aside,
  not overwritten by your next change.
- **Fewer screenshots.** The status bar's colours aren't read while BentoBar has nothing to show,
  and are read once it has.

## 1.0.2 (2026-10-06)

- **A new icon.** The same bento box seen from above, the status bar on top and three compartments
  below, now in mint on deep teal. The launcher, the themed icon, the splash screen and the store
  listing all have it; the one-colour marks in the app and in Quick Settings keep their shape.
- Everything in 1.0.1: a followed flight's delay shows where its number flies more than once a day.

## 1.0.1 (2026-10-06)

- **Flight: delays of a number that flies several times a day.** Following one of the day's flights
  of such a number (UA 1227: Orlando to Newark, Newark to San Francisco, San Francisco to Portland),
  the chip could stop updating and never show that your flight was late. AirLabs' answer about "the"
  flight of a number is not always the one you follow, and on such a day it can even mix two of them;
  BentoBar took another of the day's flights for the end of yours and stopped asking. From ten hours
  before departure it now reads your flight from AirLabs' list of the coming hours, which has each
  flight as it is, and it keeps asking until your flight has landed. Still one lookup per update.
- **Flight: right from the start.** A flight you track within ten hours of its departure is checked
  once more straight away, so a delay shows within seconds instead of at the next update, up to half
  an hour later. That press of Track uses one lookup more (none when fewer than 20 are left).

## 1.0 (2026-10-06)

- **Flight: a line with the plane on it.** From three hours before departure until an hour after
  landing, the chip shows a line the plane flies along, where the glyph stood. Green: in the air and
  on time. Yellow: 15 minutes late or more. Red: 45 minutes or more, canceled or diverted. The words
  keep the bar's color and still say by how much, and a flight that landed late now reads
  "Landed · +25 min". Shown as text alone, the item has no line and looks as it did.
- **Flight: which flight?** A number can fly several times a day (UA 1227: Orlando to Newark, Newark
  to San Francisco, San Francisco to Portland). When it does on the day you ask for, BentoBar lists
  the flights and follows the one you pick, where it used to take the first. To know that there is a
  choice, a press of Track now also asks for the number's timetable: 2 or 3 of your key's lookups,
  where it was 1 to 3. Still only the flight number and your key go to AirLabs.
- **Colors after an unlock.** The strip could stay white after an unlock while the system's icons had
  turned dark, until the next change of windows. BentoBar now reads the status bar several times over
  the seconds it may take to settle: after an unlock, a wake, a full-screen app or a change of theme.
  Readings still follow something that happened and end; none is taken on a timer.
- Smaller things: a flight still in the air after the time it was to land is no longer called on
  time; a screen reader hears "on time" where the line is green, and how late a flight landed.

## 0.9 (2026-10-05)

- **Now playing.** A new item shows what's playing and pops out only while it plays; its menu has the
  artwork, the position, and previous, play and next. With no access at all it shows that something
  plays and controls it. For the title Android wants notification access: BentoBar tells Android to
  send it no notifications, and receives none.
- **Device batteries and Heat.** Device batteries shows the lowest of your mouse, keyboard, stylus or
  controller, and pops out below 20%. Heat appears when Android starts slowing a hot device, and the
  CPU item can use the same signal ("Also show when the device runs hot"). Neither needs a permission.
- **Weather.** The temperature and conditions of a city you pick, the next hours and days in its menu,
  and a rule that brings it out before rain or snow. From Open-Meteo, with no account and no location
  permission.
- **Flight.** Enter a flight number in the item's menu, and the bar counts down to departure with the
  gate, then to landing, and says when it's late. With a free AirLabs key of your own; asked
  sparingly, never while the screen is off.
- **World clock.** Add cities in the menu ("Munich" finds its time zone) and name them in settings.
  Offsets with half and quarter hours read right (+5:30, +5:45). A slider, Plan a time, shows any time
  of day in every city: copy the line, or start a calendar event there.
- **Sound.** An option draws a volume slider in the bar: click or drag it.
- **BentoBar now has the internet permission.** Two items use it, Weather and Flight, and only after
  you set them up on this device; Setup › Online services switches each off. Requests go to
  Open-Meteo and AirLabs and nowhere else. Everything else stays on your Googlebook, as before.
- **Colors under a full-screen app.** On Googlebooks that keep the status bar when an app goes
  full screen (the keyboard's full-screen key), the bar takes that app's light or dark icons, and
  BentoBar stayed white on a light app. It now reads the bar's colors again when another window
  takes the place under the bar.
- Smaller things: an item that updates every second (a clock with seconds, the volume) could skip a
  second now and then, and no longer does; the volume's percentage is rounded, not cut (ten of
  fifteen steps is 67%); the preview in settings uses the window's width and says when it has no room
  for every item; the accessibility notice no longer comes up over a service that is already on (it
  could, right after an update with the settings window open); a layout that can't be read is logged
  by the kind of fault only, not with the text around it.
- The tag workflow's upload to Google Play works after Google has rejected an update (Play then
  wants the commit marked as not sent for review).

## 0.8 (2026-10-05)

- **BentoBar asks before it uses its accessibility service.** The first time you open it, and
  whenever you press Turn on in Setup, BentoBar says what its accessibility service does (draws your
  items, reads the status bar's layout and its clock's color, runs the Tools actions you pick) and
  what it doesn't, with two answers: Agree, which opens Android's Accessibility settings, and No
  thanks. Closing it any other way is no answer. Google Play requires this disclosure and consent
  of apps that use the AccessibilityService API. About › Privacy links the privacy policy.
- **Colors follow the bar.** On Googlebooks whose status bar turns solid black while a window is
  maximized and see-through otherwise, BentoBar read the bar's colors only once and kept them. It
  now reads them again when a window settles against the bar or leaves it. On a solid bar the text
  is the system's exact color (it came out a shade grayer, #EFEFEF beside white). A reading taken
  while the bar is fading keeps the colors BentoBar has and tries again, instead of falling back to
  a guess.
- **Text as bold as the system's.** The bar's text was drawn in regular weight next to the status
  bar's semibold clock. It now uses the status bar's own text style.
- **Timers.** A timer that ends while the bar is hidden or the Googlebook sleeps rings even if the
  clock was corrected by a second or so in the meantime (it could stay silent until the bar next
  showed).
- **Calendar.** A month beyond the next 40 days shows its events when you page to it. After you
  allow calendar access, events appear at once, not up to a minute later. Allow in an item's settings
  also switches Calendar back on in Setup, so it works after Calendar was switched off there. The
  meeting chip comes up for the next day's first meeting on its own, and catches up when the
  Googlebook wakes.
- **Settings.** Paste settings keeps what belongs to this install: what you switched off in Setup
  and whether the bar is shown (a pasted layout could switch calendar reading back on). Under Show
  everything, the ‹ menu no longer lists an item that is in the bar as hidden. A link in a Text
  item that Android refuses to open (file://…) shows a message instead of stopping BentoBar. A drag
  cut short by the bar hiding (an app going full screen) no longer leaves the previewed order on
  screen.
- Smaller things: with the service off, Setup's header points at step 1 instead of at Setup; Turn
  off has its own icon in an item's menu; headings in Look and About have room above them; a
  completely full status bar no longer makes BentoBar re-read it every two seconds.

## 0.7 (2026-10-01)

- The CPU menu says "Core 0" for a core listed on its own (each one, on some Intel chips), not
  "Cores 0". The README's screenshots show the current app.
- **Fewer things that look like abuse.** Play Protect's live threat detection warned "App displays
  over other apps" about BentoBar. Its rules aren't public; these changes remove what matches
  Google's own description (an accessibility service keeping imperceptible content on screen) and
  cut screen captures. Keep awake no longer keeps an invisible one-pixel window up: it keeps the
  screen on through BentoBar's visible bar, and while the bar is hidden (a full-screen app, BentoBar
  hidden from its tile) through a screen wake lock, never on the lock screen. A bar with nothing to
  draw makes its window invisible instead of leaving it up a pixel wide. The status bar's color is
  read when something changes (and retried if a reading fails) instead of every 30 seconds, never
  while the bar is hidden. A status bar BentoBar can't read yet no longer counts as all free space.
  Release builds leave out the adb test hooks.
- **A keyboard shortcut for the bar.** A second launcher entry, **BentoBar menu**, opens BentoBar's
  menu with every item listed and the first one focused: arrows and Enter open any item's menu,
  Escape closes it. Give it a shortcut once in the system's keyboard shortcuts (Action + / ›
  Customize), e.g. Action + T. BentoBar still reads no keys itself.
- **The meeting chip keeps up on its own.** It appears 15 minutes before a meeting, switches to a
  countdown to the end when it starts and goes away when it ends, without waiting for something else
  to change. Join and Open open the meeting the chip shows, straight from the notification.
- **Timers keep time.** A running timer still goes off after a restart or a reboot. Setting the
  clock no longer ends a timer early or makes it (or keep awake) run long. Switching exact alarms on
  or off applies to a timer that's already running. The stopwatch counts whole seconds (0:00 until a
  second has passed).
- **Hidden items keep updating.** Under Show everything, an item in Hidden without a "Show when"
  rule is in the bar, but it wasn't refreshed: a clock stopped, network speed froze.
- **Readable on mid-gray bars too.** On a solid status bar between about #777 and #858585, neither
  white nor near-black text reaches 4.5:1; BentoBar uses black there.
- **The bar fits its space.** With a pill background, a full bar no longer reaches into the system
  icons, and items that went into ‹ come back as soon as there's room. ‹ with nothing hidden behind
  it (only items that don't fit) opens its menu instead of revealing nothing. While the status bar is
  being rebuilt, BentoBar keeps its last place instead of briefly covering the clock.
- **Calendar.** The 7-day agenda shows up to 12 events and then "+N more", which opens Calendar on
  the first day left out. Switching Calendar off in Setup also forgets the events already read. A
  sync that changes many events reloads once, not once per change.
- **Settings.** Paste settings only accepts a BentoBar layout (pasting anything else, even `{}`,
  emptied the bar). A countdown date that doesn't exist (2026-02-30) is marked as an error instead of
  quietly becoming another day. Settings stays on its page when the theme, language or text size
  changes. Delete's Undo is shown above the list instead of under it. The Storage menu updates while
  open. In the ‹ menu, "Edit the bar…" and "Hide BentoBar" are now "Edit" and "Hide". Tools is just
  its icon in the bar (its name shows on hover).
- **Accessibility.** In the app picker each app is one control named by the app; calendar days read
  as the full date, whether anything is on, and whether the day is selected.
- On Android 14 and 15 (the APK from GitHub installs there), starting a timer no longer crashes:
  Live Update features are used on Android 16 QPR2 and later only.

## 0.6 (2026-10-01)

- **On Google Play, BentoBar is for Googlebooks and other desktop-class Android devices only**
  (devices that report themselves as a PC). The APK from GitHub still installs anywhere.
- **Calendar and Next meeting: two items with clear rules.** **Date and calendar** shows the date;
  its menu is the month and the picked day's events, timed and all-day (meetings, flights, holidays,
  birthdays), with Join for video calls and Directions for places. **Next meeting** shows only real
  meetings: timed, on a calendar you can edit, with a video call or someone else invited, so a
  flight or a solo appointment never counts. It looks no further than 3 a.m. tomorrow, shows the
  title and a countdown (accented from 15 minutes before, set it under "Show when", until it ends),
  and just its icon when there are no more meetings today. Its menu lists today's meetings with
  Join and Directions. Tasks that apps like Todoist sync into your calendar are left out of both,
  and of the chip.
- **Drag to reorder in settings.** Drag a row (anywhere with a mouse, by its handle with a finger)
  within its card or onto another one; the other rows slide aside. The up and down arrows are gone:
  the ≡ menu, Alt+Up/Down and screen reader actions on each row do the same moves.
- **"Show when…" in words.** An item's settings say when it pops out of hiding ("Show when CPU load
  is above 80%"), with a slider for the number, and the list says it in short ("shows above 80%
  CPU"). Battery and storage get their own thresholds (20% and 10% by default, as before).
- **Readable on any status bar.** On a status bar with its own solid color (black on the Acer
  Googlebook 14), BentoBar's items came out dark gray on black. It now tells the bar's color from
  the clock's, and its text, accent and warning colors always reach 4.5:1 contrast. The preview in
  settings shows the real colors.
- **Setup tells the truth.** Steps, the Turn on and Allow buttons, and the header update as soon as
  something changes, including in Settings' own window. The header says when there's no room in
  the status bar or a full-screen app hides it, instead of always "Live".
- **Nothing disappears silently.** Items that don't fit move into the ‹ menu and are marked in
  settings. The gap after the network speed now closes again 5 seconds after a big reading.
- **Accessibility.** Icon-only buttons have names, switches and sliders are named by their labels,
  screen readers can press status bar items, menus show keyboard focus, and hovering an item shows
  its name.
- Delete has an undo; the right-click menu's "Remove from the bar" is now "Turn off", which is what
  it did.
- The install guide covers Play Protect's "App blocked" screen.
- **Fixed a crash when the service is stopped.** 0.5 crashed ("BentoBar keeps stopping") if Android
  stopped its accessibility service, or you switched it off, before BentoBar's items had appeared in
  the status bar (hidden, a full-screen app, or just after starting). Testing tools that pause
  accessibility services set it off, and BentoBar could then stay off until it was switched off and
  on again.

## 0.5 (2026-09-29): DiscoBar is now BentoBar

- **New name: BentoBar.** Like a bento box, it keeps your status bar items neatly in their
  compartments. The package is now `io.github.kuscher.bentobar`, so BentoBar installs as a new app
  next to DiscoBar instead of updating it. To move over: in DiscoBar, **Look › Copy settings**; in
  BentoBar, **Look › Paste settings**; turn BentoBar on in Setup; uninstall DiscoBar. Same signing
  key as before.
- **New icon:** a bento box seen from above, with a status bar compartment (‹ and item dots) over
  the compartments for the items it holds: rice, salmon, tamago and edamame in an ink-blue box. The
  themed icon, the settings header, the ‹ menu and the Quick Settings tile use the same shape.
- The splash screen shows the icon on its ink background.
- The GitHub repository is now github.com/kuscher/bentobar (old links redirect).

## 0.4.1 (2026-09-28)

- Says clearly what DiscoBar is: a personal hobby project, not affiliated with
  or endorsed by the author's employer (and not endorsing it either), proudly developed on
  a Googlebook. In the README, the app's About page and the license.

## 0.4 (2026-09-28)

- **New icon:** a status bar with a ‹ and item dots over the Tools glyph, white on a Settings-style
  blue ("a tool for your status bar"); the Quick Settings tile shows the bar.
- README with screenshots and an install guide; first GitHub release.
- The CPU menu shows an idle GPU as 0% instead of hiding the line; DiscoBar's own menu uses its icon.
- Nothing runs while the screen is off (the status bar check pauses too).

## 0.3 (2026-09-28)

- **CPU load item:** device-wide load from each core's idle-state counters (Android blocks
  /proc/stat and the CPU headroom API isn't supported on Googlebooks), with a chart, per-core bars,
  clock speeds and, on Qualcomm, GPU load. Memory now has a RAM icon.
- Fixed items being cut off and the ‹ button overlapping items when the bar got wide: Android
  capped the bar's window at its 580 dp dialog width. The window now takes the exact width.
- Revealed items stay until you click ‹ again; hiding them after a few seconds is an option
  (existing setups move from the old 8 s default to this).
- Without the ‹ button, hidden items only appear while active (nothing can fold them back).
- DiscoBar no longer hides itself for small system windows near the top; only a shade covers it.
- About 3× lighter: it reacts only to windows appearing, going or moving; reads the status bar
  in one call instead of ~40; and doesn't sample folded-away items.

## 0.2 (2026-09-28)

- Renamed to **DiscoBar** (package `io.github.kuscher.discobar`), with a disco-ball icon.
- Tighter bar: icons sized like the system's (15 sp), 12 dp between items, and no more big gaps
  (e.g. before a finished timer's "Done"): held widths now belong to each item and only apply to
  ticking numbers, for 5 s.
- More compact menus (smaller headers, tiles, timer face and calendar).
- Revealing hidden items on hover is now off by default (Look › Hidden items).
- New release key (the 0.1 key was never used for a published build).

## 0.1 (2026-09-28), as BarBook

First version, tested on an HP Googlebook 14 (Googlebook OS, Android 17).

- DiscoBar's own items in the status bar's free space, next to the system icons (or centred, or
  after the clock), in the status bar's own text colour.
- Three sections: in the bar, hidden behind ‹ (revealed on click or hover), or off.
  Hidden items can show themselves while active (a running timer, a meeting about to start).
- 16 item types: network speed, battery details, memory, storage, date and month calendar, next
  meeting, world clock, timer/stopwatch/Pomodoro, countdown, keep awake, sound, tools, app folder,
  app shortcut, text, spacer.
- A drop-down menu per item, a right-click menu to move or restyle it, mouse-wheel actions
  (volume, timer minutes).
- The running timer (or a meeting about to start) as an Android Live Update chip when DiscoBar
  is off.
- Quick Settings tiles: DiscoBar on/off, Keep awake, Timer.
- Settings with a live preview, reordering, per-item options, look and behaviour, setup, backup
  to the clipboard.
