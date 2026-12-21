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
import com.meridian11.books.bentobar.items.Trigger
import com.meridian11.books.bentobar.util.Sym

/**
 * Status bar item for host-side end-to-end encrypted incremental backups
 * (`restic` + `rclone`) targeting NAS and Cloud Drive independently of the Linux VM.
 */
object RootBackupItem : ItemType(
    type = RootBackupRules.TYPE,
    titleRes = R.string.item_rootbackup_title,
    icon = Sym.CLOUD_SYNC,
    blurbRes = R.string.item_rootbackup_desc,
) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 660
    override val popupSpec = PopupSpec.workspace(660)
    override val refreshMs = 15_000L
    override val canBeActive = true
    override val trigger = Trigger(R.string.trigger_rootbackup, R.string.trigger_rootbackup_short)

    override fun onLive() {
        RootBackupController.refreshIfStale()
    }

    override fun menuOpening(item: ItemConfig) {
        RootBackupController.refresh(force = true)
    }

    override fun state(item: ItemConfig): ItemState = buildState(RootBackupController.snapshot.value)

    internal fun buildState(snap: RootBackupRules.RootBackupSnapshot): ItemState {
        val summary = RootBackupRules.buildBarSummary(snap)
        val desc = when {
            !snap.checked -> Env.strOr(R.string.item_rootbackup_title, "Root backup")
            !snap.suGranted -> Env.strOr(R.string.rootbackup_desc_no_su, "Root backup unavailable (no root)")
            snap.runningNow -> Env.strOr(R.string.rootbackup_desc_running, "Backup running")
            snap.runState.lastStatus == "error" -> Env.strOr(R.string.rootbackup_desc_error, "Last backup failed")
            snap.runState.lastStatus == "ok" -> Env.strOr(R.string.rootbackup_desc_ok, "Last backup succeeded")
            else -> Env.strOr(R.string.rootbackup_desc_ready, "Root backup ready")
        }
        return ItemState(
            icon = icon,
            filled = snap.suGranted && snap.binsReady && snap.runState.lastStatus == "ok",
            text = summary.text,
            desc = desc,
            active = summary.active,
            tone = summary.tone,
            tooltip = desc,
            textLimit = 10,
        )
    }

    override val menu: @Composable (item: ItemConfig, host: MenuHost) -> Unit = { _, host ->
        RootBackupPopupMenu(host)
    }

    override val options: @Composable (item: ItemConfig, set: (ItemConfig) -> Unit) -> Unit = { _, _ ->
        RootBackupItemOptions()
    }
}
