package dev.dreamplayer.feature.exchange

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.data.ExportFlags
import dev.dreamplayer.data.ExportWhat
import dev.dreamplayer.data.SyncMode
import dev.dreamplayer.model.StatusKind
import dev.dreamplayer.model.StatusMessage
import dev.dreamplayer.ui.MessageLog
import dev.dreamplayer.ui.PlaylistCover
import dev.dreamplayer.ui.form.FormChoice
import dev.dreamplayer.ui.form.FormSwitch
import dev.dreamplayer.ui.form.SectionTitle
import dev.dreamplayer.ui.list.ListRow
import dev.dreamplayer.ui.nav.Navigator

/**
 * EXPORT (`:export` of the TUI): the whole library, chosen playlists or chosen
 * tracks into a packet file created through the system picker, or straight
 * to another device (the DEVICES tab, mode "send").
 */
@Composable
fun ExportTab(core: DreamCore, nav: Navigator, state: ExportState) {
    val library by core.library.library.collectAsStateWithLifecycle()
    val what = {
        when (state.mode) {
            ExportMode.Library -> ExportWhat.Library
            // marked items, in list order.
            ExportMode.Playlists -> ExportWhat.Playlists(library.playlists.map { it.name }.filter(state.checkedPlaylists::contains))
            ExportMode.Tracks -> ExportWhat.Tracks(library.pool.tracks.mapNotNull { it.id }.filter(state.checkedTracks::contains))
        }
    }
    val flags = { ExportFlags(state.audio, state.names, state.covers) }
    val nothingMarked = {
        when (state.mode) {
            ExportMode.Library -> false
            ExportMode.Playlists -> state.checkedPlaylists.isEmpty()
            ExportMode.Tracks -> state.checkedTracks.isEmpty()
        }.also { if (it) state.log.add(StatusMessage(tr("no_selection_select_items_in_the_list"), StatusKind.Warn)) }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val what = what()
        val flags = flags()
        state.running = true
        core.launch {
            core.exchange.export(uri, what, flags) { state.log.add(it) }
            state.running = false
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            SectionTitle(tr("export_content"))
            FormChoice(ExportMode.entries, state.mode, { it.label }, { state.mode = it })
            FormSwitch(tr("audio"), state.audio, { state.audio = it }, description = tr("include_song_files_along_with_metadata"))
            FormSwitch(tr("file_names"), state.names, { state.names = it })
            FormSwitch(
                tr("covers"),
                state.covers,
                { state.covers = it },
                description = if (state.mode == ExportMode.Tracks) tr("song_covers_stored_separately") else tr("song_and_playlist_covers"),
            )
            Button(
                onClick = { if (!nothingMarked()) create.launch("dream_player_${System.currentTimeMillis() / 1000}.dplr") },
                enabled = !state.running,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            ) { Text(tr("export_action")) }
            OutlinedButton(
                onClick = {
                    if (!nothingMarked()) {
                        core.sync.preset.value = SyncMode.Send(what(), flags())
                        nav.openSync()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(tr("send_to_device")) }
            if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            MessageLog(state.log)
        }

        when (state.mode) {
            ExportMode.Library -> {}
            ExportMode.Playlists -> {
                item {
                    SelectionHeader(tr("playlists"), state.checkedPlaylists.size) {
                        val all = library.playlists.map { it.name }
                        if (state.checkedPlaylists.containsAll(all)) state.checkedPlaylists.clear()
                        else state.checkedPlaylists.apply { clear(); addAll(all) }
                    }
                }
                items(library.playlists, key = { "pl:" + it.name }) { p ->
                    val checked = p.name in state.checkedPlaylists
                    ListRow(
                        title = p.name,
                        subtitle = tr("songs_total", p.tracks.size),
                        selected = checked,
                        leading = {
                            Checkbox(checked, onCheckedChange = null)
                            PlaylistCover(p, Modifier.size(40.dp))
                        },
                        onClick = { if (checked) state.checkedPlaylists.remove(p.name) else state.checkedPlaylists.add(p.name) },
                    )
                }
            }
            ExportMode.Tracks -> {
                item {
                    SelectionHeader(tr("track_list"), state.checkedTracks.size) {
                        val all = library.pool.tracks.mapNotNull { it.id }
                        if (state.checkedTracks.containsAll(all)) state.checkedTracks.clear()
                        else state.checkedTracks.apply { clear(); addAll(all) }
                    }
                }
                items(library.pool.tracks.filter { it.id != null }, key = { "t:" + it.id }) { t ->
                    val id = t.id!!
                    val checked = id in state.checkedTracks
                    ListRow(
                        title = t.title,
                        subtitle = t.artistsLine,
                        selected = checked,
                        leading = { Checkbox(checked, onCheckedChange = null) },
                        onClick = { if (checked) state.checkedTracks.remove(id) else state.checkedTracks.add(id) },
                    )
                }
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 16.dp)) }
    }
}

@Composable
private fun SelectionHeader(title: String, count: Int, onToggleAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        SectionTitle(tr("selected", title, count))
        TextButton(onClick = onToggleAll) { Text(tr("all_none")) }
    }
}
