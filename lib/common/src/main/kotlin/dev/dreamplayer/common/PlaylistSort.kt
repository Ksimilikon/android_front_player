package dev.dreamplayer.common

import dev.dreamplayer.model.Playlist

enum class PlaylistSort(val label: String, val hint: String) {
    Custom("Пользовательский порядок", "Перетащите плейлист, чтобы изменить его позицию"),
    Title("Название", "По названию плейлиста"),
    TrackCount("Количество песен", "По числу песен в плейлисте"),
    Duration("Длительность", "По суммарному времени песен"),
    Created("Дата создания", "По дате создания плейлиста"),
    Updated("Дата изменения", "По дате последнего изменения плейлиста");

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
