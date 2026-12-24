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
