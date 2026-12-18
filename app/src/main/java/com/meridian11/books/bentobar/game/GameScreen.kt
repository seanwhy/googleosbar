package com.meridian11.books.bentobar.game

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ui.Bento
import com.meridian11.books.bentobar.ui.Keycap
import com.meridian11.books.bentobar.ui.Motion
import com.meridian11.books.bentobar.ui.Radius
import com.meridian11.books.bentobar.ui.SettingsTheme
import com.meridian11.books.bentobar.ui.Space
import com.meridian11.books.bentobar.ui.Target
import com.meridian11.books.bentobar.ui.lines
import com.meridian11.books.bentobar.ui.ofText
import com.meridian11.books.bentobar.ui.states
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * The game's window (docs/design/2.5/game.md, "The window"), in the settings window's look: the header (the level, the
 * elf dots and the tools), the level between it and the job bar at 16:9 on a letterbox, and the cards over the level
 * (start, end, the level list). The header's widths below count in text sizes above the standard one, as the settings
 * window's do: at twice the text a window is laid out as one half as wide. The job bar takes its form from its own room
 * and its texts as measured ([JobBarRules]).
 *
 * Frames run only while [active] (the window resumed and focused) and the round runs; a frame runs the steps due and
 * draws. The game's keys are the activity's ([GameKeys]), taken before anything in the window sees them.
 *
 * The keyboard's focus never leaves the window's content: its root holds it whenever no control does (at the start,
 * and after a tap took it from a control). A window in touch mode with nothing focused spends the first navigation key
 * (Space among them) on leaving touch mode and giving a control the focus, and the game would miss that press.
 */
@Composable
internal fun GameWindow(session: GameSession, active: Boolean) {
    SettingsTheme {
        val context = LocalContext.current
        val still = Motion.scale(context) == 0f
        val running = session.running && active
        LaunchedEffect(running, still) {
            if (!running) return@LaunchedEffect
            var last = -1L
            while (true) {
                withInfiniteAnimationFrameNanos { now ->
                    val seconds = if (last < 0) 0.0 else min((now - last) / 1e9, MAX_FRAME_S)
                    last = now
                    session.tick(seconds, still)
                }
            }
        }
        val hint = session.hint
        LaunchedEffect(hint) {
            if (hint == null) return@LaunchedEffect
            delay(GameSession.HINT_MS)
            session.forgetHint(hint)
        }
        val confirm = session.confirm
        LaunchedEffect(confirm) {
            if (!confirm) return@LaunchedEffect
            delay(GameSession.CONFIRM_MS)
            session.forgetConfirm()
        }
        BackHandler(enabled = session.picker) { session.showLevels(false) }
        val holder = remember { FocusRequester() }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { holder.requestFocus() }
        val keepsFocus = Modifier.focusRequester(holder).onFocusChanged { if (!it.hasFocus) scope.launch { holder.requestFocus() } }.focusTarget()
        BoxWithConstraints(Modifier.fillMaxSize().background(Bento.colors.chrome).then(keepsFocus).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val wide = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.fillMaxSize()) {
                Header(session, wide)
                Box(Modifier.weight(1f).fillMaxWidth().background(Color(GamePaint.LETTERBOX))) {
                    LevelView(session, still)
                    Layers(session)
                }
                JobBar(session)
            }
        }
    }
}

/** The longest frame counted: a window that stood still for longer goes on from where it was. */
private const val MAX_FRAME_S = 0.1
/** Below these widths (in dp at the standard text size) the header drops what it can do without. */
private const val ONE_ROW = 1000f
private const val NAMES = 640f
/** The most of one job a level gives: the widest count a job button may show. */
private val MOST_JOBS = Levels.all.maxOf { it.jobs.values.maxOrNull() ?: 0 }

