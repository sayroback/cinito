package org.cinito.online.cast

import kotlin.math.abs

/** A polled position within this distance of the seek target counts as agreeing with it. */
private const val POSITION_GUARD_TOLERANCE_MS = 2_000L

/**
 * Which TV-reported values must be ignored because the user just issued a contradicting command
 * (seek, volume, mute) and the TV has not caught up yet.
 */
data class OptimisticGuards(
    val position: Boolean = false,
    val positionTargetMs: Long = 0L,
    val volume: Boolean = false,
) {
    companion object {
        val NONE = OptimisticGuards()
    }
}

/** Pure merge of a TV-reported [CastRemoteUpdate] into the phone-side [CastSessionState]. */
object CastSessionReducer {
    fun applyRemoteUpdate(
        current: CastSessionState,
        update: CastRemoteUpdate,
        guards: OptimisticGuards = OptimisticGuards.NONE,
    ): CastSessionState {
        val mediaActive = current.activeSourceUri != null
        val nextStatus = if (mediaActive) (update.status ?: current.status) else current.status
        val reportedPos = when {
            update.status == CastPlaybackStatus.Error -> null
            update.status != null && update.positionMs >= 0L -> update.positionMs
            update.positionMs > 0L -> update.positionMs
            else -> null
        }
        val nextPos = when {
            !mediaActive || reportedPos == null -> current.positionMs
            guards.position && abs(reportedPos - guards.positionTargetMs) > POSITION_GUARD_TOLERANCE_MS -> current.positionMs
            else -> reportedPos
        }
        val nextDur = if (mediaActive && update.durationMs > 0L) update.durationMs else current.durationMs
        val incomingTracks = update.audioTracksUpdate
        val nextTracks = if (
            mediaActive &&
            incomingTracks != null &&
            !(incomingTracks.size <= 1 && current.audioTracks.size > 1)
        ) {
            incomingTracks
        } else {
            current.audioTracks
        }
        val nextHasTvApp = update.hasCiniToTvApp ?: current.hasCiniToTvApp
        val nextCapability = when {
            mediaActive && update.audioCapabilityOverride != null -> update.audioCapabilityOverride
            mediaActive && incomingTracks != null && incomingTracks.size > 1 -> CastAudioControlCapability.NativeSwitch
            else -> current.audioControlCapability
        }
        val nextSubtitlesEnabledOnTv = if (mediaActive) {
            update.subtitleEnabledOnTv ?: current.subtitlesEnabledOnTv
        } else {
            current.subtitlesEnabledOnTv
        }
        val nextSubtitleCapability = if (mediaActive) {
            update.subtitleCapabilityOverride ?: current.subtitleControlCapability
        } else {
            current.subtitleControlCapability
        }
        val nextError = when {
            !mediaActive -> current.errorMessage
            nextStatus == CastPlaybackStatus.Playing || nextStatus == CastPlaybackStatus.Buffering -> null
            update.errorMessage != null -> update.errorMessage
            else -> current.errorMessage
        }
        return current.copy(
            status = nextStatus,
            positionMs = nextPos,
            durationMs = nextDur,
            volume = if (guards.volume) current.volume else update.volume ?: current.volume,
            isMuted = if (guards.volume) current.isMuted else update.isMuted ?: current.isMuted,
            activeSubtitleIndex = if (mediaActive && update.hasSubtitleOverride) update.subtitleOverrideIndex else current.activeSubtitleIndex,
            subtitleControlCapability = nextSubtitleCapability,
            subtitlesEnabledOnTv = nextSubtitlesEnabledOnTv,
            activeAudioIndex = if (mediaActive && update.hasAudioOverride) update.audioOverrideIndex else current.activeAudioIndex,
            audioTracks = nextTracks,
            audioControlCapability = nextCapability,
            hasSsapControl = update.ssapConnected ?: current.hasSsapControl,
            hasCiniToTvApp = nextHasTvApp,
            activeModeLabel = update.modeLabelOverride ?: current.activeModeLabel,
            errorMessage = nextError,
        )
    }

    /**
     * Fills TV-side track lists that are still empty from the phone's ExoPlayer view of the same media.
     * Lists already reported (by the probe at cast time or by the TV) are never replaced; playback fields are untouched.
     */
    fun applyTrackCatalog(
        current: CastSessionState,
        sourceUri: String,
        audioTracks: List<CastAudioTrack>,
        preferredAudioIndex: Int?,
        embeddedSubtitleLabels: List<String>,
    ): CastSessionState {
        val device = current.connectedDevice
        if (device == null || current.activeSourceUri == null || current.activeSourceUri != sourceUri) return current
        val fillAudio = current.audioTracks.isEmpty() && audioTracks.isNotEmpty()
        val fillSubtitles = current.embeddedSubtitleLabels.isEmpty() && embeddedSubtitleLabels.isNotEmpty()
        // activeSubtitleIndex addresses CastSubtitleTrack.index within `subtitles`, which this refresh never changes; the check keeps it valid regardless.
        val validSubtitleIndex = current.activeSubtitleIndex?.takeIf { idx -> current.subtitles.any { it.index == idx } }
        if (!fillAudio && !fillSubtitles) {
            return if (validSubtitleIndex == current.activeSubtitleIndex) {
                current
            } else {
                current.copy(activeSubtitleIndex = validSubtitleIndex)
            }
        }
        val nextAudioTracks = if (fillAudio) audioTracks else current.audioTracks
        val nextAudioIndex = if (fillAudio && current.activeAudioIndex == null) {
            preferredAudioIndex?.takeIf { idx -> audioTracks.any { it.index == idx } } ?: audioTracks.first().index
        } else {
            current.activeAudioIndex
        }
        return current.copy(
            audioTracks = nextAudioTracks,
            activeAudioIndex = nextAudioIndex,
            audioControlCapability = if (fillAudio) {
                CastCapabilityPolicy.audioCapability(
                    device = device,
                    webOsMode = current.activeWebOsMode,
                    trackCount = audioTracks.size,
                )
            } else {
                current.audioControlCapability
            },
            embeddedSubtitleLabels = if (fillSubtitles) embeddedSubtitleLabels else current.embeddedSubtitleLabels,
            activeSubtitleIndex = validSubtitleIndex,
        )
    }
}
