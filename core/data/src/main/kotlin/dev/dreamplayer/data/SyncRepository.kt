package dev.dreamplayer.data

import android.content.Context
import dev.dreamplayer.common.tr
import dev.dreamplayer.core.ConDevice
import dev.dreamplayer.core.ConProcess
import dev.dreamplayer.core.ConState
import dev.dreamplayer.core.ImportFileKind
import dev.dreamplayer.core.SyncEvent
import dev.dreamplayer.core.SyncEventDetails
import dev.dreamplayer.covers.CoverLoader
import dev.dreamplayer.core.SyncEventKind
import dev.dreamplayer.core.SyncItemKind
import dev.dreamplayer.core.SyncStatus
import dev.dreamplayer.core.SyncWhat
import dev.dreamplayer.model.LogSource
import dev.dreamplayer.model.StatusKind
import dev.dreamplayer.model.StatusMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** what a sync session does once connected. */
sealed interface SyncMode {
    /** two-way library sync (the other side syncs too). */
    data object Sync : SyncMode

    /** send a selection with the export flags (the other side receives). */
    data class Send(val what: ExportWhat, val flags: ExportFlags) : SyncMode

    /** accept a send; [force] — even playlists older than the local ones. */
    data class Receive(val force: Boolean) : SyncMode
}

/** a device this one has paired with. */
data class Peer(val id: Long, val name: String, val fingerprint: String)

/** the connection entry of the running session, as the core sees it. */
data class LinkView(
    /** `ConState`. */
    val state: Int,
    /** `PairFailure`. */
    val failure: Int,
    /** `ConProcess`. */
    val process: Int,
    /** the peer's name once paired. */
    val peer: String?,
) {
    /** paired peer and transfer direction. */
    fun describe(): String {
        val link = when (state) {
            ConState.UNCONNECTED -> tr("disconnected")
            ConState.CONNECTED -> tr("connected_pairing")
            ConState.PAIRED -> tr("paired") + (peer?.let { tr("with", it) } ?: "")
            ConState.PAIR_FAILED -> tr("pairing_failed", describePairFailure(failure))
            else -> tr("state", state)
        }
        val doing = when (process) {
            ConProcess.RECEIVING -> tr("receiving")
            ConProcess.SENDING -> tr("sending")
            else -> ""
        }
        return link + doing
    }
}

/** data portions moved by the session. */
data class Portions(val songs: Int = 0, val playlists: Int = 0) {
    operator fun plus(e: SyncEvent) = Portions(songs + e.songs, playlists + e.playlists)
}

/** what an entry of [Transferred] is. */
enum class MovedKind { Song, SongMetadata, Playlist, DeletedPlaylist }

/**
 * One item in an acknowledged portion.
 */
data class Moved(
    /** epoch ms. */
    val at: Long,
    val kind: MovedKind,
    val title: String,
    /** The local track for a song or its metadata, if the core found it. */
    val trackId: Long? = null,
)

/** what the session moved, by line of the DEVICES tab. */
data class Transferred(
    val sentSongs: List<Moved> = emptyList(),
    val sentPlaylists: List<Moved> = emptyList(),
    val receivedSongs: List<Moved> = emptyList(),
    val receivedPlaylists: List<Moved> = emptyList(),
)

/** the state of the sync worker for the interface. */
data class SyncView(
    val running: Boolean = false,
    /** a short line: what is happening now. */
    val stage: String = tr("stopped"),
    /** the hotspot this device started (to show to the other one). */
    val hotspot: HotspotInfo? = null,
    /** where this device waits for a connection. */
    val addresses: List<String> = emptyList(),
    val port: Int? = null,
    val link: LinkView? = null,
    val sent: Portions = Portions(),
    val received: Portions = Portions(),
    val moved: Transferred = Transferred(),
)

/**
 * library sync / one-way transfer with another device. The core runs the
 * protocol (pairing, comparing libraries, encryption, import); here the
 * transport is brought up ([SyncTransport]) and the bytes carried between it
 * and the core session, received files written like an import. One session
 * at a time; it runs independently of the interface and posts its log to
 * [log], the core log and, at the end, the status banner.
 */
