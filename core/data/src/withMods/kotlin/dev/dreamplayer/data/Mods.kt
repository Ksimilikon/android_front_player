package dev.dreamplayer.data

import android.content.Context
import android.util.Log
import android.system.Os
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import dev.dreamplayer.common.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File

internal object ModNative {
    external fun register(): Int
    external fun snapshot(): String
    external fun command(id: String, tab: Int, row: Int, target: Int, value: String): Int
}

class Mods internal constructor(private val context: Context, private val rt: CoreRuntime) {
    private val prefs = context.getSharedPreferences("mods", Context.MODE_PRIVATE)
    val error = MutableStateFlow<String?>(null)

    internal suspend fun init() = withContext(rt.dispatcher) {
        runCatching {
            check(ModNative.register() == 0) { tr("yt_dlp_registration_failed") }
            if (prefs.getBoolean("ytdlp", false)) change("ytdlp", -1, 0, 1)
        }.onFailure(::reportFailure)
        Unit
    }

    suspend fun snapshot() = withContext(rt.dispatcher) { ModNative.snapshot() }

    suspend fun change(id: String, tab: Int, row: Int, target: Int, value: String = "") = withContext(rt.dispatcher) {
        runCatching {
            if (id == "ytdlp" && tab < 0 && target == 1) prepareDownloader()
            val code = ModNative.command(id, tab, row, target, value)
            check(code == 0) { tr("mod_error", id, code) }
            if (tab < 0) prefs.edit().putBoolean(id, target == 1).apply()
        }.onFailure(::reportFailure).onSuccess { error.value = null }
        Unit
    }

    private fun reportFailure(failure: Throwable) {
        Log.e("DreamPlayer", tr("mod_subsystem_error"), failure)
        error.value = generateSequence(failure) { it.cause }.last().let {
            it.message ?: it.javaClass.simpleName
        }
    }

    private fun prepareDownloader() {
        YoutubeDL.init(context)
        FFmpeg.getInstance().init(context)
        val bin = File(context.filesDir, "mod-bin").apply { mkdirs() }
        for (name in listOf("yt-dlp", "ffmpeg")) {
            val link = File(bin, name)
            val launcher = File(context.applicationInfo.nativeLibraryDir, "libytdlp_launcher.so")
            if (runCatching { Os.readlink(link.path) }.getOrNull() != launcher.path) {
                val replacement = File(bin, "$name.new")
                replacement.delete()
                Os.symlink(launcher.path, replacement.path)
                Os.rename(replacement.path, link.path)
            }
        }
        val path = Os.getenv("PATH").orEmpty().split(':')
        if (bin.path !in path) Os.setenv("PATH", (listOf(bin.path) + path).joinToString(":"), true)
        Os.setenv("DREAM_YTDLP_HOME", File(context.noBackupFilesDir, YoutubeDL.baseName).path, true)
        Os.setenv("TMPDIR", context.cacheDir.path, true)
    }
}
