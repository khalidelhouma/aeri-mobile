package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Uploads
import io.github.grapedjuice.ytmrs.player.Downloaded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewTest {
    private fun got(id: String, list: String? = null, size: Long = 9) = Downloaded(Track(id, id), at = 1, listId = list, size = size)
    private fun card(target: Target) = Card("A list", "", emptyList(), target, round = false)

    @Test
    fun opensAsItWasLeft() {
        val saved = LibView.read("Albums", true)
        assertEquals(LibView(LibChip.Albums, true), LibView().or(saved))
        // Picked before the file was read: that stands, the rest is as saved.
        assertEquals(LibView(LibChip.Songs, true), LibView(chip = LibChip.Songs).or(saved))
        assertEquals(LibView(LibChip.Albums, false), LibView(grid = false).or(saved))
        // The first time, and after a version that had another chip.
        assertEquals(LibView(), LibView.read(null, null))
        assertEquals(LibView(), LibView.read("Gone", null))
    }

    @Test
    fun aChipThatIsNotThereShowsPlaylists() {
        assertEquals(LibChip.Playlists, LibView.shown(null, signedIn = true, podcasts = true))
        assertEquals(LibChip.Songs, LibView.shown(LibChip.Songs, signedIn = false, podcasts = false))
        assertEquals(LibChip.Playlists, LibView.shown(LibChip.Albums, signedIn = false, podcasts = true))
        assertEquals(LibChip.Albums, LibView.shown(LibChip.Albums, signedIn = true, podcasts = false))
        assertEquals(LibChip.Playlists, LibView.shown(LibChip.Podcasts, signedIn = true, podcasts = false))
        assertEquals(LibChip.Podcasts, LibView.shown(LibChip.Podcasts, signedIn = true, podcasts = true))
    }

    @Test
    fun aListIsOnThePhoneOnceAllThatWasAskedForIs() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2", "PL1"), got("3", "PL2"), got("4", "PL2", size = 0), got("5")))
        assertTrue(phone.list("PL1"))
        assertTrue(phone.list("VLPL1"))
        assertFalse(phone.list("PL2"))
        assertFalse(phone.list("PL3"))
        assertTrue(ListsOnPhone(listOf(got("1", "VLPL1"))).list("PL1"))
    }

    @Test
    fun aListOfKnownSongsNeedsEveryOne() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2"), got("3", size = 0)))
        assertTrue(phone.all(listOf(Track("1", "1"), Track("2", "2"))))
        assertFalse(phone.all(listOf(Track("1", "1"), Track("3", "3"))))
        assertFalse(phone.all(listOf(Track("1", "1"), Track("9", "9"))))
        assertFalse(phone.all(emptyList()))
    }

    @Test
    fun onlyListsCarryTheMark() {
        val phone = ListsOnPhone(listOf(got("1", "PL1"), got("2", "MPRE1")))
        assertTrue(phone.card(card(Target.Playlist("PL1"))))
        assertTrue(phone.card(card(Target.Album("MPRE1"))))
        assertFalse(phone.card(card(Target.Artist("PL1"))))
        assertFalse(phone.card(card(Target.Song(Track("1", "1")))))
    }

    @Test
    fun offlineFallbackUsesDownloadsWhenUnreachable() {
        assertFalse(OfflineLibrary.useLocal(Load.Ready(emptyList<Track>()), online = true))
        assertFalse(OfflineLibrary.useLocal(Load.Ready(emptyList<Track>()), online = false))
        assertFalse(OfflineLibrary.useLocal(Load.Loading, online = true))
        assertTrue(OfflineLibrary.useLocal(Load.Loading, online = false))
        assertTrue(OfflineLibrary.useLocal(Load.Failed(R.string.error_offline), online = true))
        assertFalse(OfflineLibrary.useLocal(Load.Failed(R.string.error_generic), online = true))
        assertTrue(OfflineLibrary.useLocal(Load.Failed(R.string.error_generic), online = false))
        assertTrue(OfflineLibrary.useLocal(null, online = false))
        assertFalse(OfflineLibrary.useLocal(null, online = true))
    }

    @Test
    fun offlineLibraryGroupsCompletedDownloadsBySection() {
        val uploadAlbumId = Uploads.PREFIX + "release_detail_1"
        val uploadArtistId = Uploads.PREFIX + "artist_detail_1"
        val song1 = Track("s1", "One", artists = listOf(Link("Ada", "UC1")), album = Link("First", "MPRE1"))
        val song2 = Track("s2", "Two", artists = listOf(Link("Ada", "UC1"), Link("Ben", "UC2")), album = Link("First", "MPRE1"))
        val upload = Track("u1", "Demo", artists = listOf(Link("Me", uploadArtistId)), album = Link("Demos", uploadAlbumId), uploadEntity = "ent1")
        val episode = Track("e1", "Ep 1", artists = listOf(Link("My Show", "MPSPshow1")))
        val pending = Track("p1", "Pending", artists = listOf(Link("Ghost", "UC9")), album = Link("Soon", "MPRE9"))
        val entries = listOf(
            Downloaded(song1, at = 5, listId = "VLPL1", size = 100, listTitle = "Roadtrip"),
            Downloaded(song2, at = 4, listId = "PL1", size = 100),
            Downloaded(song2, at = 3, listId = "MPRE1", size = 100),
            Downloaded(upload, at = 2, listId = uploadAlbumId, size = 100),
            Downloaded(episode, at = 1, listId = "MPSPshow1", size = 100, listTitle = "My Show"),
            Downloaded(pending, at = 0, listId = "PL_PENDING", size = 0),
        )

        assertEquals(listOf("s1", "s2", "u1", "e1"), OfflineLibrary.songs(entries).map { it.id })
        assertEquals(listOf("u1"), OfflineLibrary.uploads(entries).map { it.id })

        val albums = OfflineLibrary.albums(entries)
        assertEquals(listOf("MPRE1"), albums.map { it.id })
        assertEquals(listOf("s1", "s2"), albums[0].tracks.map { it.id })

        val artists = OfflineLibrary.artists(entries)
        assertEquals(listOf("UC1", "UC2"), artists.map { it.id })
        assertEquals(listOf("s1", "s2"), artists[0].tracks.map { it.id })
        assertEquals(listOf("s2"), artists[1].tracks.map { it.id })

        val playlists = OfflineLibrary.playlists(entries, localIds = setOf("LOCAL"))
        assertEquals(listOf("PL1"), playlists.map { it.id })
        assertEquals("Roadtrip", playlists[0].title)
        assertEquals(listOf("s1", "s2"), playlists[0].tracks.map { it.id })

        val podcasts = OfflineLibrary.podcasts(entries)
        assertEquals(listOf("MPSPshow1"), podcasts.map { it.id })
        assertEquals("My Show", podcasts[0].title)
        assertEquals(listOf("e1"), podcasts[0].tracks.map { it.id })

        assertEquals(listOf("s1", "s2"), OfflineLibrary.albumTracks(entries, "MPRE1").map { it.id })
        assertEquals(listOf("s1", "s2"), OfflineLibrary.playlistTracks(entries, "PL1").map { it.id })
        assertEquals(listOf("e1"), OfflineLibrary.playlistTracks(entries, "MPSPshow1").map { it.id })
        assertEquals(listOf("s1", "s2"), OfflineLibrary.artistTracks(entries, "UC1").map { it.id })
        assertEquals(listOf(Target.Album("MPRE1")), OfflineLibrary.artistAlbumCards(entries, "UC1").map { it.target })
        assertTrue(OfflineLibrary.playlists(entries, localIds = setOf("PL1")).isEmpty())
        assertTrue(OfflineLibrary.playlistTracks(entries, "PL_PENDING").isEmpty())
    }

    @Test
    fun offlinePlaylistsSkipLikedMusicAlbumIdsAndPodcastLists() {
        val entries = listOf(
            Downloaded(Track("1", "1"), at = 5, listId = "LM", size = 10),
            Downloaded(Track("2", "2"), at = 4, listId = "OLAK5uy_abc", size = 10),
            Downloaded(Track("3", "3"), at = 3, listId = Podcasts.NEW, size = 10),
            Downloaded(Track("4", "4"), at = 2, listId = Podcasts.LATER, size = 10),
            Downloaded(Track("5", "5"), at = 1, listId = "PL_UNNAMED", size = 10),
        )
        val playlists = OfflineLibrary.playlists(entries)
        assertEquals(listOf("PL_UNNAMED"), playlists.map { it.id })
        assertNull(playlists[0].title)
        assertEquals(listOf(Podcasts.NEW, Podcasts.LATER), OfflineLibrary.podcasts(entries).map { it.id })
    }
}
