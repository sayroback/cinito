package webtor.app.local

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import kotlin.coroutines.cancellation.CancellationException

/**
 * Checks, with a single provider query per file, that individually picked videos are still there. Query-only.
 * A lost grant counts as missing (the state waits 30 days; picking the file again brings it back).
 */
class SafPickedProbe(private val resolver: ContentResolver) {
    fun probe(states: List<LocalVideoState>): Map<String, PickedProbe> {
        val out = HashMap<String, PickedProbe>(states.size)
        for (s in states) {
            val uri = s.fileUri ?: continue
            out[s.key] = try {
                resolver.query(Uri.parse(uri), arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
                    if (!c.moveToFirst()) PickedProbe.Missing
                    else PickedProbe.Present(if (c.isNull(0)) -1L else c.getLong(0))
                } ?: PickedProbe.Missing
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                PickedProbe.Missing
            } catch (_: Exception) {
                PickedProbe.Unknown
            }
        }
        return out
    }
}
