package org.cinito.online.cast

import java.io.ByteArrayOutputStream
import java.util.Locale

data class MkvAudioPatchTarget(
    val audioIndex: Int,
    val trackNumber: Int,
    /** Exact byte offset in the MKV file of the 1-byte TrackType value (0x02 = Audio). */
    val trackTypeValueOffset: Long,
    val language: String? = null,
    val name: String? = null,
)

data class MkvEmbeddedSubtitleTrack(
    val subIndex: Int,
    val trackNumber: Int,
    val codecId: String,
    val language: String? = null,
    val name: String? = null,
    val defaultDurationMs: Long = 3_500L,
    val zlibCompressed: Boolean = false,
) {
    val isPgs: Boolean get() = codecId.equals("S_HDMV/PGS", ignoreCase = true)
}

data class MkvHeaderIndex(
    val timecodeScaleNs: Long,
    val audioTracks: List<MkvAudioPatchTarget>,
    val subtitleTracks: List<MkvEmbeddedSubtitleTrack>,
)

data class LiveSubtitleCue(
    val trackIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val imageDataUrl: String? = null,
    val isClear: Boolean = false,
)

/**
 * Pure-Kotlin EBML/Matroska header parser & in-place audio track patcher + live Cluster
 * subtitle sniffer for streaming torrents on Chromecast / Sony / Android TV.
 *
 * Key invariant: patching unselected audio tracks' 1-byte `TrackType` (0x02 -> 0x10 Logo)
 * happens strictly IN-PLACE with ZERO byte offset shifts, so Matroska `Cues` seeking and
 * HTTP Range requests remain 100% byte-exact on incomplete streaming torrents at 0% CPU.
 */
object MkvLiveStreamProcessor {
    private const val DEFAULT_TIMECODE_SCALE_NS = 1_000_000L
    private const val DEFAULT_SUB_DURATION_MS = 3_500L

    private const val ID_SEGMENT = 0x18538067L
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMECODE_SCALE = 0x2AD7B1L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_LANGUAGE = 0x22B59CL
    private const val ID_LANGUAGE_BCP47 = 0x22B59DL
    private const val ID_NAME = 0x536EL
    private const val ID_DEFAULT_DURATION = 0x23E383L
    private const val ID_CONTENT_ENCODINGS = 0x6D80L
    private const val ID_CONTENT_ENCODING = 0x6240L
    private const val ID_CONTENT_COMPRESSION = 0x5034L
    private const val ID_CONTENT_COMP_ALGO = 0x4254L

    private const val TRACK_TYPE_AUDIO = 0x02
    private const val TRACK_TYPE_SUBTITLE = 0x11
    private const val TRACK_TYPE_IGNORED_LOGO = 0x10

    private val ASS_TAG_REGEX = Regex("""\{\\[^\}\r\n]*\}""")
    private val MULTI_NEWLINE_REGEX = Regex("""\n{2,}""")

    /**
     * Parses the initial bytes (e.g. first 64–256 KB) of an MKV file to locate all audio track
     * `TrackType` byte offsets and all embedded text subtitle tracks.
     */
    fun parseHeader(headerBytes: ByteArray): MkvHeaderIndex? {
        val r = ByteSliceReader(headerBytes)
        var segmentEnd = headerBytes.size.toLong()
        var foundSegment = false
        while (r.pos < headerBytes.size) {
            val id = r.readEbmlId() ?: break
            val size = r.readVintSizeOrUnknown() ?: break
            if (id == ID_SEGMENT) {
                foundSegment = true
                if (size >= 0L) segmentEnd = minOf(headerBytes.size.toLong(), r.pos + size)
                break
            }
            if (size < 0L || !r.skip(size)) break
        }
        if (!foundSegment) return null

        var timecodeScaleNs = DEFAULT_TIMECODE_SCALE_NS
        val audioTracks = mutableListOf<MkvAudioPatchTarget>()
        val subtitleTracks = mutableListOf<MkvEmbeddedSubtitleTrack>()

        while (r.pos < segmentEnd) {
            val id = r.readEbmlId() ?: break
            val size = r.readVintSizeOrUnknown() ?: break
            if (id == 0x1F43B675L) break // Reached first Cluster; header complete
            val elemEnd = if (size >= 0L) minOf(segmentEnd, r.pos + size) else segmentEnd
            when (id) {
                ID_INFO -> if (size >= 0L) {
                    while (r.pos < elemEnd) {
                        val cid = r.readEbmlId() ?: break
                        val csz = r.readVintSizeOrUnknown() ?: break
                        if (csz < 0L || r.pos + csz > elemEnd) break
                        if (cid == ID_TIMECODE_SCALE && csz in 1..8) {
                            val v = r.readUnsignedInt(csz.toInt())
                            if (v > 0L) timecodeScaleNs = v
                        } else {
                            r.skip(csz)
                        }
                    }
                }
                ID_TRACKS -> if (size >= 0L) {
                    parseTracksElement(r, elemEnd, audioTracks, subtitleTracks)
                }
                else -> if (size < 0L || !r.skip(elemEnd - r.pos)) break
            }
            if (size >= 0L && r.pos < elemEnd) r.pos = elemEnd.toInt()
        }

        if (audioTracks.isEmpty() && subtitleTracks.isEmpty()) return null
        return MkvHeaderIndex(
            timecodeScaleNs = timecodeScaleNs,
            audioTracks = audioTracks,
            subtitleTracks = subtitleTracks,
        )
    }

