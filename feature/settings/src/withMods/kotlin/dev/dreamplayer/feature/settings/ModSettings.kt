package dev.dreamplayer.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.ui.form.FormDropdown
import dev.dreamplayer.ui.form.FormSwitch
import dev.dreamplayer.ui.form.FormTextField
import dev.dreamplayer.ui.nav.Navigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray

@Composable
private fun modList(core: DreamCore): JSONArray {
    var snapshot by remember { mutableStateOf("[]") }
    var readError by remember { mutableStateOf<String?>(null) }
    val error by core.mods.error.collectAsState()
    LaunchedEffect(core) {
        while (true) {
            try {
                snapshot = core.mods.snapshot()
                readError = null
            } catch (e: IllegalStateException) {
                readError = e.message
            }
            delay(500)
        }
    }
    (error ?: readError)?.let { ModError(it) }
    return remember(snapshot) { JSONArray(snapshot) }
}

@Composable
internal fun ModMenu(core: DreamCore, nav: Navigator, onDone: () -> Unit) {
    Action(tr("mods"), tr("manage_built_in_mods"), Icons.Filled.Extension) { nav.openMods(); onDone() }
    val mods = modList(core)
    for (m in 0 until mods.length()) {
        val mod = mods.getJSONObject(m)
        val tabs = mod.getJSONArray("tabs")
        for (index in 0 until tabs.length()) {
            val title = tabs.getJSONObject(index).getString("title")
            Action(title, mod.getString("name"), Icons.Filled.Extension) {
                nav.openModTab(mod.getString("id"), index, title)
                onDone()
            }
        }
    }
}

@Composable
fun ModManagerTab(core: DreamCore) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        val mods = modList(core)
        for (m in 0 until mods.length()) {
            val mod = mods.getJSONObject(m)
            val state = mod.getInt("state")
            FormSwitch(mod.getString("name") + " " + mod.getString("version"), state != 0, { enabled ->
                core.launch { core.mods.change(mod.getString("id"), -1, 0, if (enabled) 1 else 0) }
            }, description = mod.getString("description"))
            val failure = mod.getString("error").ifBlank { if (state == 2) tr("mod_failure") else "" }
            if (failure.isNotEmpty()) ModError(failure)
        }
    }
}

@Composable
fun ModTab(core: DreamCore, id: String, t: Int) {
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val mods = modList(core)
        val mod = (0 until mods.length()).map(mods::getJSONObject).find { it.getString("id") == id }
        val rows = mod?.getJSONArray("tabs")?.optJSONObject(t)?.getJSONArray("rows")
        if (rows == null) {
            if (mod != null) ModError(tr("tab_unavailable_check_the_mod_status_under"))
            return@Column
        }
        for (i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            val title = if (row.isNull(1)) "" else row.getString(1)
            val act: (Int, String) -> Unit = { target, value ->
                scope.launch { core.mods.change(id, t, i, target, value) }
            }
            when (row.getString(0)) {
                "text" -> if (title.isNotBlank()) {
                    Text(
                        title,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                "button" -> Button(
                    onClick = { act(0, "") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) { Text(title) }
                "toggle" -> FormSwitch(title, row.getBoolean(2), { act(if (it) 1 else 0, "") })
                "input" -> {
                    var text by remember(id, t, i) { mutableStateOf(row.getString(2)) }
                    FormTextField(title, text, { input ->
                        if ('\u0000' !in input && input.toByteArray().size < row.getInt(3)) {
                            text = input
                            act(0, input)
                        }
                    })
                }
                "select" -> {
                    val items = row.getJSONArray(2)
                    FormDropdown(
                        label = title,
                        options = (0 until items.length()).toList(),
                        selected = row.optInt(3, -1),
                        text = { items.optString(it, "") },
                        onSelect = { act(it, "") },
                        enabled = items.length() > 0,
                    )
                }
                "labels" -> ModItems(row.getJSONArray(2))
                "list" -> ModItems(row.getJSONArray(2)) { act(it, "") }
            }
        }
    }
}

@Composable
private fun ModItems(items: JSONArray, onSelect: ((Int) -> Unit)? = null) {
    if (items.length() == 0) return
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column {
            for (index in 0 until items.length()) {
                if (index > 0) HorizontalDivider()
                ListItem(
                    headlineContent = { Text(items.getString(index)) },
                    modifier = if (onSelect != null) Modifier.clickable { onSelect(index) } else Modifier,
                    trailingContent = if (onSelect != null) {
                        { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
                    } else null,
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
        }
    }
}

@Composable
private fun ModError(message: String) {
    Text(
        message,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}
