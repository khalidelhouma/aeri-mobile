package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import androidx.core.content.edit
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Podcasts
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Uploads
import io.github.grapedjuice.ytmrs.innertube.show
import io.github.grapedjuice.ytmrs.player.Downloaded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How the Library is looked at: its chip, and a grid or a list. Null is not picked yet. Each chip's order is with the lists' ([ListSorts]). */
data class LibView(val chip: LibChip? = null, val grid: Boolean? = null) {
    /** This one, and what is not picked in it as it is in [saved]. */
    fun or(saved: LibView): LibView = LibView(chip ?: saved.chip, grid ?: saved.grid)

    companion object {
        /** The chip that shows for [wanted]: Playlists while that one is not there. */
        fun shown(wanted: LibChip?, signedIn: Boolean, podcasts: Boolean): LibChip =
            wanted?.takeIf { it.there(signedIn, podcasts) } ?: LibChip.Playlists

        fun read(chip: String?, grid: Boolean?): LibView = LibView(LibChip.entries.firstOrNull { it.name == chip }, grid)
    }
}

/** The Library as it was left, kept for next time. */
class LibraryViews(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val prefs by lazy { app.getSharedPreferences("library_view", Context.MODE_PRIVATE) }
    private val _view = MutableStateFlow(LibView())
    val view: StateFlow<LibView> = _view.asStateFlow()

    init {
        scope.launch {
            val saved = LibView.read(prefs.getString(CHIP, null), if (prefs.contains(GRID)) prefs.getBoolean(GRID, false) else null)
            // What was picked before the file was read stands.
            _view.update { it.or(saved) }
        }
    }

    fun setChip(chip: LibChip) {
        _view.update { it.copy(chip = chip) }
        scope.launch { prefs.edit { putString(CHIP, chip.name) } }
    }

    fun setGrid(on: Boolean) {
        _view.update { it.copy(grid = on) }
        scope.launch { prefs.edit { putBoolean(GRID, on) } }
    }

    private companion object {
        const val CHIP = "chip"
        const val GRID = "grid"
    }
}

/** Which lists are on the phone as a whole, going by the downloads ([entries]). */
class ListsOnPhone(entries: List<Downloaded>) {
    /** The songs whose file is complete. */
    private val songs: Set<String> = entries.filter { it.size > 0 }.mapTo(HashSet()) { it.id }

    /** The lists that were downloaded, with every song that was asked for with them there. */
    private val lists: Set<String> = HashMap<String, Boolean>().apply {
        for (e in entries) e.listId?.let { merge(key(it), e.size > 0) { a, b -> a && b } }
    }.filterValues { it }.keys

    /** The album or playlist [id]. Its songs aren't known here, only the ones downloaded with it. */
    fun list(id: String): Boolean = key(id) in lists

    /** A list of which every song is known. */
    fun all(tracks: List<Track>): Boolean = tracks.isNotEmpty() && tracks.all { it.id in songs }

    fun card(c: Card): Boolean = when (val t = c.target) {
        is Target.Playlist -> list(t.id)
        is Target.Album -> list(t.id)
        is Target.Song, is Target.Artist -> false
    }

    /** A playlist's page goes by its id with VL before it, or without. */
    private fun key(id: String) = id.removePrefix("VL")
}

/** A playlist or show reconstructed from downloaded tracks for offline browsing. */
data class OfflineList(val id: String, val title: String?, val tracks: List<Track>)

/** An album or artist reconstructed from downloaded tracks, with the tracks behind it. */
data class OfflineGroup(val id: String, val name: String, val thumbs: List<Thumb>, val tracks: List<Track>, val artist: String? = null)

/**
 * Offline views built from the phone's completed downloads ([entries]): shown in place of
 * remote Library lists and detail pages when offline or when a load failed because YouTube Music
 * couldn't be reached.
 */
object OfflineLibrary {
    /**
     * Whether to show downloaded content instead of [load]: when the remote list is not ready
     * and the device is offline or the load failed with [R.string.error_offline].
     */
    fun useLocal(load: Load<*>?, online: Boolean): Boolean =
        load !is Load.Ready && (!online || (load as? Load.Failed)?.message == R.string.error_offline)

    /** All complete downloaded songs, each once. */
    fun songs(entries: List<Downloaded>): List<Track> =
        entries.filter { it.size > 0 }.map { it.track }.distinctBy { it.id }

    /** Uploaded songs among the complete downloads. */
    fun uploads(entries: List<Downloaded>): List<Track> =
        songs(entries).filter { it.uploaded }

    /** Albums represented in the complete downloads (excluding uploaded albums and shows). */
    fun albums(entries: List<Downloaded>): List<OfflineGroup> {
        val byId = LinkedHashMap<String, MutableList<Track>>()
        val names = HashMap<String, String>()
        for (e in entries) {
            if (e.size <= 0) continue
            val album = e.track.album ?: continue
            val id = album.id ?: continue
            if (album.name.isBlank() || Podcasts.isShow(id) || Uploads.isAlbum(id)) continue
            names.putIfAbsent(id, album.name)
            byId.getOrPut(id) { ArrayList() }.add(e.track)
        }
        return byId.map { (id, raw) ->
            val tracks = raw.distinctBy { it.id }
            val first = tracks.first()
            val thumbs = tracks.firstOrNull { it.thumbs.isNotEmpty() }?.thumbs.orEmpty()
            OfflineGroup(id, names.getValue(id), thumbs, tracks, artist = first.artistLine.ifBlank { null })
        }
    }

