package io.github.jalam1001.lsb.app

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.model.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Folders (v0.3.3 rebuild). The tester on his Galaxy S26, Dec 24: the page felt "slapped together", the file
 * access was hidden ("why does it have to hide? That should be the very top thing"), and some controls showed
 * but did not work. Every path a person can take was walked through first:
 *   no access -> nothing else can work, so access is step 1 at the top and nothing that needs it is shown;
 *   no search models -> indexing cannot run, so step 2 downloads them right here, with progress and Stop;
 *   no folders -> step 3 points to the folder chips below;
 *   all ready -> step 4, Index now, is the one main button; while it runs it shows progress and Stop.
 * A step that is done shows a tick and folds to one line. Modelled on the step-by-step setup that Google Photos
 * (backup of device folders) and Files by Google (storage access) show before their lists.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun FoldersStepsScreen(onGoSetup: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = LsbApp.of(context)
    var tick by remember { mutableIntStateOf(0) }
    var path by rememberSaveable { mutableStateOf("") }
    var typePath by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var undo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
    val granted = remember(tick) { Environment.isExternalStorageManager() }
    val roots = remember(tick) { app.brain.roots() }
    val p = remember(tick) { app.brain.progress() }
    val ms = remember(tick) { app.models.state }
    val modelsReady = remember(tick) { app.models.textReady() && app.models.visualReady() }
    val stats = remember(tick / 3) { runCatching { app.brain.stats() }.getOrNull() }
    val indexed = (stats?.files ?: 0) > 0

    fun add(location: String) {
        val f = File(location.trim().trimEnd('/'))
        message = when {
            location.isBlank() -> "Type a folder path."
            !f.isDirectory -> "That folder does not exist or cannot be read."
            app.storageRoots().none { f.absolutePath == it || f.absolutePath.startsWith("$it/") } -> "Choose a folder in shared storage."
            else -> { app.brain.store.addRoot(f.absolutePath, f.name.ifEmpty { f.absolutePath }); path = ""
                "Added ${f.name}. " + if (modelsReady) "Tap Index now at the top to read its files." else "Next, get the search models (step 2 at the top)." }
        }
        undo = null; tick++
    }
    fun allowAccess() = context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ---- The four steps, at the top until all are done.
        SectionCard("Get started", if (granted && modelsReady && roots.isNotEmpty() && indexed) null else "Four steps, once. Each one says what it needs.",
            modifier = Modifier.testTag("folders_steps")) {
            Step(1, "Allow file access", granted,
                if (granted) "Allowed: the app reads your folders and never changes or uploads a file." else "Android asks you to switch on All files access for Second Brain. Download and the top folders cannot be added without it.") {
                if (!granted) Button(onClick = { allowAccess() }, modifier = Modifier.testTag("grant_access")) { Text("Allow file access") }
            }
            Step(2, "Get the search models", modelsReady,
                if (modelsReady) "Installed: text, pictures and text in pictures." else "About 180 MB, downloaded once; after that indexing works offline.") {
                when {
                    modelsReady -> {}
                    ms.running -> DownloadBar(ms.bytesDone, ms.bytesTotal, "Search models", "steps_models") { app.models.cancelInstall() }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { app.models.startDownload() }, modifier = Modifier.testTag("steps_models_download")) { Text("Download models") }
                        TextButton(onClick = onGoSetup) { Text("More in Setup") }
                    }
                }
                if (!modelsReady && !ms.running) ms.error?.let { Notice("The last download failed: $it", error = true) }
            }
            Step(3, "Add your folders", roots.isNotEmpty(),
                if (roots.isNotEmpty()) "${roots.size} folder${if (roots.size == 1) "" else "s"} added." else if (granted) "Pick folders below: Download, Documents, DCIM and others are one tap each." else "Available after step 1.") {}
            val canIndex = granted && modelsReady && roots.isNotEmpty()
            Step(4, "Index", indexed && !p.running,
                when {
                    p.running && p.phase == "describing" -> "Describing pictures: ${p.described + p.describeFailed} of ${p.toDescribe}."
                    p.running -> "Reading files: ${p.processed} of ${p.toProcess}."
                    !canIndex -> "Available after steps " + listOfNotNull("1".takeIf { !granted }, "2".takeIf { !modelsReady }, "3".takeIf { roots.isEmpty() }).joinToString(" and ") + "."
                    p.finishedAtMillis != null -> "Last run: ${p.indexed} indexed, ${p.unchanged} unchanged, ${p.failed} failed" + (if (p.cancelled) ", stopped" else "") + ". Index again after adding files."
                    else -> "Reads the files in your folders. It runs in the background with a notification."
                }) {
                if (p.running) {
                    val (done, total) = if (p.phase == "describing") (p.described + p.describeFailed).toLong() to p.toDescribe.toLong() else p.processed.toLong() to p.toProcess.toLong()
                    LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.current?.substringAfterLast('/') ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("progress"))
                        OutlinedButton(onClick = { app.brain.cancelIndexing() }, modifier = Modifier.testTag("index_stop"),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
                    }
                } else if (canIndex) Button(onClick = { BrainService.start(context, BrainService.ACTION_INDEX); tick++ }, modifier = Modifier.testTag("index")) {
                    Text(if (indexed) "Index again" else "Index now")
                }
                p.recentErrors.takeIf { it.isNotEmpty() && !p.running }?.let {
                    Text("Files that could not be read:\n" + it.takeLast(3).joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        // ---- Your folders.
        if (roots.isNotEmpty() || message != null || undo != null) SectionCard("Your folders") {
            roots.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val name = r.location.substringAfterLast('/').ifEmpty { r.location }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("root_$name"))
                        Text(r.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("folder_more_$name")) { Icon(Icons.Filled.MoreVert, contentDescription = "More for $name") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                            DropdownMenuItem(text = { Text("Remove from the index") }, modifier = Modifier.testTag("remove_root_$name"), onClick = {
                                menu = false
                                // Files are dropped off the main thread: a large folder has many passages and vectors.
                                scope.launch { val n = withContext(Dispatchers.Default) { app.brain.removeRoot(r.id) }
                                    message = "Removed $name and its $n indexed files. Your files themselves are untouched."; undo = r.location; tick++ }
                            })
                        }
                    }
                }
            }
            message?.let { Notice(it, modifier = Modifier.testTag("folders_message")) }
            undo?.let { u -> TextButton(onClick = { add(u) }, modifier = Modifier.testTag("undo_remove")) { Text("Undo: add ${u.substringAfterLast('/')} again") } }
        }

        // ---- Add folders: only once the app may read them (step 1).
        if (granted) SectionCard("Add folders") {
            val base = Environment.getExternalStorageDirectory()
            val common = listOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music").map { File(base, it) }.filter { it.isDirectory }
            val have = roots.map { it.location }.toSet()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                common.forEach { d ->
                    val added = d.absolutePath in have
                    FilterChip(selected = added, onClick = { if (!added) add(d.absolutePath) }, enabled = !added,
                        label = { Text(d.name, maxLines = 1, softWrap = false) },
                        leadingIcon = if (added) { { Icon(Icons.Filled.Check, contentDescription = "added", modifier = Modifier.size(18.dp)) } } else null,
                        modifier = Modifier.testTag("quick_${d.name}"))
                }
            }
            FolderBrowser(app.storageRoots(), have, onAdd = { add(it) })
            TextButton(onClick = { typePath = !typePath }, modifier = Modifier.testTag("type_path")) { Text(if (typePath) "Hide" else "Type a folder path") }
            if (typePath) {
                OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("Folder path") },
                    placeholder = { Text("/storage/emulated/0/Documents") }, modifier = Modifier.fillMaxWidth().testTag("folder_path"), singleLine = true)
                Button(onClick = { add(path) }, enabled = path.isNotBlank(), modifier = Modifier.testTag("add_folder")) { Text("Add") }
            }
        }

        // ---- What is in the index.
        if (stats != null && indexed) SectionCard("In the index") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Every kind of file has its tile, so the tiles add up to the files (the tester's S26, Dec 26: audio and video were
                // missing). Apps and other files show only when there are some.
                (listOf("files" to stats.files, "documents" to (stats.byCategory[Category.DOCUMENT] ?: 0), "pictures" to (stats.byCategory[Category.IMAGE] ?: 0),
                    "audio" to (stats.byCategory[Category.AUDIO] ?: 0), "videos" to (stats.byCategory[Category.VIDEO] ?: 0)) +
                    listOf("apps" to (stats.byCategory[Category.APK] ?: 0), "other" to (stats.byCategory[Category.OTHER] ?: 0)).filter { it.second > 0 }).forEach { (key, n) ->
                    // One of a kind reads "1 document", not "1 documents".
                    val label = if (n == 1) mapOf("files" to "file", "documents" to "document", "pictures" to "picture", "videos" to "video", "apps" to "app")[key] ?: key else key
                    Column(Modifier.widthIn(min = 88.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp).testTag("stat_$key")) {
                        Text("$n", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                    }
                }
            }
            var details by remember { mutableStateOf(false) }
            Text(if (details) "Hide details" else "Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(MaterialTheme.shapes.small).clickable { details = !details }.padding(vertical = 2.dp).testTag("stats_details"))
            if (details) Text(
                "${stats.files} files: " + Category.entries.joinToString(", ") { "${stats.byCategory[it] ?: 0} ${it.label}" } +
                    ".\nChunks ${stats.chunks}, text vectors ${stats.vectors["text"] ?: 0}, visual vectors ${stats.vectors["visual"] ?: 0}." +
                    "\nDatabase ${"%.1f".format(stats.databaseBytes / 1e6)} MB.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("stats"))
        }
    }
}

/** One step: its number (a tick once done), name and one line; its action under it while it is not done. */
@Composable
private fun Step(n: Int, title: String, done: Boolean, line: String, action: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("step_$n"), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (done) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Filled.Check, contentDescription = "done", tint = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.size(18.dp))
            else Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag(if (done) "step_${n}_done" else "step_${n}_open"))
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action()
        }
    }
}
