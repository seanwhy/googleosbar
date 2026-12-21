package com.meridian11.books.bentobar.compose

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.MenuSurface
import com.meridian11.books.bentobar.bar.PopupLayoutRules
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.LinkWatch
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.items.NetworkDiagController
import com.meridian11.books.bentobar.items.NetworkMenuContent
import com.meridian11.books.bentobar.items.NetworkRules
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "w1180dp-h1900dp-mdpi")
class NetworkPanelTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private object DummyHost : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) { action() }
    }

    @Before
    fun setUp() {
        Env.init(app)
        NetworkDiagController.resetForTest()
        LinkWatch.debug(listOf("stage", "wifi"))
    }

    @After
    fun tearDown() {
        NetworkDiagController.resetForTest()
        LinkWatch.debug(listOf("off"))
    }

    @Test
    fun fullRootNetworkMenuDisplaysAllFourModulesAndExpandsPorts() {
        NetworkDiagController.stageFullSample()
        val layout = PopupLayoutRules.resolve(
            PopupSpec.workspace(700),
            screenWidthDp = 1180,
            screenHeightDp = 1900,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        rule.setContent {
            MenuSurface(layout, null) {
                NetworkMenuContent(ItemConfig("net-1", "network"), DummyHost)
            }
        }
        rule.waitForIdle()

        // 1. Overview tab: Wi-Fi radio + per-interface rates + Live Top 5 apps + Quick ops
        rule.onNode(hasText("Studio-5G")).assertExists()
        rule.onNode(hasText("wlan0")).assertExists()
        rule.onNode(hasText("tun0")).assertExists()
        rule.onNode(hasText("Browser")).assertExists()
        rule.onNode(hasText("192.0.2.10:5555")).assertExists()
        rule.onNode(hasText("127.0.0.1:8080")).assertExists()
        rule.onNode(hasText(app.getString(R.string.network_ops_reconnect))).assertExists()

        // 2. Switch to Diagnostics tab: 3-hop latency + virtualized listening ports
        rule.onNode(hasText(app.getString(R.string.network_tab_diagnostics))).performClick()
        rule.waitForIdle()
        rule.onNode(hasText("192.0.2.1")).assertExists()
        rule.onNode(hasText("1.1.1.1")).assertExists()
        rule.onNode(hasText("198.51.100.5")).assertExists()
        rule.onNode(hasText("TCP *:5555")).assertExists()
    }

    @Test
    fun nonRootNetworkMenuFallsBackGracefully() {
        NetworkDiagController.setStateForTest(NetworkRules.NetworkDiagSnapshot(suChecked = true, suGranted = false))
        rule.setContent {
            MenuSurface(340.dp, 1800.dp, null) {
                NetworkMenuContent(ItemConfig("net-1", "network"), DummyHost)
            }
        }
        rule.waitForIdle()

        // Standard addresses section + non-root usage opt-in stay intact; root sections stay hidden.
        rule.onNode(hasText(app.getString(R.string.network_link_ipv4))).assertIsDisplayed()
        rule.onNode(hasText(app.getString(R.string.network_radio_title), ignoreCase = true)).assertDoesNotExist()
        rule.onNode(hasText(app.getString(R.string.network_ops_reconnect))).assertDoesNotExist()
    }
}
