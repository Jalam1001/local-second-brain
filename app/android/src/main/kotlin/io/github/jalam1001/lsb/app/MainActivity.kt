package io.github.jalam1001.lsb.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings as AndroidSettings
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.jalam1001.lsb.engine.AnswerMode
import io.github.jalam1001.lsb.engine.QueryResult
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.retrieval.Answer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BrainService.start(this)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { App() }
    }

    // All files access may have been granted while the app was away: take up models kept in shared storage.
    override fun onResume() { super.onResume(); LsbApp.of(this).adoptModels() }
}

// Larger type throughout, as requested: body text 18 sp, titles 22 sp.
private val big = Typography().let { t ->
    t.copy(
        bodyLarge = t.bodyLarge.copy(fontSize = 19.sp, lineHeight = 27.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 17.sp, lineHeight = 24.sp),
        titleLarge = t.titleLarge.copy(fontSize = 24.sp),
        titleMedium = t.titleMedium.copy(fontSize = 20.sp),
        labelLarge = t.labelLarge.copy(fontSize = 17.sp),
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun App() {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme(), typography = big) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        Scaffold(
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            topBar = {
                Column(Modifier.statusBarsPadding()) {
                    // Scrollable: with large system text the four names did not fit ("Folders", "Compa" cut off on a phone).
                    ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                        listOf("Ask", "Folders", "Compare", "Setup").forEachIndexed { i, label ->
                            Tab(selected = tab == i, onClick = { tab = i }, modifier = Modifier.testTag("tab_${label.lowercase()}"),
                                // One line per tab: with four tabs, 19 sp wrapped "Folders" and "Compare" on a phone.
                                text = { Text(label, fontSize = 17.sp, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) { 0 -> AskScreen(); 1 -> FoldersScreen(); 2 -> CompareScreen(); else -> SetupScreen() }
            }
        }
    }
}

@Composable
private fun AskScreen() {
    val app = LsbApp.of(LocalContext.current)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<QueryResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var describing by remember { mutableStateOf(0) }
    // Stop while pictures are described or the answer is written (phone test of v0.2.0: a long answer
    // over a book-length PDF had no way to be interrupted). The search results stay.
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var stopped by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun run() {
        if (text.isBlank() || busy) return
        // Hide the keyboard so the answer and results are visible.
        focus.clearFocus(); keyboard?.hide()
        busy = true
        stop.set(false); stopped = false
        scope.launch {
            val cats = filter?.let { Category.parse(it) }?.let { setOf(it) }
            // First the results and the summary of what was found and where, then the local model's answer.
            var found = withContext(Dispatchers.Default) { runCatching { app.brain.query(text, "ui", cats, mode = AnswerMode.SUMMARY) }.getOrNull() }
            result = found
            // Pictures among the first results that have no description yet are described now, then the search runs
            // again so the descriptions count and show on the cards.
            // In folder mode every picture of the folder without a description is described, five at a time,
            // and the list is refreshed after each five; Stop ends it.
            val folderMode = found?.answerKind == "folder"
            val toDescribe = if (folderMode) found?.undescribed.orEmpty() else found?.hits?.take(3)?.filter { h ->
                h.file.category == Category.IMAGE && h.evidence.none { it.chunk.locator == io.github.jalam1001.lsb.indexing.Indexer.DESCRIPTION }
            }?.map { it.file.id }.orEmpty()
            if (toDescribe.isNotEmpty() && app.llm.describeStatus() == "on") {
                describing = toDescribe.size
                var any = false
                for ((i, id) in toDescribe.withIndex()) {
                    if (stop.get()) break
                    if (withContext(Dispatchers.Default) { runCatching { app.brain.describePicture(id) }.getOrNull() } != null) any = true
                    describing--
                    if (any && (i % 5 == 4 || i == toDescribe.lastIndex || stop.get())) {
                        found = withContext(Dispatchers.Default) { runCatching { app.brain.query(text, "ui", cats, mode = AnswerMode.SUMMARY) }.getOrNull() } ?: found
                        result = found
                        any = false
                    }
                }
                describing = 0
            }
            val ready = found
            if (ready != null && ready.hits.isNotEmpty() && !ready.aboutPrevious && ready.answerKind != "folder" && app.llm.ready() && !stop.get()) {
                writing = true; partial = ""
                val written = withContext(Dispatchers.Default) {
                    runCatching { app.brain.writeAnswer(ready, AnswerMode.LLM) { t -> if (t.isNotEmpty()) scope.launch { partial = t }; !stop.get() } }.getOrNull()
                }
                if (stop.get()) result = ready else if (written != null) result = written
                writing = false
            }
            if (stop.get()) stopped = true
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().testTag("query"),
            label = { Text("Ask about your files") },
            placeholder = { Text("Find everything I have about neural networks") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { run() }),
            singleLine = false, maxLines = 3,
        )
        Row(Modifier.padding(top = 8.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf<Pair<String?, String>>(null to "All", "document" to "Docs", "image" to "Images", "audio" to "Audio", "video" to "Video", "apk" to "APKs").forEach { (key, label) ->
                FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label, fontSize = 15.sp, maxLines = 1, softWrap = false) },
                    modifier = Modifier.testTag("filter_${key ?: "all"}"))
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { run() }, enabled = !busy, modifier = Modifier.padding(vertical = 8.dp).testTag("ask")) {
                Text(if (writing) "Writing answer..." else if (describing > 0) "Describing pictures..." else if (busy) "Searching..." else "Ask")
            }
            if (busy && (writing || describing > 0)) {
                OutlinedButton(onClick = { stop.set(true) }, enabled = !stop.get(), modifier = Modifier.testTag("stop_answer")) { Text("Stop") }
            }
        }
        if (stopped && !busy) Text("You stopped the answer. The results below are from search.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("answer_stopped"))
        val r = result
        if (r != null) {
            LazyColumn(Modifier.fillMaxSize().testTag("results"), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column {
                        val shown = if (writing && partial.isNotBlank()) partial else r.answer
                        Text(shown, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("answer").padding(bottom = 4.dp))
                        val how = when {
                            writing -> "The local model is writing an answer from the results below."
                            r.answerKind == "llm" -> "Written on this device by ${LlmCatalog.byId(r.rag?.modelId)?.displayName?.substringBefore(" (") ?: "the local model"} from the numbered results below. [n] is result n.${if (r.rag?.addedCitations?.isNotEmpty() == true) " The model wrote no result numbers, so the app added them by matching words." else ""} (${"%.1f".format(r.tookMillis / 1000.0)} s${r.rag?.stats?.takeIf { it.outputTokens > 0 }?.let { ", %.1f tokens per second".format(it.outputTokensPerSecond) } ?: ""})"
                            r.answerKind == "folder" -> "Every file of the folder, described from what the index holds: picture descriptions, text read in pictures, document text (${r.tookMillis} ms)." +
                                (if (r.undescribed.isNotEmpty() && describing == 0 && !busy) " Ask again to describe the pictures that have none yet." else "")
                            else -> "Summary of what you have and where, from the ${r.hits.size} results below (${r.tookMillis} ms)." + (r.llmNote?.let { " Note: $it." } ?: "")
                        }
                        Text(how, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("answer_kind"))
                        if (r.answerKind == "llm" && r.summary != r.answer)
                            Text(r.summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp).testTag("summary"))
                    }
                }
                itemsIndexed(r.hits) { i, hit ->
                    Card(Modifier.fillMaxWidth().testTag("result_$i")) {
                        Column(Modifier.padding(12.dp)) {
                            Text("[${i + 1}] ${hit.file.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("${hit.file.category.label} · ${hit.file.format.uppercase()} · relevance %.2f".format(hit.score) + if (hit.score < io.github.jalam1001.lsb.retrieval.Answer.WEAK) " · weak match" else "",
                                style = MaterialTheme.typography.bodyMedium)
                            Text(hit.file.location, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            hit.evidence.firstOrNull { it.matchedBy != "attached" }?.let { ev ->
                                val where = ev.chunk.locator?.let { " ($it)" } ?: ""
                                Text("Matched by ${ev.matchedBy.replace('_', ' ')}, from ${Answer.provenance(ev.chunk.sourceType)}$where",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // What the passage says; for a picture, its description and the text read from it.
                            hit.evidence.filter { it.chunk.text.isNotBlank() }.take(2).forEach { ev ->
                                val label = when (ev.chunk.locator) {
                                    io.github.jalam1001.lsb.indexing.Indexer.DESCRIPTION -> "Description: "
                                    io.github.jalam1001.lsb.extraction.image.ImageExtractor.TEXT_IN_PICTURE -> "Text in the picture: "
                                    else -> ""
                                }
                                Text(label + ev.chunk.text.take(240), style = MaterialTheme.typography.bodyMedium, maxLines = 4,
                                    modifier = Modifier.padding(top = 4.dp).testTag("evidence_${i}_${ev.chunk.locator ?: "text"}"))
                            }
                            TextButton(onClick = { openFile(context, hit.file.location) }) { Text("Open") }
                        }
                    }
                }
            }
        }
    }
}

private fun openFile(context: android.content.Context, location: String) {
    val f = File(location)
    val uri = try { FileProvider.getUriForFile(context, context.packageName + ".files", f) } catch (e: Exception) { return }
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) { }
}

/** Maps a document-tree URI (primary:Documents/x) to a filesystem path. */
private fun treeToPath(uri: Uri): String? {
    val id = uri.lastPathSegment ?: return null
    val colon = id.indexOf(':'); if (colon < 0) return null
    val vol = id.substring(0, colon); val rel = id.substring(colon + 1)
    val base = if (vol == "primary") Environment.getExternalStorageDirectory().absolutePath else "/storage/$vol"
    return if (rel.isEmpty()) base else "$base/$rel"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoldersScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = LsbApp.of(context)
    var tick by remember { mutableIntStateOf(0) }
    var path by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
    val granted = remember(tick) { Environment.isExternalStorageManager() }
    val roots = remember(tick) { app.brain.roots() }
    val p = remember(tick) { app.brain.progress() }
    val stats = remember(tick / 3) { runCatching { app.brain.stats() }.getOrNull() }

    fun add(location: String) {
        val f = File(location.trim().trimEnd('/'))
        message = when {
            location.isBlank() -> "Type a folder path or choose a folder."
            !f.isDirectory -> "That folder does not exist or cannot be read."
            app.storageRoots().none { f.absolutePath == it || f.absolutePath.startsWith("$it/") } -> "Choose a folder in shared storage."
            else -> { app.brain.store.addRoot(f.absolutePath, f.name.ifEmpty { f.absolutePath }); path = ""; "Added ${f.absolutePath}" }
        }
        tick++
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { treeToPath(it) }?.let { add(it) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!granted) {
            Text("Second Brain needs \"All files access\" to read the folders you choose. It only reads them and never changes or uploads your files.")
            Button(onClick = {
                context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)))
            }, modifier = Modifier.testTag("grant_access")) { Text("Allow all files access") }
        }
        Text("Folders to index", style = MaterialTheme.typography.titleLarge)
        if (roots.isEmpty()) Text("No folders yet.")
        roots.forEach { r ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(r.location, Modifier.weight(1f))
                TextButton(onClick = {
                    // Files are dropped off the main thread: a large folder has many passages and vectors.
                    scope.launch { val n = withContext(Dispatchers.Default) { app.brain.removeRoot(r.id) }; message = "Removed ${r.location} and its $n indexed files."; tick++ }
                }, modifier = Modifier.testTag("remove_root")) { Text("Remove") }
            }
        }
        // Android's own folder picker refuses Download and the top of internal storage ("Can't use this
        // folder", phone test of v0.1.1). The app has All files access, so it lists folders itself.
        if (granted) {
            Text("Common folders", style = MaterialTheme.typography.titleMedium)
            val base = Environment.getExternalStorageDirectory()
            val common = listOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music").map { File(base, it) }.filter { it.isDirectory }
            val have = roots.map { it.location }.toSet()
            // Buttons wrap to the next line as needed, each name on one line (phone test of v0.2.0: in rows of
            // three the third button was cut off and "Music" broke in two).
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                common.forEach { d ->
                    val added = d.absolutePath in have
                    OutlinedButton(onClick = { if (!added) add(d.absolutePath) }, enabled = !added, modifier = Modifier.testTag("quick_${d.name}")) {
                        Text(if (added) "${d.name} added" else d.name, maxLines = 1, softWrap = false)
                    }
                }
            }
            FolderBrowser(app.storageRoots(), have, onAdd = { add(it) })
        }
        OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("Folder path") },
            placeholder = { Text("/storage/emulated/0/Documents") }, modifier = Modifier.fillMaxWidth().testTag("folder_path"), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { add(path) }, modifier = Modifier.testTag("add_folder")) { Text("Add") }
            OutlinedButton(onClick = { picker.launch(null) }) { Text("Android's folder picker") }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        HorizontalDivider()
        val ready = app.models.textReady() && app.models.visualReady()
        if (!ready) Text("Install the models on the Setup tab before indexing.", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { BrainService.start(context, BrainService.ACTION_INDEX); tick++ }, enabled = ready && granted && roots.isNotEmpty() && !p.running,
                modifier = Modifier.testTag("index")) { Text("Index now") }
            OutlinedButton(onClick = { app.brain.cancelIndexing() }, enabled = p.running) { Text("Cancel") }
        }
        val progressText = if (p.running && p.phase == "describing") "Describing pictures: ${p.described + p.describeFailed} of ${p.toDescribe}." +
            (p.lastDescribeMillis?.let { " The last one took ${it / 1000} s." } ?: "") + (p.current?.let { "\nNow: ${it.substringAfterLast('/')}" } ?: "")
        else if (p.running) "Indexing (${p.phase}): ${p.processed} of ${p.toProcess} files. Indexed ${p.indexed}, failed ${p.failed}, unsupported ${p.unsupported}." +
            (p.current?.let { "\nNow: ${it.substringAfterLast('/')}" } ?: "")
        else if (p.finishedAtMillis != null) "Last run: scanned ${p.scanned}, new ${p.added}, changed ${p.modified}, unchanged ${p.unchanged}, removed ${p.removed}, " +
            "indexed ${p.indexed}, failed ${p.failed}, unsupported ${p.unsupported}" + (if (p.toDescribe > 0) ", pictures described ${p.described} of ${p.toDescribe}" else "") +
            (if (p.cancelled) " (cancelled)" else "") + ". Took ${(p.elapsedMillis ?: 0) / 1000} s."
        else "Not indexed yet."
        Text(progressText, modifier = Modifier.testTag("progress"))
        if (p.running && p.phase == "describing" && p.toDescribe > 0) LinearProgressIndicator(progress = { (p.described + p.describeFailed).toFloat() / p.toDescribe }, modifier = Modifier.fillMaxWidth())
        else if (p.running && p.toProcess > 0) LinearProgressIndicator(progress = { p.processed.toFloat() / p.toProcess }, modifier = Modifier.fillMaxWidth())
        p.recentErrors.takeIf { it.isNotEmpty() }?.let { Text("Recent problems:\n" + it.takeLast(5).joinToString("\n"), style = MaterialTheme.typography.bodySmall) }
        HorizontalDivider()
        if (stats != null) {
            Text("Index", style = MaterialTheme.typography.titleLarge)
            Text(
                "${stats.files} files: " + Category.entries.joinToString(", ") { "${stats.byCategory[it] ?: 0} ${it.label}" } +
                    ".\nChunks ${stats.chunks}, text vectors ${stats.vectors["text"] ?: 0}, visual vectors ${stats.vectors["visual"] ?: 0}." +
                    "\nDatabase ${"%.1f".format(stats.databaseBytes / 1e6)} MB.",
                modifier = Modifier.testTag("stats"),
            )
        }
    }
}

