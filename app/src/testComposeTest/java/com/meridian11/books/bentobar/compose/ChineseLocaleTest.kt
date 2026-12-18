package com.meridian11.books.bentobar.compose

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Access
import com.meridian11.books.bentobar.items.AttentionController
import com.meridian11.books.bentobar.items.AttentionMenu
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.LookPage
import com.meridian11.books.bentobar.ui.SettingsTheme
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.util.Fmt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "zh-rCN-w1180dp-h1900dp-mdpi")
class ChineseLocaleTest {
    @get:Rule val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val setupBefore = Setup.state.value
    private lateinit var storeBefore: BarConfig

    private object Host : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) {}
    }

    @Before
    fun setUp() {
        Env.init(app)
        storeBefore = Store.config.value
        AttentionController.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        AttentionController.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
        Setup.state.value = setupBefore
        Store.update { storeBefore }
    }

    @Test
    fun lookPageDisplaysSimplifiedChineseAndLanguageSwitcher() {
        rule.setContent {
            SettingsTheme(dark = false) {
                LookPage()
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("项目样式").assertIsDisplayed()
        rule.onNodeWithText("演示模式").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("语言").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("应用语言").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("跟随系统").assertCountEquals(2)
        rule.onAllNodesWithText("跟随系统")[1].performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("简体中文").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("English").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun attentionMenuDisplaysSimplifiedChineseWhenCameraAllowed() {
        val item = ItemConfig("attention-1", "attention", Section.SHOWN)
        Setup.state.value = setupBefore.copy(access = setOf(Access.CAMERA))
        Store.update { BarConfig(items = listOf(item)) }
        rule.setContent {
            MenuSurface(336.dp, 900.dp, null) {
                AttentionMenu(item, Host)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("注意力监测").assertIsDisplayed()
        rule.onNodeWithText("开始监测").assertIsDisplayed()
        rule.onNodeWithText("校准当前坐姿").assertIsDisplayed()
    }

    @Test
    fun chineseResourcesAndFmtFormatsAreConsistent() {
        assertEquals("云剪切板", app.getString(R.string.item_cloud_clipboard_title))
        assertEquals("远程键盘映射", app.getString(R.string.item_remote_keyboard_title))
        assertTrue(app.getString(R.string.item_holiday_title).contains("节日"))

        val zhWords = Fmt.Words(
            percent = { app.getString(R.string.common_percent, it) },
            byteUnit = { app.resources.getStringArray(R.array.fmt_units_bytes)[it] },
            rateUnit = { app.resources.getStringArray(R.array.fmt_units_rate)[it] },
            daysHours = { d, h -> app.getString(R.string.fmt_days_hours, d, h) },
            hoursMinutes = { h, m -> app.getString(R.string.fmt_hours_minutes, h, m) },
            minutes = { app.getString(R.string.fmt_minutes, it) },
            seconds = { app.getString(R.string.fmt_seconds, it) },
            aloud = { d, h, m, s ->
                val parts = listOfNotNull(
                    (d.takeIf { it > 0 })?.let { app.resources.getQuantityString(R.plurals.common_days, it.toInt(), it.toInt()) },
                    (h.takeIf { it > 0 })?.let { app.resources.getQuantityString(R.plurals.common_hours, it.toInt(), it.toInt()) },
                    (m.takeIf { it > 0 })?.let { app.resources.getQuantityString(R.plurals.common_minutes, it.toInt(), it.toInt()) },
                    (s.takeIf { it > 0 || (d == 0L && h == 0L && m == 0L) })?.let { app.resources.getQuantityString(R.plurals.common_seconds, it.toInt(), it.toInt()) },
                )
                parts.reduce { a, b -> app.getString(R.string.fmt_spoken_pair, a, b) }
            },
        )
        assertEquals("1小时5分钟", zhWords.aloud(0, 1, 5, 0))
        assertEquals("1h 05m", zhWords.hoursMinutes(1, 5))
        assertEquals("1h 05m", Fmt.duration(3_900_000L))
    }
}
