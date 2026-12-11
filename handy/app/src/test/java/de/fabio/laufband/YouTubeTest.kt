package de.fabio.laufband

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTest {
    @Test
    fun videoMitStartzeit() {
        assertEquals(YouTube.Link("dQw4w9WgXcQ", null, 90), YouTube.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s"))
    }

    @Test
    fun kurzlinkUndGeteilterText() {
        assertEquals("dQw4w9WgXcQ", YouTube.parse("https://youtu.be/dQw4w9WgXcQ?si=abc123")?.id)
        assertEquals("dQw4w9WgXcQ", YouTube.parse("Schau mal: m.youtube.com/shorts/dQw4w9WgXcQ cool")?.id)
        assertEquals("dQw4w9WgXcQ", YouTube.parse("Titel https://music.youtube.com/watch?v=dQw4w9WgXcQ")?.id)
    }

    @Test
    fun playlists() {
        val p = YouTube.parse("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG")
        assertNull(p?.id)
        assertEquals("PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", p?.list)
        // „Mix“-Listen lassen sich nicht einbetten
        assertNull(YouTube.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ")?.list)
    }

    @Test
    fun andereSeitenNicht() {
        assertNull(YouTube.parse("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTube.parse("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTube.parse("https://www.youtube.com/watch?v=kurz"))
        assertNull(YouTube.parse(""))
        assertNull(YouTube.parse(null))
    }

    @Test
    fun playerAdresse() {
        val url = YouTube.embedUrl(YouTube.Link(null, "PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG", 5))
        assertTrue(url.startsWith("https://www.youtube.com/embed/videoseries?"))
        assertTrue("origin=https%3A%2F%2Ffabio2408.github.io" in url)
        assertTrue("start=5" in url && "list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG" in url)
        assertTrue("&amp;" in YouTube.page(YouTube.Link("dQw4w9WgXcQ", null, 0)))
    }
}
