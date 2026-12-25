package com.meridian11.books.bentobar.items

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LiveClipboardSyncTest {
    @Test
    fun canonicalHashMatchesDeterministicFormat() {
        val h1 = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "abc")
        val h2 = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "abc")
        val h3 = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "abd")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
        assertTrue(h1 != h3)

        val hWin = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "a\r\nb\rc")
        val hUnix = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "a\nb\nc")
        assertEquals(hUnix, hWin)

        val htmlWin = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_HTML, text = "a\r\nb", html = "<p>a\r\nb</p>")
        val htmlUnix = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_HTML, text = "a\nb", html = "<p>a\nb</p>")
        assertEquals(htmlUnix, htmlWin)

        val f1 = LiveClipboardRules.canonicalHash(
            LiveClipProtocol.KIND_FILES,
            files = listOf(LiveClipboardRules.FileHashRef("a.pdf", 10, "/x/a.pdf")),
        )
        assertEquals(64, f1.length)
    }

    @Test
    fun echoGuardSuppressesEchoAndDeduplicatesRevId() {
        val guard = LiveClipboardRules.EchoGuard()
        guard.markApplied("hash-1", nowMs = 1_000L)
        assertTrue(guard.isEcho("hash-1", nowMs = 2_500L))
        assertFalse(guard.isEcho("hash-1", nowMs = 5_000L))
        assertFalse(guard.isEcho("hash-2", nowMs = 1_500L))

        assertFalse(guard.markRevSeen("rev-a"))
        assertTrue(guard.markRevSeen("rev-a"))
        assertFalse(guard.markRevSeen("rev-b"))
    }

    @Test
    fun echoGuardSuppressesPersistentDuplicatesAndHtmlDowngrade() {
        val guard = LiveClipboardRules.EchoGuard()
        val htmlHash = LiveClipboardRules.canonicalHash(
            LiveClipProtocol.KIND_HTML,
            text = "hello\nworld",
            html = "<p>hello\nworld</p>",
        )
        val plainHash = LiveClipboardRules.canonicalHash(
            LiveClipProtocol.KIND_TEXT,
            text = "hello\r\nworld",
        )
        guard.markAppliedSnapshot(LiveClipProtocol.KIND_HTML, htmlHash, plainText = "hello\nworld", nowMs = 1_000L)
        assertTrue(guard.isCurrentContent(htmlHash))
        assertFalse(guard.isCurrentContent(plainHash))
        assertTrue(guard.shouldSuppressLocal(LiveClipProtocol.KIND_HTML, htmlHash, nowMs = 60_000L))
        assertTrue(guard.shouldSuppressLocal(LiveClipProtocol.KIND_TEXT, plainHash, nowMs = 60_000L))

        val otherHash = LiveClipboardRules.canonicalHash(LiveClipProtocol.KIND_TEXT, text = "different")
        assertFalse(guard.shouldSuppressLocal(LiveClipProtocol.KIND_TEXT, otherHash, nowMs = 60_000L))
    }

    @Test
    fun ctrlVAndCtrlCMatching() {
        assertTrue(
            LiveClipboardRules.isPlainCtrlV(
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = true, alt = false, shift = false, meta = false,
            )
        )
        assertFalse(
            LiveClipboardRules.isPlainCtrlV(
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = true, alt = false, shift = true, meta = false,
            )
        )
        assertTrue(
            LiveClipboardRules.isPlainMetaV(
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = false, alt = false, shift = false, meta = true,
            )
        )
        assertTrue(LiveClipboardRules.isDarwinTarget("darwin", "", null))
        assertTrue(LiveClipboardRules.isDarwinTarget("", "macOS", null))
        assertFalse(LiveClipboardRules.isDarwinTarget("windows", "win32", null))
        assertTrue(
            LiveClipboardRules.isRemotePasteShortcut(
                targetIsDarwin = true,
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = false, alt = false, shift = false, meta = true,
            )
        )
        assertFalse(
            LiveClipboardRules.isRemotePasteShortcut(
                targetIsDarwin = false,
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = false, alt = false, shift = false, meta = true,
            )
        )
        assertTrue(
            LiveClipboardRules.isRemotePasteShortcut(
                targetIsDarwin = false,
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0,
                ctrl = true, alt = false, shift = false, meta = false,
            )
        )
        assertTrue(
            LiveClipboardRules.isPlainCtrlC(
                KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_C, 0,
                ctrl = true, alt = false, shift = false, meta = false,
            )
        )
    }

    @Test
    fun pruneCacheDirRespectsProtectionAndLimits() {
        val base = Files.createTempDirectory("liveclip-test").toFile()
        try {
            fun make(rev: String, size: Int, ageMs: Long): File {
                val d = File(base, rev).apply { mkdirs() }
                File(d, "f.bin").writeBytes(ByteArray(size))
                d.setLastModified(100_000L - ageMs)
                return d
            }
            val exp = make("rev-exp", 10, 5_000L)
            val prot = make("rev-prot", 100, 4_000L)
            val old = make("rev-old", 100, 500L)
            val fresh = make("rev-fresh", 40, 10L)

            LiveClipboardRules.pruneCacheDir(
                baseDir = base,
                maxBytes = 150L,
                maxAgeMs = 2_000L,
                protectedRev = "rev-prot",
                nowMs = 100_000L,
            )
            assertFalse(exp.exists())
            assertTrue(prot.exists())
            assertFalse(old.exists())
            assertTrue(fresh.exists())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun pruneCacheDirHandlesFlatFilesAndProtectedNames() {
        val base = Files.createTempDirectory("liveclip-flat-test").toFile()
        try {
            val exp = File(base, "expired.bin").apply { writeBytes(ByteArray(20)); setLastModified(90_000L) }
            val legacyDir = File(base, "rev-legacy").apply { mkdirs() }
            File(legacyDir, "old.bin").writeBytes(ByteArray(100))
            legacyDir.setLastModified(99_200L)
            val prot = File(base, "big.exe").apply { writeBytes(ByteArray(100)); setLastModified(95_000L) }
            val fresh = File(base, "fresh.pdf").apply { writeBytes(ByteArray(40)); setLastModified(99_900L) }

            LiveClipboardRules.pruneCacheDir(
                baseDir = base,
                maxBytes = 150L,
                maxAgeMs = 2_000L,
                nowMs = 100_000L,
                protectedNames = setOf("big.exe"),
            )
            assertFalse(exp.exists())
            assertFalse(legacyDir.exists())
            assertTrue(prot.exists())
            assertTrue(fresh.exists())

            val alt = LiveClipboardRules.uniqueFileInDir(base, "fresh.pdf")
            assertEquals("fresh (2).pdf", alt.name)
            assertEquals(base.absolutePath, alt.parentFile?.absolutePath)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun rustdeskSentinelAndDocumentsUiHelpers() {
        assertTrue(LiveClipboardRules.isTransientSentinelFile(".rustdesk_94adcdc8-1067-474b-81fe-e5d07a71d971", 0L))
        assertTrue(LiveClipboardRules.isTransientSentinelFile(" .RUSTDESK_abc ", 0L))
        assertFalse(LiveClipboardRules.isTransientSentinelFile(".rustdesk_abc", 10L))
        assertFalse(LiveClipboardRules.isTransientSentinelFile("report.xml", 0L))

        assertTrue(LiveClipboardRules.isDocumentsUiPackage("com.google.android.documentsui"))
        assertTrue(LiveClipboardRules.isDocumentsUiPackage("com.android.documentsui"))
        assertFalse(LiveClipboardRules.isDocumentsUiPackage("com.android.chrome"))
        assertFalse(LiveClipboardRules.isDocumentsUiPackage(null))

        assertTrue(LiveClipboardRules.isMediaStoreUriString("content://media/external/file/38525"))
        assertFalse(LiveClipboardRules.isMediaStoreUriString("content://com.meridian11.books.bentobar.liveclip/live_clip_downloads/a.xml"))
        assertFalse(LiveClipboardRules.isMediaStoreUriString(null))
    }

    @Test
    fun liveClipEventJsonMatchesGoSchema() {
        val raw = """
            {"revId":"r1","seq":3,"sourceDeviceId":"win","sourceDeviceName":"9950","kind":"files","contentHash":"h1","files":[{"index":0,"name":"doc.pdf","size":2048,"mime":"application/pdf"}],"blobToken":"tok","directEndpoints":["http://100.102.26.122:19878"]}
        """.trimIndent()
        val ev = CloudClipboardProtocol.json.decodeFromString<LiveClipEvent>(raw)
        assertEquals("r1", ev.revId)
        assertEquals("files", ev.kind)
        assertEquals(1, ev.files.size)
        assertEquals("doc.pdf", ev.files[0].name)
        assertEquals(2048L, ev.files[0].size)
    }
}
