package io.github.jalam1001.lsb.app

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.rag.LlmCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/*
 * Setup, Answer models (v0.3.3 redesign). The tester on his Galaxy S26, Dec 24: "We need to fix the mess on model page",
 * "make it easy so a new person can understand it and experiment it". Before, the models were spread over three cards
 * (Answer model, Recommended for this phone, Models from Hugging Face) and the recommendation was folded away.
 * Now one card reads top to bottom, as model pages in Google's AI Edge Gallery and PocketPal do:
 *   1. this phone in one line,
 *   2. the recommended model, with one button,
 *   3. every model, one row each: what it does, its download size, the memory it needs, whether it fits, one button;
 *      Remove and Import wait in the row's menu,
 *   4. more models from Hugging Face,
 *   5. options and explanations last.
 * Using a model loads it at once and says whether it runs, so a model that cannot run here is found at the tap.
 */

private fun gb(b: Long) = String.format(Locale.US, "%.1f GB", b / 1e9)

/** A model's name without the notes in brackets: "LFM3-VL 2B" for "LFM3-VL 2B with picture reading (Liquid AI)". */
internal fun shortName(m: LlmCatalog.LlmModel) = m.displayName.substringBefore(" (").removeSuffix(" with picture reading").removeSuffix(" translator")

/** What a model does, in a few words. */
private fun does(m: LlmCatalog.LlmModel) = when {
    m.translationOnly -> "Translates"
    m.vision -> "Answers and reads pictures"
    else -> "Answers, text only"
}

private fun fitText(f: PhoneAdvisor.Fit) = when (f) {
    PhoneAdvisor.Fit.FITS -> "Fits this phone"
    PhoneAdvisor.Fit.TIGHT -> "Fits, uses most free memory"
    PhoneAdvisor.Fit.TOO_LARGE -> "Too large for this phone"
}

