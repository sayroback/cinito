package org.cinito.online.cast

/**
 * Delivery strategy decided before publishing a media item to a Cast receiver.
 * Pure & JVM-testable: keeps Chromecast Gen 2 and multi-audio MKV rules explicit.
 */
sealed interface CastDeliveryPlan {
    /** Serve the original container directly without remuxing. */
    data object DirectStream : CastDeliveryPlan

    /**
     * Remux video zero-copy into MP4 with only [audioTrackIndex] selected, optionally
     * transcoding that audio track to stereo AAC when required by hardware (e.g. Chromecast Gen 2).
     */
    data class RemuxSelectedAudio(
        val audioTrackIndex: Int,
        val transcodeAudioToAac: Boolean,
        val reason: String,
    ) : CastDeliveryPlan
}

object CastRemuxPlanner {
    fun plan(
        device: CastDevice,
        media: CastMediaSource,
        requestedAudioIndex: Int?,
        advice: CastCompatibilityAdvice,
    ): CastDeliveryPlan {
        if (device.protocol != CastProtocol.GoogleCast) return CastDeliveryPlan.DirectStream
        // Never block incomplete streaming torrents with a full-file remux pass.
        if (!media.isSourceFileComplete) return CastDeliveryPlan.DirectStream
        val targetIndex = (requestedAudioIndex ?: advice.recommendedAudioIndex ?: 0).coerceAtLeast(0)
        if (advice.needsAudioTranscodeToAac) {
            return CastDeliveryPlan.RemuxSelectedAudio(
                audioTrackIndex = targetIndex,
                transcodeAudioToAac = true,
                reason = "audio_transcode_aac_for_${advice.capabilities.profile.name}",
            )
        }
        val isMkv = media.mimeType.contains("matroska", ignoreCase = true) ||
            media.title.endsWith(".mkv", ignoreCase = true)
        if (isMkv && media.audioTracks.size > 1 && targetIndex > 0) {
            return CastDeliveryPlan.RemuxSelectedAudio(
                audioTrackIndex = targetIndex,
                transcodeAudioToAac = false,
                reason = "select_non_default_mkv_audio_track",
            )
        }
        return CastDeliveryPlan.DirectStream
    }
}