    /**
     * Patches [buffer]`[0 until length]` (which represents MKV file bytes starting at [chunkStartOffset])
     * IN-PLACE so that ONLY [selectedAudioIndex] keeps `TrackType = 0x02` (Audio), while every other
     * audio track has its 1-byte `TrackType` flipped to `0x10` (Logo, skipped by Chromium/FFmpeg).
     * Returns the number of audio tracks masked in this chunk.
     */
    fun patchAudioTracksInPlace(
        index: MkvHeaderIndex,
        selectedAudioIndex: Int?,
        chunkStartOffset: Long,
        buffer: ByteArray,
        length: Int,
    ): Int {
        if (selectedAudioIndex == null || index.audioTracks.size <= 1) return 0
        if (selectedAudioIndex !in index.audioTracks.indices) return 0
        val chunkEnd = chunkStartOffset + length
        var patched = 0
        for (track in index.audioTracks) {
            if (track.audioIndex == selectedAudioIndex) continue
            val off = track.trackTypeValueOffset
            if (off in chunkStartOffset until chunkEnd) {
                val rel = (off - chunkStartOffset).toInt()
                if (buffer[rel].toInt() and 0xFF == TRACK_TYPE_AUDIO) {
                    buffer[rel] = TRACK_TYPE_IGNORED_LOGO.toByte()
                    patched++
                }
            }
        }
        return patched
    }

