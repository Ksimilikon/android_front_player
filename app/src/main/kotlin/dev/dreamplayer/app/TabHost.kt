package dev.dreamplayer.app

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.feature.editor.PlaylistEditorState
import dev.dreamplayer.feature.exchange.ExportState
import dev.dreamplayer.feature.exchange.ImportState
import dev.dreamplayer.feature.exchange.LinkChoice
import dev.dreamplayer.feature.exchange.SyncTabState
import dev.dreamplayer.feature.meta.MetaEditorState
import dev.dreamplayer.model.Track
import dev.dreamplayer.model.Library
import dev.dreamplayer.ui.nav.Navigator
import dev.dreamplayer.ui.nav.TabTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** an open tab. [id] identifies it: opening an already open id switches to it. */
sealed class TabSpec(val id: String, private val titleText: () -> String, val closable: Boolean) {
    val title: String get() = titleText()

    data object Playlists : TabSpec("playlists", { tr("playlists") }, closable = false)

    /** the playing queue (titled after its playlist, see [TabHost.titles]); closing it stops playback. */
    data object Playing : TabSpec("playing", { tr("now_playing") }, closable = true)

    /**
     * a playlist of the library (one tab, its content is replaced); closes
     * itself once another tab is chosen, unless that is off in the settings.
     */
    class Playlist(val name: String, val focus: Int? = null) : TabSpec("playlist", { playlistTitle(name) }, closable = true)

    /** one song: opened only from the player bar / top strip / the details action. */
    class Song(val track: Track, val follow: Boolean) : TabSpec("song", { tr("song") }, closable = true)

    class NewPlaylist(val state: PlaylistEditorState) : TabSpec("new-playlist", { tr("new_playlist") }, closable = true)
    class EditPlaylist(name: String, val state: PlaylistEditorState) : TabSpec("edit:$name", { tr("edit", name) }, closable = true)
    class EditMeta(track: Track, val state: MetaEditorState) : TabSpec("meta:${track.id}", { tr("metadata", track.title.take(12)) }, closable = true)
    class Import(val state: ImportState) : TabSpec("import", { tr("import") }, closable = true)
    class Export(val state: ExportState) : TabSpec("export", { tr("export") }, closable = true)
    data object Logs : TabSpec("logs", { tr("logs") }, closable = true)
    class Sync(val state: SyncTabState) : TabSpec("sync", { tr("sync") }, closable = true)
    data object Orphans : TabSpec("orphans", { tr("outside_playlists") }, closable = true)
    data object Mods : TabSpec("mods", { tr("mods") }, closable = true)
    class Mod(val modId: String, val index: Int, title: String) : TabSpec("mod:$modId:$index", { title }, closable = true)
    data object Settings : TabSpec("settings", { tr("settings") }, closable = true)
    data object About : TabSpec("about", { tr("about") }, closable = true)
}

/**
 * the open tabs and the current one (the TUI `screens` + `current`), also the
 * [Navigator] the tabs talk to. Order: PLAYLISTS, the playing queue, the
 * playlist tab, other transient tabs, and the song tab always last — it closes itself as soon
 * as another tab becomes current, and being last its removal never shifts the
 * index of the current tab.
 */
class TabHost(private val core: DreamCore) : Navigator {
    val tabs = mutableStateListOf<TabSpec>(TabSpec.Playlists)
    var currentId by mutableStateOf(TabSpec.Playlists.id)
        private set
    var playlistPickerTrack by mutableStateOf<Track?>(null)
        private set

    /** where to return when a transient tab is closed: tab id -> the tab it was opened from. */
    private val origin = mutableMapOf<String, String>()

    val currentIndex: Int by derivedStateOf { tabs.indexOfFirst { it.id == currentId }.coerceAtLeast(0) }
    val current: TabSpec get() = tabs[currentIndex]
    /** the playlist the queue was taken from; the PLAYING tab is titled after it. */
    private var playingName by mutableStateOf<String?>(null)

    val titles: List<TabTitle>
        get() = tabs.map { tab ->
            // a star tells the queue from the playlist tab of the same name.
            val title = if (tab is TabSpec.Playing) playingName?.let { short(playlistTitle(it)) + "*" } ?: tab.title else tab.title
            TabTitle(title, tab.closable)
        }

