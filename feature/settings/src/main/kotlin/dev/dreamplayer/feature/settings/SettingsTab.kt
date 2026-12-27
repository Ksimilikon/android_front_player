package dev.dreamplayer.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.AppSettings
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.ui.ConfirmDialog
import dev.dreamplayer.ui.buzz
import dev.dreamplayer.ui.canSetVibrationStrength
import dev.dreamplayer.ui.form.FormDropdown
import dev.dreamplayer.ui.form.FormSwitch
import dev.dreamplayer.ui.list.ListRow
import dev.dreamplayer.ui.theme.Dream
import kotlin.math.roundToInt

/** the SETTINGS tab: interface flags and the heavy library maintenance. */
@Composable
fun SettingsTab(core: DreamCore) {
    val settings = core.settings
    val autoClose by settings.autoClosePlaylist.collectAsStateWithLifecycle()
    val appendTracks by settings.appendPlaylistTracks.collectAsStateWithLifecycle()
    val barGestures by settings.barGestures.collectAsStateWithLifecycle()
    val pullDp by settings.pullDistanceDp.collectAsStateWithLifecycle()
    val haptics by settings.pullHaptics.collectAsStateWithLifecycle()
    val hapticMs by settings.pullHapticMs.collectAsStateWithLifecycle()
    val hapticStrength by settings.pullHapticStrength.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val canStrength = remember(context) { canSetVibrationStrength(context) }
    val retagging by core.library.retagging.collectAsStateWithLifecycle()
    var cleaning by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        SettingsSection(tr("language")) { LanguageSettings(core) }
        SettingsSection(tr("tabs")) {
            FormSwitch(
                tr("close_playlist_tab"),
                autoClose,
                settings::setAutoClosePlaylist,
                description = tr("when_switching_to_another_tab"),
            )

            val pullClose by settings.pullClosePlaying.flow.collectAsStateWithLifecycle()
            val confirm by settings.confirmClosePlaying.flow.collectAsStateWithLifecycle()
            val follow by settings.followPlaying.flow.collectAsStateWithLifecycle()
            FormSwitch(tr("swipe_down_to_close_the_current_playlist"), pullClose, settings.pullClosePlaying::set)
            FormSwitch(tr("confirm_closing_the_current_playlist"), confirm, settings.confirmClosePlaying::set, enabled = pullClose)
            FormSwitch(
                tr("follow_the_current_song"),
                follow,
                settings.followPlaying::set,
                description = tr("when_you_open_details_for_the_playing"),
            )
        }
        SettingsSection(tr("playback")) {
            val loop by settings.loopPlaylist.flow.collectAsStateWithLifecycle()
            FormSwitch(tr("loop_playlist"), loop, settings.loopPlaylist::set)
        }
        SettingsSection(tr("bottom_bar")) {
            val repeat by settings.showRepeat.flow.collectAsStateWithLifecycle()
            val shuffle by settings.showShuffle.flow.collectAsStateWithLifecycle()
            FormSwitch(tr("show_repeat_track_button"), repeat, settings.showRepeat::set)
            FormSwitch(tr("show_shuffle_button"), shuffle, settings.showShuffle::set)
            Hint(
                if (barGestures) tr("swipe_left_for_next_right_for_previous")
                else tr("previous_pause_and_next_buttons_on_the"),
            )
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !barGestures, onClick = { settings.setBarGestures(false) }, label = { Text(tr("buttons")) })
                FilterChip(selected = barGestures, onClick = { settings.setBarGestures(true) }, label = { Text(tr("gestures")) })
            }
        }
        SettingsSection(tr("external_devices")) {
            val ignoreButtons by settings.ignoreMediaButtons.collectAsStateWithLifecycle()
            FormSwitch(
                tr("ignore_external_buttons"),
                ignoreButtons,
                settings::setIgnoreMediaButtons,
                description = tr("ignore_playback_controls_on_headphones_and_bluetooth"),
            )
        }
        SettingsSection(tr("pull_down_gesture")) {
            Hint(
                tr("scroll_to_the_top_of_a_tab"),
            )
            SettingSlider(
                tr("pull_distance"),
                pullDp,
                AppSettings.PULL_DP_RANGE,
                "dp",
                tr("shorter_distances_trigger_sooner"),
                settings::setPullDistanceDp,
            )
            FormSwitch(
                tr("vibrate_on_pull"),
                haptics,
                settings::setPullHaptics,
                description = tr("vibrate_briefly_when_the_pull_indicator_changes"),
            )
            if (haptics) {
                SettingSlider(
                    tr("vibration_duration"),
                    hapticMs,
                    AppSettings.VIBRATION_MS_RANGE,
                    tr("milliseconds"),
                    tr("longer_vibrations_are_easier_to_feel"),
                    { settings.setPullHapticMs(it); buzz(context, it, hapticStrength / 100f) },
                )
                SettingSlider(
                    tr("vibration_strength"),
                    hapticStrength,
                    AppSettings.VIBRATION_STRENGTH_RANGE,
                    "%",
                    if (canStrength) tr("stronger_vibrations_are_easier_to_feel") else tr("this_phone_only_supports_changing_vibration_duration"),
                    { settings.setPullHapticStrength(it); buzz(context, hapticMs, it / 100f) },
                    enabled = canStrength,
                )
                OutlinedButton(
                    onClick = { buzz(context, hapticMs, hapticStrength / 100f) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) { Text(tr("test_vibration")) }
            }
        }
        SettingsSection(tr("file_access")) {
            FileAccess(core)
        }
        SettingsSection(tr("library_section")) {
            FormSwitch(
                tr("append_songs_to_playlists"),
                appendTracks,
                settings::setAppendPlaylistTracks,
                description = tr("by_default_new_songs_go_to_the"),
            )
            ListRow(
                title = tr("rescan_tags"),
                subtitle = if (retagging) tr("in_progress_you_can_keep_using_the") else tr("scan_all_music_files_this_may_take"),
                leading = { Icon(Icons.Filled.Refresh, contentDescription = null, tint = Dream.colors.playing) },
                trailing = if (retagging) {
                    { CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp)) }
                } else {
                    null
                },
                onClick = { if (!retagging) core.launch { core.library.rescanTags() } },
            )
            ListRow(
                title = tr("remove_missing_tracks"),
                subtitle = tr("tracks_whose_files_are_missing"),
                leading = { Icon(Icons.Filled.CleaningServices, contentDescription = null, tint = Dream.colors.error) },
                onClick = { cleaning = true },
            )
        }
    }

    if (cleaning) {
        ConfirmDialog(
            title = tr("confirm_remove_missing"),
            text = tr("tracks_with_unavailable_files_will_be_removed"),
            confirmLabel = tr("delete"),
            onConfirm = { core.launch { core.library.removeInvalid() } },
            onDismiss = { cleaning = false },
        )
    }
}

