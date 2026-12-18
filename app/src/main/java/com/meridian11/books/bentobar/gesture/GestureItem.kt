package com.meridian11.books.bentobar.gesture

import androidx.compose.runtime.Composable
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.ItemGroup
import com.meridian11.books.bentobar.items.ItemState
import com.meridian11.books.bentobar.items.ItemType
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.items.Settle
import com.meridian11.books.bentobar.items.Tone
import com.meridian11.books.bentobar.util.Sym

/**
 * Status bar item showing 4-finger touchpad gesture status and providing quick popup controls.
 */
object GestureItem : ItemType(
    type = "gesture",
    titleRes = R.string.item_gesture_title,
    icon = Sym.TRACKPAD_INPUT,
    blurbRes = R.string.item_gesture_desc,
) {
    override val group: ItemGroup = ItemGroup.TOOLS

    override fun state(item: ItemConfig): ItemState {
        val cfg = GestureController.config.value
        val st = GestureController.status.value
        val shortText = when {
            !cfg.enabled -> Env.str(R.string.gesture_bar_off)
            st.daemonRunning && st.paused -> Env.str(R.string.gesture_bar_paused)
            st.daemonRunning -> Env.str(R.string.gesture_bar_on)
            else -> Env.str(R.string.gesture_bar_wait)
        }
        return ItemState(
            icon = Sym.TRACKPAD_INPUT,
            filled = st.daemonRunning && !st.paused,
            text = shortText,
            desc = "$title: $shortText",
            active = st.daemonRunning && !st.paused,
            tone = if (cfg.enabled && !st.daemonRunning) Tone.WARN else Tone.NORMAL,
        )
    }

    override fun onLive() {
        GestureController.refreshShizuku()
    }

    override fun settle(why: Settle) {
        when (why) {
            Settle.SERVICE_STARTED -> GestureController.refreshShizuku()
            Settle.SERVICE_ENDING -> GestureController.onServiceStopping()
            Settle.LEFT_LAYOUT -> Unit
        }
    }

    override val menu: @Composable (item: ItemConfig, host: MenuHost) -> Unit = { _, host ->
        GesturePopupMenu(host)
    }

    override val options: @Composable (item: ItemConfig, set: (ItemConfig) -> Unit) -> Unit = { _, _ ->
        GestureItemOptions()
    }
}
