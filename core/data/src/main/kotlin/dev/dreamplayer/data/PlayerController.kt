package dev.dreamplayer.data

import dev.dreamplayer.common.moved
import dev.dreamplayer.common.tr
import dev.dreamplayer.core.EngineStatus
import dev.dreamplayer.core.TrackEndListener
import dev.dreamplayer.model.Library
import dev.dreamplayer.model.LogSource
import dev.dreamplayer.model.PlaybackState
import dev.dreamplayer.model.Queue
import dev.dreamplayer.model.StatusKind
import dev.dreamplayer.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * the core's name of the system default output device: its stream follows the
 * system routing (headphones plugged in / out).
 */
const val DEFAULT_OUTPUT = "Default Device"

/**
 * playback orchestration over the core engine (as `App` in the TUI): the
 * queue, next / previous, autoplay at the end of a track, volumes. Every
 * command runs on the core thread, so the state is changed by one thread only.
 */
class PlayerController internal constructor(
    private val rt: CoreRuntime,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    private val status: StatusBus,
    private val log: CoreLog,
    private val settings: AppSettings,
) {
    private val native = rt.native

    private val state = MutableStateFlow(PlaybackState())
    val playback: StateFlow<PlaybackState> = state.asStateFlow()

    init {
        // the core reports the natural end of a track on its audio thread.
        native.setTrackEndListener(
            TrackEndListener {
                log.add(LogSource.Event, StatusKind.Info, tr("core_track_finished"))
                launch { onTrackEnd() }
            },
        )
        launch { state.update { it.copy(masterVolume = native.engineGetVolumeMaster().or(it.masterVolume)) } }
        // the library changed (edits, import) — rebuild the queue tracks.
        scope.launch { library.library.drop(1).collect { lib -> this@PlayerController.launch { refreshQueue(lib) } } }
        scope.launch(rt.dispatcher) { pollLoop() }
    }

    // ───────────────────────── queue ─────────────────────────

    /** starts playlist [name] from track [start]. */
    fun playPlaylist(name: String, start: Int, shuffle: Boolean = false) = launch {
        val pl = library.library.value.find(name)
        if (pl == null || pl.tracks.isEmpty()) {
            status.warn(tr("playlist_empty"))
            return@launch
        }
        val queue = Queue(pl.name, pl.isPool, pl.tracks, start.coerceIn(0, pl.tracks.lastIndex))
        state.update { it.copy(queue = if (shuffle) queue.shuffle(keepCurrent = false) else queue) }
        playCurrent()
    }

    /**
     * puts [tracks] into the queue right after the playing song (they play
     * next, the queue goes on after them); nothing playing — they start as
     * a queue of their own named [name].
     */
    fun playNext(tracks: List<Track>, name: String) = launch {
        if (tracks.isEmpty()) return@launch
        val q = state.value.queue
        if (q == null) {
            startTemporary(tracks, name)
            return@launch
        }
        state.update { it.copy(queue = q.insertNext(tracks)) }
        status.info(if (tracks.size == 1) tr("up_next", tracks[0].title) else tr("up_next_songs", name, tracks.size))
    }

    /** puts [tracks] at the end of the queue (after the playing playlist); nothing playing — as [playNext]. */
    fun playAfterQueue(tracks: List<Track>, name: String) = launch {
        if (tracks.isEmpty()) return@launch
        val q = state.value.queue
        if (q == null) {
            startTemporary(tracks, name)
            return@launch
        }
        val keys = Queue.newEntryKeys(tracks.size)
        state.update {
            it.copy(
                queue = q.copy(
                    tracks = q.tracks + tracks,
                    entryKeys = q.entryKeys + keys,
                    originalOrder = q.originalOrder?.plus(keys),
                ),
            )
        }
        status.info(tr("after_queue_songs", name, tracks.size))
    }

    /**
     * listening to songs without touching the queue's playlist (the playlist
     * editor): a temporary queue of [tracks] from [start] named [name].
     */
    fun preview(tracks: List<Track>, start: Int, name: String) = launch {
        if (tracks.isEmpty()) return@launch
        state.update { it.copy(queue = Queue(name, isPool = false, tracks = tracks, current = start.coerceIn(0, tracks.lastIndex), temporary = true)) }
        playCurrent()
    }

    private fun startTemporary(tracks: List<Track>, name: String) {
        state.update { it.copy(queue = Queue(name, isPool = false, tracks = tracks, current = 0, temporary = true)) }
        playCurrent()
    }

    /** plays queue track [index]. */
    fun select(index: Int) = launch {
        val q = state.value.queue ?: return@launch
        if (index !in q.tracks.indices) return@launch
        state.update { it.copy(queue = q.copy(current = index)) }
        playCurrent()
    }

    fun next() = launch { stepTrack(+1) }

    /** loops the playing song (on / off); the next / previous buttons still switch songs. */
    fun toggleRepeatOne() {
        state.update { it.copy(repeatOne = !it.repeatOne) }
    }
    fun toggleShuffle() = launch {
        state.update { state ->
            val queue = state.queue ?: return@update state
            state.copy(queue = if (queue.originalOrder == null) queue.shuffle(keepCurrent = true) else queue.restoreOrder())
        }
    }

    fun previous() = launch { stepTrack(-1) }

    /** moves a queue track (temporarily, not written to the db); playback goes on. */
    fun move(from: Int, to: Int) {
        // at once, on the caller's thread (no engine call): a dragged row and
        // the list's scroll position must change in the same frame, otherwise
        // the list follows the row it had on top and the dragged one slips away.
        state.update { s ->
            val q = s.queue ?: return@update s
            if (from !in q.tracks.indices || to !in q.tracks.indices) return@update s
            // by index, not by the song: the queue may hold one song twice.
            val c = q.current
            val current = when {
                from == c -> to
                from < c && to >= c -> c - 1
                from > c && to <= c -> c + 1
                else -> c
            }
            s.copy(queue = q.copy(tracks = q.tracks.moved(from, to), current = current, entryKeys = q.entryKeys.moved(from, to)))
        }
    }

    /**
     * removes queue track [index]; [fromDb] — also from the playlist in the db
     * (only for a real playlist, not the pool). The rest of the queue keeps
     * its temporary order.
     */
    fun remove(index: Int, fromDb: Boolean) = launch {
        val q = state.value.queue ?: return@launch
        if (index !in q.tracks.indices) return@launch
        if (fromDb && (q.isPool || q.temporary)) {
            status.warn(tr("cannot_remove_songs_from_all_songs_through"))
            return@launch
        }
        val removed = q.tracks[index]
        val tracks = q.tracks.toMutableList().apply { removeAt(index) }
        var current = if (index < q.current) q.current - 1 else q.current
        current = current.coerceAtMost((tracks.size - 1).coerceAtLeast(0))
        // the db list without the track: the coming library refresh sees no change.
        val sourceIds = if (fromDb) q.sourceIds.toMutableList().apply { removed.id?.let(::remove) } else q.sourceIds
        val keys = q.entryKeys.toMutableList().apply { if (index in indices) removeAt(index) }
        val remaining = q.copy(
            tracks = tracks,
            current = current,
            sourceIds = sourceIds,
            entryKeys = keys,
            originalOrder = q.originalOrder?.minus(q.entryKeys[index]),
        )
        state.update { it.copy(queue = remaining) }
        if (fromDb) removed.id?.let { library.removeFromPlaylist(q.name, it) }
    }

    /**
     * saves the queue in its current order as playlist [name] (the one it
     * came from — overwritten, another name — a new playlist, which the queue
     * follows from then on, even when it came from the pool).
     */
    fun saveQueueAs(name: String) = launch {
        val q = state.value.queue ?: return@launch
        val ids = q.tracks.mapNotNull(Track::id)
        // before the save, so the library refresh finds the saved order equal to the queue.
        state.update { it.copy(queue = q.copy(name = name, isPool = false, sourceIds = ids, temporary = false)) }
        if (!library.savePlaylist(name, ids, cover = library.library.value.find(name)?.coverArt)) {
            state.update { s ->
            s.queue?.takeIf { it.name == name }?.let { s.copy(queue = it.copy(name = q.name, isPool = q.isPool, sourceIds = q.sourceIds, temporary = q.temporary)) } ?: s
        }
        }
    }

    /** playlist [from] was renamed to [to]: a queue taken from it follows the name. */
    fun renamePlaylist(from: String, to: String) = launch {
        state.update { s -> s.queue?.takeIf { it.name == from && !it.temporary }?.let { s.copy(queue = it.copy(name = to)) } ?: s }
    }

    // ───────────────────────── transport ─────────────────────────

    fun playPause() = launch {
        when {
            isPaused() && needsReconnect -> resumeOnFreshStream()
            // nothing loaded (the track failed to load): try it again.
            isEngineEmpty() -> playCurrent()
            else -> native.enginePlayPause()
        }
        syncTransport()
    }

    fun play() = launch {
        when {
            needsReconnect -> resumeOnFreshStream()
            isEngineEmpty() -> playCurrent()
            else -> native.enginePlay()
        }
        syncTransport()
    }
    fun pause() = launch { native.enginePause(); syncTransport() }

    /** stops playback and forgets the queue. */
    fun stop() = launch {
        native.engineStop()
        state.update { PlaybackState(masterVolume = it.masterVolume, repeatOne = it.repeatOne) }
    }

    fun seek(seconds: Long) = launch {
        val code = native.engineSetSeek(seconds)
        if (code == EngineStatus.OK) state.update { it.copy(positionS = seconds) } else status.warn(describeEngine(code))
    }

    // ───────────────────────── volume ─────────────────────────

    fun setMasterVolume(v: Float) = launch {
        val vol = v.coerceIn(0f, 1f)
        when (val code = native.engineSetVolumeMaster(vol)) {
            EngineStatus.OK -> {}
            // applied, only the config on disk wasn't updated.
            EngineStatus.CONFIG_WRITE_FAILED -> status.warn(tr("volume_will_reset_after_restart"))
            else -> {
                status.error(tr("could_not_change_volume", describeEngine(code)))
                return@launch
            }
        }
        state.update { it.copy(masterVolume = vol) }
    }

    /**
     * per-track volume. For the playing track it's applied to the engine
     * immediately; [persist] also writes it to the db (at the end of a drag).
     */
    fun setTrackVolume(track: Track, v: Float, persist: Boolean) = launch {
        val vol = v.coerceIn(Track.VOLUME_MIN, Track.VOLUME_MAX)
        if (state.value.isCurrent(track)) {
            if (native.engineSetVolumeTrack(vol) == EngineStatus.OK) state.update { it.copy(trackVolume = vol) }
        }
        if (persist) track.id?.let { library.setTrackVolume(it, vol) }
    }

    // ───────────────────── output route changes ─────────────────────
    //
    // Android disconnects the core's AAudio stream when the output route
    // changes (headphones / Bluetooth plugged in or out). The core doesn't
    // notice — rodio only logs the stream error — so every following track
    // goes into a dead mixer and nothing plays. The stream is reopened on the
    // system default device ([DEFAULT_OUTPUT], which follows the routing) and
    // the current track restored.

    /** the engine's stream may be dead: reopen it before the next play. */
    private var needsReconnect = false
    private var lastPos = -1L
    private var stalledPolls = 0
    private var lastRecoveryAt = 0L

    /** an external output (headphones, Bluetooth, USB) went away: pause. */
    /**
     * an external output went away: pause (unplugged headphones). [pause] =
     * false — during a call: the route changes for the call itself (a
     * Bluetooth headset goes from music to the phone mode), the call has
     * paused the music already and brings it back afterwards.
     */
    fun onOutputRemoved(name: String, pause: Boolean = true) = launch {
        needsReconnect = true
        if (pause && state.value.queue != null && !isPaused()) {
            native.enginePause()
            syncTransport()
            status.info(tr("disconnected_playback_paused", name))
        }
    }

    /** a new external output appeared: move the sound to it right away if playing. */
    fun onOutputAdded(name: String) = launch {
        needsReconnect = true
        if (state.value.queue == null || isPaused()) return@launch
        delay(ROUTE_SETTLE_MS) // let the system finish switching the route
        if (reconnect(resume = true)) {
            status.info(tr("output_switched_to", name))
        } else {
            native.enginePause()
            syncTransport()
            status.error(tr("could_not_switch_output_to_press_play", name))
        }
    }

    /**
     * back after an interruption (a call): on a fresh stream on whatever
     * output is now the default — the route has most likely changed meanwhile.
     */
    fun resumeAfterInterruption() = launch {
        if (state.value.queue == null) return@launch
        resumeOnFreshStream()
        syncTransport()
    }

    /** play after a route change: on a fresh stream if the core can open one. */
    private fun resumeOnFreshStream() {
        if (!reconnect(resume = true)) {
            status.error(tr("could_not_open_output_device_reconnect_headphones"))
        }
    }

    /**
     * opens a new stream on the system default device and restores the current
     * track, position and pause. false — the core couldn't open it.
     */
    private fun reconnect(resume: Boolean): Boolean {
        val pos = position()
        if (native.engineSetOutputDevice(DEFAULT_OUTPUT) != EngineStatus.OK) return false
        needsReconnect = false
        stalledPolls = 0
        if (state.value.queue != null) {
            playCurrent()
            if (pos > 0) native.engineSetSeek(pos)
            if (!resume) native.enginePause()
            syncTransport()
        }
        return true
    }

    /**
     * the safety net: "playing" but the position stands still — the stream is
     * dead (a route change the watcher missed). One recovery attempt; if it
     * can't help, pause and say so instead of pretending to play.
     */
    private fun checkStall() {
        val s = state.value
        val playing = s.queue != null && !s.isPaused
        stalledPolls = if (playing && s.positionS == lastPos) stalledPolls + 1 else 0
        lastPos = s.positionS
        if (stalledPolls < STALL_POLLS) return
        stalledPolls = 0
        log.add(LogSource.System, StatusKind.Warn, tr("playback_stalled_for_s_output_stream_stopped", STALL_POLLS * POLL_MS / 1000))
        val now = System.currentTimeMillis()
        val recovered = now - lastRecoveryAt > RECOVERY_INTERVAL_MS && reconnect(resume = true)
        lastRecoveryAt = now
        if (!recovered) {
            native.enginePause()
            needsReconnect = true
            syncTransport()
            status.error(tr("output_device_changed_reconnect_headphones_or_restart"))
        }
    }

    // ───────────────────────── internals ─────────────────────────

    /** runs [block] on the core thread (commands are serialized). */
    private fun launch(block: suspend CoreCalls.() -> Unit) = scope.launch(rt.dispatcher) { native.block() }

    private fun onTrackEnd() {
        if (state.value.currentTrack == null) return
        val next = state.updateAndGet { it.afterTrackEnd(settings.loopPlaylist.flow.value) }
        if (next.isPaused) {
            // Leave the engine empty. Play will load the selected first entry from the start.
            native.engineStop()
        } else {
            playCurrent()
        }
    }

    private fun stepTrack(delta: Int) {
        val q = state.value.queue ?: return
        if (q.tracks.isEmpty()) return
        val n = q.tracks.size
        state.update { it.copy(queue = q.copy(current = ((q.current + delta) % n + n) % n)) }
        playCurrent()
    }

    /** plays the track under `queue.current` (by id or path). */
    private fun playCurrent() {
        val track = state.value.currentTrack ?: return
        // a new track into a dead stream would be silent: reopen it first.
        if (needsReconnect && native.engineSetOutputDevice(DEFAULT_OUTPUT) == EngineStatus.OK) needsReconnect = false
        val code = when {
            track.id != null -> native.engineAddTrackId(track.id!!)
            track.path != null -> native.engineAddTrackPath(track.path!!)
            else -> null // neither id nor path: nothing to play
        }
        if (code != EngineStatus.OK) {
            // the core leaves the engine as it was: the previous track would
            // keep playing under the new one's title.
            native.engineStop()
            val why = code?.let { " (${describeEngine(it)})" } ?: ""
            status.error(tr("could_not_play", track.title, why))
        }
        state.update { it.copy(positionS = 0) }
        syncTransport()
    }

    /** a failed engine read keeps the previous value. */
    private fun syncTransport() {
        // An empty engine can still report values from the previous song.
        if (native.engineIsEmpty().or(true)) {
            state.update { it.copy(isPaused = true, positionS = 0) }
            return
        }
        state.update {
            it.copy(
                isPaused = isPaused(),
                positionS = native.engineGetSeek().or(it.positionS),
                durationS = native.engineGetDuration().or(it.durationS),
                trackVolume = native.engineGetVolumeTrack().or(it.trackVolume),
            )
        }
    }

    /** a failed read counts as paused: nothing is known to be playing. */
    private fun isPaused(): Boolean = native.engineIsPause().or(true)

    /** a failed read counts as loaded: don't reload a track over a playing one. */
    private fun isEngineEmpty(): Boolean = state.value.currentTrack != null && native.engineIsEmpty().or(false)

    private fun position(): Long = native.engineGetSeek().or(0L)

    /** the position for the progress bar; cheap, but only while there is a queue. */
    private suspend fun pollLoop() {
        while (scope.isActive) {
            delay(POLL_MS)
            native.newPanic()?.let { why ->
                log.add(LogSource.Event, StatusKind.Error, tr("core_panic", why))
                status.error(tr("core_thread_failure", why.take(200)))
            }
            if (state.value.queue != null) {
                syncTransport()
                checkStall()
            }
        }
    }

    /**
     * rebuilds the queue tracks from the updated library (as `refresh_playing`
     * in the TUI): when the playlist changed in the db (tracks or their
     * order), the queue is taken from it again; otherwise the queue keeps its
     * own (temporary) order and only refreshes the track data.
     */
    private fun refreshQueue(lib: Library) {
        val q = state.value.queue ?: return
        val src = if (q.temporary) null else lib.find(q.name)
        val srcIds = src?.tracks?.mapNotNull(Track::id)
        val byId = lib.pool.tracks.filter { it.id != null }.associateBy { it.id }
        val replaced = src != null && srcIds != q.sourceIds
        val tracks = when {
            replaced -> src.tracks
            else -> q.tracks.map { t -> t.id?.let(byId::get) ?: t }
        }
        // taken from the db again: new entries; only refreshed: the same ones.
        val keys = if (replaced) Queue.newEntryKeys(tracks.size) else q.entryKeys
        val cur = q.currentTrack?.key
        val current = if (!replaced) q.current else tracks.indexOfFirst { it.id != null && it.id == cur?.id }.takeIf { it >= 0 }
            ?: q.current.coerceAtMost((tracks.size - 1).coerceAtLeast(0))
        val updated = q.copy(tracks = tracks, current = current, sourceIds = srcIds ?: q.sourceIds, entryKeys = keys)
        state.update {
            it.copy(queue = if (replaced && q.originalOrder != null) updated.shuffle(keepCurrent = true) else updated)
        }
    }

    private companion object {
        const val POLL_MS = 500L

        /** ~3 s of a frozen position while playing = a dead stream. */
        const val STALL_POLLS = 6
        const val RECOVERY_INTERVAL_MS = 10_000L
        const val ROUTE_SETTLE_MS = 700L
    }
}
