@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.github.jalam1001.lsb.app

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.hf.HuggingFace
import io.github.jalam1001.lsb.hf.LlamaArchitectures
import io.github.jalam1001.lsb.hf.Quant
import io.github.jalam1001.lsb.rag.LlmCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/*
 * The models pages (v0.3.3), built to the menu map and the ten drawings the tester approved on Dec 25 ("Yes, build it").
 * He had found the old page "filled with text", with Add and Remove scattered and switching models hidden. The rules:
 *  - every model is one kind of row everywhere: its full name with quantization, then its size and whether it reads
 *    pictures, and one action on the right that matches where it stands: Download, Stop while downloading, Use once on the
 *    phone, a tick when in use;
 *  - Remove is only in a row's ⋮ menu, and asks first;
 *  - a tap on any row opens the same Details panel;
 *  - a button that cannot be pressed says why, right under it.
 * Screens: Models (the model in use, what is on the phone, the search models, Add a model), Add a model (Suggested and
 * Hugging Face tabs), a Hugging Face repository's files, Cloud models.
 */

private const val LIMIT_BYTES = 4_000_000_000L   // the tester's limit: no model over 4 GB is suggested
private fun gb(b: Long) = if (b < 1_000_000_000L) String.format(Locale.US, "%.0f MB", b / 1e6) else String.format(Locale.US, "%.1f GB", b / 1e9)

/** A model's full name with its quantization, as the tester asked ("you need to know what level of quantization"). */
internal fun fullName(m: LlmCatalog.LlmModel): String {
    val base = shortName(m).replace(" Instruct", "")
    val q = Quant.of(m.main.file)?.name
    return if (q == null || base.uppercase().contains(q.uppercase())) base else "$base $q"
}

private fun kindLine(m: LlmCatalog.LlmModel, app: LsbApp) = gb(m.bytes) + " · " + when {
    m.translationOnly -> if (m.id == app.llm.translatorId) "Translator, used in Translate" else "Translator"
    m.vision -> "Reads pictures"
    else -> "Text only"
} + if (m.fromHuggingFace) " · Hugging Face" else ""

/** Pages of the models area; null is Setup itself. */
object ModelsNav { const val HOME = "home"; const val ADD = "add"; const val CLOUD = "cloud" }

/** The one line on Setup's Models row. */
fun modelsRowSummary(app: LsbApp): String {
    val ls = app.llm.state
    val on = app.llm.installed().filter { !it.translationOnly }
    val used = LlmCatalog.byId(app.llm.selectedId)?.takeIf { app.llm.isInstalled(it) && !it.translationOnly }
    return when {
        ls.running && ls.source != "found on phone" -> "Downloading " + (LlmCatalog.byId(ls.model)?.let { fullName(it) } ?: "a model")
        used != null -> fullName(used) + " in use · " + on.size + " on this phone"
        else -> "No answer model yet"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ModelsPages(page: String, onNav: (String?) -> Unit) {
    val app = LsbApp.of(androidx.compose.ui.platform.LocalContext.current)
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(700); tick++ } }
    // A Hugging Face repository opened from the Add a model page, and the Details panel.
    var repoId by rememberSaveable { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<Detail?>(null) }
    val back: () -> Unit = {
        when {
            page == ModelsNav.ADD && repoId != null -> repoId = null
            page == ModelsNav.ADD || page == ModelsNav.CLOUD -> onNav(ModelsNav.HOME)
            else -> onNav(null)
        }
    }
    BackHandler { back() }
    val loadState = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    val use: (LlmCatalog.LlmModel) -> Unit = { m ->
        app.llm.selectedId = m.id
        loadState[m.id] = "loading"
        scope.launch {
            val ok = withContext(Dispatchers.IO) { app.llm.loadModel(m) != null }
            loadState[m.id] = if (ok) "ready" else "Did not load on this phone: " + (app.llm.lastLoadError ?: "unknown error")
        }
    }
    var topMenu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val title = when {
        page == ModelsNav.ADD && repoId != null -> repoId!!.substringAfter('/').removeSuffix("-GGUF").removeSuffix("-gguf")
        page == ModelsNav.ADD -> "Add a model"
        page == ModelsNav.CLOUD -> "Cloud models"
        else -> "Models"
    }
    Scaffold(
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag("models_page_$page"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = back, modifier = Modifier.testTag("models_back")) {
                        Icon(if (page == ModelsNav.ADD && repoId == null) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (page == ModelsNav.HOME) Box {
                        IconButton(onClick = { topMenu = true }, modifier = Modifier.testTag("models_more")) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                        TopMenu(app, topMenu, onDismiss = { topMenu = false }, onPick = { topMenu = false; if (it == "cloud") onNav(ModelsNav.CLOUD) else dialog = it })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        bottomBar = {
            if (page == ModelsNav.HOME) Surface(color = MaterialTheme.colorScheme.background) {
                Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Button(onClick = { onNav(ModelsNav.ADD) }, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("add_model")) {
                        Icon(Icons.Filled.Add, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Add a model")
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                when (page) {
                    ModelsNav.ADD -> AddModelPage(app, tick, repoId, onRepo = { repoId = it }, onDetails = { details = it }, use = use)
                    ModelsNav.CLOUD -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) { CloudSection(app, tick) }
                    else -> ModelsHome(app, tick, loadState, use, onDetails = { details = it })
                }
            }
        }
    }
    details?.let { d -> DetailsSheet(app, tick, d, loadState, use, onDismiss = { details = null }) }
    when (dialog) {
        "import" -> ImportDialog(app) { dialog = null }
        "where" -> WhereDialog(app) { dialog = null }
    }
}

/** What the Details panel shows: a model, the search models, or a Hugging Face file. */
sealed class Detail {
    data class Model(val m: LlmCatalog.LlmModel, val sameAs: LlmCatalog.LlmModel? = null) : Detail()
    data class HfFile(val repo: HuggingFace.RepoInfo, val choice: HuggingFace.Choice) : Detail()
    object Search : Detail()
}

// ---------------------------------------------------------------- the one model row

/** One row: icon, name, a line under it, an optional reason or progress, the action, and an optional ⋮. */
@Composable
private fun ModelRowUi(name: String, sub: String, icon: Int?, vector: ImageVector? = null, tag: String, onClick: (() -> Unit)?,
                       label: String? = null, why: String? = null, whyTag: String? = null, selected: Boolean = false,
                       progress: Pair<Long, Long>? = null, progressTag: String? = null,
                       action: @Composable () -> Unit = {}, menu: (@Composable () -> Unit)? = null, body: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(22.dp))
            else if (vector != null) Icon(vector, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            label?.let { Text(it.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.tertiary) }
            // Two lines at most, so the quantization at the end of a name is never cut off.
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (body != null) body()
            else if (progress != null) {
                val (done, total) = progress
                val frac = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                Text("${gb(done)} of ${gb(total)} · ${(frac * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.let { m -> progressTag?.let { m.testTag(it) } ?: m })
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
            } else Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)   // never cut: the S26 at a larger font showed "Reads pictures · Hu…" (Dec 25)
            why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp).let { m -> whyTag?.let { m.testTag(it) } ?: m }) }
        }
        Spacer(Modifier.width(8.dp))
        action()
        if (menu != null) menu() else Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun Tick(tag: String) = Box(Modifier.size(44.dp).testTag(tag), contentAlignment = Alignment.Center) {
    Icon(Icons.Filled.Check, contentDescription = "In use", tint = MaterialTheme.colorScheme.tertiary)
}

@Composable
private fun StopButton(tag: String, onStop: () -> Unit) =
    TextButton(onClick = onStop, modifier = Modifier.testTag(tag), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Column { content() }
    }

@Composable
private fun Heading(text: String, right: String? = null, tag: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        right?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.let { m -> tag?.let { m.testTag(it) } ?: m }) }
    }
}

private fun iconOf(m: LlmCatalog.LlmModel) = when {
    m.translationOnly -> R.drawable.ic_translate
    m.vision -> R.drawable.ic_image
    else -> R.drawable.ic_text_lines
}

/**
 * The action a model has where it stands, and why it cannot be pressed when it cannot. Shared by every list, so a model
 * looks and behaves the same in each.
 */
private data class Standing(val kind: String, val why: String?)

private fun standing(app: LsbApp, m: LlmCatalog.LlmModel, st: LlmManager.InstallState, ram: Long, free: Long): Standing {
    val on = app.llm.isInstalled(m)
    return when {
        st.running && st.model == m.id -> Standing("downloading", null)
        on && m.translationOnly -> Standing("translator", null)
        on && m.id == app.llm.selectedId -> Standing("inuse", null)
        on -> Standing("use", null)
        PhoneAdvisor.fit(m.bytes, ram) == PhoneAdvisor.Fit.TOO_LARGE ->
            Standing("blocked", "Needs about ${gb(PhoneAdvisor.memoryNeed(m.bytes))} of memory; this phone can give about ${gb(PhoneAdvisor.budget(ram))}")
        free > 0 && m.bytes + 300_000_000L > free -> Standing("blocked", "Needs ${gb(m.bytes)} free storage; this phone has ${gb(free)}")
        st.running -> Standing("blocked", "Available when the current download ends")
        PhoneAdvisor.fit(m.bytes, ram) == PhoneAdvisor.Fit.TIGHT -> Standing("download", "Fits, but uses most of the free memory")
        else -> Standing("download", null)
    }
}

