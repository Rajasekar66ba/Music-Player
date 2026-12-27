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
    @Test fun skipsUnstreamableAudiusTracks() {
        val json = """{"data":[{"id":"a","title":"T","duration":65,"is_streamable":true},{"id":"b","is_streamable":false}]}"""
        assertEquals("1:05", parseAudius(json).single().album)
    }
    @Test fun archiveNeedsOpenLicence() {
        val open = """{"metadata":{"title":"T","licenseurl":"https://creativecommons.org/licenses/by/4.0/"},"files":[{"name":"a b.mp3"}]}"""
        assertEquals("https://archive.org/download/x/a%20b.mp3", parseArchive(open, "x")!!.uri)
        assertNull(parseArchive("""{"metadata":{},"files":[{"name":"a.mp3"}]}""", "x"))
    }
    @Test fun rejectsOtherArtist() {
        val t = Track(list = "p", title = "Song", artist = "One")
        assertTrue(same(t, "song!", "ONE"))
        assertFalse(same(t, "Song", "Two"))
    }
}
