package webtor.app.local

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source-level guarantee that scanning never mutates the user's files (R-SEC-4):
 * the scanner sources must not reference any write, delete, rename or DocumentFile API.
 */
class LocalScannerReadOnlyTest {
    private val scannerFiles = listOf("LocalFolderScanner.kt", "SafTreeLister.kt", "LocalCompleteness.kt", "LocalLibrary.kt", "LocalClaims.kt")

    private val forbidden = listOf(
        "DocumentFile", "deleteDocument", "createDocument", "renameDocument", "moveDocument",
        "copyDocument", "removeDocument", "ACTION_CREATE_DOCUMENT", "openOutputStream", "FileOutputStream",
        "RandomAccessFile", "MODE_WRITE", "MODE_READ_WRITE", "ParcelFileDescriptor.open", "setLastModified",
        "writeBytes", "ContentValues", ".delete(", ".update(", ".insert(", "applyBatch", "ContentProviderOperation",
        "takePersistableUriPermission", "releasePersistableUriPermission",
    )
    private val forbiddenModes = Regex("\"(w|rw|wt|wa|rwt)\"")

    @Test fun scannerSourcesReferenceNoWriteApis() {
        val dir = resolveDir()
        for (name in scannerFiles) {
            val code = stripComments(File(dir, name).readText())
            for (token in forbidden) {
                assertTrue("$name references forbidden API `$token`", !code.contains(token))
            }
            assertTrue("$name opens a descriptor in a write mode", !forbiddenModes.containsMatchIn(code))
        }
    }

    @Test fun listerAndSamplerOpenOnlyReadMode() {
        val code = stripComments(File(resolveDir(), "SafTreeLister.kt").readText())
        assertTrue(code.contains("openFileDescriptor(docUri, \"r\")"))
        assertTrue(code.contains("buildChildDocumentsUriUsingTree"))
    }

    @Test fun noPerDocumentQueriesInTheListing() {
        val code = stripComments(File(resolveDir(), "SafTreeLister.kt").readText())
        assertTrue(!code.contains("buildDocumentUri("))
    }

    private fun stripComments(src: String): String =
        src.replace(Regex("/\\*[\\s\\S]*?\\*/"), "").lines().joinToString("\n") { it.substringBefore("//") }

    private fun resolveDir(): File {
        val candidates = listOf(File("src/main/java/webtor/app/local"), File("app/src/main/java/webtor/app/local"))
        return candidates.firstOrNull { it.isDirectory } ?: error("local sources dir not found")
    }
}
