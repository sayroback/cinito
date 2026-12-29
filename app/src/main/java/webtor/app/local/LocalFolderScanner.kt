package webtor.app.local

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** One child document as reported by the provider. Names are untrusted. */
data class TreeNode(
    val docId: String,
    val name: String?,
    val mimeType: String?,
    val size: Long,
    val lastModified: Long,
    val flags: Int,
) {
    val isDirectory: Boolean get() = mimeType == DIR_MIME
    val isVirtual: Boolean get() = (flags and FLAG_VIRTUAL_DOCUMENT) != 0

    companion object {
        const val DIR_MIME = "vnd.android.document/directory"
        const val FLAG_VIRTUAL_DOCUMENT = 1 shl 9
    }
}

sealed interface ListOutcome {
    data class Ok(val nodes: List<TreeNode>) : ListOutcome
    object PermissionLost : ListOutcome
    object Unavailable : ListOutcome
}

/** Lists the children of one folder (one provider query). Read-only by contract. */
fun interface TreeLister {
    fun list(root: LocalRoot, parentDocId: String): ListOutcome
}

enum class PartialReason { DepthLimit, NodeLimit, Timeout, FolderUnreadable }

private class Frame(val docId: String, val depth: Int, val ancestorIds: List<String>, val ancestorNames: List<String>)

sealed interface ScanStatus {
    object Complete : ScanStatus
    /** Something was left unread. A partial result never prunes. */
    data class Partial(val reason: PartialReason) : ScanStatus
    object Unavailable : ScanStatus
    object PermissionLost : ScanStatus
}

data class LocalScanResult(
    /** Every file node found (any extension); the classifier decides what is a video. */
    val files: List<LocalVideo>,
    val rootStatus: Map<String, ScanStatus>,
    val nodesVisited: Int,
)

/**
 * Walks SAF trees with one provider query per folder. Limits: depth <= 6, <= 20 000 nodes,
 * <= 60 s, visited-set against cycles, virtual documents skipped, only authorities whose
 * fds are seekable. Cancellation is structural: [CancellationException] is never caught.
 * This class has no way to write, rename or delete: it only receives a [TreeLister].
 */
class LocalFolderScanner(
    private val lister: TreeLister,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    suspend fun scan(roots: List<LocalRoot>): LocalScanResult = withContext(dispatcher) {
        val startedAt = monotonicMs()
        val files = ArrayList<LocalVideo>()
        val statuses = LinkedHashMap<String, ScanStatus>()
        var nodes = 0

        for (root in roots) {
            currentCoroutineContext().ensureActive()
            if (!isScannableAuthority(root.authority) || (root.isVolumeRoot && !root.volumeRootAcknowledged)) {
                statuses[root.id] = ScanStatus.Unavailable
                continue
            }
            var partial: PartialReason? = null
            var rootFailure: ScanStatus? = null
            val visited = HashSet<String>()
            visited += root.treeDocId

            val stack = ArrayDeque<Frame>()
            stack.addLast(Frame(root.treeDocId, 0, emptyList(), emptyList()))

            while (stack.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (monotonicMs() - startedAt > MAX_MILLIS) { partial = partial ?: PartialReason.Timeout; break }
                val frame = stack.removeLast()
                when (val out = lister.list(root, frame.docId)) {
                    is ListOutcome.PermissionLost ->
                        if (frame.depth == 0) { rootFailure = ScanStatus.PermissionLost; break }
                        else partial = partial ?: PartialReason.FolderUnreadable
                    is ListOutcome.Unavailable ->
                        if (frame.depth == 0) { rootFailure = ScanStatus.Unavailable; break }
                        else partial = partial ?: PartialReason.FolderUnreadable
                    is ListOutcome.Ok -> {
                        val depth = frame.depth + 1
                        for (node in out.nodes) {
                            if (nodes >= MAX_NODES) { partial = partial ?: PartialReason.NodeLimit; break }
                            nodes++
                            if (node.isVirtual) continue
                            if (node.isDirectory) {
                                if (depth >= MAX_DEPTH) { partial = partial ?: PartialReason.DepthLimit; continue }
                                if (!visited.add(node.docId)) continue
                                stack.addLast(
                                    Frame(
                                        node.docId, depth,
                                        frame.ancestorIds + node.docId,
                                        frame.ancestorNames + sanitizeLocalName(node.name),
                                    ),
                                )
                            } else {
                                val size = node.size.coerceAtLeast(0L)
                                files += LocalVideo(
                                    key = localKey(root.authority, node.docId, size),
                                    rootId = root.id,
                                    authority = root.authority,
                                    docId = node.docId,
                                    name = sanitizeLocalName(node.name),
                                    size = size,
                                    lastModified = node.lastModified.coerceAtLeast(0L),
                                    mimeType = node.mimeType,
                                    ancestorDocIds = frame.ancestorIds,
                                    ancestorNames = frame.ancestorNames,
                                )
                            }
                        }
                    }
                }
                if (partial == PartialReason.NodeLimit) break
            }
            if (stack.isNotEmpty() && partial == null && rootFailure == null) partial = PartialReason.Timeout
            statuses[root.id] = rootFailure ?: partial?.let { ScanStatus.Partial(it) } ?: ScanStatus.Complete
        }
        LocalScanResult(files, statuses, nodes)
    }

    companion object {
        const val MAX_DEPTH = 6
        const val MAX_NODES = 20_000
        const val MAX_MILLIS = 60_000L

        /** Only providers whose file descriptors are seekable (Range, sampling). Cloud providers are out. */
        val SCANNABLE_AUTHORITIES = setOf(
            "com.android.externalstorage.documents",
            "com.android.providers.downloads.documents",
            "com.android.providers.media.documents",
        )

        fun isScannableAuthority(authority: String): Boolean = authority in SCANNABLE_AUTHORITIES
    }
}
