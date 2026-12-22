package io.github.jalam1001.lsb.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.translate.Translator
import io.github.jalam1001.lsb.voice.VoiceCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Sample sentences for trying a voice, one per language. */
internal val voiceSamples = mapOf(
    "en" to "Here is what I found in your files, and where each one is kept.",
    "es" to "Esto es lo que encontré en tus archivos y dónde está cada uno.",
    "zh" to "这是我在你的文件里找到的内容，以及每个文件的位置。",
    "hi" to "आपकी फ़ाइलों में मुझे यह मिला, और हर फ़ाइल कहाँ रखी है।",
    "ar" to "هذا ما وجدته في ملفاتك ومكان كل ملف.",
    "fr" to "Voici ce que j'ai trouvé dans vos fichiers, et où chacun se trouve.",
    "pt" to "Aqui está o que encontrei nos seus arquivos e onde cada um está.",
    "ru" to "Вот что я нашёл в ваших файлах и где лежит каждый из них.",
    "ja" to "ファイルの中で見つけたものと、それぞれの保存場所です。",
    "de" to "Das habe ich in deinen Dateien gefunden, und dort liegt jede davon.",
    "ko" to "파일에서 찾은 내용과 각 파일이 있는 곳입니다.",
)

internal fun languageNames(codes: List<String>) = codes.joinToString(", ") { Translator.byCode(it)?.english ?: it }

/**
 * Setup, Voice: one drop-down lists the voices and the listening model with where each stands; the one picked shows
 * below with its Download, Use, Try and Remove buttons (the tester's words: "you pick, and then you go download",
 * and "remove option too").
 */
