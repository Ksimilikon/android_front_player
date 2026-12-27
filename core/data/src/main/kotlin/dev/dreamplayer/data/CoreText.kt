package dev.dreamplayer.data

import dev.dreamplayer.common.tr
import dev.dreamplayer.core.ConStatus
import dev.dreamplayer.core.CoreResult
import dev.dreamplayer.core.EngineStatus
import dev.dreamplayer.core.IdxStatus
import dev.dreamplayer.core.InitStatus
import dev.dreamplayer.core.Native
import dev.dreamplayer.core.PairFailure
import dev.dreamplayer.core.SyncStatus
import dev.dreamplayer.core.WireStatus

/** the value of an OK result, otherwise [default]. */
internal fun <T> CoreResult<T>.or(default: T): T = if (isOk) value ?: default else default

/** a core panic for the user: the core survived it, the call failed. */
internal fun describePanic(): String = tr("core_failure", Native.coreLastPanic() ?: tr("no_data"))

/** human-readable `InitStatus`. */
fun describeInit(code: Int): String = when (code) {
    InitStatus.OK -> tr("done")
    InitStatus.NULL_POINTER -> tr("internal_error_null")
    InitStatus.INVALID_UTF8 -> tr("invalid_folder_path")
    InitStatus.ALREADY_INITIALIZED -> tr("core_already_running")
    InitStatus.DB_FAILED -> tr("could_not_open_database")
    InitStatus.AUDIO_FAILED -> tr("could_not_start_audio_output")
    InitStatus.PANIC -> describePanic()
    else -> tr("code", code)
}

/** human-readable `EngineStatus`. */
fun describeEngine(code: Int): String = when (code) {
    EngineStatus.OK -> tr("done")
    EngineStatus.NOT_INITIALIZED -> tr("core_not_running")
    EngineStatus.NULL_POINTER -> tr("internal_error_null")
    EngineStatus.INVALID_UTF8 -> tr("invalid_text")
    EngineStatus.NO_DATABASE -> tr("database_unavailable")
    EngineStatus.READ_FAILED -> tr("database_read_error")
    EngineStatus.TRACK_NOT_FOUND -> tr("track_not_found")
    EngineStatus.LOAD_FAILED -> tr("unreadable_file")
    EngineStatus.PLAYBACK_FAILED -> tr("unsupported_format")
    EngineStatus.SEEK_FAILED -> tr("seeking_unavailable")
    EngineStatus.DEVICE_FAILED -> tr("output_device_unavailable")
    EngineStatus.CONFIG_WRITE_FAILED -> tr("settings_could_not_be_saved")
    EngineStatus.PANIC -> describePanic()
    else -> tr("code", code)
}

/** human-readable `IdxStatus`. */
fun describeIdx(code: Int): String = when (code) {
    IdxStatus.OK -> tr("done")
    IdxStatus.NOT_INITIALIZED -> tr("core_not_running")
    IdxStatus.NULL_POINTER -> tr("internal_error_null")
    IdxStatus.INVALID_UTF8 -> tr("invalid_text")
    IdxStatus.NO_DATABASE -> tr("database_unavailable")
    IdxStatus.NOT_FOUND -> tr("not_found")
    IdxStatus.READ_FAILED -> tr("database_read_error")
    IdxStatus.WRITE_FAILED -> tr("database_write_error")
    IdxStatus.INDEX_FAILED -> tr("unreadable_folder")
    IdxStatus.INVALID_ARGUMENT -> tr("invalid_argument")
    IdxStatus.PANIC -> describePanic()
    else -> tr("code", code)
}

/** human-readable `ConStatus`. */
fun describeCon(code: Int): String = when (code) {
    ConStatus.OK -> tr("done")
    ConStatus.NOT_INITIALIZED -> tr("core_not_running")
    ConStatus.NULL_POINTER -> tr("internal_error_null")
    ConStatus.INVALID_UTF8 -> tr("invalid_text")
    ConStatus.INVALID_ARGUMENT -> tr("invalid_argument")
    ConStatus.NO_DATABASE -> tr("database_unavailable")
    ConStatus.KEYS_FAILED -> tr("could_not_load_device_keys")
    ConStatus.UNKNOWN_DEVICE -> tr("unknown_connection")
    ConStatus.UNKNOWN_PAIRED_DEVICE -> tr("unknown_paired_device")
    ConStatus.WRONG_STATE -> tr("action_unavailable_in_this_state_is_the")
    ConStatus.BUSY -> tr("device_busy_transferring")
    ConStatus.DB_FAILED -> tr("database_error")
    ConStatus.INVALID_PACKET -> tr("package_is_unencrypted")
    ConStatus.WEAK_KEY -> tr("weak_device_key")
    ConStatus.DECRYPT_FAILED -> tr("decryption_failed")
    ConStatus.TOO_LONG -> tr("data_too_large")
    ConStatus.PANIC -> describePanic()
    else -> tr("code", code)
}

/** human-readable `SyncStatus`. */
fun describeSync(code: Int): String = when (code) {
    SyncStatus.OK -> tr("done")
    SyncStatus.NOT_INITIALIZED -> tr("core_not_running")
    SyncStatus.NULL_POINTER -> tr("internal_error_null")
    SyncStatus.INVALID_ARGUMENT -> tr("internal_error_paths_and_files_do_not")
    SyncStatus.NO_DATABASE -> tr("database_unavailable")
    SyncStatus.KEYS_FAILED -> tr("could_not_load_device_keys")
    SyncStatus.UNKNOWN_DEVICE -> tr("unknown_connection")
    SyncStatus.WRONG_STATE -> tr("action_unavailable_in_this_state")
    SyncStatus.INVALID_UTF8 -> tr("invalid_path")
    SyncStatus.NOT_FOUND -> tr("some_playlists_or_tracks_are_missing_from")
    SyncStatus.DB_FAILED -> tr("database_error")
    SyncStatus.IO_FAILED -> tr("write_failed_connection_or_file")
    SyncStatus.PANIC -> describePanic()
    else -> tr("code", code)
}

/** human-readable protocol status (`Ack` / `Abort` of the sync protocol). */
fun describeWire(code: Int): String = when (code) {
    WireStatus.OK -> tr("done")
    WireStatus.INVALID_PACKET -> tr("corrupt_packet")
    WireStatus.UNEXPECTED -> tr("unexpected_packet")
    WireStatus.DECRYPT_FAILED -> tr("decryption_failed_are_the_devices_paired")
    WireStatus.PAIR_FAILED -> tr("pairing_failed_has_the_device_key_changed")
    WireStatus.REJECTED -> tr("rejected")
    WireStatus.WRITE_FAILED -> tr("could_not_save_data")
    WireStatus.BUSY -> tr("device_busy")
    WireStatus.CANCELLED -> tr("canceled")
    WireStatus.INTERNAL -> tr("internal_error")
    WireStatus.MODE_MISMATCH ->
        tr("mode_mismatch_choose_sync_on_both_devices")
    WireStatus.VERSION_MISMATCH -> tr("different_app_versions_update_both_devices")
    else -> tr("code", code)
}

/** why pairing failed (`PairFailure`). */
fun describePairFailure(code: Int): String = when (code) {
    PairFailure.NONE -> "—"
    PairFailure.REJECTED -> tr("rejected")
    PairFailure.TIMEOUT -> tr("no_response")
    PairFailure.ERROR -> tr("connection_error")
    PairFailure.KEY_MISMATCH -> tr("key_differs_from_saved_key")
    PairFailure.ALREADY_PAIRED -> tr("already_paired_through_another_connection")
    else -> tr("code", code)
}
