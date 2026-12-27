package dev.dreamplayer.feature.playlists

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.model.Track
import dev.dreamplayer.ui.PlaylistCover

@Composable
fun AddToPlaylistDialog(core: DreamCore, track: Track, onAdd: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    val id = track.id ?: return
    val library by core.library.library.collectAsStateWithLifecycle()
    val sorting by core.settings.playlistSorting.collectAsStateWithLifecycle()
    val playlists = remember(library.playlists, sorting) {
        sorting.key.sort(library.playlists, sorting.descending)
    }
    val alreadyAdded = remember(playlists, id) {
        playlists.filter { p -> p.tracks.any { it.id == id } }.map { it.name }.toSet()
    }
    var selecting by remember(id) { mutableStateOf(false) }
    var selectedNames by remember(id) { mutableStateOf(emptySet<String>()) }
    val availableSelection = playlists.mapNotNullTo(mutableSetOf()) { playlist ->
        playlist.name.takeIf { it in selectedNames && it !in alreadyAdded }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("add_to_playlist")) },
        text = {
            Column {
                Text(track.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        playlists.isEmpty() -> tr("no_playlists")
                        selecting -> tr("selection_count", availableSelection.size)
                        else -> tr("hold_a_playlist_to_select_multiple")
                    },
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(playlists, key = { it.name }) { playlist ->
                        val name = playlist.name
                        val present = name in alreadyAdded
                        val checked = name in availableSelection
                        ListItem(
                            headlineContent = { Text(name) },
                            supportingContent = if (present) ({ Text(tr("already_in_playlist")) }) else null,
                            leadingContent = { PlaylistCover(playlist, Modifier.size(40.dp)) },
                            trailingContent = if (selecting && !present) {
                                { Checkbox(checked = checked, onCheckedChange = null) }
                            } else null,
                            modifier = Modifier
                                .then(if (selecting && !present) Modifier.semantics { selected = checked } else Modifier)
                                .combinedClickable(
                                    enabled = !present,
                                    onLongClick = if (selecting) null else {
                                        {
                                            selecting = true
                                            selectedNames = setOf(name)
                                        }
                                    },
                                    onLongClickLabel = tr("select_multiple_playlists"),
                                    onClick = {
                                        if (selecting) {
                                            selectedNames = if (checked) selectedNames - name else selectedNames + name
                                        } else {
                                            onAdd(setOf(name))
                                        }
                                    },
                                ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (selecting) {
                Button(onClick = { onAdd(availableSelection) }, enabled = availableSelection.isNotEmpty()) {
                    Text(tr("confirm"))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("cancel")) } },
    )
}
