package dev.dreamplayer.common

import dev.dreamplayer.model.Playlist

enum class PlaylistSort(private val labelKey: String, private val hintKey: String) {
    Custom("custom_order", "drag_a_playlist_to_move_it"),
    Title("title", "by_playlist_name"),
    TrackCount("song_count", "by_number_of_songs_in_the_playlist"),
    Duration("duration", "by_total_duration"),
    Created("date_created", "by_playlist_creation_date"),
    Updated("date_modified", "by_last_playlist_update");

    val label: String get() = tr(labelKey)
    val hint: String get() = tr(hintKey)

    fun sort(playlists: List<Playlist>, descending: Boolean): List<Playlist> = when (this) {
        Custom -> playlists
        Title -> playlists.sortedByValue(descending) { it.name.lowercase() }
        TrackCount -> playlists.sortedByValue(descending) { it.tracks.size }
        Duration -> playlists.sortedByValue(descending) { p -> p.tracks.sumOf { it.durationS } }
        Created -> playlists.sortedByValue(descending, Playlist::createdAt)
        Updated -> playlists.sortedByValue(descending, Playlist::updatedAt)
    }

    private fun <V : Comparable<V>> List<Playlist>.sortedByValue(
        descending: Boolean,
        value: (Playlist) -> V?,
    ): List<Playlist> {
        val order = if (descending) reverseOrder<V>() else naturalOrder<V>()
        return map { it to value(it) }
            .sortedWith(compareBy(nullsLast(order)) { it.second })
            .map { it.first }
    }
}
