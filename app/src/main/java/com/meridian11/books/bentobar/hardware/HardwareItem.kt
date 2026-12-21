package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Composable
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.ItemGroup
import com.meridian11.books.bentobar.items.ItemState
import com.meridian11.books.bentobar.items.ItemType
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.items.Tone
import com.meridian11.books.bentobar.util.Sym

/**
 * Status bar item showing the state of companion hardware modules (touchpad proxy,
 * lid-closed keep-awake, and Gemini lightbar) with one-click quick controls.
 */
object HardwareItem : ItemType(
    type = "hardware",
    titleRes = R.string.item_hardware_title,
    icon = Sym.TUNE,
    blurbRes = R.string.item_hardware_desc,
) {
    override val group: ItemGroup = ItemGroup.TOOLS
    override val refreshMs: Long = 10_000L
    override val menuWidthDp: Int = 540
    override val popupSpec: PopupSpec = PopupSpec.grid(540)

    override fun state(item: ItemConfig): ItemState {
        val snap = HardwareController.snapshot.value
        val shortText: String
        val tone: Tone
        val active: Boolean
        when {
            !snap.checked -> {
                shortText = Env.str(R.string.hardware_bar_ready)
                tone = Tone.NORMAL
                active = false
            }
            !snap.suGranted -> {
                shortText = Env.str(R.string.hardware_bar_no_su)
                tone = Tone.WARN
                active = false
            }
            !snap.anyInstalled -> {
                shortText = Env.str(R.string.hardware_bar_none)
                tone = Tone.NORMAL
                active = false
            }
            snap.awake.thermalTripped -> {
                shortText = Env.str(R.string.hardware_bar_hot)
                tone = Tone.WARN
                active = true
            }
            else -> {
                shortText = Env.str(R.string.hardware_bar_active_fmt, snap.runningCount, snap.installedCount)
                tone = Tone.NORMAL
                active = snap.runningCount > 0
            }
        }
        return ItemState(
            icon = Sym.TUNE,
            filled = active,
            text = shortText,
            desc = "$title: $shortText",
            active = active,
            tone = tone,
        )
    }

    override fun onLive() {
        HardwareController.refreshIfStale()
    }

    override fun menuOpening(item: ItemConfig) {
        HardwareController.refreshIfStale()
    }

    override val menu: @Composable (item: ItemConfig, host: MenuHost) -> Unit = { item, host ->
        HardwarePopupMenu(host, itemId = item.id)
    }

    override val options: @Composable (item: ItemConfig, set: (ItemConfig) -> Unit) -> Unit = { _, _ ->
        HardwareItemOptions()
    }
}
