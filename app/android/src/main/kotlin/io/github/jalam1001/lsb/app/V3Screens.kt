package io.github.jalam1001.lsb.app

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.hf.HuggingFace
import io.github.jalam1001.lsb.hf.LlamaArchitectures
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.translate.Translator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Copies a picked document into the app's cache so it can be read like a file; nothing is indexed. */
private fun copyPicked(context: android.content.Context, uri: Uri): File {
    var name = "attachment"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let { name = it } }
    val dir = File(context.cacheDir, "chat").apply { mkdirs() }
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
    val f = File(dir, name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(120))
    context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: throw IllegalStateException("could not open $name")
    return f
}

private fun gb(b: Long) = String.format(Locale.US, "%.1f GB", b / 1e9)

/** Chat with the answer model, with a picture or document attached, and the translator beside it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(mode: Int = 0, onMode: (Int) -> Unit = {}) {
    Column(Modifier.fillMaxSize()) {
        // Chat and Translate as one two-part switch under the title bar.
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("chat_modes")) {
            listOf(Triple("Chat", R.drawable.ic_chat, "mode_chat"), Triple("Translate", R.drawable.ic_translate, "mode_translate")).forEachIndexed { i, (label, icon, tag) ->
                SegmentedButton(selected = mode == i, onClick = { onMode(i) }, shape = SegmentedButtonDefaults.itemShape(i, 2), modifier = Modifier.testTag(tag),
                    colors = SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer, inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    icon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp)) }) {
                    Text(label, fontWeight = if (mode == i) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
        if (mode == 0) ChatPane() else TranslatePane()
    }
}

/** Opens Android's file picker for a picture, a PDF or a text file; [compact] shows only the paper clip. */
@Composable
private fun AttachButton(compact: Boolean, onPick: (ChatEngine.Attachment) -> Unit, onProblem: (String?) -> Unit) {
    val context = LocalContext.current
    val app = LsbApp.of(context)
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            onProblem(null)
            runCatching { withContext(Dispatchers.IO) { app.chat.attachment(copyPicked(context, uri)) } }
                .onSuccess { onPick(it) }.onFailure { onProblem(it.message) }
        }
    }
    val launch = { pick.launch(arrayOf("image/*", "application/pdf", "text/*")) }
    if (compact) IconButton(onClick = launch, modifier = Modifier.testTag("attach")) {
        Icon(painterResource(R.drawable.ic_attach), contentDescription = "Attach a picture or PDF", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    } else OutlinedButton(onClick = launch, modifier = Modifier.testTag("attach")) {
        Icon(painterResource(R.drawable.ic_attach), contentDescription = null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Picture or PDF")
    }
}

/** The attached file as a chip with a remove button. */
@Composable
private fun AttachedChip(att: ChatEngine.Attachment, onRemove: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_attach), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(att.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("attached"))
        IconButton(onClick = onRemove, modifier = Modifier.size(36.dp).testTag("detach")) {
            Icon(Icons.Filled.Close, contentDescription = "Remove attachment", tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun AttachRow(att: ChatEngine.Attachment?, onPick: (ChatEngine.Attachment?) -> Unit) {
    var problem by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AttachButton(false, { onPick(it) }, { problem = it })
        if (att != null) AttachedChip(att) { onPick(null) }
    }
    problem?.let { Notice(it, error = true) }
}

/** Light formatting of a model's reply: **bold**, `code`, # headings and - lists, shown without the marks. */
internal fun markdownLite(text: String, code: Color): AnnotatedString = buildAnnotatedString {
    text.lines().forEachIndexed { n, raw ->
        if (n > 0) append("\n")
        var line = raw
        val heading = Regex("^#{1,6}\\s+").find(line)
        if (heading != null) line = line.substring(heading.range.last + 1)
        Regex("^(\\s*)[-*+]\\s+").find(line)?.let { line = it.groupValues[1] + "\u2022 " + line.substring(it.range.last + 1) }
        val start = length
        var i = 0
        while (i < line.length) {
            when {
                line.startsWith("**", i) && line.indexOf("**", i + 2) > i + 2 -> {
                    val end = line.indexOf("**", i + 2)
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.substring(i + 2, end)) }; i = end + 2
                }
                line[i] == '`' && line.indexOf('`', i + 1) > i + 1 -> {
                    val end = line.indexOf('`', i + 1)
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = code)) { append(line.substring(i + 1, end)) }; i = end + 1
                }
                else -> { append(line[i]); i++ }
            }
        }
        if (heading != null) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
    }
}

private val userBubble = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp)
private val modelBubble = RoundedCornerShape(topStart = 6.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 22.dp)

@Composable
private fun UserBubble(text: String, attachment: String?) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.widthIn(max = 340.dp).padding(start = 40.dp).clip(userBubble).background(MaterialTheme.colorScheme.primary).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            attachment?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_attach), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun ModelBubble(content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 24.dp), verticalAlignment = Alignment.Top) {
        BrandTile(30.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.clip(modelBubble).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, modelBubble).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

/** A translation under the answer it translates: marked as such, with the language and the translator that wrote it. */
@Composable
private fun TranslationBubble(i: Int, to: io.github.jalam1001.lsb.translate.Translator.Language?, model: String, text: String, running: Boolean, error: String?, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 24.dp).testTag("chat_tr_$i"), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_translate), contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.clip(modelBubble).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, modelBubble).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Translation · ${to?.english ?: ""} · $model", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer,
                Modifier.testTag("chat_tr_label_$i"))
            when {
                error != null -> Text(error, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("chat_tr_error_$i"))
                running && text.isBlank() -> Text("Loading the translator…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("chat_tr_text_$i")) }
            }
            if (running) {
                LinearProgressIndicator(Modifier.fillMaxWidth().testTag("chat_tr_progress_$i"))
                TextButton(onClick = onStop, modifier = Modifier.testTag("chat_tr_stop_$i"), contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
            }
        }
    }
}

