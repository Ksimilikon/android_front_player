package dev.dreamplayer.common

import dev.dreamplayer.model.PlaybackState
import dev.dreamplayer.model.Playlist
import dev.dreamplayer.model.Queue
import dev.dreamplayer.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommonTest {
    private fun track(title: String, artist: String, path: String) = Track(
        id = null, path = path, title = title, artists = listOf(artist), album = null,
        genres = emptyList(), durationS = 0, sampleRate = 0, bitrate = 320, listenCount = 0,
        coverArt = null, volume = 1f, invalid = false, color = null, label = null,
    )

    @Test
    fun naturalEndSelectsFirstAndWaitsForPlayWhenLoopingIsOff() {
        val first = track("First", "Artist", "first").copy(durationS = 125, volume = 0.7f)
        val last = track("Last", "Artist", "last").copy(durationS = 240)
        val queue = Queue("test", false, listOf(first, last), current = 0)
        val start = PlaybackState(queue = queue, isPaused = false)
        val playingLast = start.afterTrackEnd(loopPlaylist = false)
        assertEquals(last, playingLast.currentTrack)
        assertEquals(false, playingLast.isPaused)

        val end = playingLast.copy(positionS = 240).afterTrackEnd(loopPlaylist = false)
        assertEquals(queue, end.queue)
        assertEquals(first, end.currentTrack)
        assertEquals(true, end.isPaused)
        assertEquals(0L, end.positionS)
        assertEquals(first.durationS, end.durationS)
        assertEquals(first.volume, end.trackVolume)
        assertEquals(end.copy(isPaused = false), playingLast.afterTrackEnd(loopPlaylist = true))
        val repeating = playingLast.copy(repeatOne = true)
        assertEquals(repeating, repeating.afterTrackEnd(loopPlaylist = false))
        assertEquals(repeating, repeating.afterTrackEnd(loopPlaylist = true))
    }

    @Test
    fun singleTrackStopsUnlessARepeatModeIsEnabled() {
        val queue = Queue("single", false, listOf(track("A", "Artist", "path")), current = 0)
        val playing = PlaybackState(queue = queue, isPaused = false)
        assertEquals(playing.copy(isPaused = true), playing.afterTrackEnd(loopPlaylist = false))
        assertEquals(playing, playing.afterTrackEnd(loopPlaylist = true))
        val repeating = playing.copy(repeatOne = true)
        assertEquals(repeating, repeating.afterTrackEnd(loopPlaylist = false))
    }

    @Test
    fun shuffleKeepsPlayingEntryAndRestoresTheSelectedDuplicate() {
        val song = track("A", "B", "path")
        val queue = Queue("duplicates", false, List(8) { song }, current = 3)
        val shuffled = queue.shuffle(keepCurrent = true)
        assertEquals(false, shuffled.entryKeys == queue.entryKeys)
        assertEquals(queue.current, shuffled.current)
        assertEquals(queue.entryKeys[3], shuffled.entryKeys[3])
        assertEquals(queue, shuffled.restoreOrder())

        val selected = shuffled.copy(current = 5)
        val restored = selected.restoreOrder()
        assertEquals(queue.entryKeys, restored.entryKeys)
        assertEquals(selected.entryKeys[5], restored.entryKeys[restored.current])
    }

    @Test
    fun shuffledStartAndInsertRestoreRelativeToCurrentEntry() {
        val songs = List(6) { track("Song $it", "Artist", "$it.mp3") }
        val queue = Queue("test", false, songs, current = 0)
        val random = queue.shuffle(keepCurrent = false)
        assertEquals(0, random.current)
        val next = track("Next", "Artist", "added.mp3")
        val restored = random.insertNext(listOf(next)).restoreOrder()
        assertEquals(random.currentTrack, restored.currentTrack)
        assertEquals(next, restored.tracks[restored.current + 1])
        assertEquals(songs, restored.tracks - next)
        assertNull(restored.originalOrder)
    }

    @Test
    fun translatedPlaceholdersCanMoveAndSongValuesAreLiteral() {
        Translations.install(mapOf("move" to "{1} → {0}"))
        try {
            assertEquals("B → A {1}", tr("move", "A {1}", "B"))
        } finally {
            Translations.install(emptyMap())
        }
    }

    @Test
    fun searchMatchesAllWordsCaseInsensitive() {
        val tracks = listOf(
            track("Song A", "Queen", "/music/rock/a.flac"),
            track("Other", "ABBA", "/music/pop/b.mp3"),
        )
        assertEquals(listOf(0), filterTracks(tracks, "queen"))
        assertEquals(listOf(1), filterTracks(tracks, "POP"))
        assertEquals(listOf(1), filterTracks(tracks, "music abba"))
        assertEquals(listOf(0, 1), filterTracks(tracks, ""))
        assertEquals(emptyList(), filterTracks(tracks, "320"))
    }

    @Test
    fun targetIndexClamps() {
        assertEquals(0, targetIndex("1", 5))
        assertEquals(4, targetIndex("99", 5))
        assertEquals(0, targetIndex("0", 5))
        assertNull(targetIndex("x", 5))
        assertNull(targetIndex("1", 0))
    }

    @Test
    fun movedKeepsOthers() {
        assertEquals(listOf(2, 1, 3), listOf(1, 2, 3).moved(1, 0))
        assertEquals(listOf(1, 2, 3), listOf(1, 2, 3).moved(5, 0))
    }

    @Test
    fun durations() {
        assertEquals("1:23", formatDuration(83))
        assertEquals("1:02:03", formatDuration(3723))
    }

    @Test
    fun playlistSortUsesSelectedFieldAndKeepsMissingDatesLast() {
        val song = track("Song", "", "/song.flac")
        val jazz = Playlist("Jazz", listOf(song.copy(durationS = 30)), isPool = false, updatedAt = 3)
        val ambient = Playlist(
            "ambient",
            List(2) { song.copy(durationS = 10) },
            isPool = false,
            createdAt = 1,
            updatedAt = 2,
        )
        val rock = Playlist("Rock", emptyList(), isPool = false, createdAt = 4)
        val lists = listOf(jazz, ambient, rock)

        assertEquals(lists, PlaylistSort.Custom.sort(lists, descending = true))
        assertEquals(listOf(ambient, jazz, rock), PlaylistSort.Title.sort(lists, descending = false))
        assertEquals(listOf(rock, jazz, ambient), PlaylistSort.TrackCount.sort(lists, descending = false))
        assertEquals(listOf(rock, ambient, jazz), PlaylistSort.Duration.sort(lists, descending = false))
        assertEquals(listOf(ambient, rock, jazz), PlaylistSort.Created.sort(lists, descending = false))
        assertEquals(listOf(rock, ambient, jazz), PlaylistSort.Created.sort(lists, descending = true))
        assertEquals(listOf(jazz, ambient, rock), PlaylistSort.Updated.sort(lists, descending = true))
    }
}
