package dev.dreamplayer.data

import android.database.sqlite.SQLiteDatabase
import dev.dreamplayer.common.TrackDates
import dev.dreamplayer.core.IdxStatus
import dev.dreamplayer.core.OrphanFilter
import dev.dreamplayer.covers.CoverLoader
import dev.dreamplayer.model.Library
import dev.dreamplayer.model.MetaEdit
import dev.dreamplayer.model.Playlist
import dev.dreamplayer.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** the library index: the track pool and the playlists of the db. */
class LibraryRepository internal constructor(
    private val rt: CoreRuntime,
    private val status: StatusBus,
    private val musicDir: File,
    private val covers: CoverStore,
    /** where the core keeps its db (searched for [DB_FILE]). */
    private val dbDirs: List<File>,
) {
    private val state = MutableStateFlow(Library.EMPTY)
    val library: StateFlow<Library> = state.asStateFlow()

    /**
     * re-reads the library: the pool + playlists, whose tracks are assembled
     * from the pool by id (one pool query, as in the TUI). On a core error the
     * previous library stays and the error is reported.
     */
    suspend fun reload() {
        val (lib, code) = rt.call<Pair<Library?, Int>> {
            val tracks = idxGetTracks()
            val infos = idxGetPlaylists()
            val failed = listOf(tracks.status, infos.status).firstOrNull { it != IdxStatus.OK }
            if (failed != null) return@call null to failed
            val pool = tracks.or(emptyList()).map { it.toTrack() }
            val byId = pool.filter { it.id != null }.associateBy { it.id!! }
            val playlists = infos.or(emptyList()).map { info ->
                Playlist(
                    name = info.name ?: "(без имени)",
                    tracks = info.trackIds.asList().mapNotNull(byId::get),
                    isPool = false,
                    coverArt = info.coverArt,
                    createdAt = info.createdAt,
                    updatedAt = info.updatedAt,
                )
            }
            Library(Playlist(Library.POOL_NAME, pool, isPool = true), playlists) to IdxStatus.OK
        }
        if (lib == null) {
            status.error("не удалось прочитать библиотеку: ${describeIdx(code)}")
            return
        }
        state.value = lib
        sweepCovers(lib)
    }

    /**
     * deletes cover files nothing references any more (a cover replaced in
     * the editor or by sync, a removed playlist / track). Only after a
     * successful read: a failed one would make every cover look unused.
     */
    private suspend fun sweepCovers(lib: Library) {
        covers.sweep((lib.pool.tracks.map { it.coverArt } + lib.playlists.map { it.coverArt }).filterNotNull())
    }

    /**
     * syncs the library with the song files under [dir] (null — the music
     * directory). The comparison is done here, the core only writes the
     * difference: the folder is walked, the library pool is read and compared
     * by path; new files go to the core in batches ([BATCH] per transaction,
     * so a tapped song gets through between them), tracks whose file is gone
     * are marked invalid, those whose file came back are unmarked. [full] —
     * re-read the tags of every file, not only the new ones (a manual
     * rescan: tags edited outside the app aren't seen by a path comparison).
     * [announce] — report the result even when nothing changed.
     */
    suspend fun scan(dir: String? = null, announce: Boolean = true, full: Boolean = false): Boolean {
        val (count, flag) = if (full) retagJobs to retaggingState else scanJobs to scanningState
        synchronized(this) { flag.value = ++count[0] > 0 }
        try {
            return scanNow(dir, announce, full)
        } finally {
            synchronized(this) { flag.value = --count[0] > 0 }
        }
    }

    private val scanJobs = intArrayOf(0)
    private val retagJobs = intArrayOf(0)
    private val scanningState = MutableStateFlow(false)
    private val retaggingState = MutableStateFlow(false)

    /** a quick scan (new / gone files) is running. */
    val scanning: StateFlow<Boolean> = scanningState.asStateFlow()

    /** tags of the whole library are being re-read ([rescanTags]). */
    val retagging: StateFlow<Boolean> = retaggingState.asStateFlow()

    /** re-reads the tags of every file of the music folder (slow: every file is opened). */
    suspend fun rescanTags(): Boolean = scan(null, announce = true, full = true)

    /** re-reads the tags of one song's file (tags edited outside the app). */
    suspend fun rereadTags(track: Track): Boolean {
        val path = track.path ?: return false.also { status.warn("у трека нет файла") }
        if (!withContext(Dispatchers.IO) { File(path).canRead() }) {
            status.error("файл недоступен: $path")
            return false
        }
        val res = rt.call { idxAddTracks(arrayOf(path)) }
        if (!res.isOk) {
            status.error("не удалось перечитать теги: ${describeIdx(res.status)}")
            return false
        }
        reload()
        CoverLoader.invalidate(listOf(path))
        status.ok("теги перечитаны: ${track.title}")
        return true
    }

    private suspend fun scanNow(dir: String?, announce: Boolean, full: Boolean): Boolean {
        val root = dir?.let(::File) ?: musicDir
        val where = dir ?: "папка музыки"
        if (!withContext(Dispatchers.IO) { root.isDirectory && root.canRead() }) {
            status.error("$where недоступна")
            return false
        }
        val files = withContext(Dispatchers.IO) { listSongs(root) }
        val pool = rt.call { idxGetTracks() }
        if (!pool.isOk) {
            status.error("не удалось прочитать библиотеку: ${describeIdx(pool.status)}")
            return false
        }
        val prefix = root.path.trimEnd('/') + "/"
        val known = pool.or(emptyList()).filter { it.path?.startsWith(prefix) == true }
        val knownPaths = known.mapNotNull { it.path }.toSet()
        val toAdd = (if (full) files else files - knownPaths).sorted()
        // no file visible at all while the library has some: the folder is
        // more likely unreadable (media permission revoked) than emptied —
        // don't mark the whole library invalid.
        val gone = if (files.isEmpty()) emptyList() else known.filter { !it.invalid && it.path !in files }.mapNotNull { it.id }
        val back = known.filter { it.invalid && it.path in files }.mapNotNull { it.id }

        var added = 0L
        var failed: Int? = null
        for (batch in toAdd.chunked(BATCH)) {
            val res = rt.call { idxAddTracks(batch.toTypedArray()) }
            if (!res.isOk) {
                failed = res.status
                break
            }
            added += res.or(0L)
        }
        for ((ids, invalid) in listOf(gone to true, back to false)) {
            if (failed != null || ids.isEmpty()) continue
            val code = rt.call { idxSetTracksInvalid(ids.toLongArray(), invalid) }
            if (code != IdxStatus.OK) failed = code
        }
        val changed = added > 0 || gone.isNotEmpty() || back.isNotEmpty()
        if (changed) reload()

        val summary = buildList {
            if (added > 0) add(if (full) "прочитано песен: $added" else "новых песен: $added")
            if (gone.isNotEmpty()) add("файлов нет: ${gone.size}")
            if (back.isNotEmpty()) add("вернулось: ${back.size}")
        }.joinToString(", ")
        when {
            failed != null -> status.error("не удалось проиндексировать $where: ${describeIdx(failed)}")
            changed -> status.ok("библиотека: $summary")
            announce -> status.ok("библиотека актуальна")
        }
        return failed == null
    }

    /**
     * song files under [root] (hidden directories skipped), by absolute path.
     * One `readdir` per directory and one `lstat` per entry (the walk hands
     * the attributes over); the extension is checked from the name before
     * anything else. Symlinks aren't followed (no loops).
     */
    private fun listSongs(root: File): Set<String> {
        val out = HashSet<String>()
        Files.walkFileTree(
            root.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val name = dir.fileName?.toString()
                    return if (dir != root.toPath() && name != null && name.startsWith('.')) FileVisitResult.SKIP_SUBTREE
                    else FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile && isSong(file.fileName.toString())) out.add(file.toString())
                    return FileVisitResult.CONTINUE
                }

                // an unreadable folder / file: skip it, keep walking.
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
            },
        )
        return out
    }

    private fun isSong(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        return dot > 0 && name.substring(dot + 1).lowercase() in SONG_EXTENSIONS
    }

    /**
     * creates / updates playlist [name] from [ids] (in this order) with
     * [cover] — by default the one it has (under [previousName] when it is
     * being renamed). When the playlist was renamed, the old one is removed.
     */
    suspend fun savePlaylist(
        name: String,
        ids: List<Long>,
        previousName: String? = null,
        cover: String? = state.value.find(previousName ?: name)?.coverArt,
    ): Boolean {
        val oldName = previousName?.takeIf { it != name }
        val code = rt.call {
            val order = if (oldName != null) {
                val current = idxGetPlaylists()
                if (!current.isOk) return@call current.status
                current.value?.firstOrNull { it.name == oldName }?.displayOrder
            } else null
            val saved = idxSavePlaylist(name, ids.toLongArray(), cover)
            if (saved != IdxStatus.OK || oldName == null) return@call saved
            if (order != null) {
                val ordered = idxSetPlaylistDisplayOrder(name, order)
                if (ordered != IdxStatus.OK) return@call ordered
            }
            idxRemovePlaylist(oldName)
        }
        val ok = code == IdxStatus.OK
        reload()
        if (ok) status.ok("плейлист сохранён: $name") else status.error("не удалось сохранить плейлист: ${describeIdx(code)}")
        return ok
    }

    /** Moves a saved playlist to a zero-based index, excluding the track pool. */
    suspend fun movePlaylist(name: String, to: Int) {
        val code = rt.call {
            val current = idxGetPlaylists()
            if (!current.isOk) return@call current.status
            val ordered = current.or(emptyList()).toMutableList()
            val from = ordered.indexOfFirst { it.name == name }
            if (from < 0) return@call IdxStatus.NOT_FOUND
            val target = to.coerceIn(ordered.indices)
            if (from == target) return@call IdxStatus.OK
            ordered.add(target, ordered.removeAt(from))
            for ((index, playlist) in ordered.withIndex()) {
                val order = index.toLong()
                val playlistName = playlist.name ?: continue
                if (playlist.displayOrder == order) continue
                val updated = idxSetPlaylistDisplayOrder(playlistName, order)
                if (updated != IdxStatus.OK) return@call updated
            }
            IdxStatus.OK
        }
        reload()
        if (code != IdxStatus.OK) status.error("не удалось изменить порядок плейлистов: ${describeIdx(code)}")
    }

    /** Inserts a track once per playlist and returns the names of the changed playlists. */
    suspend fun addToPlaylists(trackId: Long, names: Set<String>, append: Boolean): Set<String> {
        if (names.isEmpty()) return emptySet()
        val results = rt.call {
            val track = idxGetTrack(trackId, null)
            if (!track.isOk) return@call names.map { it to track.status }
            val current = idxGetPlaylists()
            if (!current.isOk) return@call names.map { it to current.status }
            val byName = current.or(emptyList()).associateBy { it.name }
            names.mapNotNull { name ->
                val playlist = byName[name] ?: return@mapNotNull name to IdxStatus.NOT_FOUND
                val ids = playlist.trackIds
                if (trackId in ids) return@mapNotNull null
                val updated = if (append) ids + trackId else longArrayOf(trackId) + ids
                name to idxSavePlaylist(name, updated, playlist.coverArt)
            }
        }
        val added = results.filter { (_, code) -> code == IdxStatus.OK }.map { it.first }.toSet()
        val failures = results.filter { (_, code) -> code != IdxStatus.OK }
        if (added.isNotEmpty()) {
            reload()
            val message = if (added.size == 1) "песня добавлена в «${added.single()}»"
            else "песня добавлена в плейлисты (${added.size})"
            status.ok(message)
        }
        if (failures.isNotEmpty()) {
            val (name, code) = failures.first()
            val more = if (failures.size > 1) " и ещё ${failures.size - 1}" else ""
            status.error("не удалось добавить песню в «$name»$more: ${describeIdx(code)}")
        } else if (added.isEmpty()) {
            status.info("песня уже есть в выбранных плейлистах")
        }
        return added
    }

    /** removes the first occurrence of track [id] from playlist [name] (the rest keeps its order). */
    suspend fun removeFromPlaylist(name: String, id: Long): Boolean {
        val pl = state.value.find(name)?.takeIf { !it.isPool } ?: return false
        val ids = pl.tracks.mapNotNull(Track::id).toMutableList()
        if (!ids.remove(id)) return false
        return savePlaylist(name, ids)
    }

    /** the cover of playlist [name] alone (null — clear); its tracks stay as they are. */
    suspend fun setPlaylistCover(name: String, cover: String?): Boolean {
        val code = rt.call { idxSetPlaylistCover(name, cover) }
        val ok = code == IdxStatus.OK
        reload()
        if (ok) status.ok(if (cover == null) "обложка убрана" else "обложка плейлиста изменена")
        else status.error("не удалось изменить обложку: ${describeIdx(code)}")
        return ok
    }

    suspend fun removePlaylist(name: String): Boolean {
        val code = rt.call { idxRemovePlaylist(name) }
        val ok = code == IdxStatus.OK
        reload()
        if (ok) status.ok("плейлист удалён: $name") else status.error("не удалось удалить плейлист: ${describeIdx(code)}")
        return ok
    }

    /**
     * applies metadata edits (as `apply_meta` in the TUI) and re-reads the
     * library. The tags are written into the song file first: when that fails
     * and [canAsk], the rest is still applied and [MetaResult.WRITE_DENIED]
     * comes back silently — ask to write the file ([TrackFiles.writeRequest])
     * and call again with [MetaEdit.tagsOnly].
     */
    suspend fun applyMeta(e: MetaEdit, canAsk: Boolean = false): MetaResult {
        // every field is tried; the first failure is the one reported.
        var tags = IdxStatus.OK
        val code = rt.call {
            val codes = buildList {
                if (e.hasTags) {
                    tags = idxSetTrackMeta(e.id, e.title, e.artists?.toTypedArray(), e.album, e.genres?.toTypedArray())
                    add(tags)
                }
                if (e.clearCover) add(idxSetTrackCover(e.id, null)) else e.coverPath?.let { add(idxSetTrackCover(e.id, it)) }
                if (e.setColor) add(idxSetTrackColor(e.id, e.color?.id))
                e.label?.let { add(idxSetTrackLabel(e.id, it.ifEmpty { null })) }
            }
            codes.firstOrNull { it != IdxStatus.OK } ?: IdxStatus.OK
        }
        if (e.coverPath != null || e.clearCover) CoverLoader.invalidate()
        reload()
        return when {
            tags == IdxStatus.WRITE_FAILED && canAsk -> MetaResult.WRITE_DENIED
            code == IdxStatus.OK -> MetaResult.OK.also { status.ok("метаданные сохранены") }
            tags == IdxStatus.WRITE_FAILED ->
                MetaResult.FAILED.also { status.error("теги не записаны: файл песни недоступен для записи или формат не поддерживается") }
            tags == IdxStatus.INVALID_ARGUMENT -> MetaResult.FAILED.also { status.error("название не может быть пустым") }
            else -> MetaResult.FAILED.also { status.error("часть метаданных не сохранилась: ${describeIdx(code)}") }
        }
    }

    /**
     * songs that are in no playlist (to clean up); [kept] — which of them:
     * not marked "keep" (default), only the marked ones, or all. null — the
     * core failed (reported).
     */
    suspend fun orphans(kept: OrphanView = OrphanView.Unmarked): List<Track>? {
        val filter = when (kept) {
            OrphanView.Unmarked -> OrphanFilter.NOT_IGNORED
            OrphanView.Kept -> OrphanFilter.IGNORED
            OrphanView.All -> OrphanFilter.ALL
        }
        val res = rt.call { idxGetOrphanTracks(filter) }
        if (!res.isOk) status.error("не удалось найти песни вне плейлистов: ${describeIdx(res.status)}")
        return res.takeIf { it.isOk }?.or(emptyList())?.map { it.toTrack() }
    }

    /**
     * marks a song "keep though in no playlist" (the collector stops listing
     * it) or clears the mark; the library copy is patched without a re-read.
     */
    suspend fun setKeepOrphan(track: Track, keep: Boolean): Boolean {
        val id = track.id ?: return false
        val code = rt.call { idxSetTrackIgnoreOrphan(id, keep) }
        if (code != IdxStatus.OK) {
            status.error("не удалось изменить пометку: ${describeIdx(code)}")
            return false
        }
        state.update { lib -> lib.mapTracks { if (it.id == id) it.copy(ignoreOrphan = keep) else it } }
        status.ok(if (keep) "«${track.title}» больше не показывается в сборщике" else "«${track.title}» снова показывается в сборщике")
        return true
    }

    /** saves the per-track volume; the library copy is patched without a re-read. */
    suspend fun setTrackVolume(id: Long, volume: Float): Boolean {
        val ok = rt.call { idxSetTrackVolume(id, volume) } == IdxStatus.OK
        if (ok) state.update { lib -> lib.mapTracks { if (it.id == id) it.copy(volume = volume) else it } }
        return ok
    }

    /**
     * the dates the sortings need, by track id. [updated] — read from the
     * core's db file directly (read-only: the core API has no track dates),
     * the file's time for a song never changed; [onDevice] — the files'
     * modification time. A date that can't be read
     * is left out (the track sorts last).
     */
    suspend fun trackDates(tracks: List<Track>, updated: Boolean, onDevice: Boolean): Map<Long, TrackDates> =
        withContext(Dispatchers.IO) {
            val fromDb = if (updated) readUpdated() else emptyMap()
            tracks.mapNotNull { t ->
                val id = t.id ?: return@mapNotNull null
                val mtime = t.path?.let { File(it).lastModified().takeIf { m -> m > 0 }?.div(1000) }
                // the core dates a song only once it changes (an edit, a sync):
                // one never changed counts from its file.
                val changed = if (updated) fromDb[id] ?: mtime else null
                id to TrackDates(updated = changed, onDevice = if (onDevice) mtime else null)
            }.toMap()
        }

    /** `tracks.updated_at_file` (the song's own changes, synced) by id; empty — the db can't be read. */
    private fun readUpdated(): Map<Long, Long> {
        val file = dbDirs.firstNotNullOfOrNull { dir -> dir.walkTopDown().maxDepth(3).firstOrNull { it.name == DB_FILE } }
            ?: return emptyMap()
        return runCatching {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT id, COALESCE(updated_at_file, updated_at) FROM tracks", null).use { c ->
                    buildMap { while (c.moveToNext()) if (!c.isNull(1)) put(c.getLong(0), c.getLong(1)) }
                }
            }
        }.getOrElse {
            status.warn("не удалось прочитать даты песен из библиотеки")
            emptyMap()
        }
    }

    /** removes every invalid track; the number removed (-1 — error). */
    suspend fun removeInvalid(): Long {
        val res = rt.call { idxRemoveInvalidTracks() }
        val n = if (res.isOk) res.or(0L) else -1L
        reload()
        when {
            n < 0 -> status.error("не удалось удалить невалидные треки: ${describeIdx(res.status)}")
            n == 0L -> status.info("невалидных треков нет")
            else -> status.ok("удалено невалидных треков: $n")
        }
        return n
    }

    private fun Library.mapTracks(f: (Track) -> Track) = Library(
        pool = pool.copy(tracks = pool.tracks.map(f)),
        playlists = playlists.map { p -> p.copy(tracks = p.tracks.map(f)) },
    )

    private companion object {
        /** new files per core transaction. */
        const val BATCH = 200

        /** what the core recognizes as music (`Track::is_music`); others aren't sent. */
        /** the core's db (`storage::schema::DB_FILE_NAME`). */
        const val DB_FILE = "music_db.sqlite"

        val SONG_EXTENSIONS = setOf("mp3", "wav", "flac", "ogg", "oga", "opus", "m4a", "aac", "mid", "midi")
    }
}

/** which songs in no playlist the collector shows. */
enum class OrphanView { Unmarked, Kept, All }

/** outcome of [LibraryRepository.applyMeta]. */
enum class MetaResult {
    OK,
    /** reported already. */
    FAILED,
    /** the song file couldn't be written (another app's file?): the tags are not saved, the rest is. */
    WRITE_DENIED,
}
