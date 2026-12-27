package dev.dreamplayer.feature.exchange

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.Moved
import dev.dreamplayer.data.MovedKind
import dev.dreamplayer.model.StatusMessage
import dev.dreamplayer.ui.form.FormDropdown
import dev.dreamplayer.ui.nav.Navigator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.data.ExportWhat
import dev.dreamplayer.data.Peer
import dev.dreamplayer.data.SyncMode
import dev.dreamplayer.data.SyncTarget
import dev.dreamplayer.data.SyncView
import dev.dreamplayer.model.Playlist
import dev.dreamplayer.model.Track
import dev.dreamplayer.ui.ConfirmDialog
import dev.dreamplayer.ui.CoverImage
import dev.dreamplayer.ui.MessageLog
import dev.dreamplayer.ui.PlaylistCover
import dev.dreamplayer.ui.form.FormSwitch
import dev.dreamplayer.ui.form.FormTextField
import dev.dreamplayer.ui.form.InfoLine
import dev.dreamplayer.ui.form.SectionTitle
import dev.dreamplayer.ui.list.ListRow
import dev.dreamplayer.ui.list.MenuAction
import dev.dreamplayer.ui.theme.Dream
import kotlinx.coroutines.launch

/**
 * DEVICES (the SYNC tab of the TUI): two-way library sync, receiving a send
 * or sending the selection of the EXPORT tab, over the local network, a
 * Wi-Fi hotspot or USB (a PC with `adb`). The other device runs the matching
 * mode: sync — sync, send — receive. Below — the paired devices.
 */
@Composable
fun SyncTab(core: DreamCore, state: SyncTabState, nav: Navigator) {
    val view by core.sync.view.collectAsStateWithLifecycle()
    val log by core.sync.log.collectAsStateWithLifecycle()
    val library by core.library.library.collectAsStateWithLifecycle()
    val tracksById = remember(library.pool.tracks) { library.pool.tracks.associateBy(Track::id) }
    val playlistsByName = remember(library.playlists) { library.playlists.associateBy(Playlist::name) }
    val unfolded = remember { mutableStateMapOf<String, Boolean>() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // EXPORT / IMPORT hand a mode over.
    LaunchedEffect(Unit) {
        core.sync.preset.collect { p ->
            when (p) {
                null -> return@collect
                is SyncMode.Send -> state.apply { send = p; mode = SyncModeChoice.Send }
                is SyncMode.Receive -> state.apply { force = p.force; mode = SyncModeChoice.Receive }
                SyncMode.Sync -> state.mode = SyncModeChoice.Sync
            }
            core.sync.preset.value = null
        }
    }
    // the transfer must not stop because the screen went off.
    val androidView = LocalView.current
    DisposableEffect(view.running) {
        androidView.keepScreenOn = view.running
        onDispose { androidView.keepScreenOn = false }
    }

    val start = {
        val error = startSync(core, state)
        if (error != null) core.status.warn(error)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) start() else core.status.warn(tr("wi_fi_permission_required_to_use_a"))
    }

    var own by remember { mutableStateOf<String?>(null) }
    var peers by remember { mutableStateOf<List<Peer>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    // a session may pair a new device: re-read after it.
    LaunchedEffect(view.running, reload) {
        if (own == null) own = core.sync.ownFingerprint()
        peers = core.sync.paired()
    }
    var renaming by remember { mutableStateOf<Peer?>(null) }
    var forgetting by remember { mutableStateOf<Peer?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "form") {
            Column {
                InfoLine(tr("device_section"), own ?: tr("keys_unavailable"))

                SectionTitle(tr("mode"))
                FormDropdown(tr("mode"), SyncModeChoice.entries, state.mode, { it.title }, { state.mode = it }, enabled = !view.running)
                when (state.mode) {
                    SyncModeChoice.Sync -> Hint(tr("exchange_libraries_both_ways_select_sync_on"))
                    SyncModeChoice.Receive -> {
                        Hint(tr("receive_data_from_the_other_device_in"))
                        FormSwitch(
                            tr("force_import"),
                            state.force,
                            { state.force = it },
                            description = tr("restore_playlists_deleted_here_since_their_last"),
                            enabled = !view.running,
                        )
                    }
                    SyncModeChoice.Send -> Hint(
                        state.send?.let { tr("send_choose_receive_on_the_other_device", describe(it)) }
                            ?: tr("select_items_on_the_export_tab_and"),
                    )
                }
                if (state.mode != SyncModeChoice.Send) {
                    FormTextField(
                        tr("folder_in_music"),
                        state.subdir,
                        { v -> state.subdir = v.replace("..", "").trim('/') },
                        supporting = tr("destination_for_received_songs"),
                        enabled = !view.running,
                    )
                }

                SectionTitle(tr("connection"))
                FormDropdown(
                    tr("connection"),
                    LinkChoice.entries,
                    state.link,
                    { it.label },
                    { state.link = it },
                    hint = { it.hint },
                    enabled = !view.running,
                )
                Hint(state.link.hint)
                when (state.link) {
                    LinkChoice.Listen, LinkChoice.HotspotHost, LinkChoice.Usb -> {}
                    LinkChoice.Connect -> FormTextField(
                        tr("address"),
                        state.address,
                        { state.address = it.trim() },
                        placeholder = tr("or"),
                        enabled = !view.running,
                    )
                    LinkChoice.HotspotJoin -> {
                        FormTextField(tr("network_ssid"), state.ssid, { state.ssid = it }, enabled = !view.running)
                        FormTextField(tr("password"), state.password, { state.password = it }, enabled = !view.running)
                    }
                }
                if (state.link != LinkChoice.Connect && state.link != LinkChoice.Usb) {
                    FormTextField(tr("port"), state.port, { v -> state.port = v.filter(Char::isDigit).take(5) }, enabled = !view.running)
                }

                if (view.running) {
                    OutlinedButton(onClick = core.sync::cancel, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(tr("stop_sync")) }
                } else {
                    Button(
                        onClick = {
                            val needed = hotspotPermissions().filter {
                                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                            }
                            val hotspot = state.link == LinkChoice.HotspotHost || state.link == LinkChoice.HotspotJoin
                            if (hotspot && needed.isNotEmpty()) permissions.launch(needed.toTypedArray()) else start()
                        },
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) { Text(if (state.mode == SyncModeChoice.Sync) tr("sync_action") else tr("start")) }
                }
                StatusCard(view)
            }
        }
        transferLines(view, log, unfolded, tracksById, playlistsByName) { m -> openMoved(core, nav, m) }

        item(key = "peers") {
            SectionTitle(tr("paired_devices"))
            if (peers.isEmpty()) Hint(tr("no_devices_yet_devices_pair_on_first"))
        }
        items(peers, key = { "peer:${it.id}" }) { p ->
            ListRow(
                title = p.name,
                subtitle = "#${p.id} · ${p.fingerprint}",
                leading = { Icon(Icons.Filled.Devices, contentDescription = null, tint = Dream.colors.muted) },
                menu = listOf(
                    MenuAction(tr("rename"), Icons.Filled.Edit) { renaming = p },
                    MenuAction(tr("forget"), Icons.Filled.Delete, danger = true) { forgetting = p },
                ),
            )
        }
    }

    renaming?.let { p ->
        RenameDialog(p, onDismiss = { renaming = null }) { name ->
            scope.launch { if (core.sync.rename(p, name)) reload++ }
        }
    }
    forgetting?.let { p ->
        ConfirmDialog(
            title = tr("forget_device", p.name),
            text = tr("you_ll_need_to_pair_again_next"),
            confirmLabel = tr("forget"),
            onConfirm = { scope.launch { if (core.sync.forget(p)) reload++ } },
            onDismiss = { forgetting = null },
        )
    }
}