/** The one line on the folded card. */
fun modelsSummary(app: LsbApp): String {
    val ls = app.llm.state
    val used = LlmCatalog.byId(app.llm.selectedId)?.takeIf { app.llm.isInstalled(it) }
    return when {
        ls.running -> "Downloading " + (LlmCatalog.byId(ls.model)?.let { shortName(it) } ?: "a model")
        !app.llm.enabled -> "Off: answers are summaries of the search results"
        used != null -> shortName(used) + " in use"
        else -> PhoneAdvisor.advise(phoneOf(app)).best?.let { "Recommended for this phone: " + shortName(it.model) } ?: "None downloaded yet"
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ModelsSection(app: LsbApp, tick: Int) {
    val scope = rememberCoroutineScope()
    val st = remember(tick) { app.llm.state }
    val installed = remember(tick) { app.llm.installed().map { it.id }.toSet() }
    // Read at every pass (the screen is redrawn every 0.7 s), so Use shows at once and a change made elsewhere shows too.
    val selected = app.llm.selectedId
    // Loading a model right after Use: "loading", "ready" or why it did not load, per model.
    val loadState = remember { mutableStateMapOf<String, String>() }
    val phone = remember(tick / 10) { phoneOf(app) }
    val advice = remember(tick / 10) { PhoneAdvisor.advise(phone) }
    var importFor by remember { mutableStateOf<String?>(null) }
    var importPath by rememberSaveable { mutableStateOf(Environment.getExternalStorageDirectory().absolutePath + "/Download") }

    fun use(m: LlmCatalog.LlmModel) {
        app.llm.selectedId = m.id
        loadState[m.id] = "loading"
        scope.launch {
            val ok = withContext(Dispatchers.IO) { app.llm.loadModel(m) != null }
            loadState[m.id] = if (ok) "ready" else "This model did not load on this phone: " + (app.llm.lastLoadError ?: "unknown error") + ". You can remove it from its menu."
        }
    }

    // 1. This phone, in one line.
    Text(advice.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("advice_summary"))

    // 2. The recommended model.
    advice.best?.let { best ->
        Card(Modifier.fillMaxWidth().testTag("advice_best"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("RECOMMENDED FOR THIS PHONE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(shortName(best.model), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(does(best.model) + " · " + best.model.family + " · " + gb(best.model.bytes) + " download",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Spacer(Modifier.height(4.dp))
                if (st.running && st.model == best.model.id) DownloadBar(st.bytesDone, st.bytesTotal, phaseWord(st.phase), "advice_best") { app.llm.cancelInstall() }
                else ModelAction(app, best.model, st, installed, selected, loadState, onUse = { use(best.model) }, tag = "advice_best", primary = true)
                loadState[best.model.id]?.takeIf { it != "loading" && it != "ready" }?.let { Notice(it, error = true) }
            }
        }
    }

    // 3. Every model, grouped by maker; the list opens in place, downward.
    var listOpen by rememberSaveable { mutableStateOf(false) }
    val all = LlmCatalog.models.filter { !it.translationOnly }
    OutlinedCard(onClick = { listOpen = !listOpen }, modifier = Modifier.fillMaxWidth().testTag("llm_menu")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("All answer models", style = MaterialTheme.typography.titleSmall)
                Text("${all.size} models · ${all.count { it.id in installed }} on this phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (listOpen) "\u25B2" else "\u25BC", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (listOpen) {
        Column(Modifier.fillMaxWidth().testTag("llm_list")) {
            (LlmCatalog.families.filter { it != LlmCatalog.TRANSLATION_FAMILY } + LlmCatalog.TRANSLATION_FAMILY).forEach { fam ->
                val ms = LlmCatalog.models.filter { it.family == fam }
                if (ms.isEmpty()) return@forEach
                Text(if (fam == LlmCatalog.TRANSLATION_FAMILY) "For Translate" else fam, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp).testTag("llm_family_$fam"))
                ms.forEachIndexed { i, m ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ModelRow(app, m, st, installed, selected, loadState, phone.ramBytes, onUse = { use(m) }, onImport = { importFor = m.id })
                    if (importFor == m.id) Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = importPath, onValueChange = { importPath = it }, label = { Text("File or folder with ${shortName(m)}") },
                            modifier = Modifier.fillMaxWidth().testTag("llm_import_path"), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !st.running, onClick = { app.llm.startImport(m, File(importPath)); importFor = null }, modifier = Modifier.testTag("llm_import_go")) { Text("Import") }
                            TextButton(onClick = { importFor = null }) { Text("Cancel") }
                        }
                    }
                }
            }
        }
    }
    if (!st.running) st.error?.let { Notice("Last download failed: $it", error = true) }
    if (st.running && st.source == "found on phone") Text("Checking models kept on this phone from an earlier install: ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("llm_adopting"))

    // 4. More models from Hugging Face.
    Text("More models from Hugging Face", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
    HuggingFaceSection(app, tick)

    // 5. Options and explanations.
    var options by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { options = !options }, modifier = Modifier.testTag("advice_more")) { Text(if (options) "Hide options" else "Options, and what model sizes mean") }
    if (options) {
        var enabled by remember { mutableStateOf(app.llm.enabled) }
        var describe by remember { mutableStateOf(app.llm.describePictures) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Write answers with the model", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = enabled, onCheckedChange = { enabled = it; app.llm.enabled = it }, modifier = Modifier.testTag("llm_enabled"))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Describe pictures while indexing (slow, best while charging)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = describe, onCheckedChange = { describe = it; app.llm.describePictures = it }, modifier = Modifier.testTag("llm_describe"))
        }
        Text("Picture descriptions: " + app.llm.describeStatus(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("describe_status"))
        Text(advice.sizes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(advice.quantization, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        advice.measured?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val usedMb = remember(tick) { (LlmCatalog.models.filter { it.id in installed }.sumOf { it.bytes } +
            (if (app.models.missingFiles().isEmpty()) io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes else 0L)) / 1_000_000 }
        Text("Models on this phone use $usedMb MB, kept in " + (app.sharedModels("answer")?.absolutePath ?: "this app's private storage (allow All files access to keep them when the app is uninstalled)") + ".",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("models_storage"))
    }
}

/** One model: name, what it does, size, memory and fit, and its one button; Remove and Import in the menu. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ModelRow(app: LsbApp, m: LlmCatalog.LlmModel, st: LlmManager.InstallState, installed: Set<String>, selected: String,
                     loadState: Map<String, String>, ram: Long, onUse: () -> Unit, onImport: () -> Unit) {
    val fit = PhoneAdvisor.fit(m.bytes, ram)
    val on = m.id in installed
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("llm_item_${m.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortName(m), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(does(m) + " · " + gb(m.bytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val c = when (fit) { PhoneAdvisor.Fit.FITS -> MaterialTheme.colorScheme.tertiary; PhoneAdvisor.Fit.TIGHT -> Color(0xFFB26A00); else -> MaterialTheme.colorScheme.error }
                    Box(Modifier.size(7.dp).clip(CircleShape).background(c))
                    Spacer(Modifier.width(6.dp))
                    Text(fitText(fit) + " · needs about " + gb(PhoneAdvisor.memoryNeed(m.bytes)) + " memory", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("llm_fit_${m.id}"))
                }
            }
            Spacer(Modifier.width(8.dp))
            ModelAction(app, m, st, installed, selected, loadState, onUse, tag = "llm", primary = false, fit = fit)
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("llm_more_${m.id}")) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More for ${shortName(m)}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.semantics { testTagsAsResourceId = true }) {
                    DropdownMenuItem(text = { Text("About: " + m.license) }, enabled = false, onClick = {})
                    if (on) DropdownMenuItem(text = { Text("Remove from phone") }, enabled = !st.running, modifier = Modifier.testTag("llm_remove_${m.id}"),
                        onClick = { menu = false; app.llm.remove(m) })
                    else DropdownMenuItem(text = { Text("Import from a file") }, enabled = !st.running, modifier = Modifier.testTag("llm_import_${m.id}"),
                        onClick = { menu = false; onImport() })
                }
            }
        }
        Text(m.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (st.running && st.model == m.id) {
            Spacer(Modifier.height(6.dp))
            DownloadBar(st.bytesDone, st.bytesTotal, phaseWord(st.phase), "llm_dl_${m.id}") { app.llm.cancelInstall() }
        }
        loadState[m.id]?.takeIf { it != "loading" && it != "ready" }?.let { Notice(it, error = true, modifier = Modifier.testTag("llm_load_error_${m.id}")) }
    }
}

/**
 * A download under way, the same everywhere in the app (v0.3.3; the tester on his S26: "There should be a button to
 * interrupt", "And probably a progress bar too"): the bar, how far it is in MB and percent, and Stop, which ends it
 * and deletes the part already downloaded. Tags <tag>_progress and <tag>_stop.
 */
@Composable
internal fun DownloadBar(done: Long, total: Long, what: String?, tag: String, onStop: () -> Unit) {
    val frac = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().testTag("${tag}_progress"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((what?.let { "$it · " } ?: "") + "${done / 1_000_000} of ${total / 1_000_000} MB · ${(frac * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            OutlinedButton(onClick = onStop, modifier = Modifier.testTag("${tag}_stop"),
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop") }
        }
    }
}

private fun phaseWord(p: String?) = when (p) { "checking" -> "Checking"; "copying" -> "Copying"; else -> "Downloading" }

/** The one button a model has: Download, Use, In use, or what is happening. */
@Composable
private fun ModelAction(app: LsbApp, m: LlmCatalog.LlmModel, st: LlmManager.InstallState, installed: Set<String>, selected: String,
                        loadState: Map<String, String>, onUse: () -> Unit, tag: String, primary: Boolean, fit: PhoneAdvisor.Fit? = null) {
    val on = m.id in installed
    val load = loadState[m.id]
    val t = if (tag == "llm") "llm_state_${m.id}" else "${tag}_state"
    when {
        st.running && st.model == m.id -> Pill("Downloading", modifier = Modifier.testTag(t))
        on && m.translationOnly -> Pill(if (m.id == app.llm.translatorId) "Used by Translate" else "On phone", modifier = Modifier.testTag(t))
        on && m.id == selected && load == "loading" -> Pill("Loading…", modifier = Modifier.testTag(t))
        on && m.id == selected -> Pill(if (load == "ready") "In use · loaded" else "In use", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, Modifier.testTag(t))
        on -> if (primary) Button(onClick = onUse, modifier = Modifier.testTag("${tag}_use")) { Text("Use this model") }
              else OutlinedButton(onClick = onUse, modifier = Modifier.testTag("llm_use_${m.id}")) { Text("Use") }
        fit == PhoneAdvisor.Fit.TOO_LARGE -> Pill("Too large", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.testTag(t))
        // One download runs at a time; a button that cannot be pressed now says why (the tester's S26, Dec 24: a Download
        // that "won't download, nothing happening" while another model was downloading).
        st.running -> Pill("Wait: another download is running", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.testTag(t))
        primary -> Button(enabled = !st.running, onClick = { app.llm.startDownload(m) }, modifier = Modifier.testTag("${tag}_download")) { Text("Download ${gb(m.bytes)}") }
        else -> OutlinedButton(enabled = !st.running, onClick = { app.llm.startDownload(m) }, modifier = Modifier.testTag("llm_download_${m.id}")) { Text("Download") }
    }
}
