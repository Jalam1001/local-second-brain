package io.github.jalam1001.lsb.app

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.indexing.SpokenWords
import io.github.jalam1001.lsb.model.FileRecord
import kotlinx.coroutines.delay

/**
 * Play from the minute (v0.5.0, drawing 12 of Dec 30): a small player in the app that starts a recording where the
 * spoken words were found, since the phone's usual player starts at 0:00. The passage being said shows under it as it
 * plays. A video plays its sound here; Open in the results shows the picture in the usual player. Close stops it.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SpokenPlayer(app: LsbApp, file: FileRecord, startSeconds: Double, onClose: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pos by remember { mutableIntStateOf((startSeconds * 1000).toInt()) }
    var length by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val passages = remember(file.id) {
        runCatching { app.brain.store.chunksOf(file.id).mapNotNull { c -> SpokenWords.seconds(c.locator)?.let { it to c.text } }.sortedBy { it.first } }.getOrDefault(emptyList())
    }
    DisposableEffect(file.location) {
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.location)
            mp.setOnPreparedListener { p ->
                length = p.duration.coerceAtLeast(0)
                p.seekTo((startSeconds * 1000).toLong(), MediaPlayer.SEEK_CLOSEST)
                p.start()
                player = p
            }
            mp.setOnCompletionListener { paused = true }
            mp.setOnErrorListener { _, what, extra -> error = "This recording could not be played ($what, $extra)."; true }
            mp.prepareAsync()
        } catch (e: Exception) { error = "This recording could not be played: ${e.message}" }
        onDispose { runCatching { mp.stop() }; mp.release(); player = null }
    }
    LaunchedEffect(player) {
        while (player != null) {
            player?.let { p -> runCatching { if (dragging == null) pos = p.currentPosition } }
            delay(250)
        }
    }
    val now = pos / 1000.0
    val current = passages.lastOrNull { it.first <= now + 0.25 } ?: passages.firstOrNull()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).testTag("spoken_player")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_note), null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    Text(file.location.substringBeforeLast('/').substringAfterLast("/0/"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("spoken_player_close")) { Icon(Icons.Filled.Close, contentDescription = "Close") }
            }
            Spacer(Modifier.height(8.dp))
            val total = maxOf(length, pos, 1)
            Slider(value = dragging ?: (pos.toFloat() / total), onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { f -> val ms = (f * total).toLong(); player?.seekTo(ms, MediaPlayer.SEEK_CLOSEST); pos = ms.toInt() }; dragging = null },
                modifier = Modifier.testTag("spoken_player_position"))
            Row(Modifier.fillMaxWidth()) {
                Text(SpokenWords.clock(pos / 1000.0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("spoken_player_time"))
                Spacer(Modifier.weight(1f))
                Text(if (length > 0) SpokenWords.clock(length / 1000.0) else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FilledIconButton(onClick = {
                    player?.let { p -> if (p.isPlaying) { p.pause(); paused = true } else { p.start(); paused = false } }
                }, enabled = player != null, modifier = Modifier.size(64.dp).testTag("spoken_player_toggle")) {
                    Icon(painterResource(if (paused || player == null) R.drawable.ic_play else R.drawable.ic_pause), contentDescription = if (paused) "Play" else "Pause", modifier = Modifier.size(32.dp))
                }
            }
            current?.let { (at, text) ->
                Spacer(Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("Said at ${SpokenWords.clock(at)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.testTag("spoken_player_words"))
                    }
                }
            }
            error?.let { Spacer(Modifier.height(8.dp)); Notice(it, error = true) }
            Spacer(Modifier.height(8.dp))
            Text("The words being said are shown as they play. Close stops it. Open in the results uses your usual player, which starts at 0:00.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