/** builds the target and mode from the form and starts; an error to show, null — started. */
private fun startSync(core: DreamCore, state: SyncTabState): String? {
    val port = state.port.toIntOrNull()?.takeIf { it in 1..65535 }
    val needsPort = state.link != LinkChoice.Connect && state.link != LinkChoice.Usb
    if (needsPort && port == null) return tr("invalid_port")
    val target = when (state.link) {
        LinkChoice.Listen -> SyncTarget.Listen(port!!)
        LinkChoice.Connect -> state.address.takeIf { it.isNotBlank() }?.let(SyncTarget::Connect) ?: return tr("enter_an_address")
        LinkChoice.HotspotHost -> SyncTarget.HotspotHost(port!!)
        LinkChoice.HotspotJoin -> when {
            state.ssid.isBlank() -> return tr("enter_a_network_name")
            state.password.length < 8 -> return tr("network_password_must_be_at_least_characters")
            else -> SyncTarget.HotspotJoin(state.ssid, state.password, port!!)
        }
        LinkChoice.Usb -> SyncTarget.UsbCable
    }
    val mode = when (state.mode) {
        SyncModeChoice.Sync -> SyncMode.Sync
        SyncModeChoice.Receive -> SyncMode.Receive(state.force)
        SyncModeChoice.Send -> state.send ?: return tr("nothing_to_send_select_data_on_the")
    }
    if (state.mode != SyncModeChoice.Send && state.subdir.isBlank()) return tr("enter_a_song_folder")
    return if (core.sync.start(target, mode, state.subdir)) null else tr("transfer_already_in_progress")
}

/** what the hotspot needs: nearby Wi-Fi devices (13+) or the location (older). */
private fun hotspotPermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

/** the state of the session (always shown): what is happening, what to tell the other device. */
@Composable
private fun StatusCard(v: SyncView) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        SelectionContainer {
            Column(Modifier.padding(vertical = 8.dp)) {
                InfoLine(tr("status"), v.stage)
                if (v.running) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                v.hotspot?.let {
                    InfoLine(tr("network"), it.ssid)
                    InfoLine(tr("password"), it.password)
                }
                if (v.addresses.isNotEmpty()) InfoLine(tr("address"), v.addresses.joinToString("\n") { a -> "$a :${v.port}" })
                v.link?.let { InfoLine(tr("connection"), it.describe()) }
            }
        }
    }
}

