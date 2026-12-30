package org.cinito.online.cast

import org.cinito.online.player.AudioTrackOption
import org.cinito.online.player.SubtitleSource
import org.cinito.online.player.SubtitleTrackOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackCatalogTest {
    private val probeAudio = listOf(
        CastAudioTrack(0, "Español Latino", "es-419", "EAC3"),
        CastAudioTrack(1, "English", "en", "AC3"),
    )
    private val phoneAudio = listOf(
        CastAudioTrack(0, "Phone English", "en", null),
        CastAudioTrack(1, "Phone Spanish", "es", null),
        CastAudioTrack(2, "Phone Commentary", null, null),
    )

    @Test
    fun probeWinsWhenNonEmptyEvenIfPhoneHasTracksForSameMedia() {
        val resolved = TrackCatalog.resolve(
            probeAudio = probeAudio,
            phoneAudio = phoneAudio,
            phoneSelectedAudioIndex = 1,
            probeEmbeddedSubtitleLabels = listOf("probe sub"),
            phoneEmbeddedSubtitleLabels = listOf("phone sub"),
            samePlayerMedia = true,
        )
        assertEquals(probeAudio, resolved.audioTracks)
        assertNull(resolved.preferredAudioIndex)
        assertEquals(listOf("probe sub"), resolved.embeddedSubtitleLabels)
    }

    @Test
    fun probeEmptyAndSameMediaUsesPhoneListWithSelectedIndex() {
        val resolved = TrackCatalog.resolve(
            probeAudio = emptyList(),
            phoneAudio = phoneAudio,
            phoneSelectedAudioIndex = 1,
            probeEmbeddedSubtitleLabels = emptyList(),
            phoneEmbeddedSubtitleLabels = listOf("phone sub"),
            samePlayerMedia = true,
        )
        assertEquals(phoneAudio, resolved.audioTracks)
        assertEquals(1, resolved.preferredAudioIndex)
        assertEquals(listOf("phone sub"), resolved.embeddedSubtitleLabels)
    }

    @Test
    fun probeEmptyAndDifferentMediaGivesEmptyLists() {
        val resolved = TrackCatalog.resolve(
            probeAudio = emptyList(),
            phoneAudio = phoneAudio,
            phoneSelectedAudioIndex = 0,
            probeEmbeddedSubtitleLabels = emptyList(),
            phoneEmbeddedSubtitleLabels = listOf("phone sub"),
            samePlayerMedia = false,
        )
        assertEquals(emptyList<CastAudioTrack>(), resolved.audioTracks)
        assertNull(resolved.preferredAudioIndex)
        assertEquals(emptyList<String>(), resolved.embeddedSubtitleLabels)
    }

    @Test
    fun phoneSelectedAudioIndexPointsAtSelectedOption() {
        val options = listOf(
            audioOption(trackIndex = 0, selected = false),
            audioOption(trackIndex = 1, selected = true),
        )
        assertEquals(1, TrackCatalog.phoneSelectedAudioIndex(options))
        assertNull(TrackCatalog.phoneSelectedAudioIndex(options.map { it.copy(isSelected = false) }))
    }

    @Test
    fun phoneAudioTracksAreReindexedInOrder() {
        val options = listOf(
            audioOption(trackIndex = 4, selected = false, language = "es"),
            audioOption(trackIndex = 7, selected = true, language = "en"),
        )
        val tracks = TrackCatalog.phoneAudioTracks(options)
        assertEquals(listOf(0, 1), tracks.map { it.index })
        assertEquals(listOf("es", "en"), tracks.map { it.language })
    }

    @Test
    fun phoneEmbeddedSubtitleLabelsIgnoreNonEmbeddedSources() {
        val options = listOf(
            subtitleOption(SubtitleSource.Embedded, "Embedded ES"),
            subtitleOption(SubtitleSource.TorrentSidecar, "Sidecar"),
            subtitleOption(SubtitleSource.LocalFile, "Local"),
        )
        assertEquals(listOf("Embedded ES"), TrackCatalog.phoneEmbeddedSubtitleLabels(options))
    }

    private fun audioOption(trackIndex: Int, selected: Boolean, language: String? = "en") = AudioTrackOption(
        id = "a$trackIndex",
        groupIndex = 0,
        trackIndex = trackIndex,
        languageCode = language,
        displayLabel = "Audio $trackIndex",
        codec = "AAC",
        channelLabel = null,
        bitrateKbps = null,
        isSelected = selected,
    )

    private fun subtitleOption(source: SubtitleSource, label: String) = SubtitleTrackOption(
        id = label,
        source = source,
        languageCode = "es",
        displayLabel = label,
        formatLabel = "SRT",
        isSelected = false,
    )
}