    private fun parseTracksElement(
        r: ByteSliceReader,
        tracksEnd: Long,
        audioOut: MutableList<MkvAudioPatchTarget>,
        subOut: MutableList<MkvEmbeddedSubtitleTrack>,
    ) {
        while (r.pos < tracksEnd) {
            val id = r.readEbmlId() ?: break
            val size = r.readVintSizeOrUnknown() ?: break
            if (size < 0L) break
            val entryEnd = minOf(tracksEnd, r.pos + size)
            if (id == ID_TRACK_ENTRY) {
                var trackNumber = -1
                var trackType = -1
                var trackTypeValueOffset = -1L
                var codecId = ""
                var language: String? = null
                var name: String? = null
                var defaultDurMs = DEFAULT_SUB_DURATION_MS
                var zlibCompressed = false

                while (r.pos < entryEnd) {
                    val fid = r.readEbmlId() ?: break
                    val fsz = r.readVintSizeOrUnknown() ?: break
                    if (fsz < 0L || r.pos + fsz > entryEnd) break
                    val fEnd = r.pos + fsz.toInt()
                    when (fid) {
                        ID_TRACK_NUMBER -> if (fsz in 1..4) trackNumber = r.readUnsignedInt(fsz.toInt()).toInt()
                        ID_TRACK_TYPE -> if (fsz == 1L) {
                            trackTypeValueOffset = r.pos.toLong()
                            trackType = r.readUnsignedInt(1).toInt()
                        } else {
                            r.skip(fsz)
                        }
                        ID_CODEC_ID -> if (fsz in 1..256) codecId = r.readUtf8(fsz.toInt()).trim()
                        ID_LANGUAGE -> if (language == null && fsz in 1..64) language = r.readUtf8(fsz.toInt()).trim()
                        ID_LANGUAGE_BCP47 -> if (fsz in 1..64) language = r.readUtf8(fsz.toInt()).trim()
                        ID_NAME -> if (fsz in 1..256) name = r.readUtf8(fsz.toInt()).trim()
                        ID_DEFAULT_DURATION -> if (fsz in 1..8) {
                            val ns = r.readUnsignedInt(fsz.toInt())
                            if (ns > 0L) defaultDurMs = (ns / 1_000_000L).coerceIn(500L, 15_000L)
                        }
                        ID_CONTENT_ENCODINGS -> {
                            zlibCompressed = parseHasZlibCompression(r, fEnd)
                        }
                        else -> r.skip(fsz)
                    }
                    r.pos = fEnd
                }

                if (trackNumber > 0) {
                    if (trackType == TRACK_TYPE_AUDIO && trackTypeValueOffset >= 0L) {
                        audioOut += MkvAudioPatchTarget(
                            audioIndex = audioOut.size,
                            trackNumber = trackNumber,
                            trackTypeValueOffset = trackTypeValueOffset,
                            language = language,
                            name = name,
                        )
                    } else if (trackType == TRACK_TYPE_SUBTITLE && isSupportedLiveSubtitleCodec(codecId)) {
                        subOut += MkvEmbeddedSubtitleTrack(
                            subIndex = subOut.size,
                            trackNumber = trackNumber,
                            codecId = codecId,
                            language = language,
                            name = name,
                            defaultDurationMs = defaultDurMs,
                            zlibCompressed = zlibCompressed,
                        )
                    }
                }
            }
            r.pos = entryEnd.toInt()
        }
    }

    private fun parseHasZlibCompression(r: ByteSliceReader, end: Int): Boolean {
        while (r.pos < end) {
            val id = r.readEbmlId() ?: break
            val sz = r.readVintSizeOrUnknown() ?: break
            if (sz < 0L || r.pos + sz > end) break
            val elemEnd = r.pos + sz.toInt()
            if (id == ID_CONTENT_ENCODING) {
                while (r.pos < elemEnd) {
                    val cid = r.readEbmlId() ?: break
                    val csz = r.readVintSizeOrUnknown() ?: break
                    if (csz < 0L || r.pos + csz > elemEnd) break
                    val compEnd = r.pos + csz.toInt()
                    if (cid == ID_CONTENT_COMPRESSION) {
                        var algo = 0L // Matroska spec default when ContentCompression is present: 0 = zlib
                        while (r.pos < compEnd) {
                            val aid = r.readEbmlId() ?: break
                            val asz = r.readVintSizeOrUnknown() ?: break
                            if (asz < 0L || r.pos + asz > compEnd) break
                            val aEnd = r.pos + asz.toInt()
                            if (aid == ID_CONTENT_COMP_ALGO && asz in 1..4) {
                                algo = r.readUnsignedInt(asz.toInt())
                            }
                            r.pos = aEnd
                        }
                        if (algo == 0L) return true
                    }
                    r.pos = compEnd
                }
            }
            r.pos = elemEnd
        }
        return false
    }

    internal fun isSupportedLiveSubtitleCodec(codecId: String): Boolean {
        val c = codecId.trim().uppercase(Locale.ROOT)
        return c == "S_TEXT/UTF8" || c == "S_TEXT/ASS" || c == "S_TEXT/SSA" ||
            c == "S_TEXT/WEBVTT" || c == "S_TEXT/ASCII" || c == "S_HDMV/PGS"
    }

    internal fun cleanSubtitlePayload(rawText: String, codecId: String): String {
        val c = codecId.trim().uppercase(Locale.ROOT)
        var text = rawText.replace("\r\n", "\n").replace('\r', '\n')
        if (c == "S_TEXT/ASS" || c == "S_TEXT/SSA") {
            // Matroska ASS block format: ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text
            val parts = text.split(',', limit = 9)
            if (parts.size < 9) return ""
            text = parts[8]
            text = text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            text = ASS_TAG_REGEX.replace(text, "")
        }
        text = text.replace(Regex("</?[^>]+>"), "")
        text = MULTI_NEWLINE_REGEX.replace(text, "\n").trim()
        return text
    }

