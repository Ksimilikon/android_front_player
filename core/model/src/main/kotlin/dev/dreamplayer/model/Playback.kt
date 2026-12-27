package dev.dreamplayer.model

/** the playing queue: a copy of a playlist that can be reordered temporarily. */
data class Queue(
    /** name of the playlist the queue came from. */
    val name: String,
    val isPool: Boolean,
    val tracks: List<Track>,
    /** index of the playing track in [tracks]. */
    val current: Int,
    /**
     * the track ids of the playlist in the db when the queue last took them:
     * a different list there (a save of the playlist) replaces the queue's
     * temporary order.
     */
    val sourceIds: List<Long> = tracks.mapNotNull(Track::id),
    /**
     * not a playlist of the library (a preview in the playlist editor): the
     * library doesn't refresh it and "remove from the playlist" doesn't apply.
     */
    val temporary: Boolean = false,
    /**
     * a key of its own for every entry of [tracks] (same order): it stays with
     * the entry through moves, so two copies of one song are never mixed up
     * (the rows of the queue, drag-and-drop).
     */
    val entryKeys: List<Long> = newEntryKeys(tracks.size),
    /** Entry order before shuffle, including edits made during playback. */
    val originalOrder: List<Long>? = null,
) {
    val currentTrack: Track? get() = tracks.getOrNull(current)

    fun shuffle(keepCurrent: Boolean): Queue {
        val indices = tracks.indices.filterTo(mutableListOf()) { !keepCurrent || it != current }
        if (indices.size > 1) {
            // A toggle should visibly change the order whenever at least two entries can move.
            val initial = indices.toList()
            do {
                indices.shuffle()
            } while (indices == initial)
        }
        if (keepCurrent && current in tracks.indices) indices.add(current, current)
        return copy(
            tracks = indices.map(tracks::get),
            entryKeys = indices.map(entryKeys::get),
            originalOrder = entryKeys,
        )
    }

    fun restoreOrder(): Queue {
        val order = originalOrder ?: return this
        val byKey = entryKeys.zip(tracks).toMap()
        val currentKey = entryKeys.getOrNull(current)
        return copy(
            tracks = order.map { byKey.getValue(it) },
            entryKeys = order,
            current = order.indexOf(currentKey).coerceAtLeast(0),
            originalOrder = null,
        )
    }

    fun insertNext(items: List<Track>): Queue {
        val keys = newEntryKeys(items.size)
        val at = (current + 1).coerceAtMost(tracks.size)
        val order = originalOrder?.toMutableList()?.apply {
            addAll(indexOf(entryKeys.getOrNull(current)) + 1, keys)
        }
        return copy(
            tracks = tracks.toMutableList().apply { addAll(at, items) },
            entryKeys = entryKeys.toMutableList().apply { addAll(at, keys) },
            originalOrder = order,
        )
    }

    companion object {
        private val next = java.util.concurrent.atomic.AtomicLong()

        /** [n] keys never given out before (in this process). */
        fun newEntryKeys(n: Int): List<Long> = List(n) { next.incrementAndGet() }
    }
}

data class PlaybackState(
    /** null — nothing chosen for playback. */
    val queue: Queue? = null,
    val isPaused: Boolean = true,
    val positionS: Long = 0,
    val durationS: Long = 0,
    /** volume of the playing track (the engine's value). */
    val trackVolume: Float = 1f,
    val masterVolume: Float = 1f,
    /** the playing song starts over when it ends (instead of the next one). */
    val repeatOne: Boolean = false,
) {
    val currentTrack: Track? get() = queue?.currentTrack

    /** The selector wraps even when automatic playback ends at the last entry. */
    fun afterTrackEnd(loopPlaylist: Boolean): PlaybackState {
        val q = queue ?: return this
        if (q.current !in q.tracks.indices) return this
        val last = q.current == q.tracks.lastIndex
        val next = when {
            repeatOne -> q
            last -> q.copy(current = 0)
            else -> q.copy(current = q.current + 1)
        }
        val track = next.tracks[next.current]
        return copy(
            queue = next,
            isPaused = last && !repeatOne && !loopPlaylist,
            positionS = 0,
            durationS = track.durationS,
            trackVolume = track.volume,
        )
    }

    fun isCurrent(track: Track): Boolean = currentTrack?.key == track.key
}