@Composable
private fun ActionFor(app: LsbApp, m: LlmCatalog.LlmModel, s: Standing, use: (LlmCatalog.LlmModel) -> Unit) {
    when (s.kind) {
        "downloading" -> StopButton("llm_dl_${m.id}_stop") { app.llm.cancelInstall() }
        "inuse" -> Tick("llm_inuse_${m.id}")
        "use" -> FilledTonalButton(onClick = { use(m) }, modifier = Modifier.testTag("llm_use_${m.id}")) { Text("Use") }
        "translator" -> {}
        "blocked" -> OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.testTag("llm_download_${m.id}")) { Text("Download") }
        else -> OutlinedButton(onClick = { app.llm.startDownload(m) }, modifier = Modifier.testTag("llm_download_${m.id}")) { Text("Download") }
    }
}

// ---------------------------------------------------------------- screen 1: Models

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelsHome(app: LsbApp, tick: Int, loadState: MutableMap<String, String>, use: (LlmCatalog.LlmModel) -> Unit, onDetails: (Detail) -> Unit) {
    val st = remember(tick) { app.llm.state }
    val phone = remember(tick / 10) { phoneOf(app) }
    val onPhone = remember(tick) { app.llm.installed() }
    val answer = onPhone.filter { !it.translationOnly }
    val selected = app.llm.selectedId
    val leftovers = remember(tick / 10) { app.llm.leftovers() }
    var removing by remember { mutableStateOf<LlmCatalog.LlmModel?>(null) }
    var removingLeftovers by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
        // The model in use: a drop-down of every answer model on the phone.
        var open by remember { mutableStateOf(false) }
        val current = LlmCatalog.byId(selected)?.takeIf { app.llm.isInstalled(it) && !it.translationOnly }
        ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (answer.isNotEmpty()) open = it }) {
            OutlinedTextField(value = current?.let { fullName(it) } ?: "None yet: add a model below", onValueChange = {}, readOnly = true,
                label = { Text("Model in use") }, singleLine = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag("llm_menu"))
            ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                answer.forEach { m ->
                    DropdownMenuItem(text = {
                        Column { Text(fullName(m), style = MaterialTheme.typography.bodyLarge); Text(kindLine(m, app), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }, trailingIcon = { if (m.id == selected) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = { open = false; if (m.id != selected) use(m) }, modifier = Modifier.testTag("llm_item_${m.id}"))
                }
            }
        }
        loadState[selected]?.takeIf { it != "loading" && it != "ready" }?.let { Notice(it, error = true, modifier = Modifier.padding(top = 6.dp).testTag("llm_load_error_$selected")) }
        // v0.4.1 (the tester's drawing of Dec 26, "build both" on Dec 27): context size of the model in use.
        current?.let { ContextSizeField(app, it, phone.ramBytes) }

        // On this phone: every downloaded model, Hugging Face ones and the translators too.
        val total = onPhone.sumOf { it.bytes } + leftovers.sumOf { it.length() }
        Heading("On this phone", if (onPhone.isEmpty()) null else "${onPhone.size} " + (if (onPhone.size == 1) "model" else "models") + " · ${gb(total)}", "models_storage")
        Group {
            if (onPhone.isEmpty() && leftovers.isEmpty()) Text("No model yet. Tap Add a model.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp).testTag("llm_none"))
            (answer.sortedByDescending { it.id == selected } + onPhone.filter { it.translationOnly }).forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val s = standing(app, m, st, phone.ramBytes, phone.freeStorageBytes)
                ModelRowUi(fullName(m), kindLine(m, app), iconOf(m), tag = "llm_row_${m.id}", onClick = { onDetails(Detail.Model(m)) },
                    selected = s.kind == "inuse", why = when {
                        loadState[m.id] == "loading" -> "Loading…"
                        !st.running && st.model == m.id && st.error != null -> "Last attempt failed: ${st.error}"
                        else -> null
                    },
                    action = { ActionFor(app, m, s, use) },
                    menu = { RowMenu(app, m, s, st.running, use, onDetails = { onDetails(Detail.Model(m)) }, onRemove = { removing = m }) })
            }
            if (leftovers.isNotEmpty()) {
                if (onPhone.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                ModelRowUi("Files no model uses", "${gb(leftovers.sumOf { it.length() })} · " + (if (leftovers.size == 1) "1 file" else "${leftovers.size} files") + " left by an earlier download", null, Icons.Filled.Delete,
                    tag = "leftover_row", onClick = null, menu = {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("leftover_more")) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                                DropdownMenuItem(text = { Text("Remove", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    enabled = !st.running, onClick = { menu = false; removingLeftovers = true }, modifier = Modifier.testTag("leftover_remove"))
                            }
                        }
                    })
            }
        }

        // The search models: one row, the same rules.
        Heading("Search models")
        Group {
            val ms = app.models.state
            val ok = app.models.textReady() && app.models.visualReady() && app.models.ocrReady()
            val parts = listOf(app.models.textReady(), app.models.visualReady(), app.models.ocrReady()).count { it }
            ModelRowUi("Text, picture and OCR", "${gb(io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes)} · $parts of 3 on this phone",
                null, Icons.Filled.Search, tag = "search_row", onClick = { onDetails(Detail.Search) },
                progress = if (ms.running) ms.bytesDone to ms.bytesTotal else null, progressTag = "models_dl_progress",
                why = if (!ms.running) ms.error?.let { "Last attempt failed: $it" } else null,
                action = {
                    when {
                        ms.running -> StopButton("models_dl_stop") { app.models.cancelInstall() }
                        ok -> Tick("search_ready")
                        else -> OutlinedButton(onClick = { app.models.startDownload() }, modifier = Modifier.testTag("download_models")) { Text("Download") }
                    }
                })
        }
        // v0.4.0 (the tester's drawings of Dec 26): picture search model and search storage, both built in by default.
        SearchChoices(app, tick)
        Spacer(Modifier.height(24.dp))
    }
    removing?.let { m ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("Remove ${fullName(m)}?") },
            text = { Text("Its ${gb(m.bytes)} of files are deleted from this phone. You can download it again from Add a model.") },
            confirmButton = { TextButton(onClick = { app.llm.remove(m); removing = null }, modifier = Modifier.testTag("remove_confirm"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }, modifier = Modifier.testTag("remove_cancel")) { Text("Cancel") } },
            modifier = Modifier.semantics { testTagsAsResourceId = true })
    }
    if (removingLeftovers) {
        val files = app.llm.leftovers()
        AlertDialog(onDismissRequest = { removingLeftovers = false },
            title = { Text("Remove files no model uses?") },
            text = { Text((if (files.size == 1) "1 file, ${gb(files.sumOf { it.length() })}, is" else "${files.size} files, ${gb(files.sumOf { it.length() })}, are") + " deleted from this phone: " + files.joinToString(", ") { it.name }) },
            confirmButton = { TextButton(onClick = { app.llm.removeLeftovers(); removingLeftovers = false }, modifier = Modifier.testTag("remove_confirm"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removingLeftovers = false }, modifier = Modifier.testTag("remove_cancel")) { Text("Cancel") } },
            modifier = Modifier.semantics { testTagsAsResourceId = true })
    }
}

@Composable
private fun RowMenu(app: LsbApp, m: LlmCatalog.LlmModel, s: Standing, busy: Boolean, use: (LlmCatalog.LlmModel) -> Unit, onDetails: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("llm_more_${m.id}")) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More for ${fullName(m)}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            if (!m.translationOnly) DropdownMenuItem(text = { Text("Use") }, leadingIcon = { Icon(Icons.Filled.Check, null) }, enabled = s.kind == "use",
                onClick = { menu = false; use(m) }, modifier = Modifier.testTag("llm_menu_use_${m.id}"))
            DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(Icons.Filled.Info, null) }, onClick = { menu = false; onDetails() }, modifier = Modifier.testTag("llm_details_${m.id}"))
            DropdownMenuItem(text = { Text("Remove", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                enabled = !busy, onClick = { menu = false; onRemove() }, modifier = Modifier.testTag("llm_remove_${m.id}"))
        }
    }
}

/** The ⋮ at the top of Models: the switches and the places that were spread over the old cards. */
@Composable
private fun TopMenu(app: LsbApp, open: Boolean, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var enabled by remember { mutableStateOf(app.llm.enabled) }
    var describe by remember { mutableStateOf(app.llm.describePictures) }
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        DropdownMenuItem(text = { Text("Write answers") }, trailingIcon = { Checkbox(checked = enabled, onCheckedChange = null) },
            onClick = { enabled = !enabled; app.llm.enabled = enabled }, modifier = Modifier.testTag("llm_enabled"))
        DropdownMenuItem(text = {
            Column {
                Text("Describe pictures")
                Text(describeLine(app), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("describe_status"))
            }
        }, trailingIcon = { Checkbox(checked = describe, onCheckedChange = null) },
            onClick = { describe = !describe; app.llm.describePictures = describe }, modifier = Modifier.testTag("llm_describe"))
        HorizontalDivider()
        DropdownMenuItem(text = { Text("Import a file or folder") }, onClick = { onPick("import") }, modifier = Modifier.testTag("menu_import"))
        DropdownMenuItem(text = { Text("Where models are kept") }, onClick = { onPick("where") }, modifier = Modifier.testTag("menu_where"))
        DropdownMenuItem(text = { Text("Cloud models") }, onClick = { onPick("cloud") }, modifier = Modifier.testTag("menu_cloud"))
    }
}

