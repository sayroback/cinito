package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalVideoStateStoreTest {
    private class Fake(var raw: String? = null, var accept: Boolean = true) : LocalStateStorage {
        val recovery = mutableListOf<String>()
        override fun read() = raw
        override fun write(raw: String): Boolean { if (accept) this.raw = raw; return accept }
        override fun keepRecovery(raw: String) { recovery += raw }
    }

    private fun st(n: String, extra: LocalVideoState.() -> LocalVideoState = { this }) =
        LocalVideoState(localKey(AUTH, n, 1), "r1", AUTH, n, 1, "$n.mkv").extra()

    @Test fun roundtripKeepsAllFieldsAndNulls() {
        val full = st("a") { copy(positionMs = 5, durationMs = 9, watched = true, lastWatchedAt = 3, hidden = true, title = "Título \"q\"", year = 1999, firstSeenAt = 7, staleSince = 11) }
        val plain = st("b")
        val back = parseLocalStates(encodeLocalStates(listOf(full, plain)))
        assertEquals(listOf(full, plain), back)
        assertNull(back[1].title)
        assertNull(back[1].staleSince)
    }

    @Test fun payloadIsVersioned() {
        assertTrue(encodeLocalStates(emptyList()).contains("\"v\":$LOCAL_STATE_VERSION"))
    }

    @Test fun blankIsEmpty() { assertTrue(parseLocalStates("  ").isEmpty()) }

    @Test fun badEntriesSkippedAndDuplicatesKeepFirst() {
        val good = st("a")
        val raw = """{"v":1,"states":[1,{"key":"x"},{"key":"bt:abc","authority":"a","docId":"d"},
            {"key":"${good.key}","authority":"$AUTH","docId":"a","name":"first"},
            {"key":"${good.key}","authority":"$AUTH","docId":"a","name":"second"}]}"""
        val list = parseLocalStates(raw)
        assertEquals(1, list.size)
        assertEquals("first", list[0].name)
    }

    @Test fun negativeNumbersAreClamped() {
        val k = localKey(AUTH, "a", 1)
        val s = parseLocalStates("""{"v":1,"states":[{"key":"$k","authority":"$AUTH","docId":"a","size":-4,"positionMs":-9}]}""").single()
        assertEquals(0, s.size)
        assertEquals(0, s.positionMs)
    }

    @Test fun malformedOrNewerThrows() {
        for (raw in listOf("{", "[]", """{"states":[]}""", """{"v":2,"states":[]}""", """{"v":1}""")) {
            try { parseLocalStates(raw); fail(raw) } catch (_: LocalStateFormatException) {}
        }
    }

    @Test fun storeLoadSaveUpdate() {
        val f = Fake()
        val store = LocalVideoStateStore(f)
        assertTrue(store.load().isEmpty())
        store.save(listOf(st("a")))
        assertEquals(1, store.load().size)
        val next = store.update { it + st("b") }
        assertEquals(2, next.size)
        assertEquals(2, LocalVideoStateStore(f).load().size)
        store.clear()
        assertTrue(store.load().isEmpty())
    }

    @Test fun damagedPayloadIsKeptAsRecoveryAndLoadsEmpty() {
        val f = Fake("{broken")
        assertTrue(LocalVideoStateStore(f).load().isEmpty())
        assertEquals(listOf("{broken"), f.recovery)
    }

    @Test fun newerVersionIsPreservedAsRecovery() {
        val f = Fake("""{"v":9,"states":[]}""")
        assertTrue(LocalVideoStateStore(f).load().isEmpty())
        assertEquals(1, f.recovery.size)
    }

    @Test fun failedWriteThrowsAndKeepsOldPayload() {
        val f = Fake()
        val store = LocalVideoStateStore(f)
        store.save(listOf(st("a")))
        f.accept = false
        try { store.save(emptyList()); fail() } catch (_: IllegalStateException) {}
        assertFalse(f.raw!!.contains("\"states\":[]"))
        assertEquals(1, LocalVideoStateStore(f).load().size)
    }
}
