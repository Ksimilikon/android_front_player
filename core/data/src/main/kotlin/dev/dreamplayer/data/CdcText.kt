package dev.dreamplayer.data

import dev.dreamplayer.common.tr
import dev.dreamplayer.core.CdcStatus

/** human-readable `CdcStatus` (as `cdc::describe` in the TUI). */
fun describeCdc(code: Int): String = when (code) {
    CdcStatus.OK -> tr("done")
    CdcStatus.BAD_START_WORD -> tr("invalid_dream_player_package")
    CdcStatus.UNSUPPORTED_VERSION -> tr("unsupported_package_version")
    CdcStatus.UNEXPECTED_EOF -> tr("truncated_package")
    CdcStatus.TRAILING_BYTES -> tr("trailing_package_data")
    CdcStatus.INVALID_UTF8 -> tr("invalid_text_in_package")
    CdcStatus.TOO_MANY_ROWS -> tr("too_many_entries")
    CdcStatus.NAME_TOO_LONG -> tr("name_too_long")
    CdcStatus.DATA_TOO_LONG -> tr("file_too_large")
    CdcStatus.DUPLICATE_SECTION -> tr("duplicate_package_section")
    CdcStatus.COUNT_MISMATCH -> tr("entry_count_mismatch")
    CdcStatus.OUTDATED -> tr("package_older_than_local_playlists")
    CdcStatus.NULL_POINTER -> tr("internal_error_null")
    CdcStatus.NO_DATABASE -> tr("database_unavailable")
    CdcStatus.TRACK_NOT_FOUND -> tr("track_not_found")
    CdcStatus.INVALID_HASH -> tr("invalid_track_hash")
    CdcStatus.READ_FAILED -> tr("read_error")
    CdcStatus.PLAYLIST_NOT_FOUND -> tr("playlist_not_found")
    CdcStatus.WRITE_FAILED -> tr("write_error")
    CdcStatus.INVALID_ARGUMENT -> tr("invalid_argument")
    CdcStatus.NOT_INITIALIZED -> tr("core_not_running")
    CdcStatus.PANIC -> describePanic()
    else -> tr("code", code)
}