    fun select(index: Int) {
        tabs.getOrNull(index)?.let { currentId = it.id }
    }

    /**
     * the pager settled on [index] (a swipe or the end of a scroll). Leaving
     * the song tab closes it; leaving the playlist tab closes it too (if the
     * setting is on), unless the new tab was opened from it (an editor).
     */
    fun onSettled(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        currentId = tab.id
        if (tab !is TabSpec.Song) {
            val song = tabs.indexOfFirst { it is TabSpec.Song }
            if (song >= 0) tabs.removeAt(song)
        }
        if (core.settings.autoClosePlaylist.value && tab !is TabSpec.Playlist && !openedFrom(tab.id, PLAYLIST)) {
            val playlist = tabs.indexOfFirst { it is TabSpec.Playlist }
            if (playlist >= 0) {
                origin.remove(PLAYLIST)
                tabs.removeAt(playlist)
            }
        }
    }

    /** [id] was opened (maybe through other tabs) from tab [ancestor]. */
    private fun openedFrom(id: String, ancestor: String): Boolean {
        var at = origin[id]
        val seen = mutableSetOf(id)
        while (at != null && seen.add(at)) {
            if (at == ancestor) return true
            at = origin[at]
        }
        return false
    }

    /**
     * keeps the PLAYING tab in step with the player ([queueName] — the
     * playlist of the queue, null — none): it appears (without becoming
     * current) when playback is chosen elsewhere and goes away when it stops.
     */
    fun syncPlaying(queueName: String?) {
        playingName = queueName
        val hasQueue = queueName != null
        val i = tabs.indexOf(TabSpec.Playing)
        when {
            hasQueue && i < 0 -> tabs.add(1, TabSpec.Playing)
            !hasQueue && i >= 0 -> {
                if (currentId == TabSpec.Playing.id) currentId = TabSpec.Playlists.id
                origin.remove(TabSpec.Playing.id)
                tabs.removeAt(i)
            }
        }
    }

    fun close(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        if (!tab.closable) return
        if (tab.id == currentId) {
            val back = origin[tab.id]?.takeIf { id -> id != tab.id && tabs.any { it.id == id } }
            currentId = back ?: tabs[(index - 1).coerceAtLeast(0)].id
        }
        origin.remove(tab.id)
        tabs.removeAt(index)
        // nothing to show the queue in: playback ends with the tab.
        if (tab is TabSpec.Playing) core.player.stop()
    }

    /** system back: close a transient tab, otherwise return to PLAYLISTS. false — nothing to do. */
    fun back(): Boolean = when (val tab = current) {
        TabSpec.Playlists -> false
        TabSpec.Playing -> true.also { currentId = TabSpec.Playlists.id }
        else -> true.also { close(tabs.indexOf(tab)) }
    }

    private fun open(spec: TabSpec) {
        val from = currentId
        val existing = tabs.indexOfFirst { it.id == spec.id }
        when {
            // same id: the content may differ (another playlist / song) — replace.
            existing >= 0 -> tabs[existing] = spec
            spec is TabSpec.Song -> tabs.add(spec)
            spec is TabSpec.Playing -> tabs.add(1, spec)
            spec is TabSpec.Playlist -> tabs.add(if (TabSpec.Playing in tabs) 2 else 1, spec)
            else -> {
                val song = tabs.indexOfFirst { it is TabSpec.Song }
                if (song >= 0) tabs.add(song, spec) else tabs.add(spec)
            }
        }
        if (from != spec.id) origin[spec.id] = from
        currentId = spec.id
    }

    // ───────────────────────── Navigator ─────────────────────────

    override fun openPlaylist(playlistName: String, focus: Int?) = open(TabSpec.Playlist(playlistName, focus))

    /**
     * playback was started from a playlist: go to the queue. A playlist tab
     * that would close on leaving turns into the PLAYING tab in place;
     * otherwise the pager slides over to it.
     */
    override fun openPlaying() {
        val cur = current
        when {
            TabSpec.Playing in tabs -> currentId = TabSpec.Playing.id
            cur is TabSpec.Playlist && core.settings.autoClosePlaylist.value -> {
                val i = tabs.indexOf(cur)
                origin[TabSpec.Playing.id] = origin.remove(PLAYLIST) ?: TabSpec.Playlists.id
                tabs[i] = TabSpec.Playing
                currentId = TabSpec.Playing.id
            }
            else -> open(TabSpec.Playing)
        }
    }

