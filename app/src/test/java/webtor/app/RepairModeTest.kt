package webtor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepairModeTest {
    private fun file(progress: Boolean) = SavedFile(0, "a.mkv", "a.mkv", 100, verifiedBytes = if (progress) 100 else 10)

    @Test fun completeFileIsRepairedReadOnly() {
        val f = file(true)
        assertTrue(f.isVerifiedComplete)
        assertFalse(repairNeedsWrite(f))
        assertEquals("r", repairOpenMode(false))
    }

    @Test fun incompleteFileKeepsWriteAccess() {
        val f = file(false)
        assertTrue(repairNeedsWrite(f))
        assertEquals("rw", repairOpenMode(true))
    }
}