private fun describeLine(app: LsbApp): String {
    val m = LlmCatalog.byId(app.llm.selectedId)
    return when (app.llm.describeStatus()) {
        "on" -> "On, with ${m?.let { fullName(it) } ?: "the model in use"}"
        "off" -> "Off"
        "selected model cannot see pictures" -> "The model in use cannot read pictures"
        "model not installed" -> "No model in use yet"
        "answer model switched off" -> "Off while Write answers is off"
        else -> app.llm.describeStatus()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportDialog(app: LsbApp, onDone: () -> Unit) {
    var path by rememberSaveable { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath + "/Download") }
    val choices = remember { listOf<LlmCatalog.LlmModel?>(null) + LlmCatalog.models.filter { !app.llm.isInstalled(it) } }
    var pick by remember { mutableStateOf(choices.getOrNull(1)) }
    var open by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDone, title = { Text("Import a file or folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                    OutlinedTextField(value = pick?.let { fullName(it) } ?: "Search models", onValueChange = {}, readOnly = true, label = { Text("Model") }, singleLine = true,
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth().testTag("import_model"))
                    ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                        choices.forEach { m -> DropdownMenuItem(text = { Text(m?.let { fullName(it) } ?: "Search models") }, onClick = { pick = m; open = false },
                            modifier = Modifier.testTag("import_pick_${m?.id ?: "search"}")) }
                    }
                }
                OutlinedTextField(value = path, onValueChange = { path = it }, label = { Text("File or folder") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("import_path"))
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = {
            val ok = pick?.let { app.llm.startImport(it, File(path)) } ?: app.models.startImport(File(path))
            if (ok) onDone() else problem = "Another download or import is running. Try again when it ends."
        }, modifier = Modifier.testTag("import_go")) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
        modifier = Modifier.semantics { testTagsAsResourceId = true })
}

@Composable
private fun WhereDialog(app: LsbApp, onDone: () -> Unit) {
    AlertDialog(onDismissRequest = onDone, title = { Text("Where models are kept") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Answer models and translators", style = MaterialTheme.typography.labelLarge)
                Text(app.sharedModels("answer")?.absolutePath ?: "This app's private storage", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("where_answer"))
                Text("Search models", style = MaterialTheme.typography.labelLarge)
                Text(app.sharedModels("search")?.absolutePath ?: "This app's private storage", style = MaterialTheme.typography.bodyMedium)
                if (app.sharedModels("answer") == null) Text("Allow All files access to keep them when the app is uninstalled.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } }, modifier = Modifier.semantics { testTagsAsResourceId = true })
}

// ---------------------------------------------------------------- screen 2: Add a model

@Composable
private fun AddModelPage(app: LsbApp, tick: Int, repoId: String?, onRepo: (String?) -> Unit, onDetails: (Detail) -> Unit, use: (LlmCatalog.LlmModel) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    if (repoId != null) { RepoFiles(app, tick, repoId, onDetails, use); return }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = tab == 0, onClick = { tab = 0 }, shape = SegmentedButtonDefaults.itemShape(0, 2), modifier = Modifier.testTag("tab_suggested")) { Text("Suggested") }
            SegmentedButton(selected = tab == 1, onClick = { tab = 1 }, shape = SegmentedButtonDefaults.itemShape(1, 2), modifier = Modifier.testTag("tab_hf")) { Text("Hugging Face") }
        }
        Spacer(Modifier.height(10.dp))
        if (tab == 0) Suggested(app, tick, onDetails, use) else HuggingFaceTab(app, onRepo)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Suggested(app: LsbApp, tick: Int, onDetails: (Detail) -> Unit, use: (LlmCatalog.LlmModel) -> Unit) {
    val st = remember(tick) { app.llm.state }
    val phone = remember(tick / 10) { phoneOf(app) }
    val candidates = LlmCatalog.builtIn.filter { !it.translationOnly && it.bytes <= LIMIT_BYTES }
    val advice = remember(tick / 10) { PhoneAdvisor.advise(phone, candidates) }
    Text("This phone: ${String.format(Locale.US, "%.0f", phone.ramBytes / 1.073741824e9)} GB memory · ${gb(phone.freeStorageBytes)} free",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp).testTag("advice_summary"))
    Spacer(Modifier.height(8.dp))
    val tags = listOfNotNull(advice.best?.let { it.model.id to "Best pick" }, advice.moreAccurate?.let { it.model.id to "More accurate" },
        advice.faster?.let { it.model.id to "Faster" }).toMap()
    val fits = { m: LlmCatalog.LlmModel -> PhoneAdvisor.fit(m.bytes, phone.ramBytes) != PhoneAdvisor.Fit.TOO_LARGE }
    val ordered = tags.keys.mapNotNull { LlmCatalog.byId(it) } +
        candidates.filter { it.id !in tags && fits(it) }.sortedBy { it.bytes } + candidates.filter { it.id !in tags && !fits(it) }.sortedBy { it.bytes }
    var all by rememberSaveable { mutableStateOf(false) }
    // A model that is downloading stays in view with its bar and Stop, also when it was started from the longer list.
    val shown = if (all) ordered else ordered.take(6) + ordered.drop(6).filter { st.running && st.model == it.id }
    Group {
        shown.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            val s = standing(app, m, st, phone.ramBytes, phone.freeStorageBytes)
            ModelRowUi(fullName(m), kindLine(m, app), iconOf(m), tag = if (m.id == advice.best?.model?.id) "advice_best" else "sug_row_${m.id}",
                onClick = { onDetails(Detail.Model(m)) }, label = tags[m.id],
                why = s.why ?: if (s.kind == "use" || s.kind == "inuse") "On this phone" else null, whyTag = "llm_why_${m.id}",
                progress = if (s.kind == "downloading") st.bytesDone to st.bytesTotal else null, progressTag = "llm_dl_${m.id}_progress",
                action = { ActionFor(app, m, s, use) })
        }
        if (ordered.size > 6 && (all || ordered.size > shown.size)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            TextButton(onClick = { all = !all }, modifier = Modifier.fillMaxWidth().testTag("sug_more")) { Text(if (all) "Show fewer" else "Show ${ordered.size - shown.size} more") }
        }
    }
    // The translators are models too; Translate uses the one chosen there.
    Heading("Translators", "Used in Translate")
    Group {
        LlmCatalog.builtIn.filter { it.translationOnly }.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            val s = standing(app, m, st, phone.ramBytes, phone.freeStorageBytes)
            ModelRowUi(fullName(m), kindLine(m, app), iconOf(m), tag = "sug_row_${m.id}", onClick = { onDetails(Detail.Model(m)) },
                why = s.why ?: if (s.kind == "translator") "On this phone" else null, whyTag = "llm_why_${m.id}",
                progress = if (s.kind == "downloading") st.bytesDone to st.bytesTotal else null, progressTag = "llm_dl_${m.id}_progress",
                action = { ActionFor(app, m, s, use) })
        }
    }
}