@Composable
internal fun ActionIcon(icon: Int, label: String, tag: String, on: Boolean, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(onClick = onClick, enabled = on, modifier = Modifier.size(40.dp).testTag(tag)) {
        Icon(painterResource(icon), contentDescription = label, tint = if (on) tint else tint.copy(alpha = 0.38f), modifier = Modifier.size(18.dp))
    }
}

/**
 * The row of small icons under an answer, as in other chat apps: Copy, Retry (last answer only), Share, and a More menu
 * with the less-used actions. The speed and time of the answer sit at the end of the row in small type.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun AnswerActions(m: ChatEngine.Message, i: Int, last: Boolean, enabled: Boolean, speaking: Boolean, onSpeak: () -> Unit, onCopy: () -> Unit, onCopyQuestion: () -> Unit,
                          onShare: () -> Unit, onRetry: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
                          lastLanguage: io.github.jalam1001.lsb.translate.Translator.Language? = null,
                          onTranslate: ((io.github.jalam1001.lsb.translate.Translator.Language) -> Unit)? = null) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val hasText = m.reply.isNotBlank()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 36.dp).offset(y = (-8).dp), verticalAlignment = Alignment.CenterVertically) {
        if (hasText) {
            IconButton(onClick = { onCopy(); copied = true }, modifier = Modifier.size(40.dp).testTag("chat_copy_$i")) {
                if (copied) Icon(Icons.Filled.Check, contentDescription = "Copied", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                else Icon(painterResource(R.drawable.ic_copy), contentDescription = if (m.kind == "text") "Copy the text" else "Copy the answer", tint = tint, modifier = Modifier.size(18.dp))
            }
        }
        if (last) ActionIcon(R.drawable.ic_retry, if (m.kind == "text") "Read the text again" else "Write the answer again", "chat_retry_$i", enabled, onRetry)
        if (hasText) ActionIcon(if (speaking) R.drawable.ic_stop else R.drawable.ic_speak, if (speaking) "Stop reading" else "Read aloud", "chat_speak_$i", true, onSpeak)
        if (hasText) ActionIcon(R.drawable.ic_share, "Share", "chat_share_$i", true, onShare)
        // Translate (v0.3.3, the tester's drawing of Dec 25): pick a language, the translation shows under the answer.
        if (hasText && onTranslate != null) Box {
            var langs by remember { mutableStateOf(false) }
            var all by remember { mutableStateOf(false) }
            ActionIcon(R.drawable.ic_translate, "Translate", "chat_translate_$i", enabled) { langs = true; all = false }
            DropdownMenu(expanded = langs, onDismissRequest = { langs = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                Text("Translate into", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                val every = io.github.jalam1001.lsb.translate.Translator.languages
                lastLanguage?.let { l ->
                    DropdownMenuItem(text = { Text(buildAnnotatedString { append(l.english); withStyle(SpanStyle(color = tint)) { append("  · last used") } }) },
                        modifier = Modifier.testTag("chat_tr_lang_${l.code}"), onClick = { langs = false; onTranslate(l) })
                    HorizontalDivider()
                }
                val rest = every.filter { it != lastLanguage }
                (if (all) rest else rest.take(5)).forEach { l ->
                    DropdownMenuItem(text = { Text(l.english) }, modifier = Modifier.testTag("chat_tr_lang_${l.code}"), onClick = { langs = false; onTranslate(l) })
                }
                if (!all && rest.size > 5) DropdownMenuItem(text = { Text("More languages…") }, modifier = Modifier.testTag("chat_tr_more_langs"), onClick = { all = true })
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp).testTag("chat_more_$i")) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More actions", tint = tint, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                // A menu opens in a window of its own; its test tags are made visible to tests there too.
                modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                if (m.kind != "text") DropdownMenuItem(text = { Text("Copy the question") }, modifier = Modifier.testTag("chat_copy_question"),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_copy), contentDescription = null) }, onClick = { menu = false; onCopyQuestion() })
                if (last && m.kind != "text") DropdownMenuItem(text = { Text("Edit the question") }, enabled = enabled, modifier = Modifier.testTag("chat_edit"),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text(if (last) "Delete this answer" else "Delete this and later messages") }, enabled = enabled, modifier = Modifier.testTag("chat_delete"),
                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) }, onClick = { menu = false; onDelete() })
            }
        }
        Spacer(Modifier.weight(1f))
        val meta = if (m.tokensPerSecond > 0) String.format(Locale.US, "%.1f tokens/s, %.0f s", m.tokensPerSecond, m.millis / 1000.0)
            else if (m.kind == "text" && m.millis > 0) String.format(Locale.US, "%.1f s", m.millis / 1000.0) else ""
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, modifier = Modifier.padding(end = 28.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ChatPane() {
    val app = LsbApp.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var att by remember { mutableStateOf<ChatEngine.Attachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var pendingQuestion by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf(app.chat.messages) }
    var reading by remember { mutableStateOf(false) }
    // Tables and formulas (v0.5.1): reading with DT-OCR, with the time so far and Stop in the bubble (drawing 8 of Jan 2).
    var tablesReading by remember { mutableStateOf(false) }
    var readSince by remember { mutableStateOf(0L) }
    var readTick by remember { mutableStateOf(0) }
    LaunchedEffect(tablesReading) { while (tablesReading) { kotlinx.coroutines.delay(1000); readTick++ } }
    var retrying by remember { mutableStateOf(false) }
    // Voice (v0.3.2): which answer is being read aloud, the microphone, and a line on who read it.
    var speakingIdx by remember { mutableStateOf<Int?>(null) }
    var voiceNote by remember { mutableStateOf<String?>(null) }
    // Translate under an answer (v0.3.3): which answer is being translated, the text so far, and the kept translations.
    var trIdx by remember { mutableStateOf<Int?>(null) }
    var trTo by remember { mutableStateOf<io.github.jalam1001.lsb.translate.Translator.Language?>(null) }
    var trPartial by remember { mutableStateOf("") }
    var trError by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var translations by remember { mutableStateOf(app.chat.translations) }
    var trSpeaking by remember { mutableStateOf<Int?>(null) }
    val chatPrefs = remember { app.getSharedPreferences("chat", android.content.Context.MODE_PRIVATE) }
    var lastLanguage by remember { mutableStateOf(io.github.jalam1001.lsb.translate.Translator.byCode(chatPrefs.getString("translate_to", null))) }
    var micState by remember { mutableStateOf("off") }   // off, recording, writing
    var micHandle by remember { mutableStateOf<VoiceManager.RecordingHandle?>(null) }
    var micTick by remember { mutableIntStateOf(0) }
    fun startMic() {
        if (!app.voice.listenerReady()) { problem = "To speak your question, download ${io.github.jalam1001.lsb.voice.VoiceCatalog.listener.displayName} or ${io.github.jalam1001.lsb.voice.VoiceCatalog.tinyasr.displayName} in Setup, Voice."; return }
        runCatching { micHandle = app.voice.record(); micState = "recording"; problem = null }.onFailure { problem = it.message ?: it.toString() }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMic() else problem = "The microphone needs your permission. You can allow it in Android's settings for this app."
    }
    LaunchedEffect(micState) { while (micState == "recording") { kotlinx.coroutines.delay(200); micTick++ } }
    val context = LocalContext.current
    val model = LlmCatalog.byId(app.llm.selectedId)
    val cloudOn = remember(messages.size, busy) { app.cloud.active() }
    val scroll = rememberScrollState()
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // The newest message stays in view while the reply is written.
    LaunchedEffect(messages.size, partial.length, busy, trPartial.length, translations.size, trIdx) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Which model answers: the cloud model when it is turned on (v0.3.3), marked with a cloud, or the phone's model.
                if (cloudOn) CloudBadge(io.github.jalam1001.lsb.cloud.CloudLanguageModel.label("cloud:${app.cloud.providerId}:${app.cloud.modelId(app.cloud.provider)}"),
                    Modifier.weight(1f, fill = false).testTag("chat_model_cloud"))
                else Pill(model?.displayName?.substringBefore(" (") ?: "No answer model", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer,
                    Modifier.weight(1f, fill = false))
                Spacer(Modifier.weight(1f))
                // Less-used actions wait in the menu.
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag("chat_menu")) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                // A menu opens in a window of its own; its test tags are made visible to tests there too.
                modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                        DropdownMenuItem(text = { Text("New chat") }, enabled = !busy && messages.isNotEmpty(), modifier = Modifier.testTag("chat_new"),
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                            onClick = { menu = false; app.chat.reset(); messages = emptyList(); att = null })
                        DropdownMenuItem(text = { Text("Copy the whole chat") }, enabled = messages.isNotEmpty(),
                            leadingIcon = { Icon(painterResource(R.drawable.ic_copy), contentDescription = null) },
                            onClick = { menu = false; clipboard.setText(AnnotatedString(messages.joinToString("\n\n") { "You: ${it.user}\n\n${it.reply}" })) })
                    }
                }
            }
            if (!cloudOn && model != null && !app.llm.isInstalled(model)) Notice("${model.displayName} is not installed yet. Download it in Setup.", error = true)
            if (messages.isEmpty() && !busy) {
                // A first screen with the mark and a few ideas; a tap only fills in the message.
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BrandTile(64.dp)
                    Text(if (cloudOn) "Chat with a cloud model" else "Chat on this phone", style = MaterialTheme.typography.titleLarge)
                    Text(if (cloudOn) "Your messages, and the text of a PDF you attach, go to ${app.cloud.provider.name}'s servers to be answered. Pictures are answered on this phone, and OCR reads the words in them here too. Turn cloud answers off in Setup, Cloud models."
                        else "Talk to ${model?.displayName?.substringBefore(" (") ?: "the answer model"} directly. Your folders are not searched; attach a picture or a PDF to ask about it, or tap OCR to see the words in it. Everything stays on this phone.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            // While an answer is written again, the old one leaves the screen; it comes back if the retry fails.
            val shown = if (busy && retrying) messages.dropLast(1) else messages
            shown.forEachIndexed { i, m ->
                UserBubble(m.user, m.attachment)
                ModelBubble {
                    // Text read from the attachment (OCR or the document's own text): marked as such, since no model wrote it.
                    val byTables = m.kind == "text" && m.model == io.github.jalam1001.lsb.inference.TablesFormulas.NAME
                    if (byTables) {
                        val (nt, nf) = remember(m.reply) { io.github.jalam1001.lsb.inference.TablesFormulas.counts(m.reply) }
                        Text("Read on this phone by ${m.model}" + (if (m.note == null) " · ${countOf(nt, "table")}, ${countOf(nf, "formula")}" else ""),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("chat_text_label_$i"))
                    }
                    else if (m.kind == "text") Text("Text read on this phone by ${m.model ?: "the text reader"}" + (if (m.note == null) ", ${m.reply.lines().count { it.isNotBlank() }} lines" else ""),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("chat_text_label_$i"))
                    if (m.cloud && m.reply.isNotBlank()) CloudBadge(io.github.jalam1001.lsb.cloud.CloudLanguageModel.label(m.model!!), Modifier.testTag("chat_cloud_$i"))
                    m.fallbackNote?.let { Text(it.replaceFirstChar { c -> c.uppercase() } + ".", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("chat_fallback_$i")) }
                    if (m.note != null && m.reply.isBlank()) Text(m.note, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("chat_note_$i"))
                    else if (byTables) TablesView(m.reply, Modifier.testTag("chat_reply_$i"))
                    else if (m.kind == "text") SelectionContainer { Text(m.reply, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("chat_reply_$i")) }
                    else SelectionContainer { Text(markdownLite(m.reply, codeBg), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("chat_reply_$i")) }
                }
                val last = i == messages.lastIndex
                AnswerActions(m, i, last, enabled = !busy && trIdx == null, speaking = speakingIdx == i,
                    onSpeak = {
                        if (speakingIdx == i) { app.voice.stop(); speakingIdx = null }
                        else {
                            app.voice.stop(); speakingIdx = i; voiceNote = null
                            scope.launch {
                                val r = runCatching { withContext(Dispatchers.IO) { app.voice.speak(io.github.jalam1001.lsb.voice.VoiceText.forSpeech(m.reply)) } }
                                voiceNote = r.fold({ v -> if (v.fellBackFrom != null) "Read by ${io.github.jalam1001.lsb.voice.VoiceCatalog.displayName(v.voice)}: ${v.reason}." else null },
                                    { "Could not read it aloud: ${it.message}" })
                                if (speakingIdx == i) speakingIdx = null
                            }
                        }
                    },
                    onCopy = { clipboard.setText(AnnotatedString(m.reply)) },
                    onCopyQuestion = { clipboard.setText(AnnotatedString(m.user)) },
                    onShare = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.reply)
                        runCatching { context.startActivity(Intent.createChooser(send, if (m.kind == "text") "Share the text" else "Share the answer").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { error = "Nothing on this phone can take shared text." }
                    },
                    onRetry = {
                        val again = m.kind == "text" && m.model == io.github.jalam1001.lsb.inference.TablesFormulas.NAME
                        busy = true; retrying = true; reading = m.kind == "text"; tablesReading = again; readSince = System.currentTimeMillis()
                        partial = ""; pendingQuestion = m.user; pendingAttachment = m.attachment; error = null
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { app.chat.retryLast { so -> if (!again) partial = so } } }.onFailure { error = it.message ?: it.toString() }
                            messages = app.chat.messages; translations = app.chat.translations; busy = false; retrying = false; reading = false; tablesReading = false
                        }
                    },
                    onEdit = {
                        // The question goes back into the message box, with its attachment, and this turn leaves the chat.
                        text = m.user; att = app.chat.attachmentOf(m); app.chat.removeFrom(i); messages = app.chat.messages; translations = app.chat.translations
                    },
                    onDelete = { app.chat.removeFrom(i); messages = app.chat.messages; translations = app.chat.translations },
                    lastLanguage = lastLanguage,
                    onTranslate = if (m.reply.isNotBlank() && m.note == null) { to: io.github.jalam1001.lsb.translate.Translator.Language ->
                        lastLanguage = to; chatPrefs.edit().putString("translate_to", to.code).apply()
                        trIdx = i; trTo = to; trPartial = ""; trError = null
                        scope.launch {
                            val (t, err) = runCatching { withContext(Dispatchers.IO) { app.chat.translateReply(i, to) { so -> trPartial = so } } }
                                .getOrElse { null to (it.message ?: it.toString()) }
                            if (t == null) trError = i to (err ?: "It could not be translated.")
                            translations = app.chat.translations; trIdx = null
                        }
                    } else null)
                // The translation, under the answer it translates, with its own Copy, Read aloud and Share.
                val tr = translations[i]
                if (trIdx == i || tr != null || trError?.first == i) {
                    val to = if (trIdx == i) trTo else tr?.to
                    TranslationBubble(i, to, tr?.model ?: LlmCatalog.byId(app.llm.translatorId)?.displayName?.substringBefore(" (")?.replace(" translator", "") ?: "the translator",
                        text = if (trIdx == i) trPartial else tr?.text ?: "", running = trIdx == i, error = trError?.takeIf { it.first == i }?.second,
                        onStop = { app.chat.stop() })
                    if (tr != null && trIdx != i) {
                        Row(Modifier.fillMaxWidth().padding(start = 36.dp).offset(y = (-8).dp), verticalAlignment = Alignment.CenterVertically) {
                            var copied by remember(i) { mutableStateOf(false) }
                            LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
                            IconButton(onClick = { clipboard.setText(AnnotatedString(tr.text)); copied = true }, modifier = Modifier.size(40.dp).testTag("chat_tr_copy_$i")) {
                                if (copied) Icon(Icons.Filled.Check, contentDescription = "Copied", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                else Icon(painterResource(R.drawable.ic_copy), contentDescription = "Copy the translation", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                            ActionIcon(if (trSpeaking == i) R.drawable.ic_stop else R.drawable.ic_speak, if (trSpeaking == i) "Stop reading" else "Read aloud in ${tr.to.english}", "chat_tr_speak_$i", true) {
                                if (trSpeaking == i) { app.voice.stop(); trSpeaking = null }
                                else {
                                    app.voice.stop(); speakingIdx = null; trSpeaking = i; voiceNote = null
                                    scope.launch {
                                        val r = runCatching { withContext(Dispatchers.IO) { app.voice.speak(io.github.jalam1001.lsb.voice.VoiceText.forSpeech(tr.text), lang = tr.to.code) } }
                                        voiceNote = r.fold({ v -> if (v.fellBackFrom != null) "Read by ${io.github.jalam1001.lsb.voice.VoiceCatalog.displayName(v.voice)}: ${v.reason}." else null },
                                            { "Could not read it aloud: ${it.message}" })
                                        if (trSpeaking == i) trSpeaking = null
                                    }
                                }
                            }
                            ActionIcon(R.drawable.ic_share, "Share the translation", "chat_tr_share_$i", true) {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tr.text)
                                runCatching { context.startActivity(Intent.createChooser(send, "Share the translation").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    .onFailure { error = "Nothing on this phone can take shared text." }
                            }
                        }
                    }
                }
            }
            if (busy) {
                UserBubble(pendingQuestion, pendingAttachment)
                if (tablesReading) ModelBubble {
                    Text("Reading with ${io.github.jalam1001.lsb.inference.TablesFormulas.NAME} on this phone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    val secs = ((System.currentTimeMillis() - readSince) / 1000).also { readTick }
                    Text(String.format(Locale.US, "Reading the page · %d:%02d so far", secs / 60, secs % 60), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("chat_tables_time"))
                    LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { app.chat.stop() }, modifier = Modifier.testTag("chat_tables_stop"),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
                    }
                }
                else ModelBubble {
                    if (partial.isBlank()) Text(if (reading) "Reading the text..." else if (pendingAttachment != null && att?.picture == true) "Looking at the picture..." else "Thinking...",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text(markdownLite(partial, codeBg), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("chat_partial"))
                    LinearProgressIndicator(Modifier.width(120.dp).clip(CircleShape))
                }
            }
            error?.let { Notice(it, error = true) }
            voiceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("chat_voice_note")) }
        }
        // The message box stays at the bottom, with the paper clip and the send button beside it.
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                problem?.let { Notice(it, error = true) }
                if (micState != "off") Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 14.dp, vertical = 6.dp).testTag("chat_mic_row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (micState == "recording") {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                        val secs = (micHandle?.seconds ?: 0.0).also { micTick }
                        Column {
                            Text(String.format(Locale.US, "Listening %d:%02d", secs.toInt() / 60, secs.toInt() % 60), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Text(app.voice.listenerName(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.testTag("chat_mic_listener"))
                        }
                        LinearProgressIndicator(progress = { (app.voice.level * 3f).coerceIn(0f, 1f).also { micTick } }, modifier = Modifier.weight(1f))
                        TextButton(onClick = { app.voice.stopRecording(); micState = "off"; micHandle = null }, modifier = Modifier.testTag("chat_mic_cancel")) { Text("Cancel") }
                        FilledTonalButton(onClick = {
                            val h = micHandle ?: return@FilledTonalButton
                            app.voice.stopRecording(); micState = "writing"
                            scope.launch {
                                val r = runCatching { withContext(Dispatchers.IO) { app.voice.listen(h.samples(), h.rate) } }
                                r.onSuccess { heard -> if (heard.text.isBlank()) problem = "Nothing was heard. Try again a little closer to the phone."
                                    else text = (text.trim() + " " + heard.text).trim() }
                                 .onFailure { problem = it.message ?: it.toString() }
                                micState = "off"; micHandle = null
                            }
                        }, modifier = Modifier.testTag("chat_mic_stop")) { Text("Done") }
                    } else {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Writing down what you said...", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
                att?.let { a ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f, fill = false)) { AttachedChip(a) { att = null } }
                        // OCR in the chat: the text of the picture or PDF is read on the phone (PP-OCRv5 for pictures and
                        // scanned pages) and shown as a message; questions after it are about that text.
                        val words = {
                            busy = true; retrying = false; reading = true; partial = ""; pendingQuestion = "Read the text in ${a.name}"; pendingAttachment = a.name; error = null
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { app.chat.readIntoChat(a) } }.onSuccess { att = null }.onFailure { error = it.message ?: it.toString() }
                                messages = app.chat.messages; busy = false; reading = false
                            }
                        }
                        val tables = {
                            busy = true; retrying = false; reading = true; tablesReading = true; readSince = System.currentTimeMillis(); partial = ""
                            pendingQuestion = "Read tables and formulas in ${a.name}"; pendingAttachment = a.name; error = null
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { app.chat.readTablesIntoChat(a) } }.onSuccess { att = null }.onFailure { error = it.message ?: it.toString() }
                                messages = app.chat.messages; busy = false; reading = false; tablesReading = false
                            }
                        }
                        // With DT-OCR on the phone, OCR asks which reader (drawing 7 of Jan 2); without it, OCR reads words as before.
                        val offerTables = app.tables.ready() && (a.picture || a.format == "pdf")
                        var readerMenu by remember { mutableStateOf(false) }
                        Box {
                            FilledTonalButton(enabled = !busy, onClick = { if (offerTables) readerMenu = true else words() }, modifier = Modifier.testTag("chat_read")) {
                                Icon(painterResource(R.drawable.ic_scan_text), contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("OCR")
                                if (offerTables) Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = readerMenu, onDismissRequest = { readerMenu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                                Text("Read it with", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                DropdownMenuItem(text = { Column { Text("Words", style = MaterialTheme.typography.bodyLarge)
                                    Text("PP-OCRv5 · under a second · as today", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_text_lines), null) },
                                    onClick = { readerMenu = false; words() }, modifier = Modifier.testTag("chat_read_words"))
                                HorizontalDivider()
                                DropdownMenuItem(text = { Column { Text("Tables and formulas", style = MaterialTheme.typography.bodyLarge)
                                    Text("${io.github.jalam1001.lsb.inference.TablesFormulas.NAME} · about a minute a table, longer for a full page", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_table), null, tint = MaterialTheme.colorScheme.primary) },
                                    onClick = { readerMenu = false; tables() }, modifier = Modifier.testTag("chat_read_tables"))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp)).padding(4.dp),
                    verticalAlignment = Alignment.Bottom) {
                    AttachButton(true, { att = it }, { problem = it })
                    TextField(value = text, onValueChange = { text = it }, placeholder = { Text("Message") }, maxLines = 5,
                        modifier = Modifier.weight(1f).testTag("chat_input"),
                        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                    if (!busy && text.isBlank() && micState == "off") IconButton(onClick = {
                        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) startMic()
                        else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                    }, modifier = Modifier.padding(vertical = 4.dp).size(48.dp).testTag("chat_mic")) {
                        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Speak your message", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!busy) FilledIconButton(enabled = text.isNotBlank() && micState == "off" && trIdx == null, modifier = Modifier.padding(4.dp).size(48.dp).testTag("chat_send"), onClick = {
                        val q = text.trim(); val a = att
                        busy = true; partial = ""; pendingQuestion = q; pendingAttachment = a?.name; error = null; text = ""
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { app.chat.send(q, a) { so -> partial = so } } }.onFailure { error = it.message ?: it.toString() }
                            messages = app.chat.messages; busy = false
                        }
                    }) { Icon(painterResource(R.drawable.ic_send), contentDescription = "Send") }
                    else FilledTonalIconButton(enabled = !reading, onClick = { app.chat.stop() }, modifier = Modifier.padding(4.dp).size(48.dp).testTag("chat_stop")) {
                        Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop")
                    }
                }
                // Ideas under the message bar, in one row that swipes (the tester's drawing, Dec 25); a tap only fills in the message.
                // On an empty chat they are first ideas; after OCR they are about the text just read.
                val ideas = when {
                    busy -> emptyList()
                    messages.isEmpty() -> listOf("What is in this picture?", "Summarise this PDF in five points", "Explain this in simple words", "Help me write a short note")
                    messages.last().let { it.kind == "text" && it.note == null } -> listOf("Summarise this text", "List the key points", "Explain it in simple words")
                    else -> emptyList()
                }
                if (ideas.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("chat_ideas"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ideas.forEachIndexed { k, idea ->
                        SuggestionChip(onClick = { text = idea }, label = { Text(idea, maxLines = 1) }, modifier = Modifier.testTag("chat_idea_$k"))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TranslatorMenu(app: LsbApp, modelId: String, installed: Set<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val choices = (LlmCatalog.models.filter { it.translationOnly } + listOfNotNull(LlmCatalog.byId("qwen3.5-4b-q4_k_m")) +
        LlmCatalog.models.filter { it.id in installed && !it.translationOnly }).distinctBy { it.id }
    val cur = LlmCatalog.byId(modelId)
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(value = cur?.let { shortName(it) } ?: modelId, onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text("Translation model") },
            supportingText = { Text(cur?.let { if (it.id in installed) "On this phone" else "Not on this phone yet: ${gb(it.bytes)} download" } ?: "", maxLines = 1) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag("tr_model"))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            choices.forEach { m ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(shortName(m), style = MaterialTheme.typography.bodyLarge, fontWeight = if (m.id == modelId) FontWeight.SemiBold else FontWeight.Normal)
                            Text((if (m.translationOnly) "Translator" else "Answer model, also translates") + " · " +
                                (if (m.id in installed) "on this phone" else "${gb(m.bytes)} download"), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    leadingIcon = if (m.id == modelId) { { Icon(Icons.Filled.Check, contentDescription = null) } } else null,
                    onClick = { onPick(m.id); open = false }, modifier = Modifier.testTag("tr_model_${m.id}"))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageMenu(label: String, value: Translator.Language?, allowAuto: Boolean, tag: String, onChange: (Translator.Language?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = modifier) {
        // The field shows the English name so it fits beside the other one; the list adds each language's own name.
        OutlinedTextField(value = value?.english ?: "Detect", onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, singleLine = true,
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag(tag))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (allowAuto) DropdownMenuItem(text = { Text("Detect") }, onClick = { onChange(null); open = false }, modifier = Modifier.testTag("${tag}_auto"))
            Translator.languages.forEach { l ->
                DropdownMenuItem(text = { Text("${l.english} (${l.native})") }, onClick = { onChange(l); open = false }, modifier = Modifier.testTag("${tag}_${l.code}"))
            }
        }
    }
}

@Composable
private fun TranslatePane() {
    val app = LsbApp.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var fromCode by rememberSaveable { mutableStateOf<String?>(null) }
    var toCode by rememberSaveable { mutableStateOf("en") }
    var att by remember { mutableStateOf<ChatEngine.Attachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    var out by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var modelId by remember { mutableStateOf(app.llm.translatorId) }
    val to = Translator.byCode(toCode)!!
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); tick++ } }
    val installed = remember(tick) { app.llm.installed() }
    // The microphone (v0.3.2): Whisper listens for the "From" language, or works it out when that is Detect.
    var micProblem by remember { mutableStateOf<String?>(null) }
    val mic = rememberMic(app, onHeard = { heard -> text = (text.trim() + " " + heard).trim() }, onProblem = { micProblem = it })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Type, speak or paste text, or attach a picture or PDF and its text is read first. Translated on this phone.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LanguageMenu("From", Translator.byCode(fromCode), true, "tr_from", { fromCode = it?.code }, Modifier.weight(1f))
            FilledTonalIconButton(enabled = fromCode != null, onClick = { val f = fromCode; fromCode = toCode; toCode = f ?: "en" }, modifier = Modifier.testTag("tr_swap")) {
                Text("\u21C4", style = MaterialTheme.typography.titleMedium)
            }
            LanguageMenu("To", to, false, "tr_to", { toCode = it!!.code }, Modifier.weight(1f))
        }
        AttachRow(att) { a ->
            att = a; error = null
            if (a != null) scope.launch {
                info = "Reading the text in ${a.name}..."
                runCatching { withContext(Dispatchers.IO) { app.chat.textOf(a) } }
                    .onSuccess { t -> text = t; info = if (t.isBlank()) null else "Text read from ${a.name}. Check it, then translate."; if (t.isBlank()) error = "No text could be read from ${a.name}." }
                    .onFailure { error = it.message; info = null }
            }
        }
        OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Text to translate") }, modifier = Modifier.fillMaxWidth().testTag("tr_input"), minLines = 4,
            trailingIcon = { MicButton(mic, "tr", enabled = !busy) },
            shape = MaterialTheme.shapes.large,
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
        MicBar(app, mic, "tr") { fromCode ?: "" }
        micProblem?.let { Notice(it, error = true) }
        info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        // Which model translates (v0.3.3): one compact drop-down that opens over the page, so its choices are always in view
        // (the tester on his S26, Dec 24: "It says change, but nothing offers as a choice"). The translators come first,
        // then any other model on the phone; one not on the phone says its download size and is downloaded below.
        TranslatorMenu(app, modelId, installed.map { it.id }.toSet()) { id -> modelId = id; app.llm.translatorId = id }
        val trModel = LlmCatalog.byId(modelId)
        val st = remember(tick) { app.llm.state }
        if (trModel != null && trModel.id !in installed.map { it.id }) {
            if (st.running && st.model == trModel.id) {
                DownloadBar(st.bytesDone, st.bytesTotal, shortName(trModel), "tr_dl") { app.llm.cancelInstall() }
            } else {
                Notice("${trModel.displayName.substringBefore(" (")} is not on this phone yet (${gb(trModel.bytes)} download, checked against its SHA-256).")
                Button(enabled = !st.running, onClick = { app.llm.startDownload(trModel) }, modifier = Modifier.testTag("tr_download")) { Text("Download ${gb(trModel.bytes)}") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!busy) Button(enabled = text.isNotBlank(), modifier = Modifier.weight(1f).height(52.dp).testTag("tr_go"), onClick = {
                busy = true; out = ""; error = null
                val src = text; val from = Translator.byCode(fromCode)
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { app.chat.translate(src, null, from, to, modelId) { so -> out = so } } }
                        .onSuccess { (r, p) ->
                            if (r == null) error = p else {
                                out = r.text
                                info = (if (r.detected) "Detected ${r.from.english}. " else "") +
                                    (if (r.generateMillis > 0) String.format(Locale.US, "%.1f tokens per second, %.0f s.", r.outputTokens * 1000.0 / r.generateMillis, r.millis / 1000.0) else "")
                            }
                        }.onFailure { error = it.message ?: it.toString() }
                    busy = false
                }
            }) { Icon(painterResource(R.drawable.ic_translate), contentDescription = null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Translate") }
            else OutlinedButton(onClick = { app.chat.stop() }, modifier = Modifier.weight(1f).height(52.dp).testTag("tr_stop")) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Stop")
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Notice(it, error = true) }
        if (out.isNotBlank()) SectionCard {
            Pill(to.english + if (to.native != to.english) " \u00B7 ${to.native}" else "", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            // Arabic is shown right to left.
            SelectionContainer {
                Text(out, style = MaterialTheme.typography.bodyLarge.copy(textDirection = if (to.rtl) TextDirection.Rtl else TextDirection.Content),
                    textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth().testTag("tr_output"))
            }
            // Read aloud in the target language, Copy and Share (v0.3.2, the tester's ask).
            if (!busy) TextActions(app, out, "tr", lang = to.code, shareTitle = "Share the translation")
        }
    }
}

/** Search Hugging Face for GGUF models and add one to the library. Sends the search words to Hugging Face, only when searching. */
@Composable
fun HuggingFaceSection(app: LsbApp, tick: Int) {
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<HuggingFace.RepoHit>>(emptyList()) }
    var repo by remember { mutableStateOf<HuggingFace.RepoInfo?>(null) }
    var files by remember { mutableStateOf<HuggingFace.Files?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val st = remember(tick) { app.llm.state }
    val ram = app.llm.deviceRamBytes
    fun open(id: String) {
        busy = true; error = null; files = null; repo = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { HfClient.info(id).let { it to HfClient.files(it) } } }
                .onSuccess { (i, f) -> repo = i; files = f }.onFailure { error = it.message ?: it.toString() }
            busy = false
        }
    }
    // Part of the Answer models card since v0.3.3 (it was a card of its own).
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Search for any other model this app can run. Searching sends your search words to Hugging Face; nothing else is sent. A model you add is loaded when you tap Use, so you see at once whether it runs here.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        fun search() {
            if (q.isBlank() || busy) return
            keyboard?.hide()
            val repoName = HuggingFace.repoFrom(q)
            if (repoName != null) open(repoName) else {
                busy = true; error = null; repo = null; files = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { HfClient.search(q) } }.onSuccess { hits = it; if (it.isEmpty()) error = "No GGUF models found for \"$q\"." }
                        .onFailure { error = "Could not reach Hugging Face: " + (it.message ?: it.toString()) }
                    busy = false
                }
            }
        }
        // The keyboard's Search key searches too, so the button need not be found under the keyboard.
        OutlinedTextField(value = q, onValueChange = { q = it }, label = { Text("Search, or a repository name (owner/name)") }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth().testTag("hf_query"))
        // A start for beginners: models the app has been checked with that fit this phone's memory; a tap opens the repository.
        val starters = remember(ram) {
            LlmCatalog.builtIn.filter { !it.translationOnly && PhoneAdvisor.fit(it.main.bytes + (it.projector?.bytes ?: 0), ram) == PhoneAdvisor.Fit.FITS }
                .distinctBy { it.main.repo }.take(8)
        }
        if (starters.isNotEmpty() && repo == null) {
            Text("Popular models that fit this phone", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("hf_starters"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                starters.forEach { m ->
                    SuggestionChip(onClick = { q = m.main.repo; search() }, modifier = Modifier.testTag("hf_starter_${m.id}"),
                        label = { Text(m.displayName.substringBefore(" with").substringBefore(" (") + " \u00B7 " + gb(m.main.bytes + (m.projector?.bytes ?: 0)), maxLines = 1) })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = q.isNotBlank() && !busy, modifier = Modifier.testTag("hf_search"), onClick = { search() }) { Text("Search") }
            if (repo != null) OutlinedButton(onClick = { repo = null; files = null }) { Text("Back to results") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Notice(it, error = true) }
        notice?.let { Notice(it) }
        val r = repo; val f = files
        if (r != null && f != null) {
            Text(r.id, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("hf_repo"))
            val runs = r.architecture?.let { LlamaArchitectures.supports(it) }
            Text(listOfNotNull(r.architecture?.let { "Architecture $it" + if (runs == false) ", which this app cannot run yet" else "" },
                r.license?.let { "licence $it" }, "${r.downloads} downloads").joinToString(", "), style = MaterialTheme.typography.bodySmall)
            if (r.gated) Notice("This repository needs a Hugging Face sign-in to download, which the app does not do.", error = true)
            if (f.choices.isEmpty()) Notice("No single-file GGUF model here." + if (f.split.isNotEmpty()) " Its files are split into parts, which the app does not download yet." else "")
            f.choices.firstOrNull()?.projector?.let { Text("Picture reading: ${it.path} (${gb(it.bytes)}) is added with the model.", style = MaterialTheme.typography.bodySmall) }
                ?: Text("Text only: this repository has no picture part (mmproj).", style = MaterialTheme.typography.bodySmall)
            f.choices.forEach { c ->
                val total = c.file.bytes + (c.projector?.bytes ?: 0)
                val fit = PhoneAdvisor.fit(total, ram)
                Card(Modifier.fillMaxWidth().testTag("hf_file_${c.file.path}"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // The size and the quantization's short name first; the file name on one line and the explanation
                        // on a tap (the tester's S26, Dec 24: long explanations under every file filled the screen).
                        Text((c.quant?.name ?: "GGUF") + " · " + gb(total), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(when (fit) {
                            PhoneAdvisor.Fit.FITS -> "Fits this phone"
                            PhoneAdvisor.Fit.TIGHT -> "Fits, but uses most of the free memory"
                            PhoneAdvisor.Fit.TOO_LARGE -> "Too large for this phone's memory"
                        }, style = MaterialTheme.typography.bodySmall, color = if (fit == PhoneAdvisor.Fit.TOO_LARGE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(c.file.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        var why by remember(c.file.path) { mutableStateOf(false) }
                        c.quant?.let { q ->
                            Text(if (why) q.plain else "What does ${q.name} mean?", style = MaterialTheme.typography.bodySmall,
                                color = if (why) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { why = !why }.testTag("hf_quant_${c.file.path}"))
                        }
                        val added = LlmCatalog.byId(HuggingFace.modelId(r.id, c.file.path))
                        when {
                            added != null && app.llm.isInstalled(added) -> Pill("In the library")
                            st.running && st.model == HuggingFace.modelId(r.id, c.file.path) ->
                                DownloadBar(st.bytesDone, st.bytesTotal, null, "hf_dl") { app.llm.cancelInstall() }
                            else -> Button(enabled = !st.running && !r.gated && runs != false && fit != PhoneAdvisor.Fit.TOO_LARGE && c.file.sha256 != null,
                                modifier = Modifier.testTag("hf_add_${c.file.path}"), onClick = {
                                    runCatching { HuggingFace.toModel(r, c) }.onSuccess { m -> if (app.llm.addFromHuggingFace(m)) notice = "Downloading ${m.displayName}. It is checked against Hugging Face's SHA-256 when done." }
                                        .onFailure { error = it.message }
                                }) { Text("Add and download") }
                        }
                        val whyNot = when {
                            added != null && app.llm.isInstalled(added) -> null
                            st.running && st.model != HuggingFace.modelId(r.id, c.file.path) -> "Wait: another download is running. Stop it, or wait until it ends."
                            r.gated -> "Needs a Hugging Face sign-in, which the app does not do."
                            runs == false -> "This model's kind does not run in this app yet."
                            fit == PhoneAdvisor.Fit.TOO_LARGE -> "Too large for this phone's memory."
                            c.file.sha256 == null -> "Hugging Face gives no checksum for this file, so it cannot be checked after download."
                            else -> null
                        }
                        whyNot?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("hf_why_${c.file.path}")) }
                    }
                }
            }
        } else hits.forEach { h ->
            Column(Modifier.fillMaxWidth().clickable { open(h.id) }.padding(vertical = 6.dp).testTag("hf_hit_${h.id}")) {
                Text(h.id, style = MaterialTheme.typography.bodyLarge)
                Text(listOfNotNull("${h.downloads} downloads", h.architecture?.let { if (h.runnable == false) "$it (cannot run here)" else it },
                    h.params?.let { String.format(Locale.US, "%.1fB parameters", it / 1e9) }, if (h.gated) "needs sign-in" else null).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = if (h.runnable == false || h.gated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}


private fun countOf(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"

/**
 * What DT-OCR read, as drawn (drawing 9 of Jan 2): text, tables as tables and formulas as math. The page is built from
 * the text's blocks with every word escaped (OcrMarkdown.toHtml), so nothing the model wrote runs; KaTeX, kept in the
 * app's assets, draws the formulas. The viewer loads nothing from the network.
 */
@Composable
private fun TablesView(md: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    fun hex(c: Color) = String.format(Locale.US, "#%06X", (c.value shr 32).toLong() and 0xFFFFFF)
    val body = remember(md) { io.github.jalam1001.lsb.inference.OcrMarkdown.toHtml(md) }
    val page = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<link rel=\"stylesheet\" href=\"katex.min.css\"><script src=\"katex.min.js\"></script><script src=\"contrib/auto-render.min.js\"></script>" +
        "<style>body{margin:0;padding:0 2px;font:16px/1.45 sans-serif;color:${hex(cs.onSurface)};background:transparent}p{margin:0 0 8px}p.h{font-weight:600}" +
        "table{border-collapse:collapse;width:100%;box-sizing:border-box;font-size:14px;margin:6px 0 10px}td,th{border:1px solid ${hex(cs.outline)};padding:5px 7px;text-align:left}" +
        "th{background:${hex(cs.surfaceContainerHighest)};font-weight:600}td.n{text-align:right}.f{overflow-x:auto;margin:6px 0 10px}</style></head><body>" +
        body + "<script>try{renderMathInElement(document.body,{delimiters:[{left:'\\\\[',right:'\\\\]',display:true}],throwOnError:false,trust:false})}catch(e){}" +
        "setTimeout(function(){Lsb.height(document.body.scrollHeight)},50)</script></body></html>"
    var heightPx by remember(md) { mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.ui.viewinterop.AndroidView(factory = { ctx ->
        android.webkit.WebView(ctx).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.blockNetworkLoads = true
            settings.allowContentAccess = false
            settings.allowFileAccess = false
            isVerticalScrollBarEnabled = false
            addJavascriptInterface(object {
                @android.webkit.JavascriptInterface fun height(px: Float) { post { heightPx = (px * resources.displayMetrics.density).toInt() } }
            }, "Lsb")
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?) = true
            }
        }
    }, update = { w ->
        if (w.tag != md) { w.tag = md; w.loadDataWithBaseURL("file:///android_asset/katex/", page, "text/html", "utf-8", null) }
    }, modifier = modifier.fillMaxWidth().then(if (heightPx > 0) Modifier.height(with(density) { heightPx.toDp() }) else Modifier.heightIn(min = 48.dp)))
}
