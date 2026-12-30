package io.github.jalam1001.lsb.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** The Voice card's folded line: who reads, who listens (Whisper or TinyASR, v0.5.0), and the space the voices use. */
internal fun voiceSummary(app: LsbApp): String {
    val listens = app.voice.listenerReady()
    val mb = app.voice.usedBytes() / 1_000_000
    val who = if (app.voice.listenerId == VoiceCatalog.TINYASR) "TinyASR" else "Whisper"
    return VoiceCatalog.displayName(app.voice.selectedId) + " reads" + (if (listens) ", $who listens" else "") + (if (mb > 0) " \u00B7 $mb MB" else "")
}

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
    // v0.5.0: two listeners under Listening, Whisper small and TinyASR English (drawing 2 of Dec 30).
    val listenerIds = VoiceCatalog.listeners.map { it.id }
    val entries = VoiceCatalog.voices.map { it.id } + VoiceCatalog.ANDROID + listenerIds
    var micListener by remember { mutableStateOf(app.voice.listenerId) }
    LaunchedEffect(tick) { micListener = app.voice.listenerId }
    var confirmRemove by remember { mutableStateOf(false) }
    fun has(id: String) = id == VoiceCatalog.ANDROID || id in installed
    fun standing(id: String) = when {
        id in listenerIds && has(id) && id == micListener -> "In use for the mic"
        id in listenerIds && has(id) -> "On this phone"
        has(id) && id == selected -> "In use"
        has(id) -> "Available"
        st.running && st.model == id -> "Downloading"
        else -> "Download, ${VoiceCatalog.byId(id)!!.bytes / 1_000_000} MB"
    }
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
                    if (id == VoiceCatalog.voices.first().id || id == listenerIds.first())
                        Text(if (id == listenerIds.first()) "Listening" else "Reading aloud", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
                    Column(Modifier.fillMaxWidth().clickable {
                        expanded = false; shown = id
                        // Picking a voice that is on the phone puts it in use; one to download shows below with its Download button.
                        if (has(id) && id !in listenerIds && id != selected) { app.voice.selectedId = id; selected = id }
                        // A listener on the phone becomes the mic's (drawing 4 of Dec 30).
                        if (has(id) && id in listenerIds && id != micListener) { app.voice.listenerId = id; micListener = id }
                    }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("voice_item_$id")) {
                        Text(VoiceCatalog.displayName(id), style = MaterialTheme.typography.bodyLarge, fontWeight = if (id == shown) FontWeight.Bold else FontWeight.Normal)
                        Text(standing(id), style = MaterialTheme.typography.bodySmall, color = if (has(id)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    val m = VoiceCatalog.byId(shown)
    // The one picked: a line on what it is, its state and its buttons, with no box of its own (the tester: "cluttered").
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (m == null) "Built in, nothing to download. Reads any language Android has a voice for, and takes over when another voice cannot."
                else "${m.bytes / 1_000_000} MB. ${m.note} " + (if (m.kind == "listen") "Hears " else "Speaks ") + languageNames(m.languages) + ".",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Pill(standing(shown), if (has(shown)) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                if (has(shown)) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer, Modifier.testTag("voice_state_$shown"))
            if (st.running && st.model == shown) {
                DownloadBar(st.bytesDone, st.bytesTotal, if (st.phase == "checking") "Checking" else "Downloading", "voice_dl") { app.voice.cancelInstall() }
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
                    if (m != null && has(shown)) OutlinedButton(onClick = {
                        // TinyASR is also Spoken words' download: Remove says so first (drawing map of Dec 30).
                        if (m.id == VoiceCatalog.TINYASR && (app.spoken.on() || app.spoken.hasWords())) confirmRemove = true
                        else { app.voice.remove(m); if (selected == shown) selected = app.voice.selectedId; micListener = app.voice.listenerId }
                    },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("voice_remove_$shown")) { Text("Remove") }
                }
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("voice_note")) }
            if (shown == VoiceCatalog.TINYASR && has(shown) && micListener == VoiceCatalog.TINYASR) {
                val whisperHere = has(VoiceCatalog.WHISPER)
                Text(if (whisperHere) "For other languages, the mic uses Whisper small, which is on this phone. Pick Whisper small above to use it for everything."
                    else "TinyASR English hears English only. For other languages, download Whisper small above.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("voice_listen_note"))
            }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false }, modifier = Modifier.testTag("voice_remove_tinyasr_dialog"),
        title = { Text("Remove TinyASR English?") },
        text = { Text("Spoken words in search uses it too. Removing it turns Spoken words off and deletes the words written down from your recordings.") },
        confirmButton = { TextButton(onClick = { confirmRemove = false; app.spoken.remove(); micListener = app.voice.listenerId },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("voice_remove_tinyasr_ok")) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } })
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

/**
 * The microphone for Translate and Ask (the tester on v0.3.2: "Chat has audio option and other options. Is it possible
 * to add same option to other translate and file"): it asks for the permission, records, and gives Whisper's words to
 * [onHeard]. [lang] is the language to listen for, or "" to let Whisper work it out.
 */
