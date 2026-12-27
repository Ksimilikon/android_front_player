package dev.dreamplayer.feature.exchange

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DEFAULT_SYNC_PORT
import dev.dreamplayer.data.SyncMode
import dev.dreamplayer.model.StatusKind
import dev.dreamplayer.model.StatusMessage

/** what the EXPORT tab packs. */
enum class ExportMode(private val labelKey: String) {
    Library("export_library"), Playlists("export_playlists"), Tracks("export_tracks");

    val label: String get() = tr(labelKey)
}

/** an EXPORT tab; owned by the tab host (survives leaving the screen). */
class ExportState {
    var mode by mutableStateOf(ExportMode.Library)
    var audio by mutableStateOf(true)
    var names by mutableStateOf(true)
    var covers by mutableStateOf(true)
    /** marked playlists (by name) or tracks (by id) — depending on [mode]. */
    val checkedPlaylists = mutableStateListOf<String>()
    val checkedTracks = mutableStateListOf<Long>()
    var running by mutableStateOf(false)
    val log = mutableStateListOf(StatusMessage(tr("choose_what_to_export_and_tap_export"), StatusKind.Info))
}

/** an IMPORT tab. */
class ImportState {
    var packet by mutableStateOf<Uri?>(null)
    var packetName by mutableStateOf<String?>(null)
    var force by mutableStateOf(false)
    /** the folder under Music/ the songs are saved into. */
    var subdir by mutableStateOf("DreamPlayer")
    var running by mutableStateOf(false)
    val log = mutableStateListOf(StatusMessage(tr("choose_a_package_file_dplr_and_tap"), StatusKind.Info))
}

/** what the DEVICES tab runs. */
enum class SyncModeChoice(private val titleKey: String) {
    Sync("sync"), Receive("receive"), Send("send");

    val title: String get() = tr(titleKey)
}

/** how the DEVICES tab reaches the other device. */
enum class LinkChoice(private val labelKey: String, private val hintKey: String) {
    Listen("wait_for_connection", "another_device_will_connect_to_this_one"),
    Connect("connect_by_address", "connect_to_a_device_waiting_for_a"),
    HotspotHost("create_hotspot", "share_this_phone_s_wi_fi_network"),
    HotspotJoin("join_hotspot", "use_the_network_name_and_password_shown"),
    Usb("usb_cable", "transfer_to_or_from_a_computer_without");

    val label: String get() = tr(labelKey)
    val hint: String get() = tr(hintKey)
}

/** the DEVICES tab (library sync / transfer with another device). */
class SyncTabState {
    var mode by mutableStateOf(SyncModeChoice.Sync)
    /** what to send — handed over by the EXPORT tab. */
    var send by mutableStateOf<SyncMode.Send?>(null)
    var force by mutableStateOf(false)
    var link by mutableStateOf(LinkChoice.Listen)
    var address by mutableStateOf("")
    var ssid by mutableStateOf("")
    var password by mutableStateOf("")
    var port by mutableStateOf(DEFAULT_SYNC_PORT.toString())
    /** the folder under Music/ received songs are saved into. */
    var subdir by mutableStateOf("DreamPlayer")
}
