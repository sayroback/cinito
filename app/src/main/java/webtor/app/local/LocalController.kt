package webtor.app.local

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import webtor.app.DownloadEntry

/**
 * Owns everything about videos found in the user's folder: the persisted [LocalVideoState]s,
 * the folder scan, hide/restore, position bookkeeping and the synthetic entries used at the
 * playback edge. Runs on its own mutex and a CONFLATED trigger, NEVER on `LibrarySession`'s
 * command mutex, so a slow folder cannot stall downloads. Locals never enter `library`.
 *
 * Android-free: the session injects the scanner/lister, claims and folder lookups.
 * Cancellation is structural: [CancellationException] is never swallowed.
 */
class LocalController(
    private val scope: CoroutineScope,
    private val store: LocalVideoStateStore,
    private val scanner: LocalFolderScanner,
    private val samplerFor: (List<LocalRoot>) -> ByteSampler?,
    private val folderUri: () -> String?,
    private val volumeAcknowledged: () -> Boolean,
    private val claims: () -> LocalClaims,
    /** Extra read-only folders (fase 2), already built with their ids and acknowledgements. */
    private val extraRoots: () -> List<LocalRoot> = { emptyList() },
    /** Availability of individually picked files; the default reports nothing (states stay as they are). */
    private val probePicked: (List<LocalVideoState>) -> Map<String, PickedProbe> = { emptyMap() },
    private val publish: (LocalSnapshot) -> Unit,
    private val onNotice: (LocalNotice) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val startupDelayMs: Long = STARTUP_DELAY_MS,
) {
    private class Trigger(val manual: Boolean)

    private val lock = Mutex()
    private val triggers = Channel<Trigger>(Channel.CONFLATED)
    private val debouncer = LocalPositionDebouncer()

    // Guarded by [lock].
    private var states: List<LocalVideoState>? = null
    private var visibleKeys: Set<String>? = null
    private var folderNames: Map<String, String?> = emptyMap()
    private var newKeys: Set<String> = emptySet()
    private var pendingConfirm: MutableSet<String> = HashSet()
    private var unconfirmedKeys: List<String> = emptyList()
    private var dismissedAtCount = -1
    private var scanUi = LocalScanUi()
    private var unreachableRoots: Set<String> = emptySet()
    private val dirtyPositions = HashSet<String>()

    @Volatile private var entries: Map<String, DownloadEntry> = emptyMap()
    @Volatile private var items: List<LocalItem> = emptyList()
    @Volatile private var loaded = false
    @Volatile private var lastScanAt = 0L
    @Volatile private var scanning = false
    private var worker: Job? = null
    @Volatile private var currentScan: Job? = null

    /** Starts the worker and the +2 s startup scan. Idempotent. */
    fun start() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            launch {
                loadCached()
                delay(startupDelayMs)
                triggers.trySend(Trigger(manual = false))
            }
            for (t in triggers) {
                val job = launch {
                    try {
                        runScan(t.manual)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A failed scan must not kill the worker: the next trigger tries again.
                    }
                }
                currentScan = job
                try {
                    job.join()
                } finally {
                    currentScan = null
                }
            }
        }
    }

    fun stop() {
        worker?.cancel()
        worker = null
    }

    /** User asked from the ⋮ menu. */
    fun scanNow() {
        triggers.trySend(Trigger(manual = true))
    }

    /** The library screen became visible: rescans only if the last scan is older than 5 minutes. */
    fun onLibraryVisible() {
        if (scanning) return
        if (clock() - lastScanAt > RESCAN_AFTER_MS) triggers.trySend(Trigger(manual = false))
    }

    /** The downloads folder changed: drop the running scan (it targets the old root) and scan again. */
    fun onFolderChanged() {
        currentScan?.cancel()
        triggers.trySend(Trigger(manual = false))
    }

    /** An extra folder was added or removed: same as a folder change. */
    fun onRootsChanged() = onFolderChanged()

    /** «Reconocer»: adopt the doubtful videos the user vouches for, then rescan. */
    fun confirmUnconfirmed() {
        scope.launch {
            lock.withLock { pendingConfirm.addAll(unconfirmedKeys) }
            triggers.trySend(Trigger(manual = true))
        }
    }

    /** Dismiss the «N videos aún no están completos» line until the count grows. */
    fun dismissUnconfirmedLine() {
        scope.launch {
            lock.withLock {
                dismissedAtCount = scanUi.unconfirmed
                republish()
            }
        }
    }

    /** The user opened the shelf: «+N nuevos» goes away. */
    fun markNewSeen() {
        scope.launch {
            lock.withLock {
                if (newKeys.isEmpty()) return@withLock
                newKeys = emptySet()
                republish()
            }
        }
    }

    suspend fun hide(key: String) {
        val title = items.firstOrNull { it.key == key }?.title
        val next = mutate(key) { it.copy(hidden = true) } ?: return
        onNotice(LocalNotice.Hidden(key, title ?: next.name))
    }

    suspend fun restore(key: String) {
        mutate(key) { it.copy(hidden = false) }
    }

    suspend fun setWatched(key: String, watched: Boolean) {
        mutate(key) {
            it.copy(
                watched = watched,
                positionMs = if (watched) 0L else it.positionMs,
                lastWatchedAt = if (watched) clock() else it.lastWatchedAt,
            )
        }
    }

    suspend fun clearPosition(key: String) {
        mutate(key) { it.copy(positionMs = 0L) }
    }

    /** Title/year chosen by the user or by an explicitly enabled lookup. */
    suspend fun setMetadata(key: String, title: String?, year: Int?) {
        mutate(key) { it.copy(title = title?.trim()?.takeIf { t -> t.isNotEmpty() }, year = year) }
    }

    /**
     * Result of a network lookup (only with `localMetadataLookupEnabled`). It fills title/year only where
     * the user has none and always stamps [LocalVideoState.lookupAt], so a miss is not asked again on every start.
     */
    suspend fun recordLookup(key: String, title: String?, year: Int?) {
        val now = clock()
        mutate(key) {
            it.copy(
                title = it.title ?: title?.trim()?.takeIf { t -> t.isNotEmpty() },
                year = it.year ?: year,
                lookupAt = now,
            )
        }
    }

    /** «Elegir archivos»: stores the picked videos (grants are taken by the caller). Never rescans. */
    suspend fun addPicked(picked: List<PickedFile>): PickResult = lock.withLock {
        ensureLoadedLocked()
        val result = applyPickedFiles(states.orEmpty(), picked, claims(), clock())
        if (result.states != states) {
            states = result.states
            persistLocked()
        }
        val added = result.outcomes.filterIsInstance<PickOutcome.Added>().mapTo(HashSet()) { it.key }
        newKeys = newKeys + added
        republish()
        result
    }

    /** Keys of the picked files that are stored (their grants must stay). */
    fun pickedUris(): List<String> = states.orEmpty().mapNotNull { it.fileUri }

    /** What a delete of [key] would do right now. Safe to call from the UI to draw the dialog. */
    suspend fun planDelete(key: String, use: LocalUse): LocalDeletePlan = lock.withLock {
        ensureLoadedLocked()
        planLocalDelete(
            key = key, states = states.orEmpty(), roots = allRoots(), claims = claims(),
            visibleKeys = items.mapTo(HashSet()) { it.key }, unreachableRoots = unreachableRoots,
            folderName = items.firstOrNull { it.key == key }?.folderName, use = use,
        )
    }

    /**
     * «Borrar archivo». The guard is re-evaluated here, under the lock, with [use] read at this instant, so a
     * player or Cast session that started after the dialog opened still blocks it. The provider call runs on
     * [io]; the state is removed only after the provider says deleted/gone.
     */
    suspend fun deleteFile(key: String, use: () -> LocalUse, deleter: LocalFileDeleter): LocalDeleteResult =
        lock.withLock {
            ensureLoadedLocked()
            val plan = planLocalDelete(
                key = key, states = states.orEmpty(), roots = allRoots(), claims = claims(),
                visibleKeys = items.mapTo(HashSet()) { it.key }, unreachableRoots = unreachableRoots,
                folderName = items.firstOrNull { it.key == key }?.folderName, use = use(),
            )
            when (plan) {
                is LocalDeletePlan.Blocked -> LocalDeleteResult.Blocked(plan.reason)
                is LocalDeletePlan.Allowed -> {
                    val target = plan.target
                    val outcome = withContext(io) { deleter.delete(target, target.sizeBytes) }
                    if (LocalDeleteCopy.deletedOk(outcome)) {
                        states = withoutDeleted(states.orEmpty(), key)
                        dirtyPositions.remove(key)
                        debouncer.forget(key)
                        visibleKeys = visibleKeys?.minus(key)
                        newKeys = newKeys - key
                        unconfirmedKeys = unconfirmedKeys - key
                        persistLocked()
                        republish()
                    }
                    LocalDeleteResult.Done(target.name, outcome, target.uri, target.isPicked)
                }
            }
        }

    /**
     * Position sink, called from the player/Cast progress. Memory is always current; the
     * persisted copy is written at most every 5 s and at the end/90 % ([flush] writes the rest).
     * Returns the updated state, or null when [key] is unknown.
     */
    suspend fun recordPosition(key: String, positionMs: Long, durationMs: Long): LocalVideoState? {
        if (positionMs < 0) return null
        val now = clock()
        val write = debouncer.shouldWrite(key, positionMs, durationMs, now)
        return lock.withLock {
            ensureLoadedLocked()
            val list = states ?: return@withLock null
            val current = list.firstOrNull { it.key == key } ?: return@withLock null
            val next = current.withPlayback(positionMs, durationMs, now)
            states = list.map { if (it.key == key) next else it }
            if (write) {
                dirtyPositions.remove(key)
                persistLocked()
                republish()
            } else {
                dirtyPositions.add(key)
            }
            next
        }
    }

    /** Writes any position held back by the debounce (call when playback ends). */
    suspend fun flush() {
        lock.withLock {
            if (dirtyPositions.isEmpty()) return@withLock
            dirtyPositions.clear()
            persistLocked()
            republish()
        }
    }

    /** Raw state for [key] (playback bookkeeping, next episode). */
    fun item(key: String): LocalItem? = items.firstOrNull { it.key == key }

    fun currentItems(): List<LocalItem> = items

    /**
     * Synthetic entry for [key], for `PlaybackProvider` and the playback event. Safe from any thread;
     * loads the persisted states synchronously the first time if nothing was loaded yet.
     */
    fun entry(key: String): DownloadEntry? {
        if (!isLocalKey(key)) return null
        if (!loaded) loadBlocking()
        return entries[key]
    }

    // ------------------------------------------------------------------ internals

    private fun loadBlocking() {
        kotlinx.coroutines.runBlocking(io) {
            lock.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun loadCached() {
        lock.withLock {
            ensureLoadedLocked()
            scanUi = scanUi.copy(folder = folderStatusFor(folderUri(), volumeAcknowledged()))
            republish()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        states = store.load()
        loaded = true
        refreshEntriesLocked()
    }

    private fun rootNow(): LocalRoot? = localRootFromTreeUri(folderUri(), volumeAcknowledged())

    /** Main folder first, then the extras that are not the same tree. */
    private fun allRoots(): List<LocalRoot> {
        val main = rootNow()
        val extras = extraRoots().filter { e -> main == null || !(e.authority == main.authority && e.treeDocId == main.treeDocId) }
        return listOfNotNull(main) + extras
    }

    private fun folderStatusFor(uri: String?, ack: Boolean): LocalFolderStatus {
        if (uri.isNullOrBlank()) {
            val extras = extraRoots()
            if (extras.isEmpty()) return LocalFolderStatus.NoFolder
            return if (extras.any { !it.isVolumeRoot || it.volumeRootAcknowledged }) {
                LocalFolderStatus.Ready
            } else {
                LocalFolderStatus.NeedsVolumeAck
            }
        }
        val root = localRootFromTreeUri(uri, ack) ?: return LocalFolderStatus.Unavailable
        return if (root.isVolumeRoot && !root.volumeRootAcknowledged) LocalFolderStatus.NeedsVolumeAck
        else LocalFolderStatus.Ready
    }

    /** Applies [change] to one state, persists, publishes. Returns the new state or null if unknown. */
    private suspend fun mutate(key: String, change: (LocalVideoState) -> LocalVideoState): LocalVideoState? =
        lock.withLock {
            ensureLoadedLocked()
            val list = states ?: return@withLock null
            val current = list.firstOrNull { it.key == key } ?: return@withLock null
            val next = change(current)
            if (next == current) return@withLock current
            states = list.map { if (it.key == key) next else it }
            persistLocked()
            republish()
            next
        }

    private suspend fun persistLocked() {
        val snapshot = states ?: return
        try {
            withContext(io) { store.save(snapshot) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Disk full or similar: memory stays current; the next successful write catches up.
        }
    }

    private val parseCache = HashMap<String, ParsedLocalName>()

    private fun parseCached(name: String): ParsedLocalName =
        parseCache.getOrPut(name) { LocalFilenameParser.parse(name) }

    /** Rebuilds the item lists and the thread-safe lookup maps; returns (visible, hidden). */
    private fun refreshEntriesLocked(): Pair<List<LocalItem>, List<LocalItem>> {
        val built = buildLocalItems(
            states.orEmpty(), allRoots(), visibleKeys, folderNames, newKeys, unreachableRoots, ::parseCached,
        )
        items = built.first
        entries = (built.first + built.second).associate { it.key to it.entry }
        return built
    }

    private fun republish() {
        val (visible, hidden) = refreshEntriesLocked()
        val ui = scanUi.copy(
            scanning = scanning,
            newCount = newKeys.size,
            unconfirmedVisible = scanUi.unconfirmed > 0 && scanUi.unconfirmed != dismissedAtCount,
        )
        publish(LocalSnapshot(visible, hidden, ui))
    }

    private suspend fun runScan(manual: Boolean) {
        val all = allRoots()
        // Volume roots without the user's explicit OK are not walked, and their states are left alone.
        val ready = all.filter { !(it.isVolumeRoot && !it.volumeRootAcknowledged) }
        val mainUri = folderUri()
        val ack = volumeAcknowledged()
        if (ready.isEmpty()) {
            lock.withLock {
                ensureLoadedLocked()
                scanUi = scanUi.copy(folder = folderStatusFor(mainUri, ack), partial = false)
            }
            // Picked files do not depend on any folder: still check them.
            refreshPickedAvailability()
            lock.withLock { republish() }
            return
        }
        lock.withLock {
            scanning = true
            republish()
        }
        try {
            val scan = scanner.scan(ready)
            val ctx = currentCoroutineContext()
            val pickedSnapshot = lock.withLock { ensureLoadedLocked(); states.orEmpty().filter { it.isPicked } }
            val probes = if (pickedSnapshot.isEmpty()) emptyMap() else withContext(io) { probePicked(pickedSnapshot) }
            val confirmedSnapshot = lock.withLock { HashSet(pendingConfirm) }
            val readyIds = ready.mapTo(HashSet()) { it.id }
            val allIds = all.mapTo(HashSet()) { it.id }
            val completed = lock.withLock {
                ensureLoadedLocked()
                val before = states.orEmpty()
                // Scanned states of a root that is ready (or no longer exists) are reconciled; picked
                // ones and those of a root waiting for acknowledgement are carried over untouched.
                val toReconcile = before.filter { !it.isPicked && (it.rootId in readyIds || it.rootId !in allIds) }
                val carried = before.filter { it.isPicked || (it.rootId !in readyIds && it.rootId in allIds) }
                val result = withContext(io) {
                    LocalLibrary.reconcile(
                        scan = scan,
                        claims = claims(),
                        states = toReconcile,
                        now = clock(),
                        sampler = samplerFor(ready),
                        confirmed = confirmedSnapshot,
                        checkCancelled = { ctx.ensureActive() },
                    )
                }
                pendingConfirm.removeAll(confirmedSnapshot)
                val now = clock()
                val availability = applyPickedAvailability(carried.filter { it.isPicked }, probes, now)
                val merged = mergeScannedAndPicked(
                    result.states,
                    availability.states + carried.filter { !it.isPicked },
                )
                val present = scan.files.mapTo(HashSet()) { it.key }
                val known = result.videos.mapTo(HashSet()) { it.key }
                // A present file that reconcile left out was claimed by a torrent entry: hide it from locals.
                visibleKeys = merged
                    .filter { !it.isStale && !it.isPicked && (it.key !in present || it.key in known) }
                    .mapTo(HashSet()) { it.key }
                folderNames = result.videos.associate { it.key to it.parentName }
                val adopted = result.actions.filterIsInstance<LocalAction.Adopt>().mapTo(HashSet()) { it.video.key }
                newKeys = newKeys + adopted
                unconfirmedKeys = result.unconfirmed.map { it.video.key }
                unreachableRoots = ready.filter { r ->
                    val st = scan.rootStatus[r.id]
                    st == ScanStatus.PermissionLost || st == ScanStatus.Unavailable
                }.mapTo(HashSet()) { it.id }
                states = merged
                persistLocked()
                lastScanAt = clock()
                val mainStatus = rootNow()?.let { scan.rootStatus[it.id] }
                scanUi = scanUi.copy(
                    folder = when (mainStatus) {
                        ScanStatus.PermissionLost -> LocalFolderStatus.PermissionLost
                        ScanStatus.Unavailable -> LocalFolderStatus.Unavailable
                        else -> folderStatusFor(mainUri, ack)
                    },
                    lastScanAt = lastScanAt,
                    partial = scan.rootStatus.values.any { it is ScanStatus.Partial },
                    unconfirmed = unconfirmedKeys.size,
                    unreachableRootIds = unreachableRoots,
                )
                adopted.size to unconfirmedKeys.size
            }
            if (manual) onNotice(LocalNotice.ScanFinished(completed.first, completed.second))
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    scanning = false
                    republish()
                }
            }
        }
    }

    /** Probes picked files when there is no folder to scan. */
    private suspend fun refreshPickedAvailability() {
        val picked = lock.withLock { ensureLoadedLocked(); states.orEmpty().filter { it.isPicked } }
        if (picked.isEmpty()) return
        val probes = withContext(io) { probePicked(picked) }
        lock.withLock {
            val availability = applyPickedAvailability(states.orEmpty(), probes, clock())
            if (availability.states != states) {
                states = availability.states
                persistLocked()
            }
        }
    }

    companion object {
        const val STARTUP_DELAY_MS = 2_000L
        const val RESCAN_AFTER_MS = 5L * 60 * 1000
    }
}

/** Outcome of [LocalController.deleteFile]. */
sealed interface LocalDeleteResult {
    data class Blocked(val reason: LocalDeleteBlock) : LocalDeleteResult
    data class Done(val name: String, val outcome: LocalDeleteOutcome, val uri: String, val wasPicked: Boolean) : LocalDeleteResult
}
