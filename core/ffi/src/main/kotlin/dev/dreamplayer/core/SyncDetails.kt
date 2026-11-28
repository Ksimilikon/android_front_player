package dev.dreamplayer.core

/** Android bridge for the core's sync_poll_event_details API. */
object SyncDetails {
    @JvmStatic external fun poll(session: Long): CoreResult<SyncEventDetails>
}

data class SyncEventDetails(val event: SyncEvent, val items: Array<SyncItem>)

data class SyncItem(val kind: Int, val trackId: Long, val name: String)

object SyncItemKind {
    const val SONG = 1
    const val SONG_METADATA = 2
    const val PLAYLIST = 3
    const val DELETED_PLAYLIST = 4
}