private val JOB_ICONS = mapOf(
    Job.CLIMB to "M5 3v18M14 20V7M10 11l4-4 4 4M5 8h3M5 14h3",
    Job.GLIDE to "M12 2.5v9M7.9 4.6l8.2 4.8M16.1 4.6l-8.2 4.8M12 11.5v7.5a2 2 0 0 1-4 0",
    Job.STOP to "M12 3.5a2 2 0 1 0 0 4a2 2 0 1 0 0-4M3.5 10.5h17M12 9v6M12 15l-3.5 5.5M12 15l3.5 5.5",
    Job.BUILD to "M3 20.5h5.5V15H14V9.5h5.5V4",
    Job.DIG to "M9.5 3h5M12 3v9.5M7.5 12.5h9v2.5a4.5 4.5 0 0 1-9 0z",
)
private const val ICON_PLAY = "M8 5.5l11 6.5-11 6.5z"
private const val ICON_PAUSE = "M9 5v14M15 5v14"
private const val ICON_FAST = "M4 6l7.5 6L4 18zM12.5 6l7.5 6-7.5 6z"
private const val ICON_RESTART = "M4.5 12a7.5 7.5 0 1 0 2.2-5.3M4.5 4v4.5H9"
private const val ICON_LEVELS = "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"
private const val ICON_HOME = "M3.5 11.5L12 4.5l8.5 7M6 10v9.5h12V10M10 19.5v-5h4v5"

private val VEIL = Color(0x4D101A19)
private val LIST_VEIL = Color(0x66101A19)
private val HINT_GROUND = Color(0xE6101A19)
private val UNDROPPED = Color(0xFFA3AFAC)
private val GONE_OUT = Color(0xFFC5CECB)
private val CARD = RoundedCornerShape(18.dp)

