package webtor.app.local

import android.content.ContentResolver
import android.provider.DocumentsContract
import java.io.FileInputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * SAF listing with `buildChildDocumentsUriUsingTree`: one query per folder, no per-document
 * queries. Query-only: it never opens a document for writing and never mutates a provider.
 */
class SafTreeLister(private val resolver: ContentResolver) : TreeLister {
    override fun list(root: LocalRoot, parentDocId: String): ListOutcome {
        val treeUri = DocumentsContract.buildTreeDocumentUri(root.authority, root.treeDocId)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        return try {
            val cursor = resolver.query(childrenUri, PROJECTION, null, null, null)
                ?: return ListOutcome.Unavailable
            cursor.use { c ->
                val iId = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val iName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val iMime = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val iSize = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val iMod = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val iFlags = c.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                if (iId < 0) return ListOutcome.Unavailable
                val nodes = ArrayList<TreeNode>(c.count.coerceAtLeast(0))
                while (c.moveToNext()) {
                    val id = c.getString(iId) ?: continue
                    nodes += TreeNode(
                        docId = id,
                        name = if (iName >= 0) c.getString(iName) else null,
                        mimeType = if (iMime >= 0) c.getString(iMime) else null,
                        size = if (iSize >= 0 && !c.isNull(iSize)) c.getLong(iSize) else 0L,
                        lastModified = if (iMod >= 0 && !c.isNull(iMod)) c.getLong(iMod) else 0L,
                        flags = if (iFlags >= 0 && !c.isNull(iFlags)) c.getInt(iFlags) else 0,
                    )
                }
                ListOutcome.Ok(nodes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            ListOutcome.PermissionLost
        } catch (_: Exception) {
            ListOutcome.Unavailable
        }
    }

    private companion object {
        val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
    }
}

/**
 * Reads 4 KiB samples through a read-only, seekable fd. A non-seekable or unreadable
 * file returns null, which the classifier treats as "not confirmed".
 */
class SafByteSampler(
    private val resolver: ContentResolver,
    roots: List<LocalRoot>,
) : ByteSampler {
    private val rootsById = roots.associateBy { it.id }

    override fun read(video: LocalVideo, offset: Long, length: Int): ByteArray? {
        val root = rootsById[video.rootId] ?: return null
        if (length <= 0 || offset < 0) return null
        return try {
            val treeUri = DocumentsContract.buildTreeDocumentUri(root.authority, root.treeDocId)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, video.docId)
            resolver.openFileDescriptor(docUri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    val channel = input.channel
                    channel.position(offset)
                    val buf = ByteArray(length)
                    var got = 0
                    while (got < length) {
                        val n = input.read(buf, got, length - got)
                        if (n < 0) break
                        got += n
                    }
                    if (got == length) buf else null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}
