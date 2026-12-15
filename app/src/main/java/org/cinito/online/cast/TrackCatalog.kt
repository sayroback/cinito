package org.cinito.online.cast

import org.cinito.online.player.AudioTrackOption
import org.cinito.online.player.SubtitleSource
import org.cinito.online.player.SubtitleTrackOption

/**
 * Single owner of the rule that decides which track lists a TV cast uses for one media item.
 *
 * Precedence: the container probe wins whenever it reports tracks. The phone's ExoPlayer view is used
 * only when it describes the same media and the probe is empty. Otherwise the list is empty.
 */
object TrackCatalog {

    /** Outcome of [resolve]: the audio list, the embedded subtitle labels and the preferred audio index. */
    data class Resolved(
        val audioTracks: List<CastAudioTrack>,
        val preferredAudioIndex: Int?,
        val embeddedSubtitleLabels: List<String>,
    )

    fun resolve(
        probeAudio: List<CastAudioTrack>,
        phoneAudio: List<CastAudioTrack>,
        phoneSelectedAudioIndex: Int?,
        probeEmbeddedSubtitleLabels: List<String>,
        phoneEmbeddedSubtitleLabels: List<String>,
        samePlayerMedia: Boolean,
    ): Resolved {
        val (audioTracks, preferredAudioIndex) = when {
            probeAudio.isNotEmpty() -> probeAudio to null
            samePlayerMedia && phoneAudio.isNotEmpty() -> phoneAudio to phoneSelectedAudioIndex
            else -> emptyList<CastAudioTrack>() to null
        }
        val embeddedSubtitleLabels = probeEmbeddedSubtitleLabels.ifEmpty {
            if (samePlayerMedia) phoneEmbeddedSubtitleLabels else emptyList()
        }
        return Resolved(
            audioTracks = audioTracks,
            preferredAudioIndex = preferredAudioIndex,
            embeddedSubtitleLabels = embeddedSubtitleLabels,
        )
    }

    fun phoneAudioTracks(options: List<AudioTrackOption>): List<CastAudioTrack> =
        options.mapIndexed { idx, opt ->
            CastAudioTrack(
                index = idx,
                name = opt.displayLabel,
                language = opt.languageCode,
                codec = opt.codec,
            )
        }

    fun phoneSelectedAudioIndex(options: List<AudioTrackOption>): Int? =
        options.indexOfFirst { it.isSelected }.takeIf { it >= 0 }

    fun phoneEmbeddedSubtitleLabels(options: List<SubtitleTrackOption>): List<String> =
        options
            .filter { it.source == SubtitleSource.Embedded }
            .map { it.displayLabel }
}