@Composable
private fun HuggingFaceTab(app: LsbApp, onRepo: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<HuggingFace.RepoHit>>(HfMemo.hits) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    fun search() {
        if (q.isBlank() || busy) return
        keyboard?.hide()
        HuggingFace.repoFrom(q)?.let { onRepo(it); return }
        busy = true; error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { HfClient.search(q) } }
                .onSuccess { hits = it; HfMemo.hits = it; if (it.isEmpty()) error = "No GGUF models found for \"$q\"." }
                .onFailure { error = "Could not reach Hugging Face: " + (it.message ?: it.toString()) }
            busy = false
        }
    }
    OutlinedTextField(value = q, onValueChange = { q = it }, placeholder = { Text("Search, or owner/name") }, singleLine = true,
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (q.isNotBlank()) IconButton(onClick = { search() }, enabled = !busy, modifier = Modifier.testTag("hf_search")) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Search") } },
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
        modifier = Modifier.fillMaxWidth().testTag("hf_query"))
    val ram = app.llm.deviceRamBytes
    val starters = remember(ram) {
        LlmCatalog.builtIn.filter { !it.translationOnly && it.bytes <= LIMIT_BYTES && PhoneAdvisor.fit(it.bytes, ram) == PhoneAdvisor.Fit.FITS }.distinctBy { it.main.repo }.take(8)
    }
    if (starters.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()).testTag("hf_starters"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        starters.forEach { m ->
            androidx.compose.material3.SuggestionChip(onClick = { onRepo(m.main.repo) }, modifier = Modifier.testTag("hf_starter_${m.id}"),
                label = { Text(shortName(m).replace(" Instruct", ""), maxLines = 1) })
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
    error?.let { Notice(it, error = true, modifier = Modifier.padding(top = 10.dp)) }
    if (hits.isNotEmpty()) {
        Heading("Results", "Only what this app can run")
        Group {
            hits.forEachIndexed { i, h ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val cannot = h.runnable == false || h.gated
                ModelRowUi(h.id.replace("/", " / "), listOfNotNull("${h.downloads} downloads", h.params?.let { String.format(Locale.US, "%.1fB", it / 1e9) }).joinToString(" · "),
                    null, Icons.Filled.Search, tag = "hf_hit_${h.id}", onClick = { onRepo(h.id) },
                    why = when { h.gated -> "Needs a Hugging Face sign-in, which the app does not do"; h.runnable == false -> "${h.architecture} models do not run in this app yet"; else -> null },
                    action = { if (!cannot) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
            }
        }
    }
    Text("Searching sends only your search words to Hugging Face.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
}

/** The last search's results, kept while the person looks at a repository and comes back. */
private object HfMemo { var hits: List<HuggingFace.RepoHit> = emptyList() }

@Composable
private fun RepoFiles(app: LsbApp, tick: Int, repoId: String, onDetails: (Detail) -> Unit, use: (LlmCatalog.LlmModel) -> Unit) {
    var repo by remember(repoId) { mutableStateOf<HuggingFace.RepoInfo?>(null) }
    var files by remember(repoId) { mutableStateOf<HuggingFace.Files?>(null) }
    var error by remember(repoId) { mutableStateOf<String?>(null) }
    LaunchedEffect(repoId) {
        runCatching { withContext(Dispatchers.IO) { HfClient.info(repoId).let { it to HfClient.files(it) } } }
            .onSuccess { (i, f) -> repo = i; files = f }.onFailure { error = "Could not reach Hugging Face: " + (it.message ?: it.toString()) }
    }
    val st = remember(tick) { app.llm.state }
    val phone = remember(tick / 10) { phoneOf(app) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp).testTag("hf_repo")) {
        val r = repo; val f = files
        if (r == null || f == null) {
            error?.let { Notice(it, error = true) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        val runs = r.architecture?.let { LlamaArchitectures.supports(it) }
        Heading(r.id.replace("/", " / "), r.license?.let { "Licence: $it" })
        val problem = when {
            r.gated -> "This repository needs a Hugging Face sign-in to download, which the app does not do."
            runs == false -> "${r.architecture} models do not run in this app yet."
            f.choices.isEmpty() -> "No single-file GGUF model here." + if (f.split.isNotEmpty()) " Its files are split into parts, which the app does not download yet." else ""
            else -> null
        }
        problem?.let { Notice(it, error = true, modifier = Modifier.padding(bottom = 8.dp)) }
        if (f.choices.isNotEmpty()) Group {
            f.choices.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                HfFileRow(app, r, c, st, phone, runs, onDetails, use)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A Hugging Face file as a model row. A file that is a built-in model's file acts as that model. */
@Composable
private fun HfFileRow(app: LsbApp, r: HuggingFace.RepoInfo, c: HuggingFace.Choice, st: LlmManager.InstallState, phone: PhoneAdvisor.Phone,
                      runs: Boolean?, onDetails: (Detail) -> Unit, use: (LlmCatalog.LlmModel) -> Unit) {
    val hfId = HuggingFace.modelId(r.id, c.file.path)
    val asModel: LlmCatalog.LlmModel? = app.llm.builtInWithSha(c.file.sha256) ?: LlmCatalog.byId(hfId)
    val total = c.file.bytes + (c.projector?.bytes ?: 0)
    val name = hfName(r, c)
    val sub = gb(total) + " · " + if (c.projector != null) "Reads pictures" else "Text only"
    val tag = "hf_file_${c.file.path}"
    if (asModel != null && (app.llm.isInstalled(asModel) || (st.running && st.model == asModel.id))) {
        val s = standing(app, asModel, st, phone.ramBytes, phone.freeStorageBytes)
        ModelRowUi(name, sub, if (c.projector != null) R.drawable.ic_image else R.drawable.ic_text_lines, tag = tag,
            onClick = { onDetails(Detail.HfFile(r, c)) },
            why = if (s.kind == "downloading") null else "On this phone",
            progress = if (s.kind == "downloading") st.bytesDone to st.bytesTotal else null, progressTag = "hf_dl_progress",
            action = {
                when (s.kind) {
                    "downloading" -> StopButton("hf_dl_stop") { app.llm.cancelInstall() }
                    "inuse" -> Tick("hf_inuse_${c.file.path}")
                    "translator" -> {}
                    else -> FilledTonalButton(onClick = { use(asModel) }, modifier = Modifier.testTag("hf_use_${c.file.path}")) { Text("Use") }
                }
            })
        return
    }
    val fit = PhoneAdvisor.fit(total, phone.ramBytes)
    val why = when {
        r.gated -> "Needs a Hugging Face sign-in, which the app does not do"
        runs == false -> "This kind of model does not run in this app yet"
        c.file.sha256 == null -> "Hugging Face gives no checksum for this file, so it cannot be checked"
        total > LIMIT_BYTES -> "Over 4 GB"
        fit == PhoneAdvisor.Fit.TOO_LARGE -> "Needs about ${gb(PhoneAdvisor.memoryNeed(total))} of memory; this phone can give about ${gb(PhoneAdvisor.budget(phone.ramBytes))}"
        st.running -> "Available when the current download ends"
        fit == PhoneAdvisor.Fit.TIGHT -> "Fits, but uses most of the free memory"
        else -> null
    }
    val can = !r.gated && runs != false && c.file.sha256 != null && total <= LIMIT_BYTES && fit != PhoneAdvisor.Fit.TOO_LARGE && !st.running
    ModelRowUi(name, sub, if (c.projector != null) R.drawable.ic_image else R.drawable.ic_text_lines, tag = tag,
        onClick = { onDetails(Detail.HfFile(r, c)) }, why = why, whyTag = "hf_why_${c.file.path}",
        action = {
            OutlinedButton(onClick = { startHf(app, r, c) }, enabled = can, modifier = Modifier.testTag("hf_add_${c.file.path}")) { Text("Download") }
        })
}

/** A Hugging Face file's name: the model and its quantization, or the file's own last part when the quantization is not one the app names (NVFP4). */
private fun hfName(r: HuggingFace.RepoInfo, c: HuggingFace.Choice): String {
    val base = r.id.substringAfter('/').removeSuffix("-GGUF").removeSuffix("-gguf").removeSuffix("_GGUF")
    val q = c.quant?.name ?: c.file.path.substringAfterLast('/').removeSuffix(".gguf").substringAfterLast('-').takeIf { !base.endsWith(it) }
    return if (q.isNullOrBlank()) base else "$base $q"
}

private fun startHf(app: LsbApp, r: HuggingFace.RepoInfo, c: HuggingFace.Choice): Boolean =
    runCatching { HuggingFace.toModel(r, c) }.getOrNull()?.let { app.llm.addFromHuggingFace(it) } ?: false

// ---------------------------------------------------------------- the Details panel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(app: LsbApp, tick: Int, d: Detail, loadState: Map<String, String>, use: (LlmCatalog.LlmModel) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val st = remember(tick) { app.llm.state }
    val phone = remember(tick / 10) { phoneOf(app) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).testTag("details_sheet")) {
            @Composable fun kv(k: String, v: String, tag: String? = null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).let { m -> tag?.let { m.testTag(it) } ?: m }) {
                    Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.42f))
                    Text(v, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.58f))
                }
            }
            @Composable fun para(k: String, v: String) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp)); Text(v, style = MaterialTheme.typography.bodyMedium)
                }
            }
            val advice = remember { PhoneAdvisor.advise(phone) }
            var sizes by remember { mutableStateOf(false) }
            when (d) {
                is Detail.Search -> {
                    Text("Search models", style = MaterialTheme.typography.headlineSmall)
                    Text("Needed for search; they run on this phone", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    kv("Text (all-MiniLM-L6-v2)", if (app.models.textReady()) "On this phone" else "Not downloaded", "model_text")
                    kv("Pictures (CLIP ViT-B/32)", if (app.models.visualReady()) "On this phone" else "Not downloaded", "model_visual")
                    kv("Text in pictures (PP-OCRv5)", if (app.models.ocrReady()) "On this phone" else "Not downloaded", "model_ocr")
                    kv("Download", gb(io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes) + ", checked against pinned SHA-256 checksums")
                    val ok = app.models.textReady() && app.models.visualReady() && app.models.ocrReady()
                    if (!ok) {
                        Spacer(Modifier.height(12.dp))
                        if (app.models.state.running) OutlinedButton(onClick = { app.models.cancelInstall() }, modifier = Modifier.fillMaxWidth().testTag("details_action")) { Text("Stop") }
                        else Button(onClick = { app.models.startDownload() }, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("details_action")) { Text("Download") }
                    }
                }
                is Detail.Model -> {
                    val m = d.m
                    Text(fullName(m), style = MaterialTheme.typography.headlineSmall)
                    Text(if (m.fromHuggingFace) m.main.repo + " · Hugging Face" else m.family + " · " + m.main.repo, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    kv("Download", gb(m.bytes))
                    kv("Memory it needs", "About ${gb(PhoneAdvisor.memoryNeed(m.bytes))} · " + fitWord(PhoneAdvisor.fit(m.bytes, phone.ramBytes)), "details_fit")
                    kv("Reads pictures", m.projector?.let { "Yes, with ${it.file} (${gb(it.bytes)})" } ?: if (m.translationOnly) "No; translates" else "No")
                    kv("Licence", m.license)
                    Quant.of(m.main.file)?.let { para("What ${it.name} means", it.plain.substringAfter(": ")) }
                    if (m.note.isNotBlank()) para("About it", m.note)
                    val s = standing(app, m, st, phone.ramBytes, phone.freeStorageBytes)
                    Spacer(Modifier.height(16.dp))
                    DetailsButton(app, m, s, use, onDismiss)
                    s.why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
                }
                is Detail.HfFile -> {
                    val r = d.repo; val c = d.choice
                    val total = c.file.bytes + (c.projector?.bytes ?: 0)
                    val builtIn = app.llm.builtInWithSha(c.file.sha256)
                    Text(hfName(r, c), style = MaterialTheme.typography.headlineSmall)
                    Text(r.id + " · Hugging Face", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    kv("Download", gb(total))
                    kv("Memory it needs", "About ${gb(PhoneAdvisor.memoryNeed(total))} · " + fitWord(PhoneAdvisor.fit(total, phone.ramBytes)), "details_fit")
                    kv("Reads pictures", c.projector?.let { "Yes, with ${it.path} (${gb(it.bytes)})" } ?: "No")
                    kv("Licence", r.license ?: "See the model page")
                    kv("Downloads", r.downloads.toString())
                    c.quant?.let { para("What ${it.name} means", it.plain.substringAfter(": ")) }
                    builtIn?.let { para("Same file as", "${fullName(it)}, a suggested model. Downloading it here gets that model, with its own picture-reading file.") }
                    Spacer(Modifier.height(16.dp))
                    val asModel = builtIn ?: LlmCatalog.byId(HuggingFace.modelId(r.id, c.file.path))
                    if (asModel != null && (app.llm.isInstalled(asModel) || (st.running && st.model == asModel.id))) {
                        DetailsButton(app, asModel, standing(app, asModel, st, phone.ramBytes, phone.freeStorageBytes), use, onDismiss)
                    } else {
                        val can = !r.gated && c.file.sha256 != null && total <= LIMIT_BYTES && PhoneAdvisor.fit(total, phone.ramBytes) != PhoneAdvisor.Fit.TOO_LARGE && !st.running
                        Button(onClick = { startHf(app, r, c); onDismiss() }, enabled = can, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("details_action")) { Text("Download") }
                    }
                }
            }
            TextButton(onClick = { sizes = !sizes }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("details_sizes")) { Text(if (sizes) "Hide" else "What do model sizes mean?") }
            if (sizes) {
                Text(advice.sizes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(advice.quantization, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                advice.measured?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (d !is Detail.Search) Text("Searching Hugging Face sends only your search words; a download fetches the file from Hugging Face and checks its SHA-256.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

private fun fitWord(f: PhoneAdvisor.Fit) = when (f) {
    PhoneAdvisor.Fit.FITS -> "Fits this phone"
    PhoneAdvisor.Fit.TIGHT -> "Fits, uses most free memory"
    PhoneAdvisor.Fit.TOO_LARGE -> "Too large for this phone"
}

@Composable
private fun DetailsButton(app: LsbApp, m: LlmCatalog.LlmModel, s: Standing, use: (LlmCatalog.LlmModel) -> Unit, onDismiss: () -> Unit) {
    val mod = Modifier.fillMaxWidth().height(48.dp).testTag("details_action")
    when (s.kind) {
        "downloading" -> OutlinedButton(onClick = { app.llm.cancelInstall() }, modifier = mod, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
        "inuse" -> OutlinedButton(onClick = {}, enabled = false, modifier = mod) { Text("In use") }
        "translator" -> OutlinedButton(onClick = {}, enabled = false, modifier = mod) { Text(if (m.id == app.llm.translatorId) "Used in Translate" else "Choose it in Translate") }
        "use" -> Button(onClick = { use(m); onDismiss() }, modifier = mod) { Text("Use") }
        "blocked" -> Button(onClick = {}, enabled = false, modifier = mod) { Text("Download") }
        else -> Button(onClick = { app.llm.startDownload(m); onDismiss() }, modifier = mod) { Text("Download") }
    }
}

// ---------------------------------------------------------------- v0.4.0: picture search model and search storage

private fun duration(ms: Long): String {
    val min = (ms + 59_999) / 60_000
    return when { min < 60 -> "$min min"; min % 60 == 0L -> "${min / 60} h"; else -> "${min / 60} h ${min % 60} min" }
}

private fun count(n: Int) = String.format(Locale.US, "%,d", n)

/** WeMM's size as drawn: 1.35 GB (one decimal would round it to 1.4). */
private fun gb2(b: Long) = String.format(Locale.US, "%.2f GB", b / 1e9)

/** A read-only field with a name over a smaller second line, as drawn ("CLIP ViT-B/32" over "Built in"). */
@Composable
private fun TwoLineField(label: String, name: String, sub: String, open: Boolean, tag: String, modifier: Modifier) {
    val subColor = MaterialTheme.colorScheme.onSurfaceVariant
    val value = androidx.compose.ui.text.buildAnnotatedString {
        append(name); append("\n")
        pushStyle(androidx.compose.ui.text.SpanStyle(fontSize = MaterialTheme.typography.bodyMedium.fontSize, color = subColor)); append(sub); pop()
    }
    OutlinedTextField(value = androidx.compose.ui.text.input.TextFieldValue(value), onValueChange = {}, readOnly = true, label = { Text(label) },
        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) }, minLines = 2, maxLines = 3,
        textStyle = MaterialTheme.typography.bodyLarge, modifier = modifier.fillMaxWidth().testTag(tag))
}

/** "pictures", "videos" or "audio", as the indexing row names the kind it is on. */
private fun kindWord(k: io.github.jalam1001.lsb.indexing.MediaKind) = when (k) {
    io.github.jalam1001.lsb.indexing.MediaKind.PICTURE -> "pictures"
    io.github.jalam1001.lsb.indexing.MediaKind.VIDEO -> "videos"
    io.github.jalam1001.lsb.indexing.MediaKind.AUDIO -> "audio"
}

@Composable
private fun OptionalTag() = Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
    Text("Optional", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer,
        maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
private fun Help(text: String, tag: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp).testTag(tag))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchChoices(app: LsbApp, tick: Int) {
    val ps = app.pictures
    val picked = ps.picked
    val active = ps.active()
    val dl = ps.install
    val pass = ps.pass.progress
    val ready = ps.filesReady()
    val wemm = io.github.jalam1001.lsb.inference.PictureModels
    val stats = remember(tick / 5) { runCatching { app.brain.store.stats() }.getOrNull() }
    val pictures = stats?.byCategory?.get(io.github.jalam1001.lsb.model.Category.IMAGE) ?: 0
    val videos = stats?.byCategory?.get(io.github.jalam1001.lsb.model.Category.VIDEO) ?: 0
    val sounds = stats?.byCategory?.get(io.github.jalam1001.lsb.model.Category.AUDIO) ?: 0
    val textParts = stats?.vectors?.get(io.github.jalam1001.lsb.model.Spaces.TEXT) ?: 0
    var coverage by remember { mutableStateOf<io.github.jalam1001.lsb.indexing.PictureIndexer.Coverage?>(null) }
    LaunchedEffect(tick / 10, ready) { if (ready) coverage = withContext(Dispatchers.IO) { runCatching { ps.pass.coverage() }.getOrNull() } }
    var sheet by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val preparing = picked == wemm.WEMM && active == wemm.CLIP

    // Picture search
    Spacer(Modifier.height(14.dp))
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        if (active == wemm.WEMM) TwoLineField("Picture search", wemm.WEMM_NAME, "Optional · on this phone", open, "picture_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        else TwoLineField("Picture search", "CLIP ViT-B/32", if (preparing) "Built in · WeMM is being prepared" else "Built in", open, "picture_menu",
            Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = {
                Column { Text("CLIP ViT-B/32", style = MaterialTheme.typography.bodyLarge)
                    Text("Built in · fast · on this phone", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }, leadingIcon = { Icon(painterResource(R.drawable.ic_image), null, tint = MaterialTheme.colorScheme.tertiary) },
                trailingIcon = { if (picked == wemm.CLIP) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; ps.pick(wemm.CLIP) }, modifier = Modifier.testTag("picture_item_clip"))
            DropdownMenuItem(text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(wemm.WEMM_NAME, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false)); Spacer(Modifier.width(8.dp)); OptionalTag() }
                    Text((if (ready) "On this phone" else "${gb2(wemm.wemmBytes)} download") + " · finds the right photo more often · also listens to audio and looks through videos · much slower to index",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, leadingIcon = { Icon(painterResource(if (ready) R.drawable.ic_image else R.drawable.ic_download), null, tint = MaterialTheme.colorScheme.primary) },
                trailingIcon = { if (picked == wemm.WEMM) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; if (ready) ps.pick(wemm.WEMM) else if (!dl.running) sheet = true }, modifier = Modifier.testTag("picture_item_wemm"))
        }
    }

    // WeMM's row: downloading, indexing, stopped or on the phone.
    val showRow = dl.running || ready || (picked == wemm.WEMM && dl.error != null)
    if (!showRow) Help("Finds photos by what they show. CLIP is built in and fast.", "picture_help")
    else {
        Spacer(Modifier.height(12.dp))
        Group {
            val cov = coverage
            // While a pass runs, the counts are those of the kind being indexed (pictures, then videos, then audio).
            val kind = pass.kind ?: io.github.jalam1001.lsb.indexing.MediaKind.PICTURE
            val kindTotals = pass.totals.isNotEmpty()
            val total = if (pass.running) (if (kindTotals) pass.totals[kind] ?: 0 else pass.alreadyIndexed + pass.total) else cov?.pictures ?: pictures
            val doneNow = if (pass.running) (if (kindTotals) pass.indexed[kind] ?: 0 else pass.alreadyIndexed + pass.done) else cov?.indexed ?: 0
            when {
                dl.running -> ModelRowUi(wemm.WEMM_NAME, "Downloading", R.drawable.ic_image, tag = "wemm_row", onClick = null,
                    progress = dl.bytesDone to dl.bytesTotal, progressTag = "wemm_dl_progress",
                    action = { StopButton("wemm_dl_stop") { ps.cancelDownload() } })
                pass.running -> ModelRowUi(wemm.WEMM_NAME, "", R.drawable.ic_image, tag = "wemm_row", onClick = null,
                    why = null, action = { StopButton("wemm_stop") { ps.stopPass() } }, body = {
                        Text("Indexing ${kindWord(kind)} · ${count(doneNow)} of ${count(total)}", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("wemm_progress"))
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (total > 0) doneNow.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
                        Spacer(Modifier.height(4.dp))
                        val order = io.github.jalam1001.lsb.indexing.MediaKind.values().filter { (pass.totals[it] ?: 0) > 0 }
                        val doneKinds = order.filter { it.ordinal < kind.ordinal }.map { kindWord(it).replaceFirstChar(Char::uppercase) + " done" }
                        val nextKinds = order.filter { it.ordinal > kind.ordinal }.map { kindWord(it) }
                        val steps = (doneKinds + (if (nextKinds.isEmpty()) emptyList() else listOf(nextKinds.joinToString(" and ") + " next"))).joinToString(" · ")
                        val time = pass.millisLeft?.let { "About ${duration(it)} left" } ?: "Working out the time left…"
                        Text(if (steps.isEmpty()) time else "$steps · $time", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("wemm_time_left"))
                    })
                !ready -> ModelRowUi(wemm.WEMM_NAME, "Download stopped", R.drawable.ic_image, tag = "wemm_row", onClick = null,
                    why = dl.error?.takeIf { it != "stopped" }?.let { "Last attempt failed: $it" },
                    action = { OutlinedButton(onClick = { ps.startDownload() }, modifier = Modifier.testTag("wemm_download")) { Text("Download") } })
                picked == wemm.WEMM && cov != null && !cov.complete && (ps.stopped || pass.cancelled || pass.error != null) ->
                    ModelRowUi(wemm.WEMM_NAME, "Indexing stopped · ${count(cov.indexed + cov.videosIndexed + cov.audioIndexed)} of ${count(cov.pictures + cov.videos + cov.audio)} ${if (cov.videos + cov.audio > 0) "files" else "pictures"}", R.drawable.ic_image, tag = "wemm_row", onClick = null,
                        why = pass.error?.let { "Last attempt failed: $it" },
                        action = { OutlinedButton(onClick = { ps.continuePass() }, modifier = Modifier.testTag("wemm_continue")) { Text("Continue") } },
                        menu = { WemmMenu { removing = true } })
                else -> ModelRowUi(wemm.WEMM_NAME, "${gb2(ps.filesOnPhoneBytes())} · " + if (cov == null || cov.videos + cov.audio == 0) "${count(cov?.indexed ?: 0)} pictures indexed"
                        else listOfNotNull("${count(cov.indexed)} pictures", if (cov.videos > 0) "${count(cov.videosIndexed)} videos" else null,
                            if (cov.audio > 0) "${count(cov.audioIndexed)} audio" else null).joinToString(", "), R.drawable.ic_image, tag = "wemm_row", onClick = null,
                    action = { if (active == wemm.WEMM) Tick("wemm_in_use") else Spacer(Modifier.width(8.dp)) }, menu = { WemmMenu { removing = true } })
            }
        }
        Help(if (active == wemm.WEMM) "Both indexes are kept. Switch back to CLIP at any time; nothing is indexed again. From audio and video, WeMM uses " +
                "the first ${wemm.WEMM_SOUND_SECONDS.toInt()} s of sound and ${wemm.WEMM_VIDEO_FRAMES} pictures across each video."
             else "Search uses CLIP until WeMM is ready. It runs in the background like today's indexing.", "picture_help")
    }

    // Spoken words (v0.5.0)
    SpokenWordsChoice(app, tick, sounds, videos)

    // Tables and formulas (v0.5.1)
    TablesFormulasChoice(app, tick)

    // Search storage
    Spacer(Modifier.height(18.dp))
    var openS by remember { mutableStateOf(false) }
    val sv = ps.storageChoice == PictureSearchManager.SQLITE_VECTOR
    ExposedDropdownMenuBox(expanded = openS, onExpandedChange = { openS = it }) {
        TwoLineField("Search storage", if (sv) "sqlite-vector" else "Standard", if (sv) "Optional · for large collections" else "Built in", openS, "storage_menu",
            Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded = openS, onDismissRequest = { openS = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = {
                Column { Text("Standard", style = MaterialTheme.typography.bodyLarge)
                    Text("Built in · best up to about 100,000 pictures and text parts", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }, trailingIcon = { if (!sv) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { openS = false; ps.pickStorage(PictureSearchManager.STANDARD) }, modifier = Modifier.testTag("storage_item_standard"))
            DropdownMenuItem(text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("sqlite-vector", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false)); Spacer(Modifier.width(8.dp)); OptionalTag() }
                    Text("For large collections · searches inside the index, compressed · 1 million in about 0.1 s on the test emulator",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, trailingIcon = { if (sv) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { openS = false; ps.pickStorage(PictureSearchManager.SQLITE_VECTOR) }, modifier = Modifier.testTag("storage_item_sqlite_vector"))
        }
    }
    val st = ps.storage.state
    Help("Your index: ${count(pictures)} pictures and ${count(textParts)} text parts. " +
        (if (!sv) "Standard works well up to about 100,000."
         else if (st.running) "sqlite-vector is getting ready: ${if (st.total > 0) (st.done * 100 / st.total) else 0}%."
         else if (st.error != null) "sqlite-vector could not start on this phone, so search uses Standard."
         else "sqlite-vector searches it inside the index, compressed."), "storage_help")

    if (sheet) WemmSheet(app, pictures, videos, sounds) { go -> sheet = false; if (go) ps.pick(wemm.WEMM) }
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text("Remove WeMM?") },
        text = { Text("Its ${gb2(wemm.wemmBytes)} of files and its index are deleted from this phone. Picture search goes back to CLIP, which keeps working as before.") },
        confirmButton = { TextButton(onClick = { removing = false; kotlin.concurrent.thread(isDaemon = true) { ps.remove() } }, modifier = Modifier.testTag("wemm_remove_confirm"),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = false }, modifier = Modifier.testTag("wemm_remove_cancel")) { Text("Cancel") } },
        modifier = Modifier.semantics { testTagsAsResourceId = true })
}

@Composable
private fun WemmMenu(onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("wemm_more")) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = { Text("Remove", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; onRemove() }, modifier = Modifier.testTag("wemm_remove"))
        }
    }
}

/** The panel shown the first time WeMM is picked (drawing 3 of Dec 26). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WemmSheet(app: LsbApp, pictures: Int, videos: Int, sounds: Int, onDone: (Boolean) -> Unit) {
    val wemm = io.github.jalam1001.lsb.inference.PictureModels
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fit = wemm.wemmFit(app.llm.deviceRamBytes)
    ModalBottomSheet(onDismissRequest = { onDone(false) }, sheetState = sheet, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).testTag("wemm_sheet")) {
            Text("Use WeMM for picture search?", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(10.dp))
            Text("The app downloads WeMM and indexes your pictures, audio and videos again with it, in the background. Until it finishes, search keeps using CLIP.",
                style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            @Composable fun kv(k: String, v: String, tag: String) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(tag)) {
                    Text(k, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
                    Text(v, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(0.55f))
                }
            }
            kv("Download", "${gb2(wemm.wemmBytes)}, once", "wemm_sheet_download")
            kv("Memory while indexing", "About ${gb(wemm.WEMM_MEMORY_BYTES)} · ${fitWord(fit)}", "wemm_sheet_memory")
            kv("To index", "${count(pictures)} pictures, ${count(videos)} videos, ${count(sounds)} audio files", "wemm_sheet_pictures")
            kv("Audio and video", "First ${wemm.WEMM_SOUND_SECONDS.toInt()} s of sound; ${wemm.WEMM_VIDEO_FRAMES} pictures across each video", "wemm_sheet_media")
            kv("Time", "Measured on your phone after the first ${io.github.jalam1001.lsb.indexing.PictureIndexer.MEASURE_AFTER} pictures", "wemm_sheet_time")
            kv("CLIP index", "Kept. Switch back at any time", "wemm_sheet_clip")
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onDone(false) }, modifier = Modifier.testTag("wemm_sheet_cancel")) { Text("Cancel") }
                Spacer(Modifier.width(12.dp))
                Button(onClick = { onDone(true) }, enabled = fit != PhoneAdvisor.Fit.TOO_LARGE, modifier = Modifier.height(48.dp).testTag("wemm_sheet_go")) { Text("Download and index") }
            }
        }
    }
}



// ---------------------------------------------------------------- v0.5.0: spoken words

private fun mb(b: Long) = String.format(Locale.US, "%d MB", Math.round(b / 1e6))

/** Hours and minutes of speech, as the row shows them ("37 h of speech", "12 min of speech"). */
private fun speechTime(seconds: Double): String {
    val m = Math.round(seconds / 60).toInt()
    return if (m >= 60) "${m / 60} h" + (if (m % 60 >= 10 && m < 600) " ${m % 60} min" else "") else if (m >= 1) "$m min" else "${Math.round(seconds)} s"
}

/**
 * Spoken words under Picture search (drawings 6 to 10 of Dec 30): Off, as before, or TinyASR English, which asks first,
 * then writes down audio files and videos in the background with Stop, and shows what was written down.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpokenWordsChoice(app: LsbApp, tick: Int, sounds: Int, videos: Int) {
    val sw = app.spoken
    val tiny = io.github.jalam1001.lsb.voice.VoiceCatalog.tinyasr
    val d = remember(tick) { sw.describe() }
    @Suppress("UNCHECKED_CAST") val pass = d["pass"] as Map<String, Any?>
    @Suppress("UNCHECKED_CAST") val written = d["written"] as Map<String, Any?>
    val on = sw.on()
    val ready = sw.filesReady()
    val vs = app.voice.state
    val downloading = vs.running && vs.model == tiny.id
    var sheet by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Spacer(Modifier.height(18.dp))
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        if (on) TwoLineField("Spoken words", tiny.displayName, if (ready) "Optional · on this phone" else "Optional · downloading", open, "spoken_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        else TwoLineField("Spoken words", "Off", "Searches file names, tags and transcripts saved beside the file", open, "spoken_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = {
                Column { Text("Off", style = MaterialTheme.typography.bodyLarge)
                    Text("As today: file names, tags and transcripts saved beside the file", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }, leadingIcon = { Icon(painterResource(R.drawable.ic_text_lines), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingIcon = { if (!on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; sw.pick(SpokenWordsManager.OFF) }, modifier = Modifier.testTag("spoken_item_off"))
            DropdownMenuItem(text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(tiny.displayName, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false)); Spacer(Modifier.width(8.dp)); OptionalTag() }
                    Text((if (ready) "On this phone" else "${mb(tiny.bytes)} download") + " · writes down whole recordings · English · the same download as the mic's",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, leadingIcon = { Icon(painterResource(if (ready) R.drawable.ic_note else R.drawable.ic_download), null, tint = MaterialTheme.colorScheme.primary) },
                trailingIcon = { if (on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; if (on) Unit else sheet = true }, modifier = Modifier.testTag("spoken_item_tinyasr"))
        }
    }
    val audioN = (written["audio"] as? Number)?.toInt() ?: 0
    val videoN = (written["videos"] as? Number)?.toInt() ?: 0
    val other = (written["other_language"] as? Number)?.toInt() ?: 0
    val none = (written["no_speech"] as? Number)?.toInt() ?: 0
    val speech = (written["speech_s"] as? Number)?.toDouble() ?: 0.0
    val running = pass["running"] == true
    if (!on) Help("Write down what's said in your audio files and videos, so search finds the words and the minute." +
        (if (audioN + videoN > 0) " The words already written down are kept, and search leaves them out while this is Off." else ""), "spoken_help")
    else {
        Spacer(Modifier.height(12.dp))
        Group {
            when {
                downloading -> ModelRowUi(tiny.displayName, "Downloading", R.drawable.ic_note, tag = "spoken_row", onClick = null,
                    progress = vs.bytesDone to vs.bytesTotal, progressTag = "spoken_dl_progress",
                    action = { StopButton("spoken_dl_stop") { app.voice.cancelInstall() } })
                !ready -> ModelRowUi(tiny.displayName, "Download stopped", R.drawable.ic_note, tag = "spoken_row", onClick = null,
                    why = vs.error?.takeIf { vs.model == tiny.id }?.let { "Last attempt failed: $it" },
                    action = { OutlinedButton(onClick = { sw.pick(SpokenWordsManager.TINYASR) }, modifier = Modifier.testTag("spoken_download")) { Text("Download") } })
                running -> {
                    val total = (pass["total"] as? Number)?.toInt() ?: 0
                    val done = (pass["done"] as? Number)?.toInt() ?: 0
                    val soundLeft = ((pass["sound_s_total"] as? Number)?.toDouble() ?: 0.0) - ((pass["sound_s_done"] as? Number)?.toDouble() ?: 0.0)
                    val left = (pass["ms_left"] as? Number)?.toLong()
                    ModelRowUi("Writing down ${count(minOf(done + 1, total))} of ${count(total)}", "", R.drawable.ic_note, tag = "spoken_row", onClick = null,
                        action = { StopButton("spoken_stop") { sw.stop() } }, body = {
                            Text(listOfNotNull((pass["current"] as? String)?.substringAfterLast('/'), if (soundLeft > 1) "${speechTime(soundLeft)} of sound left" else null).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("spoken_progress"))
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(progress = { if (total > 0) done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
                            Spacer(Modifier.height(4.dp))
                            Text(left?.let { "About ${duration(it)} left at this phone's speed" } ?: "Working out the time left…", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("spoken_time_left"))
                        })
                }
                (d["to_do"] as? Number)?.toInt()?.let { it > 0 } == true && (sw.stopped || pass["cancelled"] == true) ->
                    ModelRowUi(tiny.displayName, "Writing down stopped · ${count(audioN + videoN + other + none)} of ${count((d["recordings"] as? Number)?.toInt() ?: 0)} recordings",
                        R.drawable.ic_note, tag = "spoken_row", onClick = null,
                        action = { OutlinedButton(onClick = { sw.continuePass() }, modifier = Modifier.testTag("spoken_continue")) { Text("Continue") } },
                        menu = { SpokenMenu { removing = true } })
                else -> ModelRowUi(tiny.displayName, "${mb(tiny.bytes)} · ${count(audioN)} ${if (audioN == 1) "audio file" else "audio files"}, ${count(videoN)} ${if (videoN == 1) "video" else "videos"} · ${speechTime(speech)} of speech",
                    R.drawable.ic_note, tag = "spoken_row", onClick = null,
                    action = { Tick("spoken_in_use") }, menu = { SpokenMenu { removing = true } })
            }
        }
        val leftOut = other + none
        Help(when {
            running -> "You can use the app meanwhile. Stop keeps what's done; start again later and it goes on from there."
            !ready -> "Search uses file names, tags and saved transcripts until TinyASR English is on this phone."
            leftOut > 0 -> "${count(leftOut)} recording${if (leftOut == 1) " was" else "s were"} left out: " +
                listOfNotNull(if (other > 0) "${count(other)} in other languages" else null, if (none > 0) "${count(none)} with no speech" else null).joinToString(", ") +
                ". New recordings are written down when they're indexed."
            else -> "Search finds words said in your recordings, with the minute. New recordings are written down when they're indexed."
        }, "spoken_note")
    }
    if (sheet) SpokenSheet(app, sounds, videos) { go -> sheet = false; if (go) sw.pick(SpokenWordsManager.TINYASR) }
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text("Remove TinyASR English?") },
        text = { Text("Its ${mb(tiny.bytes)} and the words written down from your recordings are deleted from this phone. The mic uses it too, so the mic goes back to Whisper small if it's on the phone.") },
        confirmButton = { TextButton(onClick = { removing = false; kotlin.concurrent.thread(isDaemon = true) { sw.remove() } }, modifier = Modifier.testTag("spoken_remove_confirm"),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = false }, modifier = Modifier.testTag("spoken_remove_cancel")) { Text("Cancel") } },
        modifier = Modifier.semantics { testTagsAsResourceId = true })
}

@Composable
private fun SpokenMenu(onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("spoken_more")) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = { Text("Remove", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; onRemove() }, modifier = Modifier.testTag("spoken_remove"))
        }
    }
}

/** The panel shown when TinyASR English is picked for Spoken words (drawing 8 of Dec 30). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpokenSheet(app: LsbApp, sounds: Int, videos: Int, onDone: (Boolean) -> Unit) {
    val tiny = io.github.jalam1001.lsb.voice.VoiceCatalog.tinyasr
    val ready = app.spoken.filesReady()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fit = PhoneAdvisor.fit(SPOKEN_MEMORY_BYTES, app.llm.deviceRamBytes)
    ModalBottomSheet(onDismissRequest = { onDone(false) }, sheetState = sheet, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).testTag("spoken_sheet")) {
            Text("Write down spoken words?", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(10.dp))
            Text((if (ready) "The app" else "The app downloads TinyASR English and") + " writes down what's said in your audio files and videos, in the background. Search finds those words, with the minute they were said.",
                style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            @Composable fun kv(k: String, v: String, tag: String) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(tag)) {
                    Text(k, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.45f))
                    Text(v, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(0.55f))
                }
            }
            kv("Download", if (ready) "On this phone already (the mic's)" else "${mb(tiny.bytes)}, once (shared with the mic)", "spoken_sheet_download")
            kv("Memory while writing", "About ${mb(SPOKEN_MEMORY_BYTES)} · ${fitWord(fit)}", "spoken_sheet_memory")
            kv("To write down", "${count(sounds)} ${if (sounds == 1) "audio file" else "audio files"}, ${count(videos)} ${if (videos == 1) "video" else "videos"}", "spoken_sheet_count")
            kv("How much", "The whole recording", "spoken_sheet_length")
            kv("Language", "English. Recordings in other languages are left out", "spoken_sheet_language")
            kv("Time", "Measured on your phone after the first files", "spoken_sheet_time")
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onDone(false) }, modifier = Modifier.testTag("spoken_sheet_cancel")) { Text("Cancel") }
                Spacer(Modifier.width(12.dp))
                Button(onClick = { onDone(true) }, modifier = Modifier.height(48.dp).testTag("spoken_sheet_go")) { Text(if (ready) "Start" else "Download and start") }
            }
        }
    }
}

/**
 * Tables and formulas under Spoken words (drawings 2 to 6 and 10 of Jan 2): Off, as before, or DT-OCR-1.0, which asks
 * first, downloads with Stop, and is then offered on the OCR button in Chat. Picking Off asks, then removes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TablesFormulasChoice(app: LsbApp, tick: Int) {
    val tf = app.tables
    val tfc = io.github.jalam1001.lsb.inference.TablesFormulas
    val st = remember(tick) { tf.install }
    val ready = remember(tick) { tf.filesReady() }
    val on = remember(tick) { tf.picked == tfc.DTOCR }
    var sheet by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Spacer(Modifier.height(18.dp))
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        when {
            on && st.running -> TwoLineField("Tables and formulas", tfc.NAME, "Downloading · ${gb(st.bytesDone)} of ${gb(st.bytesTotal)}", open, "tables_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
            on && ready -> TwoLineField("Tables and formulas", tfc.NAME, "Optional · on this phone · ${gb(tfc.bytes)}", open, "tables_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
            else -> TwoLineField("Tables and formulas", "Off", "PP-OCRv5 reads the words, as today", open, "tables_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        }
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            DropdownMenuItem(text = {
                Column { Text("Off", style = MaterialTheme.typography.bodyLarge)
                    Text("PP-OCRv5 reads the words, as today", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }, trailingIcon = { if (!on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; if (on && st.running) tf.cancelDownload() else if (on) removing = true }, modifier = Modifier.testTag("tables_item_off"))
            val fit = fitWord(PhoneAdvisor.fit(tfc.MEMORY_BYTES, app.llm.deviceRamBytes))
            DropdownMenuItem(text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(tfc.NAME, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false)); Spacer(Modifier.width(8.dp)); OptionalTag() }
                    Text("Tables as tables, formulas as math · ${gb(tfc.bytes)} · $fit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, trailingIcon = { if (on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { open = false; if (!on) sheet = true }, modifier = Modifier.testTag("tables_item_dtocr"))
        }
    }
    if (on && st.running) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f },
                modifier = Modifier.weight(1f).height(4.dp).clip(CircleShape).testTag("tables_dl_progress"))
            TextButton(onClick = { tf.cancelDownload() }, modifier = Modifier.testTag("tables_dl_stop"),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
        }
        Help("It is checked against its pinned SHA-256 when it finishes. You can leave this page.", "tables_help")
    } else {
        val failed = st.error?.takeIf { it != "stopped" && !ready }
        Help(if (failed != null) "The download did not finish: $failed. Pick ${tfc.NAME} to try again."
             else "Reads tables as tables and formulas as math when you tap OCR in Chat. PP-OCRv5 still reads the words everywhere else.", "tables_help")
    }
    if (sheet) TablesSheet(app) { go -> sheet = false; if (go) tf.pick(tfc.DTOCR) }
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text("Remove ${tfc.NAME}?") },
        text = { Text("Its ${gb(tfc.bytes)} is deleted from this phone. OCR in Chat goes back to reading words with PP-OCRv5, which keeps working as before.") },
        confirmButton = { TextButton(onClick = { removing = false; kotlin.concurrent.thread(isDaemon = true) { tf.pick(tfc.OFF) } }, modifier = Modifier.testTag("tables_remove_confirm"),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = false }, modifier = Modifier.testTag("tables_remove_cancel")) { Text("Keep") } },
        modifier = Modifier.semantics { testTagsAsResourceId = true })
}

/** The panel shown when DT-OCR-1.0 is picked (drawing 4 of Jan 2). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TablesSheet(app: LsbApp, onDone: (Boolean) -> Unit) {
    val tfc = io.github.jalam1001.lsb.inference.TablesFormulas
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fit = PhoneAdvisor.fit(tfc.MEMORY_BYTES, app.llm.deviceRamBytes)
    ModalBottomSheet(onDismissRequest = { onDone(false) }, sheetState = sheet, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).testTag("tables_sheet")) {
            Text("Read tables and formulas with ${tfc.NAME}?", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(10.dp))
            Text("When you tap OCR in Chat, you can pick it to read a table as a table and a formula as math. PP-OCRv5 stays for everything else.",
                style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            @Composable fun kv(k: String, v: String, tag: String) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(tag)) {
                    Text(k, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.42f))
                    Text(v, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(0.58f))
                }
            }
            kv("Download", "${gb(tfc.bytes)} (model ${mb(tfc.files[0].bytes)}, picture part ${mb(tfc.files[1].bytes)})", "tables_sheet_download")
            kv("Memory it needs", "About ${gb(tfc.MEMORY_BYTES)} while reading · ${fitWord(fit)}", "tables_sheet_memory")
            kv("Speed", "About 40 s a table, 10 s a formula, 4 to 6 min a full page (measured on the emulator)", "tables_sheet_speed")
            kv("Languages", "English and Chinese", "tables_sheet_languages")
            kv("Licence", "Apache 2.0 · inclusionAI (Ant Group)", "tables_sheet_licence")
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onDone(false) }, modifier = Modifier.testTag("tables_sheet_cancel")) { Text("Not now") }
                Spacer(Modifier.width(12.dp))
                Button(onClick = { onDone(true) }, modifier = Modifier.height(48.dp).testTag("tables_sheet_go")) { Text("Download") }
            }
        }
    }
}

/** TinyASR's memory while writing down: about 130 MB on the emulator (tools/asr-probe/results, Dec 30). */
private const val SPOKEN_MEMORY_BYTES = 130_000_000L


// ---------------------------------------------------------------- v0.4.1: context size

private fun tokensText(n: Int) = String.format(Locale.US, "%,d tokens", n)

private fun fitShort(f: PhoneAdvisor.Fit) = when (f) {
    PhoneAdvisor.Fit.FITS -> "Fits"
    PhoneAdvisor.Fit.TIGHT -> "Tight"
    PhoneAdvisor.Fit.TOO_LARGE -> "Too large"
}

/** Context size, as drawn: a drop-down under the model in use with the memory each size takes with this model. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextSizeField(app: LsbApp, m: LlmCatalog.LlmModel, ramBytes: Long) {
    val cs = io.github.jalam1001.lsb.advice.ContextSize
    var now by remember { mutableStateOf(app.llm.contextTokens) }
    var open by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf(false) }
    var tooLarge by remember { mutableStateOf<Int?>(null) }
    fun sub(n: Int, long: Boolean): String {
        val parts = listOfNotNull(if (n == cs.DEFAULT) "Default" else null, gb(cs.memoryNeed(m, n)) + if (long) " with this model" else "",
            if (long) fitWord(cs.fit(m, n, ramBytes)) else fitShort(cs.fit(m, n, ramBytes)))
        return parts.joinToString(" · ")
    }
    fun pick(n: Int) {
        if (n == now) return
        if (!cs.fitsNow(m, n, app.llm.freeBytes(), app.llm.heldBytes())) { tooLarge = n; return }
        app.llm.contextTokens = n; now = app.llm.contextTokens
    }
    Spacer(Modifier.height(14.dp))
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        TwoLineField("Context size", tokensText(now), sub(now, true), open, "context_menu", Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
            (cs.CHOICES + listOf(now).filter { it !in cs.CHOICES }).sorted().forEach { n ->
                DropdownMenuItem(text = {
                    Column { Text(tokensText(n), style = MaterialTheme.typography.bodyLarge)
                        Text(sub(n, false), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }, trailingIcon = { if (n == now) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = { open = false; pick(n) }, modifier = Modifier.testTag("context_item_$n"))
            }
            DropdownMenuItem(text = {
                Column { Text("Your own number…", style = MaterialTheme.typography.bodyLarge)
                    Text(String.format(Locale.US, "From %,d to %,d tokens", cs.MIN, cs.MAX), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }, onClick = { open = false; own = true }, modifier = Modifier.testTag("context_item_own"))
        }
    }
    Help("How much the model can read at once: your question, the passages from your files and its answer. Larger sizes take more memory and the model reads longer before it answers.", "context_help")
    if (own) {
        var text by remember { mutableStateOf(now.toString()) }
        val n = text.filter { it.isDigit() }.toIntOrNull()
        val ok = n != null && n in cs.MIN..cs.MAX
        AlertDialog(onDismissRequest = { own = false },
            title = { Text("Context size") },
            text = { Column {
                Text("How many tokens the model reads at once. About 4 tokens make 3 words.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = text, onValueChange = { v -> text = v.filter { it.isDigit() }.take(5) }, label = { Text("Tokens") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    isError = !ok, modifier = Modifier.fillMaxWidth().testTag("context_own_field"))
                Text(String.format(Locale.US, "From %,d to %,d.", cs.MIN, cs.MAX) + (if (ok) " ${sub(n!!, true)}." else ""), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp).testTag("context_own_help"))
            } },
            confirmButton = { TextButton(enabled = ok, onClick = { own = false; pick(n!!) }, modifier = Modifier.testTag("context_own_save")) { Text("Save") } },
            dismissButton = { TextButton(onClick = { own = false }, modifier = Modifier.testTag("context_own_cancel")) { Text("Cancel") } },
            modifier = Modifier.semantics { testTagsAsResourceId = true })
    }
    tooLarge?.let { n ->
        AlertDialog(onDismissRequest = { tooLarge = null },
            title = { Text("${tokensText(n)} won't fit now") },
            text = { Column {
                Text("${shortName(m)} needs about ${gb(cs.memoryNeed(m, n))} at this size, and this phone has about ${gb(app.llm.freeBytes() + app.llm.heldBytes())} free right now. " +
                    "The model stays at ${tokensText(now)}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("context_too_large_text"))
                Spacer(Modifier.height(10.dp))
                Text("Pick a smaller size, or close other apps and try again.", style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { TextButton(onClick = { tooLarge = null }, modifier = Modifier.testTag("context_too_large_ok")) { Text("OK") } },
            modifier = Modifier.semantics { testTagsAsResourceId = true })
    }
}
