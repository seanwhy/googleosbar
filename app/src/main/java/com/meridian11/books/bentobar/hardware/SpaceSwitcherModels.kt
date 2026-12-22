package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class SwitcherMode { WINDOW, SPACE }

enum class SwitcherItemKind { WIN, DESK, FS }

@Immutable
data class SwitcherItem(
    val kind: SwitcherItemKind,
    val id: Int,
    val pkg: String = "",
    val label: String = "",
    val count: Int = 0,
)

sealed class SwitcherEvent {
    abstract val seq: Int

    data class Show(
        override val seq: Int,
        val mode: SwitcherMode,
        val wrap: Boolean,
        val selectedIndex: Int,
        val previousIndex: Int,
        val bumpDir: Int,
        val items: List<SwitcherItem>,
    ) : SwitcherEvent()

    data class Step(
        override val seq: Int,
        val selectedIndex: Int,
        val previousIndex: Int,
        val bumpDir: Int,
    ) : SwitcherEvent()

    data class Commit(
        override val seq: Int,
        val selectedIndex: Int,
        val lingerMs: Long,
    ) : SwitcherEvent()

    data class Hide(override val seq: Int) : SwitcherEvent()
}

@Immutable
data class SwitcherHudState(
    val visible: Boolean = false,
    val seq: Int = 0,
    val mode: SwitcherMode = SwitcherMode.WINDOW,
    val wrap: Boolean = true,
    val items: List<SwitcherItem> = emptyList(),
    val selectedIndex: Int = 0,
    val previousIndex: Int = 0,
    val holding: Boolean = false,
    val bumpDir: Int = 0,
    val bumpNonce: Int = 0,
    val lingerMs: Long = 0L,
)

object SpaceSwitcherParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseLine(raw: String): SwitcherEvent? {
        val line = raw.trim()
        if (!line.startsWith('{')) return null
        val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return null
        val ev = obj["ev"]?.jsonPrimitive?.content ?: return null
        val seq = obj["seq"]?.jsonPrimitive?.intOrNull ?: return null

        return when (ev) {
            "show" -> {
                val modeStr = obj["mode"]?.jsonPrimitive?.content ?: "win"
                val mode = if (modeStr == "space") SwitcherMode.SPACE else SwitcherMode.WINDOW
                val wrap = (obj["wrap"]?.jsonPrimitive?.intOrNull ?: if (mode == SwitcherMode.WINDOW) 1 else 0) != 0
                val selected = obj["selected"]?.jsonPrimitive?.intOrNull ?: 0
                val prev = obj["prev"]?.jsonPrimitive?.intOrNull ?: selected
                val bump = obj["bump"]?.jsonPrimitive?.intOrNull ?: 0
                val arr = obj["items"] as? JsonArray ?: return null
                val items = arr.mapNotNull { elem ->
                    val itObj = elem as? JsonObject ?: return@mapNotNull null
                    val kind = when (itObj["kind"]?.jsonPrimitive?.content) {
                        "desk" -> SwitcherItemKind.DESK
                        "fs" -> SwitcherItemKind.FS
                        "win" -> SwitcherItemKind.WIN
                        else -> return@mapNotNull null
                    }
                    val id = itObj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                    val count = itObj["count"]?.jsonPrimitive?.intOrNull ?: 0
                    val label = itObj["label"]?.jsonPrimitive?.content.orEmpty()
                    val pkg = itObj["pkg"]?.jsonPrimitive?.content.orEmpty()
                    SwitcherItem(kind = kind, id = id, pkg = pkg, label = label, count = count)
                }
                if (items.isEmpty()) return null
                SwitcherEvent.Show(
                    seq = seq,
                    mode = mode,
                    wrap = wrap,
                    selectedIndex = selected.coerceIn(0, items.lastIndex),
                    previousIndex = prev.coerceIn(0, items.lastIndex),
                    bumpDir = bump.coerceIn(-1, 1),
                    items = items,
                )
            }
            "step" -> {
                val selected = obj["selected"]?.jsonPrimitive?.intOrNull ?: return null
                val prev = obj["prev"]?.jsonPrimitive?.intOrNull ?: selected
                val bump = obj["bump"]?.jsonPrimitive?.intOrNull ?: 0
                SwitcherEvent.Step(
                    seq = seq,
                    selectedIndex = selected,
                    previousIndex = prev,
                    bumpDir = bump.coerceIn(-1, 1),
                )
            }
            "commit" -> {
                val selected = obj["selected"]?.jsonPrimitive?.intOrNull ?: return null
                val linger = (obj["linger_ms"]?.jsonPrimitive?.intOrNull ?: 650).toLong().coerceIn(80L, 3_000L)
                SwitcherEvent.Commit(
                    seq = seq,
                    selectedIndex = selected,
                    lingerMs = linger,
                )
            }
            "hide" -> SwitcherEvent.Hide(seq = seq)
            else -> null
        }
    }
}