    override fun playlistRenamed(from: String, to: String) {
        val i = tabs.indexOfFirst { it is TabSpec.Playlist && it.name == from }
        if (i >= 0) tabs[i] = TabSpec.Playlist(to)
    }

    override fun openSong(track: Track) {
        val follow = core.settings.followPlaying.flow.value && core.player.playback.value.isCurrent(track)
        open(TabSpec.Song(track, follow))
    }

    override fun choosePlaylistsFor(track: Track) {
        playlistPickerTrack = track
    }

    fun closePlaylistPicker() {
        playlistPickerTrack = null
    }

    fun addSongToPlaylists(names: Set<String>) {
        val track = playlistPickerTrack ?: return
        val id = track.id ?: return
        closePlaylistPicker()
        val append = core.settings.appendPlaylistTracks.value
        core.launch {
            val added = core.library.addToPlaylists(id, names, append)
            if (added.isEmpty()) return@launch
            withContext(Dispatchers.Main.immediate) {
                for (tab in tabs.filterIsInstance<TabSpec.EditPlaylist>()) {
                    if (tab.state.originalName in added) tab.state.includeSavedTrack(track, append)
                }
            }
        }
    }

    override fun openNewPlaylist() = open(TabSpec.NewPlaylist(PlaylistEditorState(null, emptyList())))

    override fun openEditPlaylist(name: String) {
        val pl = core.library.library.value.find(name)
        if (pl == null || pl.isPool) {
            core.status.warn(tr("this_playlist_cannot_be_edited"))
            return
        }
        // an editor that's already open keeps its unsaved edits.
        if (tabs.any { it.id == "edit:$name" }) {
            currentId = "edit:$name"
            return
        }
        open(TabSpec.EditPlaylist(name, PlaylistEditorState(name, pl.tracks, pl.coverArt)))
    }

    override fun openEditMeta(track: Track) {
        if (track.id == null) {
            core.status.warn(tr("track_is_outside_the_library"))
            return
        }
        if (tabs.any { it.id == "meta:${track.id}" }) {
            currentId = "meta:${track.id}"
            return
        }
        open(TabSpec.EditMeta(track, MetaEditorState(track)))
    }

    override fun openImport() {
        if (tabs.none { it is TabSpec.Import }) open(TabSpec.Import(ImportState())) else currentId = "import"
    }

    override fun openExport() {
        if (tabs.none { it is TabSpec.Export }) open(TabSpec.Export(ExportState())) else currentId = "export"
    }

    override fun openLogs() = open(TabSpec.Logs)

    override fun openOrphans() = open(TabSpec.Orphans)

    override fun openMods() = open(TabSpec.Mods)
    override fun openModTab(modId: String, index: Int, title: String) = open(TabSpec.Mod(modId, index, title))
    override fun openSettings() = open(TabSpec.Settings)

    override fun openAbout() = open(TabSpec.About)

    override fun openSync() {
        // an open tab keeps its form.
        if (tabs.none { it is TabSpec.Sync }) open(TabSpec.Sync(SyncTabState())) else currentId = "sync"
    }

    /** the computer made the phone its USB accessory: the DEVICES tab, ready for a USB sync. */
    fun openSyncUsb() {
        openSync()
        (tabs.firstOrNull { it is TabSpec.Sync } as? TabSpec.Sync)?.state?.link = LinkChoice.Usb
    }

    override fun closeCurrent() = close(currentIndex)

    private companion object {
        const val PLAYLIST = "playlist"

        /** the longest playlist name shown in the PLAYING tab title. */
        const val TITLE_MAX = 16

        fun short(name: String) = if (name.length <= TITLE_MAX) name else name.take(TITLE_MAX - 1).trimEnd() + "…"
    }
}

private fun playlistTitle(name: String) = if (name == Library.POOL_NAME) tr("all_songs") else name
