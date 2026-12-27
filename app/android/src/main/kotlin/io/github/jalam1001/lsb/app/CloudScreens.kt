package io.github.jalam1001.lsb.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.jalam1001.lsb.cloud.CloudLanguageModel
import io.github.jalam1001.lsb.cloud.CloudProviders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one line on the folded Cloud models card. */
fun cloudSummary(app: LsbApp): String {
    val c = app.cloud
    return when {
        c.active() -> "On: " + CloudLanguageModel.label("cloud:${c.providerId}:${c.modelId(c.provider)}")
        c.enabled && !c.hasKey(c.provider) -> "On, but no ${c.provider.name} key is saved yet"
        else -> "Off: answers are written on this phone"
    }
}

/**
 * Setup, Cloud models (v0.3.3). The person picks NVIDIA or OpenRouter, creates a key on the provider's site,
 * pastes it here and picks a model from the list the provider gives. The key box hides what is typed, and once
 * saved the key is never shown again: only that one is saved, with Check and Remove.
 */
@Composable
fun CloudSection(app: LsbApp, tick: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = app.cloud
    var providerId by remember { mutableStateOf(c.providerId) }
    val p = CloudProviders.byId(providerId)!!
    var enabled by remember { mutableStateOf(c.enabled) }
    // The key as typed, kept only while this card is on screen (not saved with the screen's state).
    var keyText by remember { mutableStateOf("") }
    var hasKey by remember(providerId) { mutableStateOf(c.hasKey(p)) }
    var models by remember(providerId) { mutableStateOf(c.models(p)) }
    var chosen by remember(providerId) { mutableStateOf(c.modelId(p)) }
    var message by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(tick) { hasKey = c.hasKey(p); if (!busy) { models = c.models(p); chosen = c.modelId(p) }; enabled = c.enabled }

    fun refresh() {
        busy = true; message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { c.refreshModels(p) } }
            r.onSuccess { models = it; chosen = c.modelId(p); if (it.isEmpty()) message = false to "${p.name} listed no models." }
                .onFailure { message = false to "The model list could not be read: ${it.message}." }
            busy = false
        }
    }
    // Once a key is there, the list is read the first time the card opens.
    LaunchedEffect(providerId, hasKey) { if (hasKey && models.isEmpty() && !busy) refresh() }

    Text("Optional. A model on NVIDIA's or OpenRouter's servers writes the answers in Ask and Chat, so your question and the passages that search found are sent there. " +
        "Pictures, translation, OCR, voice and indexing stay on this phone, and with no internet the phone's answer model writes the answer.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Write answers with a cloud model", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = enabled, enabled = enabled || (hasKey && chosen != null),
            onCheckedChange = { enabled = it; c.enabled = it; if (it) c.providerId = providerId }, modifier = Modifier.testTag("cloud_enabled"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CloudProviders.all.forEach { q ->
            FilterChip(selected = q.id == providerId, onClick = { providerId = q.id; c.providerId = q.id; keyText = ""; message = null },
                label = { Text(q.name) }, modifier = Modifier.testTag("cloud_provider_${q.id}"))
        }
    }
    c.testAddress(p)?.let { Notice("Test address in use: requests go to a stand-in server on this phone (verification only).") }
    if (!hasKey) {
        Text("Get a key at ${p.keyPlace}, then paste it here.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("cloud_key_place"))
        p.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("cloud_hint")) }
        OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.site)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            modifier = Modifier.testTag("cloud_open_site")) { Text("Open ${p.site.removePrefix("https://")}") }
        OutlinedTextField(value = keyText, onValueChange = { keyText = it.trim() }, label = { Text("${p.name} API key") },
            singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().testTag("cloud_key_field"))
        Button(enabled = keyText.isNotBlank() && !busy, onClick = {
            val r = runCatching { c.saveKey(p, keyText) }
            keyText = ""
            r.onSuccess { hasKey = true; message = true to "Key saved on this phone, encrypted." }
                .onFailure { message = false to (it.message ?: "The key was not saved.").replaceFirstChar { ch -> ch.uppercase() } + "." }
        }, modifier = Modifier.testTag("cloud_key_save")) { Text("Save key") }
    } else {
        StatusRow("${p.name} key", true, "saved on this phone, encrypted; it is not shown again", Modifier.testTag("cloud_key_state"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !busy && chosen != null, onClick = {
                busy = true; message = null
                scope.launch { message = withContext(Dispatchers.IO) { c.check(p) }; busy = false }
            }, modifier = Modifier.testTag("cloud_check")) { Text("Check key") }
            OutlinedButton(enabled = !busy, onClick = {
                c.removeKey(p); hasKey = false; message = true to "The ${p.name} key was removed from this phone."
                if (c.providerId == p.id && c.enabled) { c.enabled = false; enabled = false }
            }, modifier = Modifier.testTag("cloud_key_remove")) { Text("Remove key") }
        }
        CloudModelMenu(app, p, models, chosen, busy, onPick = { id -> c.selectModel(p, id); chosen = id }, onRefresh = { refresh() })
        // v0.4.1 (the tester's drawing of Dec 26, "build both" on Dec 27): the longest cloud answer.
        LongestAnswerMenu(app)
        Text(p.freeNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (busy) Text("Asking ${p.name}…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cloud_busy"))
    message?.let { (ok, text) -> if (ok) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("cloud_message"))
        else Notice(text, error = true) }
    if (message == null) c.lastError?.takeIf { c.providerId == p.id }?.let { Notice("Last cloud answer: ${it.replaceFirstChar { ch -> ch.uppercase() }}; the phone wrote it instead.", error = true) }
}

