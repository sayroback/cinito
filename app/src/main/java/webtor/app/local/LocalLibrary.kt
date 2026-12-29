package webtor.app.local

sealed interface LocalAction {
    /** New complete file: a state is created. */
    data class Adopt(val video: LocalVideo) : LocalAction
    /** A vanished state follows a unique (size, name) match to its new document. */
    data class Relink(val fromKey: String, val video: LocalVideo) : LocalAction
    /** The state's file was not found; it is kept for 30 days. */
    data class MarkStale(val key: String) : LocalAction
    /** Doubtful file. Never persisted, never shown as a card; counted in "N videos aún no están completos". */
    data class Skip(val video: LocalVideo, val reason: SkipReason) : LocalAction
}

data class LocalReconcileResult(
    val actions: List<LocalAction>,
    /** Next persisted states (Skip never appears here). */
    val states: List<LocalVideoState>,
    /** Present, unclaimed files that have a state (new or known), including hidden ones. */
    val videos: List<LocalVideo>,
    /** Skips the UI should surface as "Sin confirmar" (see [SkipReason.userVisible]). */
    val unconfirmed: List<LocalAction.Skip>,
    /** Keys dropped because they stayed stale past the retention window. */
    val purged: List<String>,
)

/** Pure reconciliation of a scan against torrent claims and persisted local state. */
object LocalLibrary {

    /**
     * [confirmed] are keys the user accepted with "Reconocer". [checkCancelled] runs once per
     * file; pass `{ ensureActive() }` from the caller's coroutine so cancellation propagates.
     */
    fun reconcile(
        scan: LocalScanResult,
        claims: LocalClaims,
        states: List<LocalVideoState>,
        now: Long,
        sampler: ByteSampler? = null,
        confirmed: Set<String> = emptySet(),
        checkCancelled: () -> Unit = {},
    ): LocalReconcileResult {
        val stateByKey = LinkedHashMap<String, LocalVideoState>()
        states.forEach { stateByKey.putIfAbsent(it.key, it) }

        val present = LinkedHashMap<String, LocalVideo>()
        scan.files.forEach { present.putIfAbsent(it.key, it) }

        val actions = ArrayList<LocalAction>()
        val unconfirmed = ArrayList<LocalAction.Skip>()
        val knownVideos = ArrayList<LocalVideo>()
        val nextByKey = LinkedHashMap<String, LocalVideoState>()
        val fresh = ArrayList<LocalVideo>()

        for ((key, video) in present) {
            checkCancelled()
            val state = stateByKey[key]
            if (state != null) {
                // Already adopted: a later claim by a torrent entry hides it from locals but keeps the state.
                nextByKey[key] = state.copy(
                    rootId = video.rootId, authority = video.authority, docId = video.docId,
                    size = video.size, name = video.name, staleSince = null,
                )
                if (!claims.isClaimed(video)) knownVideos += video
                continue
            }
            when (val c = LocalCompleteness.classify(video, claims, now, sampler, key in confirmed)) {
                Completeness.Complete -> fresh += video
                is Completeness.Skip -> {
                    if (c.reason == SkipReason.NotVideo || c.reason == SkipReason.Claimed) continue
                    val skip = LocalAction.Skip(video, c.reason)
                    actions += skip
                    if (c.reason.userVisible) unconfirmed += skip
                }
            }
        }

        // States whose file is absent from the scan.
        val missing = states.filter { it.key !in present && stateByKey[it.key] === it }
        val relinkable = missing.filter { s ->
            val status = scan.rootStatus[s.rootId]
            status == ScanStatus.Complete || s.isStale
        }

        val relinked = HashSet<String>()
        val adoptedFresh = ArrayList<LocalVideo>(fresh)
        for (s in relinkable) {
            val candidate = uniqueSizeNameMatch(s.size, s.name, adoptedFresh) ?: continue
            val rivals = relinkable.count { it.size == s.size && it.name == s.name }
            if (rivals != 1) continue
            relinked += s.key
            adoptedFresh.remove(candidate)
            actions += LocalAction.Relink(s.key, candidate)
            nextByKey[candidate.key] = s.copy(
                key = candidate.key, rootId = candidate.rootId, authority = candidate.authority,
                docId = candidate.docId, size = candidate.size, name = candidate.name, staleSince = null,
            )
            knownVideos += candidate
        }

        for (video in adoptedFresh) {
            actions += LocalAction.Adopt(video)
            nextByKey[video.key] = LocalVideoState(
                key = video.key, rootId = video.rootId, authority = video.authority, docId = video.docId,
                size = video.size, name = video.name, firstSeenAt = now,
            )
            knownVideos += video
        }

        val purged = ArrayList<String>()
        for (s in missing) {
            if (s.key in relinked) continue
            val status = scan.rootStatus[s.rootId]
            if (s.staleSince != null && now - s.staleSince >= LOCAL_STALE_RETENTION_MS) {
                purged += s.key
                continue
            }
            val marks = status == ScanStatus.Complete || status == ScanStatus.Unavailable ||
                status == ScanStatus.PermissionLost || status == null
            if (s.staleSince == null && marks) {
                actions += LocalAction.MarkStale(s.key)
                nextByKey[s.key] = s.copy(staleSince = now)
            } else {
                // Partial scan never prunes; already stale states just keep waiting.
                nextByKey[s.key] = s
            }
        }

        // Preserve the original order of surviving states, then append new ones.
        val ordered = ArrayList<LocalVideoState>(nextByKey.size)
        val emitted = HashSet<String>()
        for (s in states) nextByKey[s.key]?.let { if (emitted.add(it.key)) ordered += it }
        for ((k, v) in nextByKey) if (emitted.add(k)) ordered += v

        return LocalReconcileResult(actions, ordered, knownVideos, unconfirmed, purged)
    }
}