@Composable
private fun SetupScreen() {
    val context = LocalContext.current
    val app = LsbApp.of(context)
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
    val st = remember(tick) { app.models.state }
    val textOk = remember(tick) { app.models.textReady() }
    val visOk = remember(tick) { app.models.visualReady() }
    val ocrOk = remember(tick) { app.models.ocrReady() }
    var importPath by rememberSaveable { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath + "/Download/local-second-brain-models") }
    var apiOn by remember { mutableStateOf(app.settings.apiEnabled) }
    var token by remember { mutableStateOf(app.settings.apiToken) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Models", style = MaterialTheme.typography.titleLarge)
        Text("Text model (all-MiniLM-L6-v2): " + if (textOk) "installed" else "not installed", modifier = Modifier.testTag("model_text"))
        Text("Image model (CLIP ViT-B/32): " + if (visOk) "installed" else "not installed", modifier = Modifier.testTag("model_visual"))
        Text("Text reader for pictures and scanned pages (PP-OCRv5): " + if (ocrOk) "installed" else "not installed, download the models again to add it", modifier = Modifier.testTag("model_ocr"))
        if (st.running && st.source == "found on phone") Text("Checking models kept on this phone from an earlier install")
        Text("They run on this device. They are downloaded once (about ${io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes / 1_000_000} MB, checked against pinned SHA-256 checksums); after that the app works fully offline.",
            style = MaterialTheme.typography.bodyMedium)
        if (st.running) {
            Text("Installing ${st.currentFile ?: ""}: ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB")
            LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { app.models.cancelInstall() }) { Text("Cancel") }
        } else {
            st.error?.let { Text("Last attempt failed: $it", color = MaterialTheme.colorScheme.error) }
            Button(onClick = { app.models.startDownload() }, enabled = !(textOk && visOk && ocrOk), modifier = Modifier.testTag("download_models")) { Text("Download models") }
            OutlinedTextField(value = importPath, onValueChange = { importPath = it }, label = { Text("Or import from folder") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(onClick = { app.models.startImport(File(importPath)) }, enabled = !(textOk && visOk && ocrOk)) { Text("Import models") }
        }
        HorizontalDivider()
        AnswerModelSection(app, tick)
        HorizontalDivider()
        Text("Local REST API", style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Serve on 127.0.0.1:${app.settings.apiPort} (this device only)", Modifier.weight(1f))
            Switch(checked = apiOn, onCheckedChange = { apiOn = it; app.settings.apiEnabled = it; BrainService.start(context, BrainService.ACTION_RESTART_API) })
        }
        OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Access token (optional)") },
            supportingText = { Text("When set, requests must send: Authorization: Bearer <token>") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(onClick = { app.settings.apiToken = token; BrainService.start(context, BrainService.ACTION_RESTART_API) }) { Text("Save token") }
        BrainService.apiError?.let { Text("API problem: $it", color = MaterialTheme.colorScheme.error) }
        HorizontalDivider()
        Text("Privacy", style = MaterialTheme.typography.titleLarge)
        Text("Your files are only read, never modified, moved or uploaded. The index stays in this app's private storage and is excluded from backups. With All files access the models are kept in the LocalSecondBrain folder so they survive an uninstall; that folder is not indexed. The only network use is the one-time model downloads; answers are written on this device.",
            style = MaterialTheme.typography.bodyMedium)
        Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnswerModelSection(app: LsbApp, tick: Int) {
    val st = remember(tick) { app.llm.state }
    val installed = remember(tick) { app.llm.installed().map { it.id }.toSet() }
    var selected by remember { mutableStateOf(app.llm.selectedId) }
    LaunchedEffect(tick) { selected = app.llm.selectedId }
    var enabled by remember { mutableStateOf(app.llm.enabled) }
    var describe by remember { mutableStateOf(app.llm.describePictures) }
    var importPath by rememberSaveable { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath + "/Download") }
    Text("Answer model (optional)", style = MaterialTheme.typography.titleLarge)
    Text("A language model that runs on this device and writes the answer from the files that search found, naming each file. Search works without it. " +
        "Suggested for this device: ${app.llm.recommended.displayName}.",
        style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Write answers with the model", Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = { enabled = it; app.llm.enabled = it }, modifier = Modifier.testTag("llm_enabled"))
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Describe pictures while indexing (models that read pictures; slow, best while charging)", Modifier.weight(1f))
        Switch(checked = describe, onCheckedChange = { describe = it; app.llm.describePictures = it }, modifier = Modifier.testTag("llm_describe"))
    }
    Text("Picture descriptions: " + app.llm.describeStatus(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("describe_status"))
    // One drop-down lists every answer model with where it stands: In use, Available (on this phone) or Download from source.
    fun standing(m: LlmCatalog.LlmModel) = when {
        m.id in installed && m.id == selected -> "In use"
        m.id in installed -> "Available"
        st.running && st.model == m.id -> "Installing"
        else -> "Download from source"
    }
    var expanded by remember { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf(selected) }
    val sm = LlmCatalog.byId(shown) ?: LlmCatalog.models.first()
    // The model list opens in place, downward, and pushes the rest of the page down, so every
    // model is visible and the page scrolls through them (a pop-up menu opened upward on phones
    // and covered models: phone test of v0.1.1).
    OutlinedCard(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().testTag("llm_menu")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Answer model", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(sm.displayName + " (" + standing(sm) + ")", style = MaterialTheme.typography.bodyLarge)
            }
            Text(if (expanded) "\u25B2" else "\u25BC", style = MaterialTheme.typography.titleMedium)
        }
    }
    if (expanded) {
        Card(Modifier.fillMaxWidth().testTag("llm_list")) {
            Column(Modifier.padding(vertical = 6.dp)) {
                LlmCatalog.families.forEach { fam ->
                    Text(fam, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).testTag("llm_family_$fam"))
                    LlmCatalog.models.filter { it.family == fam }.forEach { m ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                expanded = false; shown = m.id
                                // Picking a model that is on the phone puts it in use; one to download is shown below with its Download button.
                                if (m.id in installed && m.id != selected) { selected = m.id; app.llm.selectedId = m.id }
                            }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("llm_item_${m.id}"),
                        ) {
                            Text(m.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = if (m.id == sm.id) FontWeight.Bold else FontWeight.Normal)
                            Text(standing(m) + if (m.id !in installed) ", ${m.bytes / 1_000_000} MB" else "", style = MaterialTheme.typography.bodyMedium,
                                color = if (m.id in installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    LlmCatalog.models.filter { it.id == sm.id }.forEach { m ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.displayName, style = MaterialTheme.typography.titleMedium)
                Text("${m.bytes / 1_000_000} MB, ${m.license}. ${m.note}", style = MaterialTheme.typography.bodyMedium)
                Text(standing(m), modifier = Modifier.testTag("llm_state_${m.id}"))
                if (st.running && st.model == m.id) {
                    Text("${st.phase ?: ""} ${st.file ?: ""} ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB")
                    LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { app.llm.cancelInstall() }) { Text("Cancel") }
                } else if (m.id in installed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (m.id != selected) Button(onClick = { selected = m.id; app.llm.selectedId = m.id }, modifier = Modifier.testTag("llm_use_${m.id}")) { Text("Use") }
                        OutlinedButton(onClick = { app.llm.remove(m) }) { Text("Remove from phone") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { app.llm.startDownload(m) }, enabled = !st.running, modifier = Modifier.testTag("llm_download_${m.id}")) { Text("Download") }
                        OutlinedButton(onClick = { app.llm.startImport(m, File(importPath)) }, enabled = !st.running) { Text("Import") }
                    }
                }
            }
        }
    }
    val usedMb = remember(tick) { (LlmCatalog.models.filter { it.id in installed }.sumOf { it.bytes } +
        (if (app.models.missingFiles().isEmpty()) io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes else 0L)) / 1_000_000 }
    Text("Models on this phone use $usedMb MB. Remove a model you no longer test to free its space.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("models_storage"))
    if (st.running && st.source == "found on phone") Text("Checking models kept on this phone from an earlier install: ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB", modifier = Modifier.testTag("llm_adopting"))
    Text("Models are kept in " + (app.sharedModels("answer")?.absolutePath ?: "this app's private storage (allow All files access to keep them when the app is uninstalled)") + ".",
        style = MaterialTheme.typography.bodySmall)
    if (!st.running) st.error?.let { Text("Last attempt failed: $it", color = MaterialTheme.colorScheme.error) }
    OutlinedTextField(value = importPath, onValueChange = { importPath = it }, label = { Text("Import from (file or folder)") },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
}

/** The test bench: the same questions and pictures for every chosen model, with time, speed, memory and the person's ratings. */
@Composable
private fun CompareScreen() {
    val context = LocalContext.current
    val app = LsbApp.of(context)
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val st = remember(tick) { app.bench.state }
    val installed = remember(tick) { app.llm.installed() }
    var chosen by rememberSaveable { mutableStateOf(setOf<String>()) }
    var questions by rememberSaveable { mutableStateOf(io.github.jalam1001.lsb.rag.ModelBench.DEFAULT_QUESTIONS.joinToString("\n")) }
    var pictures by rememberSaveable { mutableStateOf("2") }
    var shownId by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val reports = remember(tick / 5, refresh) { app.bench.list().map { it.nameWithoutExtension } }
    val reportId = shownId ?: reports.firstOrNull()
    val report = remember(reportId, refresh, st.running) { reportId?.let { app.bench.read(it) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Compare models", style = MaterialTheme.typography.titleLarge)
        Text("Every chosen model answers the same questions from the same search results and describes the same pictures. Time, speed and memory are measured on this phone; you rate the answers. Results are kept in ${app.bench.dir().absolutePath}.",
            style = MaterialTheme.typography.bodyMedium)
        if (installed.isEmpty()) Text("Install answer models in Setup first.", color = MaterialTheme.colorScheme.error)
        installed.forEach { m ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = m.id in chosen, onCheckedChange = { c -> chosen = if (c) chosen + m.id else chosen - m.id }, modifier = Modifier.testTag("bench_pick_${m.id}"))
                Text(m.displayName.substringBefore(" ("), style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedTextField(value = questions, onValueChange = { questions = it }, label = { Text("Questions, one per line") }, modifier = Modifier.fillMaxWidth().testTag("bench_questions"))
        OutlinedTextField(value = pictures, onValueChange = { pictures = it.filter(Char::isDigit).take(2) }, label = { Text("Pictures to describe") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        if (st.running) {
            Text("Running: ${st.step ?: ""} (${st.done} of ${st.total})", modifier = Modifier.testTag("bench_progress"))
            LinearProgressIndicator(progress = { if (st.total > 0) st.done.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { app.bench.cancel() }) { Text("Stop") }
        } else {
            st.error?.let { Text("Last run failed: $it", color = MaterialTheme.colorScheme.error) }
            Button(onClick = { if (app.bench.start(chosen.toList(), questions.lines(), pictures.toIntOrNull() ?: 0)) shownId = null },
                enabled = chosen.isNotEmpty(), modifier = Modifier.testTag("bench_run")) { Text("Run comparison") }
            Text("Each model takes a few minutes on a phone; keep the screen on and the phone charging.", style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        if (report != null) {
            Text("Results " + (reportId ?: ""), style = MaterialTheme.typography.titleMedium)
            val summary = report.optJSONArray("summary")
            for (i in 0 until (summary?.length() ?: 0)) {
                val s = summary!!.getJSONObject(i)
                val name = LlmCatalog.byId(s.getString("model"))?.displayName?.substringBefore(" (") ?: s.getString("model")
                val line = if (!s.optBoolean("loaded")) "$name: did not load" else buildString {
                    append("$name: ${s.optInt("answers")} of ${s.optInt("answers_asked")} answered")
                    if (!s.isNull("answer_ms_median")) append(", ${"%.0f".format(s.getLong("answer_ms_median") / 1000.0)} s each")
                    if (!s.isNull("output_tokens_per_s_median")) append(", ${s.getDouble("output_tokens_per_s_median")} tokens per second")
                    if (s.optInt("descriptions") > 0) append(", ${s.optInt("descriptions")} pictures at ${"%.0f".format(s.optLong("describe_ms_median") / 1000.0)} s each")
                    if (!s.isNull("peak_memory_mb")) append(", up to ${s.getLong("peak_memory_mb")} MB")
                    if (s.optInt("rated") > 0) append(". Your score ${s.optInt("rating_score")} from ${s.optInt("rated")} ratings")
                    append(".")
                }
                Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("bench_summary_$i"))
            }
            val rows = report.optJSONArray("rows")
            for (i in 0 until (rows?.length() ?: 0)) {
                val r = rows!!.getJSONObject(i)
                if (r.getString("kind") == "load") continue
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val name = LlmCatalog.byId(r.getString("model"))?.displayName?.substringBefore(" (") ?: r.getString("model")
                        Text((if (r.getString("kind") == "describe") "Picture ${r.getString("input")}" else r.getString("input")) + " - $name", style = MaterialTheme.typography.titleSmall)
                        Text(if (r.optBoolean("ok")) r.optString("text") else "No answer: " + r.optString("error"), style = MaterialTheme.typography.bodyMedium)
                        Text("${"%.1f".format(r.optLong("ms") / 1000.0)} s" + (if (r.optDouble("output_tokens_per_s") > 0) ", ${r.optDouble("output_tokens_per_s")} tokens per second" else "") +
                            ", ${r.optLong("peak_memory_mb")} MB", style = MaterialTheme.typography.bodySmall)
                        val rating = if (r.isNull("rating")) null else r.getInt("rating")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1 to "Good", 0 to "So-so", -1 to "Wrong").forEach { (v, label) ->
                                FilterChip(selected = rating == v, onClick = { app.bench.rate(reportId!!, i, if (rating == v) null else v); refresh++ }, label = { Text(label) })
                            }
                        }
                    }
                }
            }
            if (reports.size > 1) {
                Text("Earlier runs", style = MaterialTheme.typography.titleSmall)
                reports.forEach { id -> TextButton(onClick = { shownId = id; refresh++ }) { Text(id) } }
            }
        }
    }
}

/** Browses shared storage with the app's All files access, so any folder, Download included, can be added. */
@Composable
private fun FolderBrowser(volumes: List<String>, added: Set<String>, onAdd: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var dir by rememberSaveable { mutableStateOf(volumes.firstOrNull() ?: "/storage/emulated/0") }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.testTag("browse_folders")) { Text(if (open) "Close folder list" else "Browse all folders") }
    if (!open) return
    val here = File(dir)
    val subdirs = remember(dir) { here.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.sortedBy { it.name.lowercase() } ?: emptyList() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(dir, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("browse_here"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val isVolume = dir in volumes
                if (!isVolume) OutlinedButton(onClick = { dir = here.parent ?: dir }, modifier = Modifier.testTag("browse_up")) { Text("Up") }
                Button(onClick = { onAdd(dir) }, enabled = dir !in added, modifier = Modifier.testTag("browse_add")) { Text(if (dir in added) "Added" else "Add this folder") }
            }
            if (volumes.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                volumes.forEach { v -> TextButton(onClick = { dir = v }) { Text(if (v.startsWith("/storage/emulated")) "Internal storage" else File(v).name) } }
            }
            if (subdirs.isEmpty()) Text("No folders inside.", style = MaterialTheme.typography.bodyMedium)
            subdirs.forEach { d ->
                Text("\u25B8 " + d.name + (if (d.absolutePath in added) "  (added)" else ""), style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().clickable { dir = d.absolutePath }.padding(vertical = 8.dp).testTag("browse_dir_${d.name}"))
            }
        }
    }
}
