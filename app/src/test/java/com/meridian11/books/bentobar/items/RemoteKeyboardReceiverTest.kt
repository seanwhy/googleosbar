package com.meridian11.books.bentobar.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteKeyboardReceiverTest {
    private class FakeHost(
        var unlocked: Boolean = true,
        var setTextResult: Boolean = true,
        var pasteResult: Boolean = true,
        var openUrlResult: Boolean = true,
    ) : ReceiveHost {
        val inserted = mutableListOf<String>()
        var pasteAttempts = 0
        val copied = mutableListOf<String>()
        val openedUrls = mutableListOf<String>()
        val toasts = mutableListOf<String>()

        override fun isUnlockedAndInteractive(): Boolean = unlocked

        override fun insertTextAtFocus(text: String): Boolean {
            inserted.add(text)
            return setTextResult
        }

        override fun pasteClipboardIntoFocus(): Boolean {
            pasteAttempts++
            return pasteResult
        }

        override fun writeClipboard(text: String): Boolean {
            copied.add(text)
            return true
        }

        override fun openUrl(url: String): Boolean {
            openedUrls.add(url)
            return openUrlResult
        }

        override fun showFeedback(message: String) {
            toasts.add(message)
        }

        override fun runOnMain(block: () -> Unit) {
            block()
        }
    }

    @Test
    fun spliceAtSelectionInsertsAndReplacesAccurately() {
        assertEquals("hello world!" to 12, RemoteKeyboardTextRules.spliceAtSelection("hello ", "world!", 6, 6))
        assertEquals("hi there!" to 8, RemoteKeyboardTextRules.spliceAtSelection("hi world!", "there", 3, 8))
        assertEquals("abcxyz" to 6, RemoteKeyboardTextRules.spliceAtSelection("abc", "xyz", -1, -1))
        assertEquals("abXYcd" to 4, RemoteKeyboardTextRules.spliceAtSelection("abcd", "XY", 2, 2))
    }

    @Test
    fun validateExternalWebUrlAllowsHttpAndHttpsOnly() {
        assertEquals("https://example.com/a?q=1", CloudClipboardProtocol.validateExternalWebUrl("  https://example.com/a?q=1 "))
        assertEquals("http://localhost:8080/", CloudClipboardProtocol.validateExternalWebUrl("http://localhost:8080/"))
        assertNull(CloudClipboardProtocol.validateExternalWebUrl("javascript:alert(1)"))
        assertNull(CloudClipboardProtocol.validateExternalWebUrl("file:///etc/passwd"))
        assertNull(CloudClipboardProtocol.validateExternalWebUrl("   "))
    }

    @Test
    fun cursorTextUsesSetTextWithoutTouchingClipboardWhenSupported() {
        val host = FakeHost(unlocked = true, setTextResult = true)
        val outcome = RemoteKeyboardReceiver.dispatchEvent(
            RemoteKeyboardEvent(seq = 1, action = "text", text = "你好世界"),
            sourceName = "Desktop",
            host = host,
        )
        assertEquals(RemoteKeyboardTextRules.ExecutionOutcome.SET_TEXT, outcome)
        assertEquals(listOf("你好世界"), host.inserted)
        assertTrue(host.copied.isEmpty())
        assertEquals(0, host.pasteAttempts)
        assertEquals(listOf("Entered text from Desktop"), host.toasts)
    }

    @Test
    fun cursorTextFallsBackToClipboardAndPasteWhenSetTextFails() {
        val host = FakeHost(unlocked = true, setTextResult = false, pasteResult = true)
        val outcome = RemoteKeyboardReceiver.dispatchEvent(
            RemoteKeyboardEvent(seq = 2, action = "text", text = "fallback"),
            sourceName = "Mac",
            host = host,
        )
        assertEquals(RemoteKeyboardTextRules.ExecutionOutcome.PASTED, outcome)
        assertEquals(listOf("fallback"), host.copied)
        assertEquals(1, host.pasteAttempts)
        assertEquals(listOf("Pasted from Mac"), host.toasts)
    }

    @Test
    fun pasteAndTextFallbackKeepClipboardAndToastWhenPasteFails() {
        val host = FakeHost(unlocked = true, setTextResult = false, pasteResult = false)
        val outcome = RemoteKeyboardReceiver.dispatchEvent(
            RemoteKeyboardEvent(seq = 3, action = "gesture", gesture = "paste", text = "clip-keep"),
            sourceName = "Mac",
            host = host,
        )
        assertEquals(RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY, outcome)
        assertEquals(listOf("clip-keep"), host.copied)
        assertEquals(1, host.pasteAttempts)
        assertEquals(listOf("Copied to clipboard; press Ctrl+V to paste"), host.toasts)
    }

    @Test
    fun clipboardAndOpenUrlActionsHandleSuccessAndFallback() {
        val host = FakeHost(unlocked = true, openUrlResult = true)
        assertEquals(
            RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY,
            RemoteKeyboardReceiver.dispatchEvent(
                RemoteKeyboardEvent(seq = 4, action = "gesture", gesture = "clipboard", text = "secret"),
                sourceName = "PC",
                host = host,
            ),
        )
        assertEquals(listOf("secret"), host.copied)

        assertEquals(
            RemoteKeyboardTextRules.ExecutionOutcome.OPENED_URL,
            RemoteKeyboardReceiver.dispatchEvent(
                RemoteKeyboardEvent(seq = 5, action = "gesture", gesture = "open-url", text = "https://example.com"),
                sourceName = "PC",
                host = host,
            ),
        )
        assertEquals(listOf("https://example.com"), host.openedUrls)

        val failHost = FakeHost(unlocked = true, openUrlResult = false)
        assertEquals(
            RemoteKeyboardTextRules.ExecutionOutcome.CLIPBOARD_ONLY,
            RemoteKeyboardReceiver.dispatchEvent(
                RemoteKeyboardEvent(seq = 6, action = "gesture", gesture = "open-url", text = "https://example.com"),
                sourceName = "PC",
                host = failHost,
            ),
        )
        assertEquals(listOf("https://example.com"), failHost.copied)
    }

    @Test
    fun lockedScreenRejectsRemoteInputAndLinkOpening() {
        val host = FakeHost(unlocked = false)
        assertEquals(
            RemoteKeyboardTextRules.ExecutionOutcome.FAILED,
            RemoteKeyboardReceiver.dispatchEvent(
                RemoteKeyboardEvent(seq = 7, action = "text", text = "blocked"),
                sourceName = "PC",
                host = host,
            ),
        )
        assertTrue(host.inserted.isEmpty())
        assertTrue(host.copied.isEmpty())
        assertTrue(host.openedUrls.isEmpty())
        assertTrue(host.toasts.isEmpty())
    }

    @Test
    fun backoffProgressionCapsAt15Seconds() {
        assertEquals(1_000L, RemoteKeyboardTextRules.nextBackoffMs(1))
        assertEquals(2_000L, RemoteKeyboardTextRules.nextBackoffMs(2))
        assertEquals(5_000L, RemoteKeyboardTextRules.nextBackoffMs(3))
        assertEquals(15_000L, RemoteKeyboardTextRules.nextBackoffMs(4))
        assertEquals(15_000L, RemoteKeyboardTextRules.nextBackoffMs(10))
    }

    @Test
    fun pollResponseDecodesNullEventsAndNonNullEvents() {
        val emptyResp = CloudClipboardProtocol.json.decodeFromString(
            RemoteKeyboardPollResponse.serializer(),
            """{"events":null,"lastSeq":0,"sourceDeviceId":null,"sourceDeviceName":null}""",
        )
        assertTrue(emptyResp.events.orEmpty().isEmpty())
        assertEquals(0L, emptyResp.lastSeq)
        assertEquals("", emptyResp.sourceDeviceId.orEmpty())
        assertEquals("", emptyResp.sourceDeviceName.orEmpty())

        val populatedResp = CloudClipboardProtocol.json.decodeFromString(
            RemoteKeyboardPollResponse.serializer(),
            """{"events":[{"seq":5,"action":"text","text":"hi"},{"seq":6,"action":"gesture","gesture":"clipboard","text":"clip"}],"lastSeq":6,"sourceDeviceId":"dev1","sourceDeviceName":"Mac"}""",
        )
        val events = populatedResp.events.orEmpty()
        assertEquals(2, events.size)
        assertEquals("text", events[0].action)
        assertEquals("hi", events[0].text)
        assertEquals("gesture", events[1].action)
        assertEquals("clipboard", events[1].gesture)
        assertEquals("clip", events[1].text)
        assertEquals(6L, populatedResp.lastSeq)
        assertEquals("Mac", populatedResp.sourceDeviceName.orEmpty())
    }
}