@Composable
internal fun VoiceSection(app: LsbApp, tick: Int) {
    val scope = rememberCoroutineScope()
    val st = remember(tick) { app.voice.state }
    val installed = remember(tick) { app.voice.installed().map { it.id }.toSet() }
    var selected by remember { mutableStateOf(app.voice.selectedId) }
    LaunchedEffect(tick) { selected = app.voice.selectedId }
    var expanded by remember { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf(app.voice.selectedId) }
    var trying by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val entries = VoiceCatalog.voices.map { it.id } + VoiceCatalog.ANDROID + VoiceCatalog.listener.id
    fun has(id: String) = id == VoiceCatalog.ANDROID || id in installed
    fun standing(id: String) = when {
        id == VoiceCatalog.listener.id && has(id) -> "Ready to listen"
        has(id) && id == selected -> "In use"
        has(id) -> "Available"
        st.running && st.model == id -> "Downloading"
        else -> "Download, ${VoiceCatalog.byId(id)!!.bytes / 1_000_000} MB"
    }
    Text("Answers can be read aloud, and the microphone in Chat writes down what you say. Everything runs on this phone. " +
        "If the chosen voice cannot speak a language or fails, Android's voice reads instead.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedCard(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().testTag("voice_menu")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Voice", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(VoiceCatalog.displayName(shown) + " (" + standing(shown) + ")", style = MaterialTheme.typography.bodyLarge)
            }
            Text(if (expanded) "\u25B2" else "\u25BC", style = MaterialTheme.typography.titleMedium)
        }
    }
    if (expanded) {
        Card(Modifier.fillMaxWidth().testTag("voice_list"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                entries.forEach { id ->
                    if (id == VoiceCatalog.voices.first().id || id == VoiceCatalog.listener.id)
                        Text(if (id == VoiceCatalog.listener.id) "Listening" else "Reading aloud", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
                    Column(Modifier.fillMaxWidth().clickable {
                        expanded = false; shown = id
                        // Picking a voice that is on the phone puts it in use; one to download shows below with its Download button.
                        if (has(id) && id != VoiceCatalog.listener.id && id != selected) { app.voice.selectedId = id; selected = id }
                    }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("voice_item_$id")) {
                        Text(VoiceCatalog.displayName(id), style = MaterialTheme.typography.bodyLarge, fontWeight = if (id == shown) FontWeight.Bold else FontWeight.Normal)
                        Text(standing(id), style = MaterialTheme.typography.bodySmall, color = if (has(id)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    val m = VoiceCatalog.byId(shown)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(VoiceCatalog.displayName(shown), style = MaterialTheme.typography.titleMedium)
            if (m == null) Text("Built into Android, nothing to download. It reads any language Android has a voice for, and takes over when another voice cannot.",
                style = MaterialTheme.typography.bodyMedium)
            else {
                Text("${m.bytes / 1_000_000} MB, ${m.license}. ${m.note}", style = MaterialTheme.typography.bodyMedium)
                Text((if (m.kind == "listen") "Hears: " else "Speaks: ") + languageNames(m.languages), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Pill(standing(shown), if (has(shown)) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                if (has(shown)) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer, Modifier.testTag("voice_state_$shown"))
            if (st.running && st.model == shown) {
                Text("${st.phase ?: ""} ${st.file ?: ""}: ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { app.voice.cancelInstall() }) { Text("Cancel") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!has(shown)) Button(onClick = { app.voice.startDownload(m!!) }, enabled = !st.running, modifier = Modifier.testTag("voice_download_$shown")) { Text("Download") }
                    if (has(shown) && m?.kind != "listen" && shown != selected)
                        Button(onClick = { app.voice.selectedId = shown; selected = shown }, modifier = Modifier.testTag("voice_use_$shown")) { Text("Use") }
                    if (has(shown) && m?.kind != "listen") FilledTonalButton(enabled = trying == null, onClick = {
                        trying = shown; note = null
                        val lang = Translator.byCode(Locale.getDefault().language)?.code?.takeIf { m == null || m.speaks(it) } ?: m?.languages?.first() ?: "en"
                        scope.launch {
                            val r = runCatching { withContext(Dispatchers.IO) { app.voice.speak(voiceSamples[lang] ?: voiceSamples.getValue("en"), voice = shown, lang = lang) } }
                            note = r.fold({ s -> (if (s.fellBackFrom != null) "Read by ${VoiceCatalog.displayName(s.voice)}: ${s.reason}. " else "") +
                                String.format(Locale.US, "Started speaking after %.1f s.", s.firstAudioMillis / 1000.0) }, { it.message ?: it.toString() })
                            trying = null
                        }
                    }, modifier = Modifier.testTag("voice_try_$shown")) { Text(if (trying == shown) "Speaking..." else "Try") }
                    if (m != null && has(shown)) OutlinedButton(onClick = { app.voice.remove(m); if (selected == shown) selected = app.voice.selectedId },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("voice_remove_$shown")) { Text("Remove") }
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("voice_note")) }
        }
    }
    val used = remember(tick) { app.voice.usedBytes() / 1_000_000 }
    Text("Voice models on this phone use $used MB. Remove one you no longer use to free its space.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("voice_storage"))
    if (!st.running) st.error?.let { Notice("Last download failed: $it", error = true) }
}

/** Compare: the same text read by every voice on the phone, with how long each took, and Play to hear each one. */
@Composable
internal fun VoiceCompareCard(app: LsbApp) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(voiceSamples.getValue("en")) }
    var running by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf<List<Pair<String, Result<VoiceManager.Spoken>>>>(emptyList()) }
    SectionCard("Compare voices", "Every voice on this phone reads the same text. The times are measured on this phone; press Play to hear each one.") {
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Text to read") }, modifier = Modifier.fillMaxWidth().testTag("voice_compare_text"))
        Button(enabled = !running && text.isNotBlank(), onClick = {
            running = true; rows = emptyList()
            scope.launch {
                val lang = app.voice.languageOf(text)
                val ids = app.voice.installed().filter { it.kind == "speak" && it.speaks(lang) }.map { it.id } + VoiceCatalog.ANDROID
                for (id in ids) {
                    val r = runCatching { withContext(Dispatchers.IO) { app.voice.speak(text, voice = id, lang = lang, play = false, saveTo = File(app.cacheDir, "voice-compare/$id.wav")) } }
                    rows = rows + (id to r)
                }
                running = false
            }
        }, modifier = Modifier.testTag("voice_compare_run")) { Text(if (running) "Reading..." else "Read with each voice") }
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        rows.forEach { (id, r) ->
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().testTag("voice_row_$id"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(VoiceCatalog.displayName(id), style = MaterialTheme.typography.titleSmall)
                    Text(r.fold({ s -> if (s.fellBackFrom != null && s.voice != id) "Could not read it: ${s.reason}" else
                        String.format(Locale.US, "Made %.1f s of speech in %.1f s (%.2f of real time)", s.audioSeconds, s.millis / 1000.0, s.rtf) }, { "Failed: ${it.message}" }),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val file = r.getOrNull()?.file
                if (file != null) IconButton(onClick = {
                    scope.launch { withContext(Dispatchers.IO) { runCatching { Wav.read(File(file)).let { (s, rate) -> app.voice.playSamples(s, rate) } } } }
                }, modifier = Modifier.testTag("voice_play_$id")) { Icon(painterResource(R.drawable.ic_speak), contentDescription = "Play") }
            }
        }
    }
}
