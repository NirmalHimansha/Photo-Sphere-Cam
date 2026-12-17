package com.example.spherecam.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FrameCacheStoreSecurityTest {

    @Test
    fun sanitizeToken_rejectsTraversalAndUnsafeCharacters() {
        val maliciousTokens = listOf(
            "",
            "   ",
            "..",
            "../etc/passwd",
            "..\\secret",
            "session/../../escape",
            "frame with spaces",
            "foo..bar",
            "a\u0000b",
        )
        for (token in maliciousTokens) {
            assertThrows("Expected rejection for token '$token'", IllegalArgumentException::class.java) {
                FrameCacheStore.sanitizeToken(token)
            }
        }
    }

    @Test
    fun sanitizeToken_allowsValidSessionAndFrameIds() {
        val valid = listOf("session_1700000000000", "f_1700000000_a1b2c3", "manifest.json")
        for (token in valid) {
            assertEquals(token, FrameCacheStore.sanitizeToken(token))
        }
    }

    @Test
    fun isConfinedWithin_blocksSiblingPrefixAndParentEscape() {
        val tempRoot = Files.createTempDirectory("spherecam_sec_test").toFile()
        try {
            val baseDir = File(tempRoot, "sphere_sessions").apply { mkdirs() }
            val siblingAttack = File(tempRoot, "sphere_sessions_evil/payload.jpg")
            val parentEscape = File(baseDir, "../outside.jpg")
            val insideChild = File(baseDir, "session_1/f_01.jpg")

            assertFalse(FrameCacheStore.isConfinedWithin(baseDir, siblingAttack))
            assertFalse(FrameCacheStore.isConfinedWithin(baseDir, parentEscape))
            assertFalse(FrameCacheStore.isConfinedWithin(baseDir, baseDir))
            assertTrue(FrameCacheStore.isConfinedWithin(baseDir, insideChild))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun resolveConfinedChild_resolvesValidChildAndBlocksEscape() {
        val tempRoot = Files.createTempDirectory("spherecam_resolve_test").toFile()
        try {
            val baseDir = File(tempRoot, "sphere_sessions").apply { mkdirs() }
            val resolved = FrameCacheStore.resolveConfinedChild(baseDir, "session_42")
            assertTrue(resolved.canonicalPath.startsWith(baseDir.canonicalPath + File.separator))

            assertThrows(IllegalArgumentException::class.java) {
                FrameCacheStore.resolveConfinedChild(baseDir, "../../escape.jpg")
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
