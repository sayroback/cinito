package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalKeyTest {
    @Test fun keyHasNonHexPrefixAnd16HexChars() {
        val k = localKey(AUTH, "primary:Download/a.mkv", 123L)
        assertTrue(k.startsWith("lf:"))
        assertEquals(3 + 16, k.length)
        assertTrue(k.removePrefix("lf:").all { it in '0'..'9' || it in 'a'..'f' })
        assertTrue(isLocalKey(k))
        assertFalse(isLocalKey("bt:abc"))
        assertFalse(isLocalKey("0123456789abcdef0123456789abcdef01234567"))
    }

    @Test fun keyIsStableAndSensitiveToEachPart() {
        val base = localKey(AUTH, "d", 1L)
        assertEquals(base, localKey(AUTH, "d", 1L))
        assertNotEquals(base, localKey("other", "d", 1L))
        assertNotEquals(base, localKey(AUTH, "e", 1L))
        assertNotEquals(base, localKey(AUTH, "d", 2L))
    }

    @Test fun relinkOnlyWithUniqueCandidate() {
        val a = video("x/a.mkv", "a.mkv", 10)
        val b = video("y/a.mkv", "a.mkv", 10)
        val c = video("z/c.mkv", "c.mkv", 10)
        assertEquals(c, uniqueSizeNameMatch(10, "c.mkv", listOf(a, b, c)))
        assertNull(uniqueSizeNameMatch(10, "a.mkv", listOf(a, b, c)))
        assertNull(uniqueSizeNameMatch(11, "c.mkv", listOf(a, b, c)))
        assertNull(uniqueSizeNameMatch(10, "C.mkv", listOf(c)))
    }

    @Test fun sanitizeStripsControlBidiAndSeparators() {
        assertEquals("ab", sanitizeLocalName("a\u0000\u202Eb\u2066"))
        assertEquals("a_b_c", sanitizeLocalName("a/b\\c"))
        assertEquals(LOCAL_UNNAMED, sanitizeLocalName(null))
        assertEquals(LOCAL_UNNAMED, sanitizeLocalName("\u202E\n"))
        assertEquals(255, sanitizeLocalName("x".repeat(400)).length)
    }

    @Test fun documentUriEncodesIds() {
        assertEquals(
            "content://$AUTH/tree/primary%3ADownload/document/primary%3ADownload%2Fa%20b.mkv",
            localDocumentUri(ROOT, "primary:Download/a b.mkv"),
        )
    }

    @Test fun parseDocRefHandlesTreeDocumentForms() {
        assertEquals(
            DocRef(AUTH, "primary:Download/a b.mkv"),
            parseDocRef("content://$AUTH/tree/primary%3ADownload/document/primary%3ADownload%2Fa%20b.mkv"),
        )
        assertEquals(DocRef("p", "raw:/x"), parseDocRef("content://p/document/raw%3A%2Fx"))
        assertEquals(DocRef(AUTH, "primary:Download"), parseDocRef("content://$AUTH/tree/primary%3ADownload"))
        assertNull(parseDocRef("file:///x"))
        assertNull(parseDocRef("content://p/other/1"))
        assertNull(parseDocRef("content://p/document/%zz"))
        assertEquals(3L, parseMediaStoreId("content://media/external/video/media/3"))
        assertNull(parseMediaStoreId("content://$AUTH/document/3"))
    }
}
