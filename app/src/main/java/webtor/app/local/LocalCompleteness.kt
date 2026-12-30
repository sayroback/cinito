package webtor.app.local

/** Reads [length] bytes at [offset] of [video]. Null when the file cannot be read or is not seekable. */
fun interface ByteSampler {
    fun read(video: LocalVideo, offset: Long, length: Int): ByteArray?
}

enum class SkipReason(val userVisible: Boolean) {
    /** Not a video: never counted, never shown. */
    NotVideo(false),
    /** Owned by a torrent entry (files, group folder or MediaStore id). */
    Claimed(false),
    /** `.part`, `.crdownload`, `.!ut`, `.aria2`, `.tmp` suffix on a video name. */
    PartialSuffix(true),
    /** `.pending-` / `.trashed-` / dot-prefixed video name. */
    TemporaryName(true),
    EmptyFile(false),
    /** Modified less than 120 s ago, or the provider gave no usable timestamp. */
    TooRecent(true),
    /** The app's own `<title>-<uuid>` folder with no entry: only adopted by explicit confirmation. */
    OwnFolderUnclaimed(true),
    /** A sampled 4 KiB block was all zeros (possible preallocated partial). */
    SamplesZero(true),
    /** A sample could not be read (no sampler, IO error, non-seekable fd). */
    SampleUnreadable(true),
}

sealed interface Completeness {
    object Complete : Completeness
    data class Skip(val reason: SkipReason) : Completeness
}

/**
 * Pure completeness classifier for files the app did not download. Order:
 * extension, claimed, partial/temporary names, size>0, age>=120 s, own folder, 3 samples.
 * Completeness is never proven by size or name: the engine preallocates (`set_len`).
 * Honest limit: 3 samples only catch gross partials; a 95 % file passes ~86 % of the time.
 */
object LocalCompleteness {
    const val MIN_STABLE_MS = 120_000L
    const val SAMPLE_BYTES = 4096
    val PARTIAL_SUFFIXES = listOf(".part", ".crdownload", ".!ut", ".aria2", ".tmp")
    private val TEMP_PREFIXES = listOf(".pending-", ".trashed-")
    private val OWN_FOLDER = Regex(".+-[0-9a-fA-F]{8}(-[0-9a-fA-F]{3,4})*$")

    private val VIDEO_EXT = Regex("\\.(mp4|m4v|mkv|webm|mov|avi)$", RegexOption.IGNORE_CASE)

    fun isVideoName(name: String): Boolean = VIDEO_EXT.containsMatchIn(name)

    fun isOwnFolderName(name: String): Boolean = OWN_FOLDER.matches(name)

    /**
     * [confirmed] is the user's "Reconocer": it lifts the soft checks (age, own folder, samples)
     * but never the hard ones (not a video, claimed, partial/temporary name, empty).
     */
    fun classify(
        video: LocalVideo,
        claims: LocalClaims,
        now: Long,
        sampler: ByteSampler?,
        confirmed: Boolean = false,
    ): Completeness {
        val lower = video.name.lowercase()
        val suffix = PARTIAL_SUFFIXES.firstOrNull { lower.endsWith(it) }
        if (suffix != null) {
            return if (isVideoName(lower.removeSuffix(suffix))) Completeness.Skip(SkipReason.PartialSuffix)
            else Completeness.Skip(SkipReason.NotVideo)
        }
        if (!isVideoName(lower)) return Completeness.Skip(SkipReason.NotVideo)
        if (claims.isClaimed(video)) return Completeness.Skip(SkipReason.Claimed)
        if (lower.startsWith(".") || TEMP_PREFIXES.any { lower.startsWith(it) }) {
            return Completeness.Skip(SkipReason.TemporaryName)
        }
        if (video.size <= 0L) return Completeness.Skip(SkipReason.EmptyFile)
        if (confirmed) return Completeness.Complete
        val age = now - video.lastModified
        if (video.lastModified <= 0L || age < MIN_STABLE_MS) return Completeness.Skip(SkipReason.TooRecent)
        if (video.ancestorNames.any { isOwnFolderName(it) }) return Completeness.Skip(SkipReason.OwnFolderUnclaimed)
        return sampleCheck(video, sampler)
    }

    private fun sampleCheck(video: LocalVideo, sampler: ByteSampler?): Completeness {
        if (sampler == null) return Completeness.Skip(SkipReason.SampleUnreadable)
        for (offset in sampleOffsets(video.size)) {
            val len = minOf(SAMPLE_BYTES.toLong(), video.size - offset).toInt()
            if (len <= 0) return Completeness.Skip(SkipReason.SampleUnreadable)
            val bytes = sampler.read(video, offset, len)
            if (bytes == null || bytes.isEmpty()) return Completeness.Skip(SkipReason.SampleUnreadable)
            if (bytes.all { it == 0.toByte() }) return Completeness.Skip(SkipReason.SamplesZero)
        }
        return Completeness.Complete
    }

    /** 33 %, 66 % and the final block. */
    fun sampleOffsets(size: Long): List<Long> {
        val end = maxOf(0L, size - SAMPLE_BYTES)
        return listOf(size * 33 / 100, size * 66 / 100, end)
    }
}
