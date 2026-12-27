package com.raj.music

import org.junit.Assert.*
import org.junit.Test

class ImportTest {
    @Test fun keepsOrderAndQuotes() {
        val t = parsePlaylist("Track Name,Artist Name(s),Album Name\n\"A, B\",X,Y\nC,Z,W", "p")
        assertEquals(listOf("A, B", "C"), t.map { it.title })
        assertEquals("Y", t[0].album)
    }
    @Test fun firstSongNamedSongIsKept() {
        assertEquals("Song", parsePlaylist("Song,Me,Al", "p").single().title)
    }
    @Test fun readsSpotifyExport() {
        val json = """{"playlists":[{"name":"P","items":[{"track":{"trackName":"A","artistName":"B","albumName":"C"}},{"track":null}]}]}"""
        assertEquals("A", parseSpotify(json).single().title)
    }
    @Test fun labelsLicence() {
        assertEquals("CC BY-NC-SA 3.0", licenceLabel("http://creativecommons.org/licenses/by-nc-sa/3.0/"))
    }
    @Test fun rejectsOtherArtist() {
        val t = Track(list = "p", title = "Song", artist = "One")
        assertTrue(same(t, "song!", "ONE"))
        assertFalse(same(t, "Song", "Two"))
    }
}