/**
 * one line per counter (sent / received songs and playlists) and the log;
 * a line unfolds into what moved and when. The entries lead to their tabs
 * once the session is over (until then the library is still changing).
 */
private fun LazyListScope.transferLines(
    v: SyncView,
    log: List<StatusMessage>,
    unfolded: MutableMap<String, Boolean>,
    tracksById: Map<Long?, Track>,
    playlistsByName: Map<String, Playlist>,
    open: (Moved) -> Unit,
) {
    val lines = listOf(
        Triple(tr("songs_sent"), v.sent.songs, v.moved.sentSongs),
        Triple(tr("playlists_sent"), v.sent.playlists, v.moved.sentPlaylists),
        Triple(tr("songs_received"), v.received.songs, v.moved.receivedSongs),
        Triple(tr("playlists_received"), v.received.playlists, v.moved.receivedPlaylists),
    )
    for ((label, count, items) in lines) {
        if (count == 0 && items.isEmpty()) continue
        val isOpen = unfolded[label] == true
        item(key = label) {
            FoldLine(label, count.toString(), isOpen) { unfolded[label] = !isOpen }
        }
        if (isOpen) {
            itemsIndexed(items, key = { index, _ -> "$label:$index" }) { _, m ->
                MovedRow(
                    m,
                    track = m.trackId?.let(tracksById::get),
                    playlist = playlistsByName[m.title].takeIf { m.kind == MovedKind.Playlist },
                    clickable = !v.running && m.canOpen(),
                    open = open,
                )
            }
        }
    }
    if (log.isNotEmpty()) {
        val isOpen = unfolded[LOG_LINE] == true
        item(key = LOG_LINE) {
            FoldLine(tr("activity_log"), log.size.toString(), isOpen) { unfolded[LOG_LINE] = !isOpen }
        }
        if (isOpen) item(key = "log-messages") { MessageLog(log) }
    }
}

private const val LOG_LINE = "log"

private fun Moved.canOpen() = kind == MovedKind.Playlist || trackId != null

@Composable
private fun FoldLine(label: String, value: String, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Dream.colors.playing, maxLines = 1)
        Icon(
            if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (open) tr("collapse") else tr("expand"),
            tint = Dream.colors.muted,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun MovedRow(m: Moved, track: Track?, playlist: Playlist?, clickable: Boolean, open: (Moved) -> Unit) {
    val title = when (m.kind) {
        MovedKind.DeletedPlaylist -> tr("deleted", m.title)
        MovedKind.SongMetadata -> tr("deleted_metadata", m.title)
        else -> m.title
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = clickable) { open(m) }
            .padding(start = 32.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val coverSize = Modifier.size(40.dp)
        when (m.kind) {
            MovedKind.Song, MovedKind.SongMetadata ->
                CoverImage(track?.coverArt, track?.path, coverSize, shape = RoundedCornerShape(6.dp))
            MovedKind.Playlist, MovedKind.DeletedPlaylist -> PlaylistCover(playlist, coverSize)
        }
        Text(
            title,
            style = MaterialTheme.typography.bodySmall,
            color = if (clickable) MaterialTheme.colorScheme.onSurface else Dream.colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(clock(m.at), style = MaterialTheme.typography.bodySmall, color = Dream.colors.muted, fontFamily = FontFamily.Monospace)
    }
}

private fun clock(at: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(at))

/** the tab of a moved song / playlist; false — it is not in the library (any more). */
private fun openMoved(core: DreamCore, nav: Navigator, m: Moved): Boolean {
    val lib = core.library.library.value
    return when (m.kind) {
        MovedKind.Song, MovedKind.SongMetadata -> m.trackId?.let(lib::track)?.let { nav.openSong(it); true }
        MovedKind.Playlist -> lib.playlists.firstOrNull { it.name == m.title }?.let { nav.openPlaylist(it.name); true }
        MovedKind.DeletedPlaylist -> null
    } ?: run {
        core.status.warn(tr("is_no_longer_in_the_library", m.title))
        false
    }
}

private fun describe(send: SyncMode.Send): String {
    val what = when (val w = send.what) {
        ExportWhat.Library -> tr("entire_library")
        is ExportWhat.Playlists -> tr("playlist_count", w.names.size)
        is ExportWhat.Tracks -> tr("tracks", w.ids.size)
    }
    val f = send.flags
    fun yes(b: Boolean) = if (b) tr("yes") else tr("no")
    return tr("audio_names_covers", what, yes(f.audio), yes(f.names), yes(f.covers))
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Dream.colors.muted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun RenameDialog(peer: Peer, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // selected: typing replaces the old name.
    var name by remember { mutableStateOf(TextFieldValue(peer.name, TextRange(0, peer.name.length))) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("device_name")) },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
                Text(
                    peer.fingerprint,
                    fontFamily = FontFamily.Monospace,
                    color = Dream.colors.muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.text.isNotBlank(), onClick = { onDismiss(); onConfirm(name.text.trim()) }) { Text(tr("save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("cancel")) } },
    )
}
