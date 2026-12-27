package dev.dreamplayer.feature.queue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.dreamplayer.common.formatDuration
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
import dev.dreamplayer.model.Library
import dev.dreamplayer.model.Queue
import kotlinx.coroutines.Dispatchers
import dev.dreamplayer.model.Track
import dev.dreamplayer.ui.ConfirmDialog
import dev.dreamplayer.ui.PositionDialog
import dev.dreamplayer.ui.form.SearchBox
import dev.dreamplayer.ui.list.DreamList
import dev.dreamplayer.ui.list.ListHeader
import dev.dreamplayer.ui.list.MenuAction
import dev.dreamplayer.ui.list.TrackRow
import dev.dreamplayer.ui.list.longPressDrag
import dev.dreamplayer.ui.list.rememberReorderState
import dev.dreamplayer.ui.list.reorderItem
import dev.dreamplayer.ui.nav.Navigator
import dev.dreamplayer.ui.theme.Dream

/**
 * the playing queue: a copy of the playlist that can be reordered / thinned
 * out for this playback only (the library isn't touched, except by "remove
 * from the playlist"). Holding a row lifts it for dragging; let go without
 * having moved it — its menu opens. Closing the tab stops playback.
 */
@Composable
fun PlayingTab(core: DreamCore, nav: Navigator) {
    // immediate: a dragged row's move must reach the list in the same frame
    // as the list keeps its scroll position (or the list jumps a row and back).
    val playback by core.player.playback.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val queue = playback.queue
    val tracks = queue?.tracks.orEmpty()

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var moving by remember { mutableStateOf<Int?>(null) }
    var removing by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val deleteFromDevice = rememberDeviceDelete(core)

    // the filtered view keeps the real indices (for playback / moves).
    val view = if (searching) filterTracks(tracks, query) else tracks.indices.toList()
    val duration = remember(tracks) { formatDuration(tracks.sumOf { it.durationS }) }
    // The same song can appear twice. Each entry keeps its key through moves.
    val keys = queue?.entryKeys?.takeIf { it.size == tracks.size } ?: Queue.newEntryKeys(tracks.size)
    val list = rememberLazyListState()
    LaunchedEffect(queue?.originalOrder != null) {
        val selected = view.indexOf(queue?.current ?: -1)
        if (selected >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == selected }) {
            list.scrollToItem(selected)
        }
    }
    val reorder = rememberReorderState(list) { from, to -> core.player.move(from, to) }

    Column(Modifier.fillMaxSize()) {
        DreamList(
            items = view,
            key = { _, i -> keys[i] },
            state = list,
            reorder = reorder,
            header = {
                Column {
                    ListHeader(
                        title = if (queue?.isPool == true) tr("all_songs") else queue?.name ?: tr("nothing_playing"),
                        subtitle = queue?.let { "${tracks.size} : $duration" },
                    ) {
                        IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                            Icon(Icons.Filled.Search, contentDescription = tr("search"))
                        }
                        if (queue != null) {
                            IconButton(onClick = { saving = true }, enabled = tracks.isNotEmpty()) {
                                Icon(Icons.Filled.Save, contentDescription = tr("save_queue_as_playlist"))
                            }
                            IconButton(onClick = { nav.openPlaylist(queue.name) }) {
                                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = tr("open_playlist"))
                            }
                        }
                    }
                    if (searching) SearchBox(query, { query = it })
                }
            },
            emptyText = if (searching) tr("no_results") else tr("queue_empty"),
        ) { _, i ->
            val t = tracks[i]
            val isPool = queue?.isPool ?: false
            val menuOpen = remember { mutableStateOf(false) }
            TrackRow(
                track = t,
                number = i + 1,
                playing = i == queue?.current,
                // a search shows a part of the order: a long press opens the menu at once.
                modifier = if (searching) Modifier else reorderItem(reorder, keys[i]),
                gestures = if (searching) Modifier else Modifier.longPressDrag(reorder, keys[i]) { menuOpen.value = true },
                menuOpen = if (searching) null else menuOpen,
                menu = buildList {
                    // already in the queue: it moves right after the playing one.
                    val cur = queue?.current ?: -1
                    add(MenuAction(tr("play_next"), Icons.Filled.QueuePlayNext, enabled = cur >= 0 && i != cur && i != cur + 1) {
                        core.player.move(i, if (i < cur) cur else cur + 1)
                    })
                    addAll(trackInfoActions(nav, t))
                    // temporary: the queue only, not written to the db.
                    add(MenuAction(tr("move_to_position"), Icons.Filled.SwapVert) { moving = i })
                    add(MenuAction(tr("remove_from_queue"), Icons.Filled.PlaylistRemove) { core.player.remove(i, fromDb = false) })
                    if (!isPool && queue?.temporary != true) add(MenuAction(tr("remove_from_playlist"), Icons.Filled.Delete, danger = true) { removing = i })
                    if (isPool) {
                        add(MenuAction(tr("delete_device_action"), Icons.Filled.DeleteForever, danger = true, enabled = t.path != null) {
                            deleteFromDevice(listOf(t))
                        })
                    }
                },
                // the playing track: pause / resume instead of starting it over.
                onClick = { if (i == queue?.current) core.player.playPause() else core.player.select(i) },
            )
        }
    }

    if (saving && queue != null) {
        val names = core.library.library.value.playlists.map { it.name }
        SaveQueueDialog(
            from = queue.name.takeIf { !queue.isPool && !queue.temporary },
            names = names,
            onSave = core.player::saveQueueAs,
            onDismiss = { saving = false },
        )
    }

    moving?.let { from ->
        PositionDialog(tracks.size, onConfirm = { to -> core.player.move(from, to) }, onDismiss = { moving = null })
    }
    removing?.let { i ->
        ConfirmDialog(
            title = tr("confirm_remove_song"),
            text = tr("will_be_removed_from_in_the_library", tracks.getOrNull(i)?.title, queue?.name),
            confirmLabel = tr("delete"),
            onConfirm = { core.player.remove(i, fromDb = true) },
            onDismiss = { removing = null },
        )
    }
}

/**
 * the name to save the queue under: the playlist it came from ([from], null —
 * the pool) is offered, saving over it is said plainly; another existing
 * name ([names]) is overwritten only after the same warning.
 */
@Composable
private fun SaveQueueDialog(from: String?, names: List<String>, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(from.orEmpty()) }
    val trimmed = name.trim()
    val valid = trimmed.isNotEmpty() && trimmed != Library.POOL_NAME
    val overwrite = trimmed in names
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("save_queue")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("playlist_name")) }, singleLine = true)
                Text(
                    when {
                        trimmed == Library.POOL_NAME -> tr("this_name_is_reserved_for_all_songs")
                        overwrite -> tr("will_be_overwritten_with_the_queue_order", trimmed)
                        trimmed.isNotEmpty() -> tr("a_new_playlist_will_be_created_and")
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overwrite || trimmed == Library.POOL_NAME) Dream.colors.error else Dream.colors.muted,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onDismiss(); onSave(trimmed) }) { Text(if (overwrite) tr("overwrite") else tr("save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("cancel")) } },
    )
}
