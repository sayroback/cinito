package org.cinito.online.player

import kotlinx.coroutines.CancellationException
import org.cinito.online.cast.WebOsCastMode
import org.cinito.online.settings.SubtitleStyleConfig
import org.cinito.online.ui.player.remote.CastUiPolicies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.DownloadEntry
import webtor.app.PlaybackItem
import webtor.app.SavedFile

class PlaybackHelpersTest {

    private fun testEntry(files: List<SavedFile>) = DownloadEntry(
        key = "hash123",
        title = "Show",
        source = "magnet:?xt=urn:btih:hash123",
        metadata = "",
        engineId = null,
        destination = "",
        files = files,
        selected = files.map { it.index }.toSet(),
    )

    @Test
    fun `recordBestEffort absorbs non-cancellation exceptions and reports to onError`() {
        var captured: Throwable? = null
        PlaybackBookmarkRecorder.recordBestEffort(onError = { captured = it }) {
            error("disk full")
        }
        assertTrue(captured is IllegalStateException)
        assertEquals("disk full", captured?.message)
    }

    @Test(expected = CancellationException::class)
    fun `recordBestEffort rethrows CancellationException`() {
        PlaybackBookmarkRecorder.recordBestEffort(onError = {}) {
            throw CancellationException("job cancelled")
        }
    }

    @Test
    fun `EpisodeFileResolver matches canonical bookmark URI before filename`() {
        val ep1 = SavedFile(index = 0, name = "Episode.mkv", path = "s1/Episode.mkv", length = 100L)
        val ep2 = SavedFile(index = 1, name = "Episode.mkv", path = "s2/Episode.mkv", length = 200L)
        val entry = testEntry(listOf(ep1, ep2))
        val item = PlaybackItem(uri = "http://127.0.0.1:9999/stream/1", name = "Episode.mkv")
        val bookmarkUris = mapOf(item.uri to "content://cinito/hash123/1")

        val resolved = EpisodeFileResolver.findFile(
            entry = entry,
            item = item,
            bookmarkUris = bookmarkUris,
            uriForFile = { e, f -> "content://cinito/${e.key}/${f.index}" },
        )
        assertEquals(1, resolved?.index)
    }

    @Test
    fun `EpisodeFileResolver falls back to filename when URI does not match`() {
        val ep1 = SavedFile(index = 0, name = "Show.S01E01.mkv", path = "Show.S01E01.mkv", length = 100L)
        val ep2 = SavedFile(index = 1, name = "Show.S01E02.mkv", path = "Show.S01E02.mkv", length = 200L)
        val entry = testEntry(listOf(ep1, ep2))
        val item = PlaybackItem(uri = "http://127.0.0.1:9999/other", name = "Show.S01E02.mkv")

        val resolved = EpisodeFileResolver.findFile(
            entry = entry,
            item = item,
            uriForFile = { e, f -> "content://cinito/${e.key}/${f.index}" },
        )
        assertEquals(1, resolved?.index)
        assertEquals("Show.S01E02.mkv", resolved?.name)
    }

    @Test
    fun `EpisodeFileResolver returns null for null entry or unmatched item`() {
        val item = PlaybackItem(uri = "http://127.0.0.1/missing", name = "Missing.mkv")
        assertNull(EpisodeFileResolver.findFile(null, item))

        val entry = testEntry(emptyList())
        assertNull(
            EpisodeFileResolver.findFile(
                entry = entry,
                item = item,
                uriForFile = { e, f -> "content://cinito/${e.key}/${f.index}" },
            ),
        )
    }

    @Test
    fun `withAttachedSubtitle appends new subtitle and deduplicates by URI`() {
        val existing = listOf(PlaybackItem("content://sub/1.srt", "es.srt"))
        val dup = PlaybackItem("content://sub/1.srt", "es-copy.srt")
        val fresh = PlaybackItem("content://sub/2.srt", "en.srt")

        assertEquals(existing, PlaybackSessionHelpers.withAttachedSubtitle(existing, dup))
        assertEquals(existing + fresh, PlaybackSessionHelpers.withAttachedSubtitle(existing, fresh))
    }

    @Test
    fun `remainingDiscoveryFloorMs enforces 2500ms floor safely`() {
        assertEquals(0L, PlaybackSessionHelpers.remainingDiscoveryFloorMs(startedAtMs = 0L, nowMs = 5_000L))
        assertEquals(2_000L, PlaybackSessionHelpers.remainingDiscoveryFloorMs(startedAtMs = 1_000L, nowMs = 1_500L))
        assertEquals(0L, PlaybackSessionHelpers.remainingDiscoveryFloorMs(startedAtMs = 1_000L, nowMs = 4_000L))
        assertEquals(2_500L, PlaybackSessionHelpers.remainingDiscoveryFloorMs(startedAtMs = 5_000L, nowMs = 4_000L))
    }

    @Test
    fun `CastUiPolicies gates WebOS modes and clamps subtitle font size`() {
        assertFalse(CastUiPolicies.isWebOsModeVisible(WebOsCastMode.ReceiverApp, hasCiniToTvApp = false, activeWebOsMode = WebOsCastMode.Browser))
        assertTrue(CastUiPolicies.isWebOsModeVisible(WebOsCastMode.ReceiverApp, hasCiniToTvApp = false, activeWebOsMode = WebOsCastMode.ReceiverApp))
        assertTrue(CastUiPolicies.isWebOsModeVisible(WebOsCastMode.ReceiverApp, hasCiniToTvApp = true, activeWebOsMode = WebOsCastMode.Auto))

        assertFalse(CastUiPolicies.isWebOsModeEnabled(WebOsCastMode.Dlna, hasDlna = false))
        assertTrue(CastUiPolicies.isWebOsModeEnabled(WebOsCastMode.Dlna, hasDlna = true))
        assertTrue(CastUiPolicies.isWebOsModeEnabled(WebOsCastMode.Browser, hasDlna = false))

        assertEquals(14f, CastUiPolicies.adjustSubtitleFontSize(SubtitleStyleConfig(fontSizeSp = 15f), -2f).fontSizeSp)
        assertEquals(32f, CastUiPolicies.adjustSubtitleFontSize(SubtitleStyleConfig(fontSizeSp = 31f), +2f).fontSizeSp)
        assertEquals(22f, CastUiPolicies.adjustSubtitleFontSize(SubtitleStyleConfig(fontSizeSp = 20f), +2f).fontSizeSp)
    }
}
