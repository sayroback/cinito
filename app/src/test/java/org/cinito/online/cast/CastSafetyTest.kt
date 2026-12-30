package org.cinito.online.cast

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastSafetyTest {
    private val token = "0123456789abcdef0123456789ABCDEF"

    @Test
    fun redactsTokenInUrlsAndPaths() {
        assertEquals("http://192.168.1.5:8080/<token>/watch", CastSafety.redactTokens("http://192.168.1.5:8080/$token/watch"))
        assertEquals("GET /<token>/media.mp4", CastSafety.redactTokens("GET /$token/media.mp4"))
        assertEquals("/<token>", CastSafety.redactTokens("/$token"))
    }

    @Test
    fun leavesInfohashesAndPlainTextAlone() {
        val infohash = "/" + "a".repeat(40)
        assertEquals(infohash, CastSafety.redactTokens(infohash))
        assertEquals("no token here", CastSafety.redactTokens("no token here"))
        val shortHex = "/" + "a".repeat(31)
        assertEquals(shortHex, CastSafety.redactTokens(shortHex))
    }

    @Test
    fun redactsEveryOccurrence() {
        val line = "uri=http://h/$token/a sub=http://h/$token/s.srt"
        assertFalse(CastSafety.redactTokens(line).contains(token))
    }

    @Test
    fun fileSchemeIsNotAnAllowedSource() {
        assertFalse(CastSafety.isAllowedSourceScheme("file"))
        assertFalse(CastSafety.isAllowedSourceScheme("FILE"))
        assertFalse(CastSafety.isAllowedSourceScheme(null))
        assertFalse(CastSafety.isAllowedSourceScheme("https"))
        assertTrue(CastSafety.isAllowedSourceScheme("content"))
        assertTrue(CastSafety.isAllowedSourceScheme("HTTP"))
    }

    @Test
    fun readBoundedReturnsContentWithinLimit() {
        val data = ByteArray(1000) { it.toByte() }
        assertArrayEquals(data, CastSafety.readBounded(ByteArrayInputStream(data), 1000))
        assertNotNull(CastSafety.readBounded(ByteArrayInputStream(ByteArray(0)), 10))
    }

    @Test
    fun readBoundedRejectsOversizedSource() {
        assertNull(CastSafety.readBounded(ByteArrayInputStream(ByteArray(1001)), 1000))
    }
}