/** One of the design's line symbols (a 24-unit path), stroked in [color]. */
@Composable
private fun PathIcon(d: String, color: Color, size: Dp = 18.dp) {
    val path = remember(d) { PathParser().parsePathString(d).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, this.size.height / 24f, Offset.Zero) {
            drawPath(path, color, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

// ---- The header

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(s: GameSession, wide: Float) {
    val c = Bento.colors
    val title = @Composable {
        Column(Modifier.widthIn(min = if (wide >= ONE_ROW) 210.dp else 0.dp)) {
            Text(stringResource(R.string.game_level_of, s.index + 1, Levels.all.size), style = Bento.type.small.copy(fontWeight = FontWeight.SemiBold),
                color = c.ink3, maxLines = lines())
            Text(stringResource(s.level.nameRes), style = Bento.type.title.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
                color = c.ink, maxLines = lines())
        }
    }
    Column(Modifier.fillMaxWidth().testTag("header").padding(start = 20.dp, end = Space.l, top = Space.s, bottom = Space.s)) {
        if (wide >= ONE_ROW) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                title()
                Count(s, Modifier.weight(1f))
                Tools(s, wide)
            }
        } else {
            title()
            Row(Modifier.padding(top = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                Count(s, Modifier.weight(1f))
                Tools(s, wide)
            }
        }
    }
}

/** The elf dots over "Home 3 of 10 · need 7": what the header says of the round. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Count(s: GameSession, modifier: Modifier) {
    val c = Bento.colors
    val shown = s.shown
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            shown.dots.forEachIndexed { i, d ->
                val hat = Color(GamePaint.HATS[if (d.id < 0) 0 else d.id % GamePaint.HATS.size])
                val dot = Modifier.padding(start = if (i == shown.status.need && i > 0) 6.dp else 0.dp).size(12.dp).clip(CircleShape)
                Box(when {
                    d.id < 0 -> dot.border(2.dp, UNDROPPED, CircleShape)
                    d.fate == Fate.HOME -> dot.background(hat)
                    d.fate == Fate.OUT -> dot.background(GONE_OUT)
                    else -> dot.background(Color.White).border(3.dp, hat, CircleShape)
                })
            }
        }
        val st = shown.status
        Text(if (st.out > 0) stringResource(R.string.game_home_line_out, st.home, shown.total, st.need, st.out)
            else stringResource(R.string.game_home_line, st.home, shown.total, st.need),
            style = Bento.type.strong.copy(fontSize = 13.5.sp), color = c.ink2, maxLines = lines())
    }
}

@Composable
private fun Tools(s: GameSession, wide: Float) {
    val play = when {
        s.phase == Phase.INTRO -> R.string.game_start
        s.paused -> R.string.game_go_on
        else -> R.string.game_pause
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Tool("tool:play", if (s.phase == Phase.PLAY && !s.paused) ICON_PAUSE else ICON_PLAY, stringResource(play), "Space", wide,
            selected = null, enabled = s.phase != Phase.OVER) { s.togglePause() }
        Tool("tool:fast", ICON_FAST, stringResource(R.string.game_faster), "F", wide, selected = s.fast) { s.toggleFast() }
        Tool("tool:restart", ICON_RESTART, stringResource(R.string.game_restart), "R", wide, selected = null) { s.restart() }
        Tool("tool:levels", ICON_LEVELS, stringResource(R.string.game_levels), null, wide, selected = s.picker) { s.showLevels(!s.picker) }
    }
}

/** A header button: its symbol, and from 640 dp its name, from 1000 dp its key too. [selected]: it shows pressed. */
@Composable
private fun Tool(tag: String, icon: String, label: String, key: String?, wide: Float, selected: Boolean?, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Bento.colors
    val interaction = remember { MutableInteractionSource() }
    val named = wide >= NAMES
    Row(Modifier.testTag(tag).heightIn(min = Target.control).widthIn(min = Target.control)
        .states(interaction)
        .background(if (selected == true) c.panel else Color.Transparent, RoundedCornerShape(Radius.medium))
        .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics {
            if (selected != null) this.selected = selected
            if (!named) contentDescription = label
        }
        .padding(horizontal = if (named) Space.m else Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        PathIcon(icon, if (enabled) c.primary else c.ink3)
        if (named) Text(label, style = Bento.type.strong, color = if (enabled) c.primary else c.ink3, maxLines = lines())
        if (named && key != null && wide >= ONE_ROW) Keycap(key)
    }
}

// ---- The level

@Composable
private fun LevelView(s: GameSession, still: Boolean) {
    val paint = remember { GamePaint() }
    val st = s.shown.status
    val scene = stringResource(R.string.game_scene, s.index + 1, stringResource(s.level.nameRes), st.home, s.shown.total, st.need)
    val hand = s.hover != null && s.halo() != null
    Canvas(Modifier.fillMaxSize().clipToBounds().testTag("game-level")
        .semantics { contentDescription = scene; role = Role.Image }
        .pointerHoverIcon(if (hand) PointerIcon.Hand else PointerIcon.Default)
        .pointerInput(s, still) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val change = e.changes.firstOrNull() ?: continue
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val cs = min(w / GameRules.W, h / GameRules.H)
                    val at = Offset((change.position.x - (w - cs * GameRules.W) / 2) / cs, (change.position.y - (h - cs * GameRules.H) / 2) / cs)
                    val mouse = change.type == PointerType.Mouse
                    when (e.type) {
                        PointerEventType.Press -> {
                            s.tap(at.x, at.y, touch = !mouse, still = still)
                            change.consume()
                        }
                        PointerEventType.Move, PointerEventType.Enter -> s.hover = if (mouse) at else null
                        PointerEventType.Exit -> s.hover = null
                    }
                }
            }
        }) {
        s.frame // each frame and each change draws again
        drawIntoCanvas { paint.draw(it.nativeCanvas, s, size.width, size.height, still) }
    }
}

/** What stands over the level: the note at its top, the hint at its foot, and the cards. */
@Composable
private fun Layers(s: GameSession) {
    val playing = s.phase == Phase.PLAY && !s.picker
    val note = if (playing) s.shown.status.note(s.paused) else null
    if (note != null) NoteBar(s, note)
    val hint = s.hint
    if (hint != null && playing) {
        Box(Modifier.fillMaxSize().padding(bottom = 22.dp, start = Space.l, end = Space.l), contentAlignment = Alignment.BottomCenter) {
            val job = hint.job?.let { stringResource(it) }
            Text(if (job != null) stringResource(hint.text, job) else stringResource(hint.text),
                Modifier.testTag("hint").semantics { liveRegion = LiveRegionMode.Polite }
                    .background(HINT_GROUND, RoundedCornerShape(12.dp)).padding(horizontal = Space.l, vertical = 9.dp),
                style = Bento.type.strong.copy(fontSize = 14.5.sp), color = Color.White, maxLines = lines(2))
        }
    }
    when {
        s.picker -> LevelList(s)
        s.phase == Phase.INTRO -> StartCard(s)
        s.phase == Phase.OVER -> EndCard(s)
    }
}

