package com.meridian11.books.bentobar.compose

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.meridian11.books.bentobar.items.AttentionCameraEvent
import com.meridian11.books.bentobar.items.AttentionCameraSource
import com.meridian11.books.bentobar.items.AttentionController
import com.meridian11.books.bentobar.items.AttentionItem
import com.meridian11.books.bentobar.items.AttentionMenu
import com.meridian11.books.bentobar.items.AttentionPose
import com.meridian11.books.bentobar.items.AttentionRunState
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.FaceAnalyzer
import com.meridian11.books.bentobar.items.FaceSample
import com.meridian11.books.bentobar.items.HandAnalyzer
import com.meridian11.books.bentobar.items.HandFrameSample
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.Setup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(sdk = [37], qualifiers = "w600dp-h1200dp-mdpi")
class AttentionMenuTest {
    @get:Rule val rule = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val item = ItemConfig("attention-1", "attention", Section.SHOWN)

    private class FakeCamera : AttentionCameraSource {
        var opens = 0
        var closes = 0
        var onFrame: ((Bitmap, Long) -> Unit)? = null
        override fun open(onState: (AttentionCameraEvent) -> Unit, onFrame: (Bitmap, Long) -> Unit) {
            opens++
            this.onFrame = onFrame
            onState(AttentionCameraEvent.STREAMING)
        }
        override fun close() { closes++ }
    }

    private class FakeAnalyzer(var sample: FaceSample) : FaceAnalyzer {
        override fun analyze(bitmap: Bitmap, timestampMs: Long): FaceSample = sample
        override fun close() {}
    }

    private class FakeHandAnalyzer : HandAnalyzer {
        override fun analyze(bitmap: Bitmap, timestampMs: Long): HandFrameSample = HandFrameSample()
        override fun close() {}
    }

    private class FakeFgs : AttentionController.FgsControl {
        var starts = 0
        var stops = 0
        override fun start(statusText: String, onReady: () -> Unit): Boolean {
            starts++
            onReady()
            return true
        }
        override fun update(statusText: String) {}
        override fun stop() { stops++ }
    }

    private object Host : MenuHost {
        override fun close() {}
        override fun openItemSettings(id: String) {}
        override fun afterClose(action: () -> Unit) {}
    }

    private lateinit var fakeCamera: FakeCamera
    private lateinit var fakeAnalyzer: FakeAnalyzer
    private lateinit var fakeFgs: FakeFgs

    private val camBefore = AttentionController.cameraFactory
    private val analyzerBefore = AttentionController.analyzerFactory
    private val handAnalyzerBefore = AttentionController.handAnalyzerFactory
    private val fgsBefore = AttentionController.fgsControl
    private val permBefore = AttentionController.permissionCheck
    private val unlockedBefore = AttentionController.unlockedCheck
    private val setupBefore = Setup.state.value

    @Before fun setUp() {
        Env.init(context)
        AttentionController.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
        AttentionItem.debug(listOf("off"))
        Store.update { BarConfig(items = listOf(item)) }
        fakeCamera = FakeCamera()
        fakeAnalyzer = FakeAnalyzer(
            FaceSample(
                present = true,
                pose = AttentionPose(0f, -5f, 0f, -0.1f),
                boxLeft = 0.3f,
                boxTop = 0.2f,
                boxRight = 0.7f,
                boxBottom = 0.8f,
            ),
        )
        fakeFgs = FakeFgs()
        AttentionController.cameraFactory = { fakeCamera }
        AttentionController.analyzerFactory = { fakeAnalyzer }
        AttentionController.handAnalyzerFactory = { FakeHandAnalyzer() }
        AttentionController.fgsControl = fakeFgs
        AttentionController.permissionCheck = { true }
        AttentionController.unlockedCheck = { true }
        shadowOf(context).grantPermissions(Manifest.permission.CAMERA)
        Setup.state.value = setupBefore.copy(access = setOf(Access.CAMERA))
    }

    @After fun tearDown() {
        AttentionController.resetForTest()
        shadowOf(Looper.getMainLooper()).idle()
        AttentionController.cameraFactory = camBefore
        AttentionController.analyzerFactory = analyzerBefore
        AttentionController.handAnalyzerFactory = handAnalyzerBefore
        AttentionController.fgsControl = fgsBefore
        AttentionController.permissionCheck = permBefore
        AttentionController.unlockedCheck = unlockedBefore
        AttentionItem.debug(listOf("off"))
        Setup.state.value = setupBefore
        Store.update { BarConfig() }
    }

    @Test fun withoutPermissionShowsAllowPromptAndStartsNothing() {
        Setup.state.value = setupBefore.copy(access = emptySet())
        rule.setContent {
            MenuSurface(336.dp, 900.dp, null) {
                AttentionMenu(item, Host)
            }
        }
        rule.onNodeWithText(context.getString(R.string.access_camera_allow)).assertIsDisplayed()
        assertEquals(0, fakeCamera.opens)
    }

    @Test fun startPauseCalibrateAndCollapsiblePreviewWorkWithFakes() {
        rule.setContent {
            MenuSurface(336.dp, 900.dp, null) {
                AttentionMenu(item, Host)
            }
        }
        AttentionController.onBarLive()
        rule.waitForIdle()

        val startText = context.getString(R.string.attention_menu_start)
        val pauseText = context.getString(R.string.attention_menu_pause)
        val calibrateText = context.getString(R.string.attention_menu_calibrate)
        val resetCalText = context.getString(R.string.attention_menu_reset_cal)
        val previewToggleText = context.getString(R.string.attention_menu_preview_toggle)
        val previewWaitingText = context.getString(R.string.attention_menu_preview_waiting)
        assertEquals("Start", startText)
        assertEquals("Pause", pauseText)
        assertEquals("Calibrate", calibrateText)

        // Default is OFF; preview is collapsed by default.
        rule.onNodeWithText(startText).assertIsDisplayed()
        rule.onNodeWithText(calibrateText).assertIsNotEnabled()
        rule.onNodeWithText(previewWaitingText).assertDoesNotExist()

        // Start monitoring -> starts FGS & Camera2 fake.
        rule.onNodeWithText(startText).performClick()
        rule.waitForIdle()
        assertEquals(1, fakeFgs.starts)
        assertEquals(1, fakeCamera.opens)
        assertEquals(AttentionRunState.RUNNING, AttentionController.state.value.runState)
        rule.onNodeWithText(pauseText).assertIsDisplayed()

        // Deliver a frame and let background ML thread post result.
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        fakeCamera.onFrame?.invoke(bmp, 1_000L)
        rule.waitUntil(timeoutMillis = 3_000L) {
            shadowOf(Looper.getMainLooper()).idle()
            AttentionController.state.value.lastPose != null
        }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.attention_menu_head_pose)).assertIsDisplayed()
        rule.onNodeWithText(calibrateText).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertTrue(AttentionController.state.value.calibration.custom)
        rule.onNodeWithText(resetCalText).assertIsDisplayed()

        // Expand preview -> displays preview container; collapse -> hides it again.
        rule.onNodeWithText(previewToggleText).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(previewWaitingText).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(previewToggleText).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(previewWaitingText).assertDoesNotExist()

        // Pause monitoring -> stops camera & FGS.
        rule.onNodeWithText(pauseText).performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(AttentionController.state.value.userEnabled)
        assertEquals(1, fakeCamera.closes)
        assertEquals(1, fakeFgs.stops)
    }
}