class SyncRepository internal constructor(
    context: Context,
    private val rt: CoreRuntime,
    private val library: LibraryRepository,
    private val exchange: ExchangeRepository,
    private val status: StatusBus,
    private val coreLog: CoreLog,
    private val scope: CoroutineScope,
) {
    private val native = rt.native
    private val transport = SyncTransport(context)

    private val viewState = MutableStateFlow(SyncView())
    val view: StateFlow<SyncView> = viewState.asStateFlow()

    private val logState = MutableStateFlow(listOf(StatusMessage(tr("choose_mode_and_connection_type"), StatusKind.Info)))
    val log: StateFlow<List<StatusMessage>> = logState.asStateFlow()

    /**
     * a mode another tab asks the sync tab to start with (EXPORT: send the
     * marked items, IMPORT: receive); the sync tab takes it once.
     */
    val preset = MutableStateFlow<SyncMode?>(null)

    private var job: Job? = null

    /** fingerprint of this device's key (the other user compares it), null — unavailable. */
    suspend fun ownFingerprint(): String? = rt.call { conGetPubKey() }.let { r -> r.value?.takeIf { r.isOk }?.let(::fingerprint) }

    suspend fun paired(): List<Peer> = rt.call { conGetPaired() }.or(emptyList()).map { Peer(it.id, it.name, fingerprint(it.pubKey)) }

    suspend fun rename(peer: Peer, name: String): Boolean {
        val code = rt.call { conRename(peer.id, name) }
        if (code == 0) status.ok(tr("device_renamed", name)) else status.error(tr("rename_failed", describeCon(code)))
        return code == 0
    }

    suspend fun forget(peer: Peer): Boolean {
        val code = rt.call { conForget(peer.id) }
        if (code == 0) status.ok(tr("device_forgotten", peer.name)) else status.error(tr("could_not_forget_device", describeCon(code)))
        return code == 0
    }

    /**
     * starts a session: brings [target] up and runs [mode]; received songs go
     * to `Music/[subdir]`. false — one is already running.
     */
    fun start(target: SyncTarget, mode: SyncMode, subdir: String): Boolean {
        if (job?.isActive == true) return false
        logState.value = emptyList()
        viewState.value = SyncView(running = true, stage = tr("connecting"))
        job = scope.launch(Dispatchers.IO) {
            val complete = try {
                runSession(target, mode, subdir)
            } catch (e: CancellationException) {
                say(StatusKind.Warn, tr("canceled"))
                false
            } catch (e: IOException) {
                say(StatusKind.Error, e.message ?: tr("connection_error"))
                false
            } catch (e: Exception) {
                say(StatusKind.Error, tr("failure", e.message ?: e.javaClass.simpleName))
                false
            }
            viewState.update { it.copy(running = false, stage = if (complete) tr("done") else tr("sync_stopped"), hotspot = null, addresses = emptyList()) }
            if (complete) status.ok(tr("operation_done", modeLabel(mode))) else status.warn(tr("incomplete_see_the_sync_tab_for_details", modeLabel(mode)))
        }
        return true
    }

    /** cancels the running session (the peer is told). */
    fun cancel() {
        job?.cancel()
    }

    // ───────────────────────── the session ─────────────────────────

    private val ui = object : TransportUi {
        override fun info(text: String) = say(StatusKind.Info, text)
        override fun stage(text: String) = viewState.update { it.copy(stage = text) }
        override fun hotspot(info: HotspotInfo) {
            viewState.update { it.copy(hotspot = info) }
            say(StatusKind.Ok, tr("hotspot_password", info.ssid, info.password))
        }
        override fun listening(addresses: List<String>, port: Int) {
            viewState.update { it.copy(addresses = addresses, port = port, stage = tr("waiting_for_connection")) }
        }
    }

    /** true — the session completed. */
    private suspend fun runSession(target: SyncTarget, mode: SyncMode, subdir: String): Boolean {
        ownFingerprint()?.let { say(StatusKind.Info, tr("this_device", it)) }
        transport.establish(target, ui).use { link ->
            viewState.update { it.copy(stage = tr("connected"), hotspot = it.hotspot, addresses = emptyList()) }
            val con = native.conAdd().takeIf { it.isOk }?.value
                ?: throw IOException(tr("core_could_not_create_a_connection"))
            try {
                val connected = native.conConnect(con)
                if (connected != 0) throw IOException(tr("core_rejected_connection", describeCon(connected)))
                return drive(link, con, mode, subdir)
            } finally {
                native.conDisconnect(con)
                native.conRemove(con)
            }
        }
    }

    private fun open(con: Long, host: Boolean, mode: SyncMode) = when (mode) {
        SyncMode.Sync -> native.syncNew(con, host)
        is SyncMode.Receive -> native.syncNewReceive(con, host, mode.force)
        is SyncMode.Send -> {
            val f = mode.flags
            when (val w = mode.what) {
                ExportWhat.Library -> native.syncNewSend(con, host, SyncWhat.LIBRARY, null, null, f.audio, f.names, f.covers)
                is ExportWhat.Playlists ->
                    native.syncNewSend(con, host, SyncWhat.PLAYLISTS, w.names.toTypedArray(), null, f.audio, f.names, f.covers)
                is ExportWhat.Tracks ->
                    native.syncNewSend(con, host, SyncWhat.TRACKS, null, w.ids.toLongArray(), f.audio, f.names, f.covers)
            }
        }
    }

    /** carries bytes between the link and the core session until it is over. */
    private suspend fun drive(link: Link, con: Long, mode: SyncMode, subdir: String): Boolean {
        val opened = open(con, link.host, mode)
        val session = opened.value?.takeIf { opened.isOk } ?: throw IOException(tr("could_not_open_session", describeSync(opened.status)))
        viewState.update { it.copy(stage = if (link.host) tr("exchange_this_device_is_the_host") else tr("exchange")) }
        val buf = ByteArray(READ_BUFFER)
        var changed = false
        var complete = false
        var lastLink = 0L
        try {
            while (true) {
                if (native.syncWriteOutput(session, link.outFd) == SyncStatus.IO_FAILED) throw IOException(tr("connection_lost"))
                while (true) {
                    val result = native.syncPollEventDetails(session)
                    if (!result.isOk) throw IOException(tr("exchange_event", describeSync(result.status)))
                    val details = result.value ?: break
                    val ev = details.event
                    // each round of a two-way sync ends with its own `DONE`.
                    if (ev.kind == SyncEventKind.DONE && complete) continue
                    when (ev.kind) {
                        SyncEventKind.IMPORT -> import(session, subdir)
                        SyncEventKind.RECEIVED -> changed = true
                        SyncEventKind.DONE -> complete = true
                    }
                    report(details)
                }
                val now = System.currentTimeMillis()
                if (now - lastLink > LINK_POLL_MS) {
                    lastLink = now
                    refreshLink(con)
                }
                if (native.syncFinished(session)) break
                currentCoroutineContext().let { if (!it.isActive) throw CancellationException() }
                val n = link.read(buf)
                if (n < 0) throw IOException(tr("connection_closed_by_peer"))
                if (n > 0) native.syncFeed(session, buf, n)
            }
        } catch (e: Throwable) {
            // tell the peer why (the Abort goes out with the last write).
            withContext(NonCancellable) { native.syncCancel(session) }
            throw e
        } finally {
            withContext(NonCancellable) {
                native.syncWriteOutput(session, link.outFd)
                refreshLink(con)
                native.syncFree(session)
                if (changed) library.reload()
            }
        }
        return complete
    }

    /**
     * writes the files of a received portion: a song over the local file with
     * the same name if the app may write it, otherwise into `Music/[subdir]`;
     * covers (of playlists and, v0.12+, the songs' own cover files) into the
     * app's storage.
     */
    private suspend fun import(session: Long, subdir: String) {
        val files = native.syncImportFiles(session).or(emptyList())
        val paths = files.mapIndexed { i, f ->
            val fill = ExchangeRepository.Fill { fd -> native.syncImportWriteFile(session, i, fd) == SyncStatus.OK }
            val replace = f.replace
            when {
                f.kind != ImportFileKind.SONG -> exchange.saveCover(f.name, fill).getOrNull()?.path
                replace != null && exchange.overwrite(replace, fill) -> replace
                else -> {
                    if (replace != null) say(StatusKind.Warn, tr("could_not_replace_saved_the_song_alongside", replace))
                    exchange.saveSong(f.name, subdir, fill).getOrNull()?.path
                }
            }.also { if (it == null) say(StatusKind.Warn, tr("write_failed_for", f.name)) }
        }
        val code = native.syncImportDone(session, paths.toTypedArray())
        if (code != SyncStatus.OK) say(StatusKind.Error, tr("import_result", describeSync(code)))
        // a song written over its old file may carry another cover: forget what was read from these files.
        CoverLoader.invalidate(paths.filterNotNull())
    }

    private suspend fun report(details: SyncEventDetails) {
        val ev = details.event
        fun portion(verb: String) = buildList {
            if (ev.songs > 0) add(tr("songs", ev.songs))
            if (ev.playlists > 0) add(tr("transferred_playlists", ev.playlists))
        }.joinToString(", ").ifEmpty { tr("empty_batch") }.let { "$verb: $it" }
        when (ev.kind) {
            SyncEventKind.PAIRED -> {
                val peer = paired().firstOrNull { it.id == ev.pairedId }
                say(StatusKind.Ok, tr("paired_id", ev.pairedId, peer?.let { "${it.name} [${it.fingerprint}]" }.orEmpty()).trim())
                viewState.update { it.copy(stage = tr("comparing_libraries")) }
            }
            SyncEventKind.SENT -> {
                val (songs, playlists) = details.movedItems()
                viewState.update {
                    it.copy(
                        sent = it.sent + ev,
                        stage = tr("transfer"),
                        moved = it.moved.copy(sentSongs = it.moved.sentSongs + songs, sentPlaylists = it.moved.sentPlaylists + playlists),
                    )
                }
                say(StatusKind.Info, portion(tr("sent")))
            }
            SyncEventKind.RECEIVED -> {
                val (songs, playlists) = details.movedItems()
                viewState.update {
                    it.copy(
                        received = it.received + ev,
                        stage = tr("transfer"),
                        moved = it.moved.copy(
                            receivedSongs = it.moved.receivedSongs + songs,
                            receivedPlaylists = it.moved.receivedPlaylists + playlists,
                        ),
                    )
                }
                say(StatusKind.Info, portion(tr("received")))
            }
            SyncEventKind.PEER_REJECTED -> say(StatusKind.Warn, tr("peer_rejected", describeWire(ev.status)))
            SyncEventKind.DONE -> say(StatusKind.Ok, tr("done"))
            SyncEventKind.FAILED ->
                say(StatusKind.Error, tr("sync_failure", if (ev.byPeer) tr("on_the_other_device") else tr("here"), describeWire(ev.status)))
        }
    }

    private fun SyncEventDetails.movedItems(): Pair<List<Moved>, List<Moved>> {
        val now = System.currentTimeMillis()
        return items.mapNotNull { item ->
            val kind = when (item.kind) {
                SyncItemKind.SONG -> MovedKind.Song
                SyncItemKind.SONG_METADATA -> MovedKind.SongMetadata
                SyncItemKind.PLAYLIST -> MovedKind.Playlist
                SyncItemKind.DELETED_PLAYLIST -> MovedKind.DeletedPlaylist
                else -> return@mapNotNull null
            }
            Moved(now, kind, item.name, item.trackId.takeUnless { it == 0L })
        }.partition { it.kind == MovedKind.Song || it.kind == MovedKind.SongMetadata }
    }

    private fun refreshLink(con: Long) {
        val d: ConDevice? = native.conGetDevices().or(emptyList()).firstOrNull { it.id == con }
        viewState.update { v ->
            v.copy(link = d?.let { LinkView(it.state, it.failure, it.process, it.name.takeIf { _ -> it.pairedId != null }) } ?: v.link)
        }
    }

    private fun say(kind: StatusKind, text: String) {
        coreLog.add(LogSource.Status, kind, tr("sync_log", text))
        logState.update { (it + StatusMessage(text, kind)).takeLast(LOG_LIMIT) }
    }

    private fun modeLabel(mode: SyncMode) = when (mode) {
        SyncMode.Sync -> tr("sync")
        is SyncMode.Send -> tr("send")
        is SyncMode.Receive -> tr("receive")
    }

    private companion object {
        const val READ_BUFFER = 256 * 1024
        const val LINK_POLL_MS = 500L
        const val LOG_LIMIT = 300
    }
}

/** short fingerprint of a public key for the user: `ab12 cd34 ef56 7890` (as in the TUI). */
fun fingerprint(key: ByteArray): String =
    key.take(8).chunked(2).joinToString(" ") { pair -> pair.joinToString("") { "%02x".format(it) } }