@Composable
private fun NoteBar(s: GameSession, note: Note) {
    val c = Bento.colors
    val (text, button) = when (note) {
        Note.PAUSED -> R.string.game_note_paused to R.string.game_go_on
        Note.STOPPERS -> R.string.game_note_stoppers to null
        Note.CANT_WIN -> R.string.game_note_cant_win to R.string.game_try_again
        Note.ENOUGH -> R.string.game_note_enough to null
    }
    Box(Modifier.fillMaxWidth().padding(top = Space.l, start = Space.l, end = Space.l), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.testTag("note").widthIn(max = 640.dp.ofText()).shadow(8.dp, RoundedCornerShape(12.dp))
            .background(c.panel, RoundedCornerShape(12.dp)).padding(start = Space.l, end = 10.dp, top = Space.s, bottom = Space.s)
            .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Text(stringResource(text), Modifier.weight(1f, fill = false), style = Bento.type.strong.copy(fontSize = 14.5.sp), color = c.ink, maxLines = lines(2))
            if (button != null) CardButton(stringResource(button), primary = true, small = true) {
                if (note == Note.PAUSED) s.togglePause() else s.restart()
            }
        }
    }
}

// ---- The cards

/** A card over the level on a veil: [width] at most, in the middle, scrolling when the level has less room than it needs. */
@Composable
private fun CardOver(tag: String, veil: Color = VEIL, width: Dp = 560.dp, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(veil)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
        val least = maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = least).padding(Space.l),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.testTag(tag).widthIn(max = width.ofText()).fillMaxWidth().shadow(14.dp, CARD).background(Bento.colors.panel, CARD)
                .padding(start = 28.dp, end = 28.dp, top = 26.dp, bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartCard(s: GameSession) {
    val c = Bento.colors
    val level = s.level
    CardOver("card:start") {
        Text(stringResource(R.string.game_level_of, s.index + 1, Levels.all.size), style = Bento.type.strong, color = c.accent, maxLines = lines())
        Text(stringResource(level.nameRes), style = Bento.type.display, color = c.ink, maxLines = lines(2))
        Text(stringResource(R.string.game_goal, level.need, level.elves), style = Bento.type.title, color = c.ink, maxLines = lines(2))
        Text(stringResource(level.tipRes), style = Bento.type.body.copy(fontSize = 15.sp, lineHeight = 22.sp), color = c.ink2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (job in Job.entries) {
                val n = level.jobs[job] ?: 0
                if (n <= 0) continue
                Row(Modifier.background(c.soft, RoundedCornerShape(Radius.medium)).padding(start = 7.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PathIcon(JOB_ICONS.getValue(job), c.accent)
                    Text(stringResource(R.string.game_job_chip, stringResource(GameSession.nameOf(job)), n), style = Bento.type.strong, color = c.accent, maxLines = lines())
                }
            }
        }
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            CardButton(stringResource(R.string.game_start), primary = true, key = "Space") { s.start() }
            CardButton(stringResource(R.string.game_all_levels)) { s.showLevels(true) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndCard(s: GameSession) {
    val c = Bento.colors
    val r = s.round
    val won = r.outcome == Outcome.WON
    val last = s.index == Levels.all.lastIndex
    val done by GameProgress.done.collectAsState()
    val everything = won && last && done.size == Levels.all.size
    val title = when {
        everything -> stringResource(R.string.game_all_done)
        won && s.shown.thomasHome -> if (r.home == 1) stringResource(R.string.game_won_thomas_alone)
            else pluralStringResource(R.plurals.game_won_thomas, r.home - 1, r.home - 1)
        won -> pluralStringResource(R.plurals.game_won, r.home, r.home)
        r.home == 0 -> stringResource(R.string.game_lost_none)
        else -> pluralStringResource(R.plurals.game_lost, r.home, r.home)
    }
    val sub = when {
        everything -> stringResource(R.string.game_all_done_text)
        won -> stringResource(R.string.game_won_needed, r.need)
        else -> stringResource(R.string.game_lost_needs, r.need)
    }
    CardOver("card:end") {
        Text(stringResource(if (won) R.string.game_done else R.string.game_level, s.index + 1), style = Bento.type.strong,
            color = if (won) c.accent else c.warnInk, maxLines = lines())
        Text(title, style = Bento.type.display, color = c.ink, maxLines = lines(2))
        Text(sub, style = Bento.type.body.copy(fontSize = 15.sp, lineHeight = 22.sp), color = c.ink2)
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            when {
                won && !last -> {
                    CardButton(stringResource(R.string.game_next_level), primary = true) { s.goLevel(s.index + 1) }
                    CardButton(stringResource(R.string.game_play_again)) { s.restart() }
                    CardButton(stringResource(R.string.game_all_levels)) { s.showLevels(true) }
                }
                won -> {
                    CardButton(stringResource(R.string.game_all_levels), primary = true) { s.showLevels(true) }
                    CardButton(stringResource(R.string.game_play_again)) { s.restart() }
                }
                else -> {
                    CardButton(stringResource(R.string.game_try_again), primary = true) { s.restart() }
                    CardButton(stringResource(R.string.game_all_levels)) { s.showLevels(true) }
                }
            }
        }
    }
}

/** A card's button: the one that goes on is [primary]; [key] is a keycap in it. */
@Composable
private fun CardButton(text: String, primary: Boolean = false, key: String? = null, small: Boolean = false, onClick: () -> Unit) {
    val c = Bento.colors
    val interaction = remember { MutableInteractionSource() }
    val ink = if (primary) c.onPrimary else c.primary
    Row(Modifier.heightIn(min = if (small) 32.dp else Target.control)
        .states(interaction, veil = ink)
        .background(if (primary) c.primary else c.sunk, RoundedCornerShape(if (small) 9.dp else 12.dp))
        .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (small) Space.m else 18.dp, vertical = if (small) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(text, style = Bento.type.strong.copy(fontSize = if (small) 14.sp else 15.sp), color = ink, maxLines = lines())
        if (key != null) Text(key, Modifier.background(ink.copy(alpha = 0.16f), RoundedCornerShape(Radius.small)).padding(horizontal = 6.dp),
            style = Bento.type.help.copy(fontWeight = FontWeight.Medium), color = ink, maxLines = 1)
    }
}

// ---- The level list

@Composable
private fun LevelList(s: GameSession) {
    val c = Bento.colors
    val done by GameProgress.done.collectAsState()
    CardOver("levels", veil = LIST_VEIL, width = 1120.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.game_choose_level), style = Bento.type.heading, color = c.ink, maxLines = lines())
                Text(if (done.isEmpty()) stringResource(R.string.game_levels_open) else stringResource(R.string.game_levels_done, done.size, Levels.all.size),
                    style = Bento.type.body, color = c.ink3, maxLines = lines())
            }
            CardButton(stringResource(R.string.game_back)) { s.showLevels(false) }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = ((maxWidth + Space.l) / (220.dp.ofText() + Space.l)).toInt().coerceIn(1, 4)
            Column(verticalArrangement = Arrangement.spacedBy(Space.l)) {
                Levels.all.indices.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                        row.forEach { i -> Tile(s, i, i in done, Modifier.weight(1f)) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(s: GameSession, i: Int, finished: Boolean, modifier: Modifier) {
    val c = Bento.colors
    val level = Levels.all[i]
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val chosen = i == s.index
    Column(modifier.testTag("tile:$i")
        .states(interaction, radius = 12.dp)
        .border(2.dp, if (chosen) c.accent else c.line, shape).clip(shape).background(c.panel)
        .clickable(interaction, indication = null, role = Role.Button) { s.goLevel(i) }
        .semantics { selected = chosen }) {
        Image(remember(i) { GamePaint.thumb(i).asImageBitmap() }, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.High)
        Column(Modifier.padding(horizontal = Space.m, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.game_level, i + 1), style = Bento.type.small.copy(fontWeight = FontWeight.SemiBold), color = c.accent, maxLines = lines())
                if (finished) SymIcon(Sym.CHECK, size = 14.sp, color = c.accent, contentDescription = stringResource(R.string.game_done, i + 1))
            }
            Text(stringResource(level.nameRes), style = Bento.type.strong.copy(fontSize = 15.sp), color = c.ink, maxLines = lines(2))
            Text(stringResource(R.string.game_tile_need, level.need, level.elves), style = Bento.type.small, color = c.ink2, maxLines = lines())
            val res = LocalResources.current
            val jobs = Job.entries.filter { (level.jobs[it] ?: 0) > 0 }
                .joinToString(" · ") { res.getString(R.string.game_job_chip, res.getString(GameSession.nameOf(it)), level.jobs.getValue(it)) }
            Text(jobs, style = Bento.type.small, color = c.ink3, maxLines = lines(2))
        }
    }
}

// ---- The job bar

// The job bar's texts, as drawn and as measured for its form (a keycap's as `Keycap` draws it).
private val nameStyle: TextStyle @Composable @ReadOnlyComposable get() = Bento.type.strong.copy(fontSize = 15.sp)
private val countStyle: TextStyle @Composable @ReadOnlyComposable get() = Bento.type.small
private val labelStyle: TextStyle @Composable @ReadOnlyComposable
    get() = Bento.type.small.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
private val smallCountStyle: TextStyle @Composable @ReadOnlyComposable
    get() = Bento.type.help.copy(fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
private val endStyle: TextStyle @Composable @ReadOnlyComposable get() = Bento.type.strong.copy(fontSize = 14.5.sp)
private val keyStyle: TextStyle @Composable @ReadOnlyComposable get() = Bento.type.help.copy(fontWeight = FontWeight.Medium)

/**
 * The job bar's form in a bar [width] wide ([JobBarRules]): what each of its parts needs, measured from the widest text
 * it can show at the text size in use (every job's name, beside the disc and under it, "None here" and every count a
 * level can give, both of the end button's words), so the form stays as a count goes down or the end button asks again.
 */
@Composable
private fun jobBarForm(width: Dp): JobBarRules.Form {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val names = Job.entries.map { stringResource(GameSession.nameOf(it)) }
    val counts = listOf(stringResource(R.string.game_job_none)) + (1..MOST_JOBS).map { pluralStringResource(R.plurals.game_job_left, it, it) }
    val keys = Job.entries.indices.map { "${it + 1}" }
    val ends = listOf(stringResource(R.string.game_end_round), stringResource(R.string.game_end_round_again))
    val name = nameStyle
    val count = countStyle
    val small = smallCountStyle
    val label = labelStyle
    val end = endStyle
    val key = keyStyle
    val needs = remember(measurer, density, names, counts, ends, name, count, small, label, end, key) {
        fun widest(texts: List<String>, style: TextStyle): Float =
            with(density) { texts.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }.toDp().value }
        JobBarRules.needs(name = max(widest(names, name), widest(counts, count)), key = widest(keys, key), label = widest(names, label),
            small = widest(counts, small), end = widest(ends, end))
    }
    return JobBarRules.form(width.value - 2 * JobBarRules.PAD, needs)
}

/**
 * The five job buttons and "Let them all go home", in the form the bar's room holds ([jobBarForm]): names and keycaps,
 * names, the name and the count under the disc, or the counts alone with the name in what each says; the end button's
 * words go before the names do.
 */
@Composable
private fun JobBar(s: GameSession) {
    val c = Bento.colors
    val left = s.shown.left
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val form = jobBarForm(maxWidth)
        Row(Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(horizontal = JobBarRules.PAD.dp, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(JobBarRules.GAP.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(JobBarRules.GAP.dp), verticalAlignment = Alignment.CenterVertically) {
                Job.entries.forEachIndexed { i, job ->
                    JobButton(s, job, left[i], "${i + 1}", form.jobs, Modifier.weight(1f, fill = false).width(JobBarRules.BUTTON.dp))
                }
            }
            val interaction = remember { MutableInteractionSource() }
            val confirm = s.confirm
            val label = stringResource(if (confirm) R.string.game_end_round_again else R.string.game_end_round)
            val named = form.words
            Row(Modifier.testTag("end-round").heightIn(min = 48.dp)
                .states(interaction, radius = 12.dp)
                .border(2.dp, if (confirm) c.accent else c.edge.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .background(if (confirm) c.soft else c.surface, RoundedCornerShape(12.dp))
                .clickable(interaction, indication = null, enabled = s.phase == Phase.PLAY, role = Role.Button) { s.endRound() }
                .semantics { if (!named) contentDescription = label }
                .padding(horizontal = if (named) JobBarRules.END_SIDE.dp else JobBarRules.BARE_SIDE.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(JobBarRules.END_GAP.dp)) {
                PathIcon(ICON_HOME, if (s.phase == Phase.PLAY) c.primary else c.ink3, JobBarRules.END_SYMBOL.dp)
                if (named) Text(label, style = endStyle, color = if (s.phase == Phase.PLAY) c.primary else c.ink3, maxLines = lines())
            }
        }
    }
}

/**
 * One job's button: its disc and symbol, and as [form] has it its name and how many are left and its key, the name and
 * the count under the disc, or the count alone (its name in what it says); the chosen one stands out.
 */
@Composable
private fun JobButton(s: GameSession, job: Job, left: Int, key: String, form: JobForm, modifier: Modifier) {
    val c = Bento.colors
    val interaction = remember { MutableInteractionSource() }
    val chosen = s.job == job
    val none = left <= 0
    val name = stringResource(GameSession.nameOf(job))
    val count = if (none) stringResource(R.string.game_job_none) else pluralStringResource(R.plurals.game_job_left, left, left)
    val said = stringResource(R.string.game_job_desc, name, count, key)
    val shape = RoundedCornerShape(14.dp)
    val disc = when { none -> c.sunk; chosen -> c.accent; else -> c.soft }
    val ink = when { none -> c.ink3; chosen -> c.onPrimary; else -> c.accent }
    val base = modifier.testTag("job:${job.name}").heightIn(min = 64.dp)
        .states(interaction, radius = 14.dp)
        .border(2.dp, when { chosen -> c.accent; none -> c.line; else -> Color.Transparent }, shape)
        .background(when { chosen -> c.panel; none -> Color.Transparent; else -> c.surface }, shape)
        .clickable(interaction, indication = null, role = Role.Button) { s.choose(job) }
        .semantics { selected = chosen; contentDescription = said }
    val circle = @Composable {
        Box(Modifier.size(JobBarRules.DISC.dp).background(disc, CircleShape), contentAlignment = Alignment.Center) { PathIcon(JOB_ICONS.getValue(job), ink, 22.dp) }
    }
    if (form == JobForm.COUNTS || form == JobForm.STACKED) {
        Column(base.padding(horizontal = JobBarRules.COUNTED_SIDE.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            circle()
            if (form == JobForm.STACKED) Text(name, style = labelStyle, color = if (chosen) c.accent else c.ink, maxLines = lines())
            Text(count, style = smallCountStyle, color = c.ink3, maxLines = lines())
        }
        return
    }
    Row(base.padding(start = JobBarRules.NAMED_START.dp, end = JobBarRules.NAMED_END.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(JobBarRules.NAMED_GAP.dp)) {
        circle()
        Column(Modifier.weight(1f, fill = false)) {
            Text(name, style = nameStyle, color = if (chosen) c.accent else c.ink, maxLines = lines())
            Text(count, style = countStyle, color = c.ink3, maxLines = lines())
        }
        if (form == JobForm.KEYCAPS) Keycap(key)
    }
}