internal class MicState(private val app: LsbApp, private val onHeard: (String) -> Unit, private val onProblem: (String?) -> Unit) {
    var state by mutableStateOf("off")   // off, recording, writing
    var handle by mutableStateOf<VoiceManager.RecordingHandle?>(null)
    var tick by mutableIntStateOf(0)
    internal var askPermission: () -> Unit = {}
    fun start() {
        if (!app.voice.listenerReady()) { onProblem("To speak here, download ${VoiceCatalog.listener.displayName} or ${VoiceCatalog.tinyasr.displayName} in Setup, Voice."); return }
        runCatching { handle = app.voice.record(); state = "recording"; onProblem(null) }.onFailure { onProblem(it.message ?: it.toString()) }
    }
    fun cancel() { app.voice.stopRecording(); state = "off"; handle = null }
    suspend fun finish(lang: String) {
        val h = handle ?: return
        app.voice.stopRecording(); state = "writing"
        val r = runCatching { withContext(Dispatchers.IO) { app.voice.listen(h.samples(), h.rate, lang) } }
        r.onSuccess { heard -> if (heard.text.isBlank()) onProblem("Nothing was heard. Try again a little closer to the phone.") else onHeard(heard.text.trim()) }
            .onFailure { onProblem(it.message ?: it.toString()) }
        state = "off"; handle = null
    }
}

@Composable
internal fun rememberMic(app: LsbApp, onHeard: (String) -> Unit, onProblem: (String?) -> Unit): MicState {
    val context = androidx.compose.ui.platform.LocalContext.current
    val heard by rememberUpdatedState(onHeard)
    val problem by rememberUpdatedState(onProblem)
    val mic = remember { MicState(app, { heard(it) }, { problem(it) }) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) mic.start() else problem("The microphone needs your permission. You can allow it in Android's settings for this app.")
    }
    mic.askPermission = {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) mic.start()
        else launcher.launch(android.Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(mic.state) { while (mic.state == "recording") { kotlinx.coroutines.delay(200); mic.tick++ } }
    return mic
}

/** The microphone button; tags <prefix>_mic. */
@Composable
internal fun MicButton(mic: MicState, prefix: String, enabled: Boolean = true) {
    IconButton(onClick = { mic.askPermission() }, enabled = enabled && mic.state == "off", modifier = Modifier.size(48.dp).testTag("${prefix}_mic")) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Speak", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** While recording: time, level, Cancel and Done; while Whisper writes: a line saying so. Tags <prefix>_mic_row, _mic_cancel, _mic_stop. */
@Composable
internal fun MicBar(app: LsbApp, mic: MicState, prefix: String, lang: () -> String) {
    if (mic.state == "off") return
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
        .padding(horizontal = 14.dp, vertical = 6.dp).testTag("${prefix}_mic_row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mic.state == "recording") {
            Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
            val secs = (mic.handle?.seconds ?: 0.0).also { mic.tick }
            // The mic row names the listener (drawing 5 of Dec 30), so it is clear which one writes.
            Column {
                Text(String.format(Locale.US, "Listening %d:%02d", secs.toInt() / 60, secs.toInt() % 60), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(app.voice.listenerName(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("${prefix}_mic_listener"))
            }
            LinearProgressIndicator(progress = { (app.voice.level * 3f).coerceIn(0f, 1f).also { mic.tick } }, modifier = Modifier.weight(1f))
            TextButton(onClick = { mic.cancel() }, modifier = Modifier.testTag("${prefix}_mic_cancel")) { Text("Cancel") }
            FilledTonalButton(onClick = { scope.launch { mic.finish(lang()) } }, modifier = Modifier.testTag("${prefix}_mic_stop")) { Text("Done") }
        } else {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("Writing down what you said...", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

/**
 * Speaker, Copy and Share under a translation or an answer, as under a chat answer. Tags <prefix>_speak, _copy, _share,
 * and <prefix>_voice_note for who read it when a voice handed over. [lang] is the text's language when known.
 */
@Composable
internal fun TextActions(app: LsbApp, text: String, prefix: String, lang: String? = null, shareTitle: String = "Share") {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var speaking by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    LaunchedEffect(text) { if (speaking) { app.voice.stop(); speaking = false }; note = null }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(if (speaking) R.drawable.ic_stop else R.drawable.ic_speak, if (speaking) "Stop reading" else "Read aloud", "${prefix}_speak", text.isNotBlank()) {
            if (speaking) { app.voice.stop(); speaking = false }
            else {
                app.voice.stop(); speaking = true; note = null
                scope.launch {
                    val r = runCatching { withContext(Dispatchers.IO) { app.voice.speak(io.github.jalam1001.lsb.voice.VoiceText.forSpeech(text), lang = lang) } }
                    note = r.fold({ v -> if (v.fellBackFrom != null) "Read by ${VoiceCatalog.displayName(v.voice)}: ${v.reason}." else null }, { "Could not read it aloud: ${it.message}" })
                    speaking = false
                }
            }
        }
        IconButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)); copied = true }, enabled = text.isNotBlank(), modifier = Modifier.size(40.dp).testTag("${prefix}_copy")) {
            if (copied) Icon(Icons.Filled.Check, contentDescription = "Copied", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            else Icon(painterResource(R.drawable.ic_copy), contentDescription = "Copy", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        ActionIcon(R.drawable.ic_share, "Share", "${prefix}_share", text.isNotBlank()) {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
            runCatching { context.startActivity(android.content.Intent.createChooser(send, shareTitle).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { note = "Nothing on this phone can take shared text." }
        }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("${prefix}_voice_note")) }
}
