package dev.dreamplayer.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import dev.dreamplayer.common.Translations
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Keep the system choice separate so a later change of device language is respected. */
class Languages internal constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "languages")
    private val assets = context.assets.list("languages").orEmpty().toList()
    private val english = read("English.json")
    private var activeFile: String? = null
    private val systemFile: String
        get() = if (context.resources.configuration.locales[0].language == "ru") "Русский.json" else "English.json"

    private val available = MutableStateFlow(assets + directory.list().orEmpty().filter { it.endsWith(".json") }.sorted())
    val files = available.asStateFlow()
    private val choice = MutableStateFlow(prefs.getString("language", null)?.takeIf { it in files.value })
    val selected = choice.asStateFlow()

    init {
        select(selected.value)
    }

    fun systemChanged() {
        if (selected.value == null) select(null)
    }

    @Synchronized
    fun select(file: String?) {
        require(file == null || file in files.value)
        val active = file ?: systemFile
        if (active != activeFile) {
            val messages = if (active == "English.json") english else runCatching { read(active) }.getOrElse { english }
            applyLanguage(file, messages)
        } else {
            saveChoice(file)
        }
    }

    private fun applyLanguage(file: String?, messages: Map<String, String>) {
        Translations.install(english + messages)
        activeFile = file ?: systemFile
        saveChoice(file)
    }

    private fun saveChoice(file: String?) {
        choice.value = file
        prefs.edit().putString("language", file).apply()
    }

    private fun read(file: String): Map<String, String> {
        val stream = if (file in assets) context.assets.open("languages/$file")
            else AtomicFile(File(directory, file)).openRead()
        return stream.bufferedReader().use { parse(it.readText()) }
    }

    private fun parse(text: String): Map<String, String> {
        val json = JSONObject(text.removePrefix("\uFEFF"))
        return json.keys().asSequence().associateWith { key ->
            (json.get(key) as String).also { require(it.isNotBlank()) }
        }
    }

    /** Validate before replacing a previous translation of the same name. */
    @Synchronized
    fun importFile(uri: Uri) {
        val resolver = context.contentResolver
        val file = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: error("Missing filename")
        require(file.endsWith(".json", ignoreCase = true) && file.dropLast(5).isNotBlank())
        require(file == File(file).name && file.length <= 120 && file !in assets)
        val name = file.dropLast(5) + ".json"
        require(name !in assets)
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { stream ->
            val buffer = ByteArray(MAX_FILE_SIZE + 1)
            var size = 0
            while (size < buffer.size) {
                val count = stream.read(buffer, size, buffer.size - size)
                if (count <= 0) break
                size += count
            }
            require(size < buffer.size)
            buffer.copyOf(size)
        }
        val messages = parse(bytes.decodeToString(throwOnInvalidSequence = true)).filterKeys { it in english }
        require(messages.isNotEmpty())
        for ((key, value) in messages) {
            require(placeholders(value) == placeholders(english.getValue(key)))
        }
        directory.mkdirs()
        val target = AtomicFile(File(directory, name))
        val out = target.startWrite()
        try {
            out.write(bytes)
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
        available.value = (files.value + name).distinct()
        applyLanguage(name, messages)
    }

    private companion object {
        const val MAX_FILE_SIZE = 512 * 1024
    }

    private fun placeholders(text: String) = Translations.slot.findAll(text).map { it.value }.toSet()
}
