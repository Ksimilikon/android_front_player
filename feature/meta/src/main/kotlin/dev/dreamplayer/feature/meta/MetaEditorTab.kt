package dev.dreamplayer.feature.meta

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dreamplayer.common.formatDuration
import dev.dreamplayer.common.tr
import dev.dreamplayer.data.DreamCore
import dev.dreamplayer.data.MetaResult
import dev.dreamplayer.model.MetaEdit
import dev.dreamplayer.ui.CoverImage
import dev.dreamplayer.ui.form.FormSwitch
import dev.dreamplayer.ui.form.FormTextField
import dev.dreamplayer.ui.form.InfoLine
import dev.dreamplayer.ui.form.SectionTitle
import dev.dreamplayer.ui.nav.Navigator
import dev.dreamplayer.ui.theme.Dream
import dev.dreamplayer.ui.theme.display
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** editing the metadata of one song (MOD_SONG of the TUI). */
@Composable
fun MetaEditorTab(core: DreamCore, nav: Navigator, state: MetaEditorState) {
    val t = state.track
    val scope = rememberCoroutineScope()
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = core.covers.importCover(uri)
                if (path != null) state.pickCover(path) else core.status.error(tr("could_not_copy_cover"))
            }
        }
    }
    // what waits for the system to allow writing the song file: tags not
    // written yet (null — none) and / or the picture to embed.
    var pending by remember { mutableStateOf<Pair<MetaEdit?, String?>?>(null) }
    val writeConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val (tags, picture) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (res.resultCode == Activity.RESULT_OK) {
            core.launch {
                val ok = tags == null || core.library.applyMeta(tags.tagsOnly()) == MetaResult.OK
                if (ok && picture != null) core.files.embedCover(t, picture, asked = true)
            }
        } else {
            core.status.info(if (tags != null) tr("could_not_write_tags_file_access_denied") else tr("could_not_embed_cover_file_access_denied"))
        }
        nav.closeCurrent()
    }

    val save: () -> Unit = save@{
        if (t.id == null) {
            core.status.warn(tr("track_is_outside_the_library"))
            return@save
        }
        val picture = state.cover?.takeIf { state.embedCover }
        val edit = state.toEdit()
        core.launch {
            // the tags and the embedded picture go into the same file: one consent covers both.
            val wait: Pair<MetaEdit?, String?>
            val consent = when (core.library.applyMeta(edit, canAsk = true)) {
                MetaResult.FAILED -> return@launch
                MetaResult.WRITE_DENIED -> {
                    wait = edit to picture
                    core.files.writeRequest(t) ?: run {
                        // nothing to ask: the retry reports the failure.
                        core.library.applyMeta(edit.tagsOnly())
                        return@launch
                    }
                }
                MetaResult.OK -> {
                    wait = null to picture
                    picture?.let { core.files.embedCover(t, it) }
                }
            }
            withContext(Dispatchers.Main) {
                if (consent != null) {
                    pending = wait
                    writeConsent.launch(IntentSenderRequest.Builder(consent).build())
                } else {
                    nav.closeCurrent()
                }
            }
        }
    }
    // the close gesture asked to save.
    LaunchedEffect(state.saveRequests) {
        if (state.saveRequests > 0) {
            state.saveRequests = 0
            save()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                // without the separate file: what is embedded in the audio file.
                CoverImage(state.cover, t.path, Modifier.size(96.dp), shape = RoundedCornerShape(12.dp))
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = {
                        pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text(tr("choose_cover")) }
                    if (state.cover != null) {
                        OutlinedButton(onClick = state::dropCover) { Text(tr("remove_cover")) }
                    }
                    when {
                        state.newCover != null ->
                            Text(tr("new_cover_will_be_saved"), style = MaterialTheme.typography.bodySmall, color = Dream.colors.playing)
                        state.removeCover && t.coverArt != null ->
                            Text(tr("cover_will_be_removed_embedded_cover_will"), style = MaterialTheme.typography.bodySmall, color = Dream.colors.playing)
                    }
                }
            }
            FormSwitch(
                tr("embed_cover_in_file"),
                state.embedCover,
                { state.embedCover = it },
                description = if (state.cover != null) tr("write_a_png_or_jpeg_to_the") else tr("choose_a_cover_first"),
                enabled = state.cover != null,
            )

            SectionTitle(tr("tags"))
            FormTextField(tr("title"), state.title, { state.title = it }, supporting = tr("leave_empty_to_keep"))
            FormTextField(tr("artists"), state.artists, { state.artists = it }, supporting = tr("comma_separated_leave_empty_to_keep"))
            FormTextField(tr("album"), state.album, { state.album = it }, supporting = tr("leave_empty_to_clear"))
            FormTextField(tr("genres"), state.genres, { state.genres = it }, supporting = tr("comma_separated"))

            SectionTitle(tr("labels"))
            FormTextField(tr("label"), state.label, { state.label = it })
            ColorPicker(state)

            SectionTitle(tr("read_only"))
            InfoLine(tr("path"), t.path ?: "—")
            InfoLine(tr("bitrate"), tr("kbps", t.bitrate))
            InfoLine(tr("sample_rate"), tr("hz", t.sampleRate))
            InfoLine(tr("duration"), formatDuration(t.durationS))
            InfoLine(tr("play_count"), t.listenCount.toString())
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = nav::closeCurrent, modifier = Modifier.weight(1f)) { Text(tr("cancel")) }
            Button(
                onClick = save,
                modifier = Modifier.weight(1f),
            ) { Text(tr("save")) }
        }
    }
}

/** the color mark: none or one of the colors the core knows. */
@Composable
private fun ColorPicker(state: MetaEditorState) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (c in MetaEditorState.COLORS) {
            val selected = state.color == c
            Box(
                Modifier
                    .size(36.dp)
                    .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else Dream.colors.muted, CircleShape)
                    .padding(5.dp)
                    .background(c?.display() ?: MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
                    .clickable { state.color = c },
                contentAlignment = Alignment.Center,
            ) {
                if (c == null) Icon(Icons.Filled.Block, contentDescription = tr("no_color"), tint = Dream.colors.muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}
