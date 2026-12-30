package webtor.app.local

internal const val AUTH = "com.android.externalstorage.documents"
internal const val NOW = 10_000_000_000L
internal const val OLD = NOW - 600_000L
internal val ROOT = LocalRoot("r1", AUTH, "primary:Download")

internal fun video(
    docId: String,
    name: String = "Movie.2020.mkv",
    size: Long = 1_000_000L,
    lastModified: Long = OLD,
    ancestorDocIds: List<String> = emptyList(),
    ancestorNames: List<String> = emptyList(),
    authority: String = AUTH,
    rootId: String = "r1",
) = LocalVideo(
    key = localKey(authority, docId, size), rootId = rootId, authority = authority, docId = docId,
    name = name, size = size, lastModified = lastModified, mimeType = null,
    ancestorDocIds = ancestorDocIds, ancestorNames = ancestorNames,
)

/** Non-zero data everywhere. */
internal val GOOD_SAMPLER = ByteSampler { _, _, len -> ByteArray(len) { 7 } }

internal fun scanOf(vararg files: LocalVideo, status: ScanStatus = ScanStatus.Complete, rootId: String = "r1") =
    LocalScanResult(files.toList(), mapOf(rootId to status), files.size)

internal fun stateOf(v: LocalVideo, staleSince: Long? = null, positionMs: Long = 0L) = LocalVideoState(
    key = v.key, rootId = v.rootId, authority = v.authority, docId = v.docId, size = v.size, name = v.name,
    positionMs = positionMs, staleSince = staleSince,
)
