package webtor.app.local

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import kotlin.coroutines.cancellation.CancellationException

/**
 * The single place that deletes a user's video. It deletes exactly [LocalDeleteTarget.uri] after checking
 * that the provider still reports the recorded size and that a persisted WRITE grant covers it.
 * NO VERIFICADO: whether DocumentsUI honours a read-only intent for extra folders (then the grant is
 * read-only and this returns [LocalDeleteOutcome.NoPermission]); behaviour on FAT/exFAT and USB providers.
 */
class SafLocalFileDeleter(
    private val resolver: ContentResolver,
    private val onFailure: (authority: String, reason: String, error: Throwable?) -> Unit = { _, _, _ -> },
) : LocalFileDeleter {
    override fun delete(target: LocalDeleteTarget, expectedSize: Long): LocalDeleteOutcome {
        val uri = Uri.parse(target.uri)
        return try {
            when (val size = providerSize(uri)) {
                null -> return LocalDeleteOutcome.AlreadyGone
                else -> if (!localSizeMatches(size, expectedSize)) {
                    onFailure(target.authority, "size_mismatch", null)
                    return LocalDeleteOutcome.Changed
                }
            }
            if (!hasWriteGrant(uri)) {
                onFailure(target.authority, "no_write_grant", null)
                return LocalDeleteOutcome.NoPermission
            }
            if (DocumentsContract.deleteDocument(resolver, uri)) {
                LocalDeleteOutcome.Deleted
            } else {
                onFailure(target.authority, "delete_returned_false", null)
                LocalDeleteOutcome.Failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: FileNotFoundException) {
            LocalDeleteOutcome.AlreadyGone
        } catch (e: SecurityException) {
            onFailure(target.authority, "security_exception", e)
            LocalDeleteOutcome.NoPermission
        } catch (e: Exception) {
            onFailure(target.authority, "exception", e)
            LocalDeleteOutcome.Failed
        }
    }

    /** Size reported by the provider, -1 when it does not say, null when the document does not exist. */
    private fun providerSize(uri: Uri): Long? {
        val cursor = try {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        cursor.use { c ->
            if (!c.moveToFirst()) return null
            return if (c.isNull(0)) -1L else c.getLong(0)
        }
    }

    /** A persisted write grant on the document itself or on the tree it is addressed through. */
    private fun hasWriteGrant(uri: Uri): Boolean {
        val tree = runCatching { DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri)) }.getOrNull()
        return resolver.persistedUriPermissions.any { p ->
            p.isWritePermission && (p.uri == uri || (tree != null && p.uri == tree))
        }
    }
}
