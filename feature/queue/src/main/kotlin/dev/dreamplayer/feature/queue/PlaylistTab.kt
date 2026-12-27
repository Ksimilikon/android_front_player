package dev.dreamplayer.feature.queue

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import dev.dreamplayer.common.formatDuration
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.common.filterTracks
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.model.Track
import dev.dreamplayer.ui.ConfirmDialog
import dev.dreamplayer.ui.CoverImage
import dev.dreamplayer.ui.form.SearchBox
import dev.dreamplayer.ui.list.DreamList
import dev.dreamplayer.ui.list.ListHeader
import dev.dreamplayer.ui.list.MenuAction
import dev.dreamplayer.ui.list.TrackRow
import dev.dreamplayer.ui.list.addToPlaylistAction
import dev.dreamplayer.ui.nav.Navigator
import kotlinx.coroutines.delay

/**
 * a playlist as it is in the library (its saved order). Opening doesn't start
 * playback: a tap on a track plays the playlist from it and goes to the
 * queue. A tap on the cover picks a new one.
 */
@Composable
fun PlaylistTab(core: DreamCore, nav: Navigator, playlistName: String, focus: Int? = null, focusKey: Any? = null) {
    val library by core.library.library.collectAsStateWithLifecycle()
    val playback by core.player.playback.collectAsStateWithLifecycle()
    val playlist = library.find(playlistName)
    val tracks = playlist?.tracks.orEmpty()
    val isPool = playlist?.isPool ?: false
    val duration = remember(tracks) { formatDuration(tracks.sumOf { it.durationS }) }
    val playingHere = playback.queue?.name == playlistName

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<Int?>(null) }
    val deleteFromDevice = rememberDeviceDelete(core)
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            core.launch {
                val path = core.covers.importCover(uri)
                if (path != null) core.library.setPlaylistCover(playlistName, path) else core.status.error(tr("could_not_copy_cover"))
            }
        }
    }

    val view = if (searching) filterTracks(tracks, query) else tracks.indices.toList()
    val list = rememberLazyListState()
    // opened for one song (from its tab): scroll to it and light it up for a moment.
    var flash by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(focusKey, tracks.size) {
        val i = focus?.takeIf { it in tracks.indices } ?: return@LaunchedEffect
        if (searching) searching = false
        list.scrollToItem((i - FOCUS_ABOVE).coerceAtLeast(0))
        flash = i
        delay(FLASH_MS)
        flash = null
    }

    Column(Modifier.fillMaxSize()) {
        DreamList(
            items = view,
            key = { _, i -> "$i:${tracks[i].id ?: tracks[i].path}" },
            state = list,
            header = {
                Column {
                    ListHeader(
                        title = if (isPool) tr("all_songs") else playlistName,
                        subtitle = buildString {
                            append("${tracks.size} : $duration")
                            if (playingHere) append(tr("playing"))
                            if (playlist == null) append(tr("missing_playlist_suffix"))
                        },
                        leading = if (playlist != null && !isPool) {
                            {
                                CoverImage(
                                    playlist.coverArt ?: tracks.firstOrNull()?.coverArt,
                                    tracks.firstOrNull()?.path,
                                    Modifier.size(40.dp).clickable {
                                        pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                    shape = RoundedCornerShape(6.dp),
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                            Icon(Icons.Filled.Search, contentDescription = tr("search"))
                        }
                        if (!isPool && playlist != null) {
                            IconButton(onClick = { nav.openEditPlaylist(playlistName) }) {
                                Icon(Icons.Filled.Tune, contentDescription = tr("edit_playlist"))
                            }
                        }
                        IconButton(
                            onClick = { core.player.playPlaylist(playlistName, 0, shuffle = true); nav.openPlaying() },
                            enabled = tracks.isNotEmpty(),
                        ) {
                            Icon(Icons.Filled.Shuffle, contentDescription = tr("shuffle_play"))
                        }
                        IconButton(onClick = { core.player.playPlaylist(playlistName, 0); nav.openPlaying() }, enabled = tracks.isNotEmpty()) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = tr("play_from_start"))
                        }
                    }
                    if (searching) SearchBox(query, { query = it })
                }
            },
            emptyText = if (searching) tr("no_results") else tr("playlist_has_no_songs"),
        ) { _, i ->
            val t = tracks[i]
            TrackRow(
                track = t,
                number = i + 1,
                playing = playingHere && playback.isCurrent(t),
                selected = flash == i,
                menu = buildList {
                    add(playNextAction(core, t))
                    addAll(trackInfoActions(nav, t))
                    if (!isPool) add(MenuAction(tr("remove_from_playlist"), Icons.Filled.Delete, danger = true) { removing = i })
                    // the pool is the whole library: here a song can go from the device itself.
                    if (isPool) {
                        add(MenuAction(tr("delete_device_action"), Icons.Filled.DeleteForever, danger = true, enabled = t.path != null) {
                            deleteFromDevice(listOf(t))
                        })
                    }
                },
                onClick = {
                    // the playing track: pause / resume instead of starting it over.
                    if (playingHere && playback.isCurrent(t)) {
                        core.player.playPause()
                    } else {
                        core.player.playPlaylist(playlistName, i)
                        nav.openPlaying()
                    }
                },
            )
        }
    }

    removing?.let { i ->
        ConfirmDialog(
            title = tr("confirm_remove_song"),
            text = tr("will_be_removed_from_in_the_library", tracks.getOrNull(i)?.title, playlistName),
            confirmLabel = tr("delete"),
            onConfirm = {
                val ids = tracks.filterIndexed { j, _ -> j != i }.mapNotNull(Track::id)
                core.launch { core.library.savePlaylist(playlistName, ids) }
            },
            onDismiss = { removing = null },
        )
    }
}

/** rows left above the focused one (it isn't stuck at the very top). */
private const val FOCUS_ABOVE = 2
private const val FLASH_MS = 1500L

/** "play next": the song goes into the queue right after the playing one. */
internal fun playNextAction(core: DreamCore, t: Track): MenuAction =
    MenuAction(tr("play_next"), Icons.Filled.QueuePlayNext) { core.player.playNext(listOf(t), t.title) }

/** Common actions for tracks in a playlist or in the queue. */
internal fun trackInfoActions(nav: Navigator, t: Track): List<MenuAction> = listOf(
    addToPlaylistAction(nav, t),
    MenuAction(tr("details"), Icons.Filled.Info) { nav.openSong(t) },
    MenuAction(tr("edit_metadata"), Icons.Filled.Edit, enabled = t.id != null) { nav.openEditMeta(t) },
)