/** a whole-number setting on a slider; saved (and [onChange] called) when the finger is lifted. */
@Composable
private fun SettingSlider(
    label: String,
    value: Int,
    range: IntRange,
    unit: String,
    hint: String,
    onChange: (Int) -> Unit,
    enabled: Boolean = true,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = drag ?: value.toFloat()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) Color.Unspecified else Dream.colors.muted,
                modifier = Modifier.weight(1f),
            )
            Text("${v.roundToInt()} $unit", style = MaterialTheme.typography.labelLarge, color = if (enabled) Dream.colors.playing else Dream.colors.muted)
        }
        Slider(
            value = v,
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { onChange(it.roundToInt()) }
                drag = null
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            enabled = enabled,
        )
        Text(hint, style = MaterialTheme.typography.bodySmall, color = Dream.colors.muted)
    }
}

/**
 * "all files access": without it Android lets the player change only the
 * files it created itself (Music/DreamPlayer); other files — each through a
 * system dialog, and a just downloaded one sometimes not at all.
 */
@Composable
private fun FileAccess(core: DreamCore) {
    val context = LocalContext.current
    val intent = remember { core.files.fullAccessIntent() } ?: return
    var granted by remember { mutableStateOf(core.files.hasFullAccess) }
    // back from the system screen: re-read.
    LifecycleResumeEffect(Unit) {
        granted = core.files.hasFullAccess
        onPauseOrDispose { }
    }
    Hint(
        tr("android_lets_the_player_edit_files_it"),
    )
    ListRow(
        title = tr("full_file_access"),
        subtitle = if (granted) tr("enabled") else tr("disabled_tap_to_open_android_settings"),
        leading = {
            Icon(
                if (granted) Icons.Filled.LockOpen else Icons.Filled.Lock,
                contentDescription = null,
                tint = if (granted) Dream.colors.playing else Dream.colors.muted,
            )
        },
        onClick = { runCatching { context.startActivity(intent) } },
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Dream.colors.muted,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { expanded = !expanded }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title.uppercase(),
            modifier = Modifier.weight(1f).padding(end = 16.dp),
            style = MaterialTheme.typography.titleSmall,
            color = Dream.colors.playing,
        )
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
    if (expanded) content()
}

@Composable
private fun LanguageSettings(core: DreamCore) {
    val languages = core.languages
    val files by languages.files.collectAsStateWithLifecycle()
    val selected by languages.selected.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) core.launch {
            try {
                languages.importFile(uri)
            } catch (e: Exception) {
                core.status.error(tr("invalid_language"))
            }
        }
    }
    FormDropdown(
        label = tr("language"),
        options = listOf(null) + files,
        selected = selected,
        text = { it?.removeSuffix(".json") ?: tr("system_language") },
        onSelect = languages::select,
    )
    OutlinedButton(
        onClick = { picker.launch(arrayOf("*/*")) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) { Text(tr("load_language")) }
}