/** The provider's models in one drop-down that opens in place: free ones first, each with its price. */
@Composable
private fun CloudModelMenu(app: LsbApp, p: CloudProviders.Provider, models: List<io.github.jalam1001.lsb.cloud.CloudModel>, chosen: String?, busy: Boolean,
                           onPick: (String) -> Unit, onRefresh: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var freeOnly by remember(p.id) { mutableStateOf(true) }
    var find by remember { mutableStateOf("") }
    val cm = models.firstOrNull { it.id == chosen }
    OutlinedCard(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().testTag("cloud_model_menu")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${p.name} model", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(cm?.let { it.name + " · " + it.priceText() } ?: chosen ?: if (models.isEmpty()) "List not read yet" else "Choose a model",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("cloud_model_chosen"))
            }
            Text(if (open) "\u25B2" else "\u25BC", style = MaterialTheme.typography.titleMedium)
        }
    }
    if (!open) return
    Card(Modifier.fillMaxWidth().testTag("cloud_model_list"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (models.any { !it.free }) {
                    FilterChip(selected = freeOnly, onClick = { freeOnly = true }, label = { Text("Free") }, modifier = Modifier.testTag("cloud_filter_free"))
                    FilterChip(selected = !freeOnly, onClick = { freeOnly = false }, label = { Text("All") }, modifier = Modifier.testTag("cloud_filter_all"))
                }
                OutlinedButton(enabled = !busy, onClick = onRefresh, modifier = Modifier.testTag("cloud_models_refresh")) { Text("Read the list again") }
            }
            val shown = models.filter { (!freeOnly || it.free) && (find.isBlank() || it.name.contains(find, true) || it.id.contains(find, true)) }
            if (models.count { !freeOnly || it.free } > 12) OutlinedTextField(value = find, onValueChange = { find = it }, label = { Text("Find a model") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("cloud_model_find"))
            if (shown.isEmpty()) Text(if (models.isEmpty()) "No list yet: press Read the list again." else "No model matches.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            shown.take(150).forEach { m ->
                Column(Modifier.fillMaxWidth().clickable { onPick(m.id); open = false }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("cloud_item_${m.id}")) {
                    Text(m.name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (m.id == chosen) FontWeight.Bold else FontWeight.Normal)
                    Text(listOfNotNull(m.priceText(), m.contextTokens?.let { "${it / 1000}k tokens of context" }, if (m.pictures) "reads pictures (not used yet)" else null)
                        .joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = if (m.free) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (shown.size > 150) Text("${shown.size - 150} more: type a few letters of the name above.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        }
    }
}


/** "About 3,000 words" for 4,096 tokens: about 4 tokens make 3 words, rounded as drawn. */
private fun wordsFor(tokens: Int): String {
    val w = tokens * 3 / 4
    val r = when { w >= 10000 -> (w + 500) / 1000 * 1000; w >= 1000 -> (w + 250) / 500 * 500; else -> (w + 50) / 100 * 100 }
    return String.format(java.util.Locale.US, "About %,d words", r)
}

private fun answerTokensText(n: Int) = String.format(java.util.Locale.US, "%,d tokens", n)

private fun answerSub(n: Int) = listOfNotNull(wordsFor(n), when (n) {
    CloudLanguageModel.ANSWER_TOKENS -> "Default"; 2048 -> "faster"; 16384 -> "slower"; else -> null }).joinToString(" · ")

/** Longest answer, as drawn: a drop-down that opens in place, with your own number in a small dialog. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LongestAnswerMenu(app: LsbApp) {
    val c = app.cloud
    var now by remember { mutableStateOf(c.answerTokens) }
    var open by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf(false) }
    OutlinedCard(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().testTag("answer_length_menu")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Longest answer", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(answerTokensText(now), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("answer_length_chosen"))
                Text(answerSub(now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (open) "\u25B2" else "\u25BC", style = MaterialTheme.typography.titleMedium)
        }
    }
    if (open) Card(Modifier.fillMaxWidth().testTag("answer_length_list"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(vertical = 6.dp)) {
            (CloudLanguageModel.ANSWER_CHOICES + listOf(now).filter { it !in CloudLanguageModel.ANSWER_CHOICES }).sorted().forEach { n ->
                Row(Modifier.fillMaxWidth().clickable { c.answerTokens = n; now = c.answerTokens; open = false }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("answer_item_$n"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(answerTokensText(n), style = MaterialTheme.typography.bodyLarge, fontWeight = if (n == now) FontWeight.Bold else FontWeight.Normal)
                        Text(answerSub(n), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (n == now) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.fillMaxWidth().clickable { open = false; own = true }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("answer_item_own")) {
                Text("Your own number…", style = MaterialTheme.typography.bodyLarge)
                Text("From 1,000 to 32,000 tokens", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Text("Thinking models, like Kimi K3, use part of this to think before they write. If an answer stops short, pick a longer one.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("answer_length_help"))
    if (own) {
        var text by remember { mutableStateOf(now.toString()) }
        val n = text.toIntOrNull()
        val ok = n != null && n in CloudLanguageModel.MIN_ANSWER_TOKENS..CloudLanguageModel.MAX_ANSWER_TOKENS
        androidx.compose.material3.AlertDialog(onDismissRequest = { own = false },
            title = { Text("Longest answer") },
            text = { Column {
                Text("The most tokens the cloud model may write for one answer, its thinking included. About 4 tokens make 3 words.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(value = text, onValueChange = { v -> text = v.filter { it.isDigit() }.take(5) }, label = { Text("Tokens") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = !ok,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("answer_own_field"))
                Text("From 1,000 to 32,000. A model that allows fewer stops at its own limit.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            } },
            confirmButton = { androidx.compose.material3.TextButton(enabled = ok, onClick = { c.answerTokens = n!!; now = c.answerTokens; own = false },
                modifier = Modifier.testTag("answer_own_save")) { Text("Save") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { own = false }, modifier = Modifier.testTag("answer_own_cancel")) { Text("Cancel") } },
            modifier = Modifier.semantics { testTagsAsResourceId = true })
    }
}
