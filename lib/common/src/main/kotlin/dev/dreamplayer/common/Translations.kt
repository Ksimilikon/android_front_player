package dev.dreamplayer.common

import androidx.compose.runtime.mutableStateOf

/** Shared by Compose and background services. A language change invalidates readers. */
object Translations {
    internal val messages = mutableStateOf<Map<String, String>>(emptyMap())

    fun install(messages: Map<String, String>) {
        this.messages.value = messages
    }

    val slot = Regex("""\{([0-9]+)\}""")
}

fun tr(key: String, vararg args: Any?): String {
    val text = Translations.messages.value[key] ?: key
    if (args.isEmpty()) return text
    return Translations.slot.replace(text) { match ->
        args[match.groupValues[1].toInt()].toString()
    }
}
