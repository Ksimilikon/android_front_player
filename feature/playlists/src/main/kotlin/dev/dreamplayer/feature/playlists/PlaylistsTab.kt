package dev.dreamplayer.feature.playlists

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.common.PlaylistSort
import dev.dreamplayer.common.formatDuration
import dev.dreamplayer.common.moved
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.AppSettings
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.model.Playlist
import dev.dreamplayer.ui.ConfirmDialog
import dev.dreamplayer.ui.PlaylistCover
import dev.dreamplayer.ui.PositionDialog
import dev.dreamplayer.ui.list.DreamList
import dev.dreamplayer.ui.list.ListHeader
import dev.dreamplayer.ui.list.ListRow
import dev.dreamplayer.ui.list.MenuAction
import dev.dreamplayer.ui.list.longPressDrag
import dev.dreamplayer.ui.list.rememberReorderState
import dev.dreamplayer.ui.list.reorderItem
import dev.dreamplayer.ui.nav.Navigator
import dev.dreamplayer.ui.theme.Dream
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** the start tab: every playlist; the one playing is highlighted. */
@Composable
fun PlaylistsTab(core: DreamCore, nav: Navigator) {
    val library by core.library.library.collectAsStateWithLifecycle()
    val playback by core.player.playback.collectAsStateWithLifecycle()
    val sorting by core.settings.playlistSorting.collectAsStateWithLifecycle()
    val customOrder = sorting.key == PlaylistSort.Custom
    val sorted = remember(library, sorting) {
        listOf(library.pool) + sorting.key.sort(library.playlists, sorting.descending)
    }
    var showSorting by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf<List<Playlist>?>(null) }
    val list = rememberLazyListState()
    val reorder = rememberReorderState(
        list,
        canMoveTo = { it > 0 },
        onDrop = { key ->
            val items = draft.orEmpty()
            val index = items.indexOfFirst { it.listKey() == key }
            if (index > 0) {
                val name = items[index].name
                core.launch {
                    try {
                        core.library.movePlaylist(name, index - 1)
                    } finally {
                        withContext(Dispatchers.Main.immediate) { draft = null }
                    }
                }
            } else {
                draft = null
            }
        },
    ) { from, to -> draft = (draft ?: library.all).moved(from, to) }
    val savingOrder = draft != null && reorder.draggingKey == null
    fun applySorting(value: AppSettings.PlaylistSorting) {
        if (value == sorting) return
        core.settings.setPlaylistSorting(value)
        list.requestScrollToItem(0)
    }

    DreamList(
        items = if (customOrder) draft ?: sorted else sorted,
        key = { _, p -> p.listKey() },
        state = list,
        reorder = reorder.takeIf { customOrder },
        header = {
            ListHeader(
                title = tr("playlists"),
                subtitle = tr("playlists_songs", library.playlists.size, library.pool.tracks.size),
            ) {
                IconButton(onClick = { showSorting = true }, enabled = reorder.draggingKey == null) {
                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = tr("sort_by", sorting.key.label))
                }
                IconButton(
                    enabled = !customOrder,
                    onClick = { applySorting(sorting.copy(descending = !sorting.descending)) },
                ) {
                    Icon(
                        if (sorting.descending && !customOrder) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                        contentDescription = if (sorting.descending && !customOrder) tr("descending") else tr("ascending"),
                    )
                }
                IconButton(onClick = nav::openNewPlaylist) { Icon(Icons.Filled.Add, contentDescription = tr("new_playlist")) }
            }
        },
        emptyText = tr("library_empty"),
    ) { _, p ->
        val playing = playback.queue?.name == p.name
        val reorderable = customOrder && !p.isPool && library.playlists.size > 1
        val canDrag = reorderable && !savingOrder
        val menuOpen = remember { mutableStateOf(false) }
        val key = p.listKey()
        ListRow(
            title = if (p.isPool) tr("all_songs") else p.name,
            modifier = if (reorderable) {
                reorderItem(reorder, key).semantics {
                    onLongClick(tr("playlist_actions")) {
                        menuOpen.value = true
                        true
                    }
                }
            } else Modifier,
            subtitle = subtitle(p, sorting.key),
            highlighted = playing,
            gestures = if (canDrag) Modifier.longPressDrag(reorder, key) { menuOpen.value = true } else Modifier,
            menuOpen = if (reorderable) menuOpen else null,
            leading = {
                if (p.isPool) {
                    Icon(Icons.Filled.LibraryMusic, contentDescription = null, tint = Dream.colors.playing, modifier = Modifier.size(40.dp))
                } else {
                    PlaylistCover(p, Modifier.size(40.dp))
                }
            },
            trailing = if (reorderable) {
                { Icon(Icons.Filled.DragHandle, contentDescription = tr("hold_to_move"), tint = Dream.colors.muted) }
            } else null,
            menu = listOfNotNull(
                MenuAction(tr("open"), Icons.AutoMirrored.Filled.QueueMusic) { nav.openPlaylist(p.name) },
                MenuAction(tr("play"), Icons.Filled.PlayArrow, enabled = p.tracks.isNotEmpty()) {
                    core.player.playPlaylist(p.name, 0)
                    nav.openPlaying()
                },
                // nothing playing: these just start the playlist.
                MenuAction(tr("play_next"), Icons.Filled.QueuePlayNext, enabled = p.tracks.isNotEmpty()) {
                    if (playback.queue == null) {
                        core.player.playPlaylist(p.name, 0)
                        nav.openPlaying()
                    } else {
                        core.player.playNext(p.tracks, p.name)
                    }
                },
                MenuAction(tr("play_after_queue"), Icons.AutoMirrored.Filled.PlaylistPlay, enabled = p.tracks.isNotEmpty()) {
                    if (playback.queue == null) {
                        core.player.playPlaylist(p.name, 0)
                        nav.openPlaying()
                    } else {
                        core.player.playAfterQueue(p.tracks, p.name)
                    }
                },
                MenuAction(tr("edit_action"), Icons.Filled.Edit, enabled = !p.isPool) { nav.openEditPlaylist(p.name) },
                if (reorderable) {
                    MenuAction(tr("move_to_position"), Icons.Filled.SwapVert, enabled = !savingOrder) { moving = p.name }
                } else null,
                MenuAction(tr("delete"), Icons.Filled.Delete, danger = true, enabled = !p.isPool) { deleting = p },
            ),
            onClick = { nav.openPlaylist(p.name) },
        )
    }

    if (showSorting) {
        PlaylistSortDialog(
            selected = sorting.key,
            onSelect = { applySorting(sorting.copy(key = it)) },
            onDismiss = { showSorting = false },
        )
    }

    moving?.let { name ->
        if (customOrder && library.playlists.size > 1) {
            PositionDialog(
                size = library.playlists.size,
                onConfirm = { to -> core.launch { core.library.movePlaylist(name, to) } },
                onDismiss = { moving = null },
            )
        }
    }

    deleting?.let { p ->
        ConfirmDialog(
            title = tr("delete_playlist"),
            text = tr("will_be_removed_from_the_library_songs", p.name),
            confirmLabel = tr("delete"),
            onConfirm = { core.launch { core.library.removePlaylist(p.name) } },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun PlaylistSortDialog(
    selected: PlaylistSort,
    onSelect: (PlaylistSort) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("sort_playlists")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (option in PlaylistSort.entries) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .selectable(selected = option == selected, role = Role.RadioButton) { onSelect(option) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
                        Column {
                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                            Text(option.hint, style = MaterialTheme.typography.bodySmall, color = Dream.colors.muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("finish")) } },
    )
}

private fun Playlist.listKey(): String = (if (isPool) "pool:" else "pl:") + name

private fun subtitle(p: Playlist, sort: PlaylistSort): String {
    val count = "${p.tracks.size} : ${formatDuration(p.tracks.sumOf { it.durationS })}"
    fun date(seconds: Long) = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(seconds * 1000))
    val detail = when (sort) {
        PlaylistSort.Duration -> null
        PlaylistSort.Created -> p.createdAt?.let { tr("created", date(it)) }
        else -> p.updatedAt?.let { tr("updated", date(it)) }
    }
    return if (detail != null) "$count · $detail" else count
}
