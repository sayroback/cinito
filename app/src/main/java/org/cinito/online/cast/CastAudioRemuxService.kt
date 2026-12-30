package org.cinito.online.cast

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Phone-side zero-copy video remuxer + optional AAC stereo audio transcoder for Chromecast
 * (including Chromecast Gen 2 and Sony Bravia Google TV).
 *
 * Uses Android's built-in MediaExtractor + MediaCodec + MediaMuxer (zero extra APK bloat):
 * - Video samples are copied verbatim (0% video transcode CPU).
 * - Only the chosen audio track is muxed (either zero-copy if already MP4-safe AAC/MP3, or
 *   decoded to PCM and encoded to stereo AAC-LC 192 kbps when required by Chromecast Gen 2).
 * - Bounded cache (max 2 files in cacheDir/cast_remux) with atomic temp->final rename.
 */
internal class CastAudioRemuxService(
    private val context: Context,
) {
    private val cacheRoot: File
        get() = File(context.cacheDir, "cast_remux").apply { mkdirs() }

    suspend fun remux(
        sourceUri: String,
        audioTrackIndex: Int,
        transcodeAudioToAac: Boolean,
    ): File? {
        val key = cacheKey(sourceUri, audioTrackIndex, transcodeAudioToAac)
        val finalFile = File(cacheRoot, "$key.mp4")
        if (finalFile.exists() && finalFile.length() > 0L) {
            finalFile.setLastModified(System.currentTimeMillis())
            CastLog.event("Remux", "cache.hit", "audioIndex" to audioTrackIndex, "aac" to transcodeAudioToAac)
            return finalFile
        }
        pruneCache(keep = MAX_CACHED_FILES - 1)
        val tmpFile = File(cacheRoot, "$key.tmp.mp4")
        if (tmpFile.exists()) tmpFile.delete()

        val startMs = System.currentTimeMillis()
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            videoExtractor = openExtractor(sourceUri) ?: return null
            val videoIdx = findTrackIndex(videoExtractor, "video/")
            if (videoIdx < 0) {
                CastLog.w("Remux", "no video track found")
                return null
            }
            val videoFormat = videoExtractor.getTrackFormat(videoIdx)

            audioExtractor = openExtractor(sourceUri) ?: return null
            val audioIndices = findAllTrackIndices(audioExtractor, "audio/")
            val chosenAudioTrack = audioIndices.getOrNull(audioTrackIndex) ?: audioIndices.firstOrNull() ?: -1
            val audioFormat = if (chosenAudioTrack >= 0) audioExtractor.getTrackFormat(chosenAudioTrack) else null
            val audioMime = audioFormat?.getString(MediaFormat.KEY_MIME).orEmpty()
            val needsAac = chosenAudioTrack >= 0 && (transcodeAudioToAac || !isMp4DirectCopyAudioMime(audioMime))

            muxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoFormat)

            if (chosenAudioTrack < 0 || audioFormat == null) {
                muxer.start()
                copyTrackSamples(videoExtractor, videoIdx, muxer, muxVideoTrack)
            } else if (!needsAac) {
                val muxAudioTrack = muxer.addTrack(audioFormat)
                muxer.start()
                copyTrackSamples(videoExtractor, videoIdx, muxer, muxVideoTrack)
                copyTrackSamples(audioExtractor, chosenAudioTrack, muxer, muxAudioTrack)
            } else {
                remuxWithAacAudioTranscode(
                    videoExtractor = videoExtractor,
                    videoTrackIdx = videoIdx,
                    audioExtractor = audioExtractor,
                    audioTrackIdx = chosenAudioTrack,
                    audioInputFormat = audioFormat,
                    muxer = muxer,
                    muxVideoTrack = muxVideoTrack,
                )
            }

            muxer.stop()
            muxer.release()
            muxer = null

            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            CastLog.event(
                "Remux",
                "complete",
                "audioIndex" to audioTrackIndex,
                "aac" to needsAac,
                "sizeBytes" to finalFile.length(),
                "elapsedMs" to (System.currentTimeMillis() - startMs),
            )
            return finalFile
        } catch (ce: CancellationException) {
            runCatching { tmpFile.delete() }
            throw ce
        } catch (err: Throwable) {
            CastLog.w("Remux", "remux failed (audioIndex=$audioTrackIndex aac=$transcodeAudioToAac)", err)
            runCatching { tmpFile.delete() }
            return null
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    private fun openExtractor(sourceUri: String): MediaExtractor? {
        val extractor = MediaExtractor()
        return try {
            when {
                sourceUri.startsWith("content://", ignoreCase = true) -> {
                    val pfd = context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r")
                        ?: return null
                    pfd.use { extractor.setDataSource(it.fileDescriptor) }
                }
                sourceUri.startsWith("file://", ignoreCase = true) -> {
                    extractor.setDataSource(Uri.parse(sourceUri).path ?: return null)
                }
                else -> {
                    extractor.setDataSource(sourceUri)
                }
            }
            extractor
        } catch (err: Throwable) {
            runCatching { extractor.release() }
            CastLog.w("Remux", "openExtractor failed", err)
            null
        }
    }

    private suspend fun copyTrackSamples(
        extractor: MediaExtractor,
        trackIndex: Int,
        muxer: MediaMuxer,
        muxTrackIndex: Int,
    ) {
        extractor.selectTrack(trackIndex)
        val buffer = ByteBuffer.allocate(SAMPLE_BUFFER_BYTES)
        val info = MediaCodec.BufferInfo()
        var count = 0
        while (true) {
            if (++count and 0xFF == 0) currentCoroutineContext().ensureActive()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(muxTrackIndex, buffer, info)
            extractor.advance()
        }
        extractor.unselectTrack(trackIndex)
    }

    private suspend fun remuxWithAacAudioTranscode(
        videoExtractor: MediaExtractor,
        videoTrackIdx: Int,
        audioExtractor: MediaExtractor,
        audioTrackIdx: Int,
        audioInputFormat: MediaFormat,
        muxer: MediaMuxer,
        muxVideoTrack: Int,
    ) {
        val inputMime = audioInputFormat.getString(MediaFormat.KEY_MIME)
            ?: throw IllegalStateException("Missing audio MIME type")
        val sampleRate = audioInputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val inputChannels = audioInputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val targetChannels = inputChannels.coerceIn(1, 2)

        val decoder = MediaCodec.createDecoderByType(inputMime)
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            decoder.configure(audioInputFormat, null, null, 0)
            val encFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                targetChannels,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            decoder.start()
            encoder.start()

            audioExtractor.selectTrack(audioTrackIdx)
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var muxAudioTrack = -1
            var muxerStarted = false
            var extractorDone = false
            var decoderDone = false
            var encoderDone = false
            var loopCount = 0

            while (!encoderDone) {
                if (++loopCount and 0x7F == 0) currentCoroutineContext().ensureActive()

                if (!extractorDone) {
                    val inIdx = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val size = audioExtractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, audioExtractor.sampleTime.coerceAtLeast(0L), 0)
                            audioExtractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, CODEC_TIMEOUT_US)
                    if (outIdx >= 0) {
                        val decBuf = decoder.getOutputBuffer(outIdx)!!
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (decInfo.size > 0) {
                            val pcmBytes = downmixPcm16IfNeeded(decBuf, decInfo.offset, decInfo.size, inputChannels, targetChannels)
                            feedEncoder(encoder, pcmBytes, decInfo.presentationTimeUs, 0)
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if (isEos) {
                            feedEncoder(encoder, ByteArray(0), decInfo.presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decoderDone = true
                        }
                    }
                }

                val encOutIdx = encoder.dequeueOutputBuffer(encInfo, CODEC_TIMEOUT_US)
                when {
                    encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxAudioTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    encOutIdx >= 0 -> {
                        val encBuf = encoder.getOutputBuffer(encOutIdx)!!
                        val isConfig = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (!isConfig && encInfo.size > 0 && muxerStarted && muxAudioTrack >= 0) {
                            encBuf.position(encInfo.offset)
                            encBuf.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxAudioTrack, encBuf, encInfo)
                        }
                        val isEos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        encoder.releaseOutputBuffer(encOutIdx, false)
                        if (isEos) encoderDone = true
                    }
                }
            }
            audioExtractor.unselectTrack(audioTrackIdx)
            if (!muxerStarted) {
                muxer.start()
            }
            copyTrackSamples(videoExtractor, videoTrackIdx, muxer, muxVideoTrack)
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }

    private fun feedEncoder(encoder: MediaCodec, data: ByteArray, ptsUs: Long, flags: Int) {
        var offset = 0
        do {
            val idx = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US * 4)
            if (idx < 0) continue
            val buf = encoder.getInputBuffer(idx)!!
            buf.clear()
            val chunk = minOf(buf.remaining(), data.size - offset)
            if (chunk > 0) buf.put(data, offset, chunk)
            offset += chunk
            val isLast = offset >= data.size
            encoder.queueInputBuffer(idx, 0, chunk, ptsUs, if (isLast) flags else 0)
        } while (offset < data.size)
    }

    private fun downmixPcm16IfNeeded(
        src: ByteBuffer,
        offset: Int,
        size: Int,
        inChannels: Int,
        outChannels: Int,
    ): ByteArray {
        val raw = ByteArray(size)
        src.position(offset)
        src.get(raw, 0, size)
        if (inChannels <= outChannels || inChannels < 3 || outChannels != 2) return raw
        val frameBytesIn = inChannels * 2
        val frames = size / frameBytesIn
        val out = ByteArray(frames * 4)
        for (f in 0 until frames) {
            val base = f * frameBytesIn
            val fl = ((raw[base].toInt() and 0xFF) or (raw[base + 1].toInt() shl 8)).toShort().toInt()
            val fr = ((raw[base + 2].toInt() and 0xFF) or (raw[base + 3].toInt() shl 8)).toShort().toInt()
            val fc = ((raw[base + 4].toInt() and 0xFF) or (raw[base + 5].toInt() shl 8)).toShort().toInt()
            val l = (fl + (fc * 7 / 10)).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val r = (fr + (fc * 7 / 10)).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val o = f * 4
            out[o] = (l and 0xFF).toByte()
            out[o + 1] = ((l shr 8) and 0xFF).toByte()
            out[o + 2] = (r and 0xFF).toByte()
            out[o + 3] = ((r shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun findAllTrackIndices(extractor: MediaExtractor, mimePrefix: String): List<Int> {
        val out = mutableListOf<Int>()
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) out += i
        }
        return out
    }

    private fun isMp4DirectCopyAudioMime(mime: String): Boolean =
        mime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true) ||
            mime.equals(MediaFormat.MIMETYPE_AUDIO_MPEG, ignoreCase = true)

    private fun cacheKey(sourceUri: String, audioTrackIndex: Int, transcodeAac: Boolean): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$sourceUri|$audioTrackIndex|$transcodeAac".toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "${hex}_a${audioTrackIndex}_${if (transcodeAac) "aac" else "copy"}"
    }

    private fun pruneCache(keep: Int) {
        val files = cacheRoot.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        files.drop(keep.coerceAtLeast(0)).forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val SAMPLE_BUFFER_BYTES = 1024 * 1024
        private const val CODEC_TIMEOUT_US = 10_000L
        private const val MAX_CACHED_FILES = 2
    }
}