    /**
     * Stateful in-flight Cluster sniffer fed chunks directly from `CastMediaHttpResponder`.
     * Scans for Matroska Cluster boundaries (`1F 43 B6 75`), parses `Timecode` (`0xE7`) and any
     * `SimpleBlock` (`0xA3`) / `BlockGroup` (`0xA0`) belonging to embedded text subtitle tracks,
     * and emits [LiveSubtitleCue]s with zero extra disk/network I/O.
     */
    class ClusterSubtitleSniffer(
        private val index: MkvHeaderIndex,
    ) {
        private val subByTrackNum = index.subtitleTracks.associateBy { it.trackNumber }
        private val pgsDecoders = index.subtitleTracks
            .filter { it.isPgs }
            .associate { it.trackNumber to PgsSubtitleDecoder(it.subIndex) }
        private val pending = ByteArrayOutputStream(64 * 1024)
        private var currentClusterTimecode = -1L

        fun feed(bytes: ByteArray, length: Int): List<LiveSubtitleCue> {
            if (subByTrackNum.isEmpty() || length <= 0) return emptyList()
            pending.write(bytes, 0, length)
            // Keep rolling buffer bounded so we never accumulate video frames in memory.
            val data = pending.toByteArray()
            val out = mutableListOf<LiveSubtitleCue>()
            val consumed = scanBuffer(data, out)
            pending.reset()
            val remaining = data.size - consumed
            if (remaining > 0) {
                val keep = minOf(remaining, MAX_CARRY_BYTES)
                pending.write(data, data.size - keep, keep)
            }
            return out
        }

        private fun scanBuffer(data: ByteArray, out: MutableList<LiveSubtitleCue>): Int {
            val scaleMs = index.timecodeScaleNs.toDouble() / 1_000_000.0
            var i = 0
            val limit = data.size
            while (i + 4 < limit) {
                // Fast scan for Cluster ID (1F 43 B6 75) or Timecode (E7) or BlockGroup (A0) or SimpleBlock (A3)
                val b0 = data[i].toInt() and 0xFF
                if (b0 == 0x1F && i + 4 < limit &&
                    (data[i + 1].toInt() and 0xFF) == 0x43 &&
                    (data[i + 2].toInt() and 0xFF) == 0xB6 &&
                    (data[i + 3].toInt() and 0xFF) == 0x75
                ) {
                    val r = ByteSliceReader(data, i + 4)
                    val sz = r.readVintSizeOrUnknown() ?: return i
                    // Look for Cluster Timecode (0xE7) right after Cluster header
                    val probeLimit = minOf(limit, r.pos + 32)
                    var foundTimecode = false
                    while (r.pos < probeLimit) {
                        val cid = r.readEbmlId() ?: break
                        val csz = r.readVintSizeOrUnknown() ?: break
                        if (cid == 0xE7L && csz in 1..8) {
                            if (r.pos + csz > limit) return i // Carry Cluster header across chunk boundary
                            currentClusterTimecode = r.readUnsignedInt(csz.toInt())
                            i = r.pos
                            foundTimecode = true
                            break
                        }
                        if (csz < 0L || r.pos + csz > probeLimit) break
                        r.skip(csz)
                    }
                    if (!foundTimecode && r.pos + 32 > limit) return i
                    if (i < r.pos) i = r.pos else i += 4
                    continue
                }

                if (currentClusterTimecode >= 0L && (b0 == 0xA0 || b0 == 0xA3)) {
                    val r = ByteSliceReader(data, i + 1)
                    val sz = r.readVintSizeOrUnknown()
                    if (sz == null) {
                        if (i + 9 >= limit) return i
                        i++
                        continue
                    }
                    if (sz in 4..MAX_SUB_ELEMENT_BYTES) {
                        if (b0 == 0xA3) {
                            // Peek trackNumber before deciding to buffer across chunk boundary.
                            if (r.pos >= limit) return i
                            val peek = ByteSliceReader(data, r.pos)
                            val peekTrack = peek.readVintSizeOrUnknown()?.toInt()
                            if (peekTrack != null && peekTrack in subByTrackNum) {
                                if (r.pos + sz > limit) return i
                                val elemEnd = r.pos + sz.toInt()
                                val cues = tryParseBlock(data, r.pos, elemEnd, null, scaleMs)
                                if (cues != null) {
                                    out += cues
                                    i = elemEnd
                                    continue
                                }
                            }
                        } else {
                            // BlockGroup (0xA0): first child must be Block (0xA1), BlockDuration (0x9B),
                            // ReferenceBlock (0xFB), or BlockAdditions (0x75).
                            if (r.pos >= limit) return i
                            val firstChild = data[r.pos].toInt() and 0xFF
                            if (firstChild == 0xA1 || firstChild == 0x9B || firstChild == 0xFB || firstChild == 0x75) {
                                if (r.pos + sz > limit) return i
                                val elemEnd = r.pos + sz.toInt()
                                var blockStart = -1
                                var blockEnd = -1
                                var durationUnits: Long? = null
                                val gr = ByteSliceReader(data, r.pos)
                                var validGroup = true
                                while (gr.pos < elemEnd) {
                                    val gid = gr.readEbmlId() ?: run { validGroup = false; break }
                                    val gsz = gr.readVintSizeOrUnknown() ?: run { validGroup = false; break }
                                    if (gsz < 0L || gr.pos + gsz > elemEnd) { validGroup = false; break }
                                    val gEnd = gr.pos + gsz.toInt()
                                    when (gid) {
                                        0xA1L -> {
                                            blockStart = gr.pos
                                            blockEnd = gEnd
                                        }
                                        0x9BL -> if (gsz in 1..8) durationUnits = gr.readUnsignedInt(gsz.toInt())
                                    }
                                    gr.pos = gEnd
                                }
                                if (validGroup && blockStart >= 0 && blockEnd > blockStart) {
                                    val cues = tryParseBlock(data, blockStart, blockEnd, durationUnits, scaleMs)
                                    if (cues != null) {
                                        out += cues
                                        i = elemEnd
                                        continue
                                    }
                                }
                            }
                        }
                    }
                }
                i++
            }
            return i
        }

        /**
         * Returns `null` when the block is not a valid subtitle block (false positive),
         * or a non-null list (possibly empty for PGS accumulation segments like PDS/WDS) when valid.
         */
        private fun tryParseBlock(
            data: ByteArray,
            start: Int,
            end: Int,
            durationUnits: Long?,
            scaleMs: Double,
        ): List<LiveSubtitleCue>? {
            val r = ByteSliceReader(data, start)
            val trackNum = r.readVintSizeOrUnknown()?.toInt() ?: return null
            val sub = subByTrackNum[trackNum] ?: return null
            if (r.pos + 3 > end) return null
            val relTc = (((data[r.pos].toInt() and 0xFF) shl 8) or (data[r.pos + 1].toInt() and 0xFF)).toShort().toLong()
            if (relTc !in -5_000L..60_000L) return null
            val flags = data[r.pos + 2].toInt() and 0xFF
            // Skip laced blocks and reject reserved flag bits (prevents video-frame false positives).
            if ((flags and 0x76) != 0) return null
            val payloadStart = r.pos + 3
            if (payloadStart >= end) return null
            val startMs = ((currentClusterTimecode + relTc) * scaleMs).toLong().coerceAtLeast(0L)

            val payloadBytes: ByteArray
            val payloadOff: Int
            val payloadLen: Int
            if (sub.zlibCompressed) {
                val inflated = inflateZlib(data, payloadStart, end - payloadStart) ?: return null
                payloadBytes = inflated
                payloadOff = 0
                payloadLen = inflated.size
            } else {
                payloadBytes = data
                payloadOff = payloadStart
                payloadLen = end - payloadStart
            }
            if (payloadLen <= 0) return null

            if (sub.isPgs) {
                if (!isValidPgsBlockStructure(payloadBytes, payloadOff, payloadLen)) return null
                val decoder = pgsDecoders[sub.trackNumber] ?: return null
                return decoder.feedBlock(payloadBytes, payloadOff, payloadLen, startMs)
            }

            // Reject binary payloads containing NUL, DEL, or non-whitespace ASCII control bytes.
            for (p in payloadOff until (payloadOff + payloadLen)) {
                val c = payloadBytes[p].toInt() and 0xFF
                if ((c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0D) || c == 0x7F) return null
            }
            val raw = String(payloadBytes, payloadOff, payloadLen, Charsets.UTF_8)
            if (raw.indexOf('\uFFFD') >= 0) return null
            val clean = cleanSubtitlePayload(raw, sub.codecId)
            if (clean.isEmpty()) return null
            val durMs = if (durationUnits != null && durationUnits > 0L) {
                (durationUnits * scaleMs).toLong().coerceIn(400L, 20_000L)
            } else {
                sub.defaultDurationMs
            }
            return listOf(
                LiveSubtitleCue(
                    trackIndex = sub.subIndex,
                    startMs = startMs,
                    endMs = startMs + durMs,
                    text = clean,
                ),
            )
        }

        private fun isValidPgsBlockStructure(buf: ByteArray, offset: Int, length: Int): Boolean {
            if (length < 3) return false
            var p = offset
            val end = offset + length
            var segCount = 0
            while (p + 3 <= end) {
                val t = buf[p].toInt() and 0xFF
                if (!PgsSubtitleDecoder.isValidPgsSegmentStart(t)) return false
                val segLen = ((buf[p + 1].toInt() and 0xFF) shl 8) or (buf[p + 2].toInt() and 0xFF)
                p += 3 + segLen
                if (p > end) return false
                segCount++
            }
            return segCount > 0 && p == end
        }

        private fun inflateZlib(src: ByteArray, offset: Int, length: Int): ByteArray? {
            val inflater = java.util.zip.Inflater()
            return try {
                inflater.setInput(src, offset, length)
                val out = ByteArrayOutputStream(minOf(length * 2, 16 * 1024))
                val buf = ByteArray(4096)
                var total = 0
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    }
                    total += n
                    if (total > MAX_INFLATED_BYTES) return null
                    out.write(buf, 0, n)
                }
                if (!inflater.finished() || total == 0) null else out.toByteArray()
            } catch (_: Throwable) {
                null
            } finally {
                inflater.end()
            }
        }

        companion object {
            private const val MAX_SUB_ELEMENT_BYTES = 128 * 1024L
            private const val MAX_CARRY_BYTES = 128 * 1024
            private const val MAX_INFLATED_BYTES = 512 * 1024
        }
    }

    private class ByteSliceReader(
        private val data: ByteArray,
        var pos: Int = 0,
    ) {
        fun readEbmlId(): Long? {
            if (pos >= data.size) return null
            val first = data[pos].toInt() and 0xFF
            if (first == 0) return null
            var mask = 0x80
            var len = 1
            while (len <= 4 && (first and mask) == 0) {
                mask = mask shr 1
                len++
            }
            if (len > 4 || pos + len > data.size) return null
            var value = first.toLong()
            for (k in 1 until len) {
                value = (value shl 8) or (data[pos + k].toInt() and 0xFF).toLong()
            }
            pos += len
            return value
        }

        fun readVintSizeOrUnknown(): Long? {
            if (pos >= data.size) return null
            val first = data[pos].toInt() and 0xFF
            if (first == 0) return null
            var mask = 0x80
            var len = 1
            while (len <= 8 && (first and mask) == 0) {
                mask = mask shr 1
                len++
            }
            if (len > 8 || pos + len > data.size) return null
            val firstBits = first and (mask - 1)
            var value = firstBits.toLong()
            var allOnes = (firstBits == mask - 1)
            for (k in 1 until len) {
                val b = data[pos + k].toInt() and 0xFF
                value = (value shl 8) or b.toLong()
                if (b != 0xFF) allOnes = false
            }
            pos += len
            return if (allOnes) -1L else value
        }

        fun readUnsignedInt(len: Int): Long {
            var v = 0L
            for (k in 0 until len) {
                v = (v shl 8) or (data[pos + k].toInt() and 0xFF).toLong()
            }
            pos += len
            return v
        }

        fun readUtf8(len: Int): String {
            val s = String(data, pos, len, Charsets.UTF_8)
            pos += len
            return s
        }

        fun skip(bytes: Long): Boolean {
            if (bytes < 0L || pos + bytes > data.size) return false
            pos += bytes.toInt()
            return true
        }
    }
}