    /** Artists represented in the complete downloads (excluding podcast shows and upload artists). */
    fun artists(entries: List<Downloaded>): List<OfflineGroup> {
        val byId = LinkedHashMap<String, MutableList<Track>>()
        val names = HashMap<String, String>()
        for (e in entries) {
            if (e.size <= 0) continue
            for (artist in e.track.artists) {
                val id = artist.id ?: continue
                if (artist.name.isBlank() || Podcasts.isShow(id) || Uploads.isArtist(id)) continue
                names.putIfAbsent(id, artist.name)
                byId.getOrPut(id) { ArrayList() }.add(e.track)
            }
        }
        return byId.map { (id, raw) ->
            val tracks = raw.distinctBy { it.id }
            val thumbs = tracks.firstOrNull { it.thumbs.isNotEmpty() }?.thumbs.orEmpty()
            OfflineGroup(id, names.getValue(id), thumbs, tracks)
        }
    }

    /**
     * Playlists represented in the complete downloads: entries downloaded with a playlist
     * [Downloaded.listId] that is not Liked Music (`LM`), a podcast list/show, an album, or
     * already in [localIds].
     */
    fun playlists(entries: List<Downloaded>, localIds: Set<String> = emptySet()): List<OfflineList> {
        val albumIds = entries.mapNotNullTo(HashSet()) { it.track.album?.id }
        val byId = LinkedHashMap<String, MutableList<Track>>()
        val titles = HashMap<String, String>()
        for (e in entries) {
            if (e.size <= 0) continue
            val rawId = e.listId ?: continue
            val id = key(rawId)
            if (id.isEmpty() || id == "LM" || id in localIds) continue
            if (Podcasts.listsEpisodes(id) || Uploads.isAlbum(id) || Uploads.isArtist(id)) continue
            if (id in albumIds || id.startsWith("MPRE") || id.startsWith("OLAK")) continue
            e.listTitle?.takeIf { it.isNotBlank() }?.let { titles.putIfAbsent(id, it) }
            byId.getOrPut(id) { ArrayList() }.add(e.track)
        }
        return byId.map { (id, raw) -> OfflineList(id, titles[id], raw.distinctBy { it.id }) }
    }

    /** Podcast shows and episode lists represented in the complete downloads. */
    fun podcasts(entries: List<Downloaded>): List<OfflineList> {
        val byId = LinkedHashMap<String, MutableList<Track>>()
        val titles = HashMap<String, String>()
        for (e in entries) {
            if (e.size <= 0) continue
            val show = e.track.show
            val listId = e.listId?.let(::key)?.takeIf { Podcasts.listsEpisodes(it) }
            val id = show?.id ?: listId ?: continue
            val title = show?.name?.takeIf { it.isNotBlank() } ?: e.listTitle?.takeIf { it.isNotBlank() }
            if (title != null) titles.putIfAbsent(id, title)
            byId.getOrPut(id) { ArrayList() }.add(e.track)
        }
        return byId.map { (id, raw) -> OfflineList(id, titles[id], raw.distinctBy { it.id }) }
    }

    /** Downloaded tracks belonging to album [id] (by `track.album.id` or `listId`). */
    fun albumTracks(entries: List<Downloaded>, id: String): List<Track> =
        entries.filter { it.size > 0 && (it.track.album?.id == id || it.listId == id) }
            .map { it.track }
            .distinctBy { it.id }

    /** Downloaded tracks belonging to playlist or show [id]. */
    fun playlistTracks(entries: List<Downloaded>, id: String): List<Track> {
        val want = key(id)
        return entries.filter { e ->
            e.size > 0 && (e.listId?.let(::key) == want || (Podcasts.isShow(id) && e.track.show?.id == id))
        }
            .map { it.track }
            .distinctBy { it.id }
    }

    /** Downloaded tracks by artist [id]. */
    fun artistTracks(entries: List<Downloaded>, id: String): List<Track> =
        entries.filter { e -> e.size > 0 && e.track.artists.any { it.id == id } }
            .map { it.track }
            .distinctBy { it.id }

    /** Downloaded album cards by artist [id]. */
    fun artistAlbumCards(entries: List<Downloaded>, id: String): List<Card> =
        albums(entries)
            .filter { g -> g.tracks.any { t -> t.artists.any { it.id == id } } }
            .map { g -> Card(g.name, g.artist.orEmpty(), g.thumbs, Target.Album(g.id), round = false, kind = ItemKind.Album, detail = g.artist.orEmpty()) }

    private fun key(id: String) = id.removePrefix("VL")
}