object SpaceSwitcherReducer {
    fun reduce(state: SwitcherHudState, event: SwitcherEvent): SwitcherHudState {
        if (event.seq < state.seq) return state
        return when (event) {
            is SwitcherEvent.Show -> {
                val maxIdx = (event.items.size - 1).coerceAtLeast(0)
                val bumpNonce = if (event.bumpDir != 0) state.bumpNonce + 1 else state.bumpNonce
                SwitcherHudState(
                    visible = event.items.isNotEmpty(),
                    seq = event.seq,
                    mode = event.mode,
                    wrap = event.wrap,
                    items = event.items,
                    selectedIndex = event.selectedIndex.coerceIn(0, maxIdx),
                    previousIndex = event.previousIndex.coerceIn(0, maxIdx),
                    holding = true,
                    bumpDir = event.bumpDir,
                    bumpNonce = bumpNonce,
                    lingerMs = 0L,
                )
            }
            is SwitcherEvent.Step -> {
                if (state.items.isEmpty() || event.seq != state.seq) return state
                val maxIdx = state.items.lastIndex
                val bumpNonce = if (event.bumpDir != 0) state.bumpNonce + 1 else state.bumpNonce
                state.copy(
                    visible = true,
                    selectedIndex = event.selectedIndex.coerceIn(0, maxIdx),
                    previousIndex = event.previousIndex.coerceIn(0, maxIdx),
                    holding = true,
                    bumpDir = event.bumpDir,
                    bumpNonce = bumpNonce,
                )
            }
            is SwitcherEvent.Commit -> {
                if (state.items.isEmpty() || event.seq != state.seq) return state
                val maxIdx = state.items.lastIndex
                state.copy(
                    visible = true,
                    selectedIndex = event.selectedIndex.coerceIn(0, maxIdx),
                    holding = false,
                    bumpDir = 0,
                    lingerMs = event.lingerMs,
                )
            }
            is SwitcherEvent.Hide -> {
                if (event.seq < state.seq) return state
                state.copy(
                    visible = false,
                    holding = false,
                    bumpDir = 0,
                    lingerMs = 0L,
                )
            }
        }
    }
}

object SpaceSwitcherLabels {
    fun disambiguateLabels(items: List<SwitcherItem>, baseTitles: List<String>): List<String> {
        val counts = HashMap<String, Int>()
        for (it in items) {
            if (it.kind == SwitcherItemKind.WIN && it.pkg.isNotEmpty()) {
                counts[it.pkg] = (counts[it.pkg] ?: 0) + 1
            }
        }
        val seen = HashMap<String, Int>()
        return items.mapIndexed { idx, item ->
            val base = baseTitles.getOrElse(idx) { item.label.ifEmpty { item.pkg } }
            if (item.kind == SwitcherItemKind.WIN && item.pkg.isNotEmpty() && (counts[item.pkg] ?: 0) > 1) {
                val n = (seen[item.pkg] ?: 0) + 1
                seen[item.pkg] = n
                "$base #$n"
            } else {
                base
            }
        }
    }

    fun neighborIndices(selectedIndex: Int, size: Int, wrap: Boolean): Pair<Int?, Int?> {
        if (size <= 1) return null to null
        val cur = selectedIndex.coerceIn(0, size - 1)
        val prev = when {
            cur > 0 -> cur - 1
            wrap -> size - 1
            else -> null
        }
        val next = when {
            cur + 1 < size -> cur + 1
            wrap -> 0
            else -> null
        }
        return prev to next
    }
}
