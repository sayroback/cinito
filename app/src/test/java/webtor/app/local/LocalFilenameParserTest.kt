package webtor.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalFilenameParserTest {
    private fun p(n: String) = LocalFilenameParser.parse(n)

    @Test fun sceneNameWithYearAndTags() {
        val r = p("Mi.Pelicula.2019.1080p.BluRay.x264-GRP.mkv")
        assertEquals("Mi Pelicula", r.title)
        assertEquals(2019, r.year)
        assertNull(r.season)
    }

    @Test fun parenthesisedYearWithSpaces() {
        val r = p("El Padrino (1972).mp4")
        assertEquals("El Padrino", r.title)
        assertEquals(1972, r.year)
    }

    @Test fun seasonEpisodeCutsTheTitle() {
        val r = p("Breaking.Bad.S02E05.720p.HDTV.mkv")
        assertEquals("Breaking Bad", r.title)
        assertEquals(2, r.season)
        assertEquals(5, r.episode)
        assertNull(r.year)
    }

    @Test fun alternativeSeasonEpisodeForm() {
        val r = p("Show 3x07.avi")
        assertEquals("Show", r.title)
        assertEquals(3, r.season)
        assertEquals(7, r.episode)
    }

    @Test fun yearThenEpisodeKeepsBoth() {
        val r = p("Show.2019.S01E02.mkv")
        assertEquals("Show", r.title)
        assertEquals(2019, r.year)
        assertEquals(1, r.season)
        assertEquals(2, r.episode)
    }

    @Test fun leadingNumberIsPartOfTheTitle() {
        assertEquals("2012", p("2012.mkv").title)
        val r = p("1917.2019.1080p.mkv")
        assertEquals("1917", r.title)
        assertEquals(2019, r.year)
    }

    @Test fun bracketGroupsAreDropped() {
        assertEquals("Anime Title", p("[Group] Anime Title [1080p].mkv").title)
    }

    @Test fun underscoresBecomeSpaces() {
        assertEquals("Mi video", p("Mi_video.mp4").title)
    }

    @Test fun neverFailsOnJunk() {
        assertEquals(LOCAL_UNNAMED, p(".mkv").title)
        assertEquals("x", p("x").title)
        assertEquals(120, p("a".repeat(500) + ".mkv").title.length)
    }

    @Test fun plainTitleWithoutMarkers() {
        val r = p("Vacaciones en la playa.mp4")
        assertEquals("Vacaciones en la playa", r.title)
        assertNull(r.year)
    }
}
