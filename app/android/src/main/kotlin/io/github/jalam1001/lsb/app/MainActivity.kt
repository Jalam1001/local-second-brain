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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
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

// Inter (SIL Open Font License, docs/licenses/Inter-OFL.txt), a typeface made for screens, as one variable font
// file; scripts it does not cover (Arabic, Hindi, Chinese, Japanese, Korean) fall back to the phone's own fonts.
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(w: Int) = androidx.compose.ui.text.font.Font(R.font.inter, FontWeight(w),
    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
internal val Inter = androidx.compose.ui.text.font.FontFamily(inter(400), inter(500), inter(600), inter(700))

// A type scale with contrast (the tester asked, Dec 21, for "some regular, some smaller to make screen more
// expressive"): titles stand out, reading text is regular (16 sp), and secondary lines, captions and labels are
// smaller and lighter, close to Material 3's own scale. Set in Inter; the phone's font size setting still applies.
private val big = Typography().let { t ->
    val f = Inter
    t.copy(
        displaySmall = t.displaySmall.copy(fontFamily = f, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineSmall = t.headlineSmall.copy(fontFamily = f, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontFamily = f, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        titleMedium = t.titleMedium.copy(fontFamily = f, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleSmall = t.titleSmall.copy(fontFamily = f, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(fontFamily = f, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.sp),
        bodyMedium = t.bodyMedium.copy(fontFamily = f, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = t.bodySmall.copy(fontFamily = f, fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.1.sp),
        labelLarge = t.labelLarge.copy(fontFamily = f, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        labelMedium = t.labelMedium.copy(fontFamily = f, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
        labelSmall = t.labelSmall.copy(fontFamily = f, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    )
}

// The Second Brain palette: indigo for actions and the user's own words, teal for "ready" and "on this
// phone", on cool neutral surfaces. The same colours as the launcher icon, so the app is known at a glance.
internal val BrandIndigo = Color(0xFF4338CA)
internal val BrandViolet = Color(0xFF7C3AED)
internal val BrandTeal = Color(0xFF5EEAD4)
private val lightColors = lightColorScheme(
    primary = Color(0xFF4F46E5), onPrimary = Color.White,
    primaryContainer = Color(0xFFE0E7FF), onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Color(0xFF5B5F7A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E8F4), onSecondaryContainer = Color(0xFF1F2237),
    tertiary = Color(0xFF0D9488), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCCFBF1), onTertiaryContainer = Color(0xFF053B36),
    background = Color(0xFFF6F7FB), onBackground = Color(0xFF161827),
    surface = Color(0xFFF6F7FB), onSurface = Color(0xFF161827),
    surfaceVariant = Color(0xFFE4E6F0), onSurfaceVariant = Color(0xFF4A4E66),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEEF0F7), surfaceContainerHigh = Color(0xFFE8EAF3), surfaceContainerHighest = Color(0xFFDFE2EE),
    outline = Color(0xFF7A7F96), outlineVariant = Color(0xFFDCDFEA),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFFCE4E2), onErrorContainer = Color(0xFF410E0B),
)
private val darkColors = darkColorScheme(
    primary = Color(0xFFA5B4FC), onPrimary = Color(0xFF1E1B4B),
    primaryContainer = Color(0xFF3730A3), onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFFB8BCD6), onSecondary = Color(0xFF23263A),
    secondaryContainer = Color(0xFF2E3248), onSecondaryContainer = Color(0xFFE6E8F4),
    tertiary = Color(0xFF5EEAD4), onTertiary = Color(0xFF003731),
    tertiaryContainer = Color(0xFF115E59), onTertiaryContainer = Color(0xFFCCFBF1),
    background = Color(0xFF0D0F16), onBackground = Color(0xFFE6E8F2),
    surface = Color(0xFF0D0F16), onSurface = Color(0xFFE6E8F2),
    surfaceVariant = Color(0xFF2A2E40), onSurfaceVariant = Color(0xFFB9BDD2),
    surfaceContainerLowest = Color(0xFF090B10), surfaceContainerLow = Color(0xFF141722),
    surfaceContainer = Color(0xFF1A1E2B), surfaceContainerHigh = Color(0xFF222738), surfaceContainerHighest = Color(0xFF2B3145),
    outline = Color(0xFF8A8FA8), outlineVariant = Color(0xFF2F3447),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410), errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFF9DEDC),
)
private val shapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp),
)

private data class Dest(val label: String, val icon: Int)
private val dests = listOf(Dest("Ask", R.drawable.ic_ask), Dest("Chat", R.drawable.ic_chat), Dest("Folders", R.drawable.ic_folders),
    Dest("Compare", R.drawable.ic_compare), Dest("Setup", R.drawable.ic_setup))

/** The Second Brain mark on its indigo-to-violet tile, as on the launcher icon. */
@Composable
internal fun BrandTile(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.3f))
        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(BrandIndigo, BrandViolet))), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.brand_mark), contentDescription = null, modifier = Modifier.size(size * 0.62f))
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) darkColors else lightColors, typography = big, shapes = shapes) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var chatMode by rememberSaveable { mutableIntStateOf(0) }
        // Phones (under 600 dp wide) get the tab bar at the bottom; tablets and unfolded phones a rail at the side
        // (Android's window size classes), and the content is kept to a readable width in the middle.
        val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val wide = widthDp >= 600
        val narrow = widthDp < 400
        // Tab names in the small label size, so all five stay whole even on 360 dp phones.
        val navLabel = 12.sp
        val navColors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer, selectedTextColor = MaterialTheme.colorScheme.primary,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant)
        Scaffold(
            modifier = Modifier.semantics { testTagsAsResourceId = true },
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrandTile(36.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Second Brain", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    },
                    actions = {
                        // Everything runs on this phone; the badge says so where people look first. On narrow phones
                        // (under 400 dp) the lock alone, so the name is never cut.
                        Row(Modifier.padding(end = 12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer)
                            .padding(horizontal = if (narrow) 8.dp else 10.dp, vertical = if (narrow) 6.dp else 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lock, contentDescription = if (narrow) "On this phone" else null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(16.dp))
                            if (!narrow) {
                                Spacer(Modifier.width(6.dp))
                                Text("On this phone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                )
            },
            bottomBar = {
                // Five destinations with icons and one-line labels at the bottom, where the thumb is.
                if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp, windowInsets = WindowInsets(0, 0, 0, 0)) {
                    dests.forEachIndexed { i, d ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, modifier = Modifier.testTag("tab_${d.label.lowercase()}"),
                            icon = { Icon(androidx.compose.ui.res.painterResource(d.icon), contentDescription = null) },
                            label = { Text(d.label, fontSize = navLabel, letterSpacing = 0.sp, maxLines = 1, softWrap = false, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Medium) },
                            colors = navColors)
                    }
                }
            },
        ) { pad ->
            Row(Modifier.padding(pad).fillMaxSize()) {
                if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, windowInsets = WindowInsets(0, 0, 0, 0)) {
                    Spacer(Modifier.height(8.dp))
                    dests.forEachIndexed { i, d ->
                        NavigationRailItem(selected = tab == i, onClick = { tab = i }, modifier = Modifier.padding(vertical = 4.dp).testTag("tab_${d.label.lowercase()}"),
                            icon = { Icon(androidx.compose.ui.res.painterResource(d.icon), contentDescription = null) },
                            label = { Text(d.label, fontSize = navLabel, letterSpacing = 0.sp, maxLines = 1, softWrap = false, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Medium) },
                            colors = NavigationRailItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer, selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant))
                    }
                }
                // Lines of about 70 to 90 characters read best; on a tablet the screen is centred at 760 dp.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                        when (tab) { 0 -> AskScreen { t, m -> chatMode = m; tab = t }; 1 -> ChatScreen(chatMode) { chatMode = it }; 2 -> FoldersScreen(); 3 -> CompareScreen(); else -> SetupScreen() }
                    }
                }
            }
        }
    }
}

/** One part of a screen: a white card with a title, an optional line under it and its content. */
@Composable
internal fun SectionCard(title: String? = null, subtitle: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { sub ->
                // A long explanation shows two lines; More opens the rest, so the card leads with what it is for.
                val long = sub.length > 140
                var open by remember { mutableStateOf(false) }
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (long && !open) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                if (long) Text(if (open) "Less" else "More", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(MaterialTheme.shapes.small).clickable { open = !open }.padding(vertical = 2.dp))
            }
            content()
        }
    }
}

/**
 * A Setup card folded to one line, its name and where it stands ("Voice · Supertonic 3"), that opens with a tap
 * (the tester on v0.3.2: "The gui is cluttered. Need clean up"). It starts open only when it needs something done.
 * The header is tagged fold_<key>; while folded the arrow is tagged folded_<key> and the content is not drawn.
 */
@Composable
internal fun FoldCard(key: String, title: String, summary: String?, startOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(key) { mutableStateOf(startOpen) }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp).testTag("fold_$key"),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("fold_summary_$key"))
            }
            Text(if (open) "\u25B2" else "\u25BC", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(if (open) "unfolded_$key" else "folded_$key"))
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** A small rounded label, such as a file's kind or a model's state. */
@Composable
internal fun Pill(text: String, color: Color = MaterialTheme.colorScheme.secondaryContainer, onColor: Color = MaterialTheme.colorScheme.onSecondaryContainer, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = onColor, maxLines = 1,
        modifier = modifier.clip(CircleShape).background(color).padding(horizontal = 10.dp, vertical = 3.dp))
}

/** Marks text written by a cloud model: a small cloud and where it was written ("Cloud · NVIDIA · minimax-m3.1-flash"). */
@Composable
internal fun CloudBadge(label: String, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_cloud), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text("Cloud · $label", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A line with a coloured dot for ready (green) or not ready (grey). */
@Composable
internal fun StatusRow(name: String, ok: Boolean, state: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(state, style = MaterialTheme.typography.bodySmall, color = if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A message line in a tinted box: info, or error when [error] is set. */
@Composable
internal fun Notice(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .background(if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer).padding(12.dp))
}

@Composable
private fun AskScreen(onOpen: (tab: Int, chatMode: Int) -> Unit = { _, _ -> }) {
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
    var stopping by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun run() {
        if (text.isBlank() || busy) return
        // Hide the keyboard so the answer and results are visible.
        focus.clearFocus(); keyboard?.hide()
        busy = true
        stop.set(false); stopped = false; stopping = false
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
            stopping = false
            busy = false
        }
    }

    // The microphone (v0.3.2, the tester's ask): Whisper writes the question into the box, in whatever language is spoken.
    var micProblem by remember { mutableStateOf<String?>(null) }
    val mic = rememberMic(app, onHeard = { heard -> text = (text.trim() + " " + heard).trim() }, onProblem = { micProblem = it })

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            trailingIcon = { MicButton(mic, "ask", enabled = !busy) },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("query"),
            placeholder = { Text(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 400) "Ask about your files"
                else "Ask about your files, for example: what do I have about Carl Jung", maxLines = 2) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { run() }),
            singleLine = false, maxLines = 3,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
        )
        if (mic.state != "off") Box(Modifier.padding(top = 8.dp)) { MicBar(app, mic, "ask") { "" } }
        micProblem?.let { Notice(it, error = true, modifier = Modifier.padding(top = 8.dp)) }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf<Pair<String?, String>>(null to "All", "document" to "Docs", "image" to "Pictures", "audio" to "Audio", "video" to "Video", "apk" to "APKs").forEach { (key, label) ->
                FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label, maxLines = 1, softWrap = false) },
                    leadingIcon = if (filter == key) { { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) } } else null,
                    modifier = Modifier.testTag("filter_${key ?: "all"}"))
            }
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { run() }, enabled = !busy, modifier = Modifier.height(48.dp).testTag("ask"), contentPadding = PaddingValues(horizontal = 28.dp)) {
                Text(if (writing) "Writing answer..." else if (describing > 0) "Describing pictures..." else if (busy) "Searching..." else "Ask")
            }
            if (busy && (writing || describing > 0)) {
                OutlinedButton(onClick = { stop.set(true); stopping = true }, enabled = !stopping, modifier = Modifier.height(48.dp).testTag("stop_answer")) { Text(if (stopping) "Stopping..." else "Stop") }
            }
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        }
        if (stopped && !busy) Notice("You stopped the answer. The results below are from search.", modifier = Modifier.testTag("answer_stopped"))
        val r = result
        if (r == null && !busy) HomeLaunchpad(onOpen)
        if (r != null) {
            LazyColumn(Modifier.fillMaxSize().testTag("results"), contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    SectionCard {
                        val label = when {
                            writing -> "Answer, being written"
                            r.answerKind == "llm" -> "Answer"
                            r.answerKind == "folder" -> if (r.folder?.contains(", ") == true) "Files in your folders" else "Files in the folder"
                            else -> "What you have"
                        }
                        Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        val shown = if (writing && partial.isNotBlank()) partial else r.answer
                        // A cloud answer is marked as one (v0.3.3), and so is one the phone wrote because the cloud could not answer.
                        val cloudId = r.rag?.modelId?.takeIf { io.github.jalam1001.lsb.cloud.CloudLanguageModel.isCloud(it) }
                        if (!writing && r.answerKind == "llm" && cloudId != null) CloudBadge(io.github.jalam1001.lsb.cloud.CloudLanguageModel.label(cloudId), Modifier.testTag("answer_cloud"))
                        Text(shown, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("answer"))
                        if (!writing) r.rag?.note?.let { Text(it.replaceFirstChar { c -> c.uppercase() } + ".", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("answer_fallback")) }
                        // Read aloud, Copy and Share, as under a chat answer (v0.3.2).
                        if (!writing && shown.isNotBlank()) TextActions(app, shown, "answer", shareTitle = "Share the answer")
                        val how = when {
                            writing -> if (app.cloud.active()) "The cloud model is writing an answer from the results below." else "The local model is writing an answer from the results below."
                            r.answerKind == "llm" && cloudId != null -> "Written by ${io.github.jalam1001.lsb.cloud.CloudLanguageModel.label(cloudId)} on the provider's servers, from the numbered results below, which were sent there with your question. [n] is result n. (${"%.1f".format(r.tookMillis / 1000.0)} s)"
                            r.answerKind == "llm" -> "Written on this device by ${LlmCatalog.byId(r.rag?.modelId)?.displayName?.substringBefore(" (") ?: "the local model"} from the numbered results below. [n] is result n.${if (r.rag?.addedCitations?.isNotEmpty() == true) " The model wrote no result numbers, so the app added them by matching words." else ""} (${"%.1f".format(r.tookMillis / 1000.0)} s${r.rag?.stats?.takeIf { it.outputTokens > 0 }?.let { ", %.1f tokens per second".format(it.outputTokensPerSecond) } ?: ""})"
                            r.answerKind == "folder" -> "Every file of the folder, described from what the index holds: picture descriptions, text read in pictures, document text (${r.tookMillis} ms)." +
                                (if (r.undescribed.isNotEmpty() && describing == 0 && !busy) " Ask again to describe the pictures that have none yet." else "")
                            else -> "Summary of what you have and where, from the ${r.hits.size} results below (${r.tookMillis} ms)." + (r.llmNote?.let { " Note: $it." } ?: "")
                        }
                        // How the answer was made: two lines, the rest on a tap (details wait until asked for).
                        var howOpen by remember { mutableStateOf(false) }
                        Text(how, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (howOpen) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { howOpen = !howOpen }.testTag("answer_kind"))
                        if (r.answerKind == "llm" && r.summary != r.answer) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(r.summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("summary"))
                        }
                    }
                }
                if (r.hits.isNotEmpty()) item {
                    Text("${r.hits.size} results", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                }
                itemsIndexed(r.hits) { i, hit ->
                    val weak = hit.score < io.github.jalam1001.lsb.retrieval.Answer.WEAK
                    Card(Modifier.fillMaxWidth().testTag("result_$i"), shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // The number the answer cites as [n].
                                Box(Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                    Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(hit.file.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Pill("${hit.file.category.label} · ${hit.file.format.uppercase()}")
                                if (weak) Pill("weak match", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                            }
                            Text(hit.file.location.substringBeforeLast('/'), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            // What the passage says; for a picture, its description and the text read from it.
                            hit.evidence.filter { it.chunk.text.isNotBlank() }.take(2).forEach { ev ->
                                val label = when (ev.chunk.locator) {
                                    io.github.jalam1001.lsb.indexing.Indexer.DESCRIPTION -> "Description: "
                                    io.github.jalam1001.lsb.extraction.image.ImageExtractor.TEXT_IN_PICTURE -> "Text in the picture: "
                                    else -> ""
                                }
                                Text(label + ev.chunk.text.take(240), style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("evidence_${i}_${ev.chunk.locator ?: "text"}"))
                            }
                            // How it matched and its score are details: shown on a tap, so the card leads with the file.
                            var details by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { details = !details }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                    Text(if (details) "Hide details" else "Details", style = MaterialTheme.typography.labelLarge)
                                }
                                Spacer(Modifier.weight(1f))
                                FilledTonalButton(onClick = { openFile(context, hit.file.location) }) { Text("Open") }
                            }
                            if (details) {
                                val ev = hit.evidence.firstOrNull { it.matchedBy != "attached" }
                                Text("Relevance %.2f".format(hit.score) + (ev?.let { e ->
                                    ". Matched by ${e.matchedBy.replace('_', ' ')}, from ${Answer.provenance(e.chunk.sourceType)}" + (e.chunk.locator?.let { " ($it)" } ?: "") } ?: "") + ".",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One thing the app can do, as a tile on the Ask tab: a tap opens it. New functions get a tile here. */
private data class Tool(val tag: String, val title: String, val line: String, val icon: Int, val tab: Int, val chatMode: Int = 0)
private val tools = listOf(
    Tool("home_chat", "Chat", "Talk to the model, attach a picture or PDF", R.drawable.ic_chat, 1, 0),
    Tool("home_translate", "Translate", "11 languages, typed or from a photo", R.drawable.ic_translate, 1, 1),
    Tool("home_folders", "Folders", "Choose what search can see", R.drawable.ic_folders, 2),
    Tool("home_compare", "Compare", "Test models on this phone", R.drawable.ic_compare, 3),
    Tool("home_models", "Models", "Find, add and pick models", R.drawable.ic_setup, 4),
)

/** The Ask tab before a question: what is ready on this phone, then every function as a tile. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeLaunchpad(onOpen: (Int, Int) -> Unit) {
    val app = LsbApp.of(LocalContext.current)
    val files = remember { runCatching { app.brain.stats().files }.getOrNull() }
    val model = remember { LlmCatalog.byId(app.llm.selectedId)?.takeIf { app.llm.ready() }?.displayName?.substringBefore(" (") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // What is ready, in one row of status chips.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (files == null || files == 0) "No files indexed yet" else "$files files indexed",
                if ((files ?: 0) > 0) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                if ((files ?: 0) > 0) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer)
            Pill(model?.let { "$it ready" } ?: "Search only, no answer model",
                if (model != null) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                if (model != null) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer)
            Pill("Works offline")
        }
        Text("Ask a question above, or open one of these.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Two tiles to a row; each with its own coloured mark so it is found by colour as well as by name.
        val accents = listOf(
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer,
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
        )
        tools.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { t ->
                    val (bg, fg) = accents[tools.indexOf(t) % accents.size]
                    Column(Modifier.weight(1f).heightIn(min = 132.dp).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        .clickable { onOpen(t.tab, t.chatMode) }.padding(16.dp).testTag(t.tag),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
                            Icon(androidx.compose.ui.res.painterResource(t.icon), contentDescription = null, tint = fg, modifier = Modifier.size(24.dp))
                        }
                        Text(t.title, style = MaterialTheme.typography.titleSmall)
                        Text(t.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!granted) {
            SectionCard("Allow access to your files", "Second Brain needs \"All files access\" to read the folders you choose. It only reads them and never changes or uploads your files.") {
                Button(onClick = {
                    context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)))
                }, modifier = Modifier.testTag("grant_access")) { Text("Allow all files access") }
            }
        }
        SectionCard("Folders to index", if (roots.isEmpty()) "No folders yet. Add one below." else null) {
            roots.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.location.substringAfterLast('/').ifEmpty { r.location }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(r.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        // Files are dropped off the main thread: a large folder has many passages and vectors.
                        scope.launch { val n = withContext(Dispatchers.Default) { app.brain.removeRoot(r.id) }; message = "Removed ${r.location} and its $n indexed files."; tick++ }
                    }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), modifier = Modifier.testTag("remove_root")) { Text("Remove") }
                }
            }
            message?.let { Notice(it) }
        }
        // Android's own folder picker refuses Download and the top of internal storage ("Can't use this
        // folder", phone test of v0.1.1). The app has All files access, so it lists folders itself.
        SectionCard("Add a folder") {
            if (granted) {
                Text("Common folders", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val base = Environment.getExternalStorageDirectory()
                val common = listOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music").map { File(base, it) }.filter { it.isDirectory }
                val have = roots.map { it.location }.toSet()
                // Chips wrap to the next line as needed, each name on one line (phone test of v0.2.0: in rows of
                // three the third button was cut off and "Music" broke in two).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    common.forEach { d ->
                        val added = d.absolutePath in have
                        FilterChip(selected = added, onClick = { if (!added) add(d.absolutePath) }, enabled = !added,
                            label = { Text(if (added) "${d.name} added" else d.name, maxLines = 1, softWrap = false) },
                            leadingIcon = if (added) { { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) } } else null,
                            modifier = Modifier.testTag("quick_${d.name}"))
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
        }
        val ready = app.models.textReady() && app.models.visualReady()
        SectionCard("Indexing") {
            if (!ready) Notice("Install the models on the Setup tab before indexing.", error = true)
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
            if (p.running && p.phase == "describing" && p.toDescribe > 0) LinearProgressIndicator(progress = { (p.described + p.describeFailed).toFloat() / p.toDescribe }, modifier = Modifier.fillMaxWidth())
            else if (p.running && p.toProcess > 0) LinearProgressIndicator(progress = { p.processed.toFloat() / p.toProcess }, modifier = Modifier.fillMaxWidth())
            Text(progressText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("progress"))
            p.recentErrors.takeIf { it.isNotEmpty() }?.let { Text("Recent problems:\n" + it.takeLast(5).joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        if (stats != null) {
            SectionCard("Index") {
                // The counts that matter first, large; the details under them.
                // Tiles as wide as their words and wrapping to a new row as needed (phone test of v0.2.0:
                // in three equal tiles "documents" broke in the middle of the word).
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("files" to stats.files, "documents" to (stats.byCategory[Category.DOCUMENT] ?: 0), "pictures" to (stats.byCategory[Category.IMAGE] ?: 0)).forEach { (label, n) ->
                        Column(Modifier.widthIn(min = 88.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp)) {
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
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("stats"),
                )
            }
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val searchAll = textOk && visOk && ocrOk
        FoldCard("search", "Search models", if (st.running) "Installing" else if (searchAll) "Ready: text, pictures and text in pictures" else "Not downloaded yet",
            startOpen = !searchAll) {
            Text("They run on this device. They are downloaded once (about ${io.github.jalam1001.lsb.inference.ModelCatalog.totalBytes / 1_000_000} MB, checked against pinned SHA-256 checksums); after that the app works fully offline.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StatusRow("Text model (all-MiniLM-L6-v2)", textOk, if (textOk) "installed" else "not installed", Modifier.testTag("model_text"))
            StatusRow("Image model (CLIP ViT-B/32)", visOk, if (visOk) "installed" else "not installed", Modifier.testTag("model_visual"))
            StatusRow("Text reader for pictures and scanned pages (PP-OCRv5)", ocrOk, if (ocrOk) "installed" else "not installed, download the models to add it", Modifier.testTag("model_ocr"))
            if (st.running && st.source == "found on phone") Notice("Checking models kept on this phone from an earlier install")
            if (st.running) {
                Text("Installing ${st.currentFile ?: ""}: ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { app.models.cancelInstall() }) { Text("Cancel") }
            } else {
                st.error?.let { Notice("Last attempt failed: $it", error = true) }
                val all = textOk && visOk && ocrOk
                if (!all) Button(onClick = { app.models.startDownload() }, modifier = Modifier.testTag("download_models")) { Text("Download models") }
                else OutlinedButton(onClick = { }, enabled = false, modifier = Modifier.testTag("download_models")) { Text("All search models installed") }
                if (!all) {
                    OutlinedTextField(value = importPath, onValueChange = { importPath = it }, label = { Text("Or import from folder") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedButton(onClick = { app.models.startImport(File(importPath)) }) { Text("Import models") }
                }
            }
        }
        val llmSummary = remember(tick) {
            val ls = app.llm.state
            when {
                ls.running -> "Downloading"
                !app.llm.enabled -> "Off: answers are summaries of the search results"
                LlmCatalog.byId(app.llm.selectedId)?.takeIf { app.llm.isInstalled(it) } != null -> LlmCatalog.byId(app.llm.selectedId)!!.displayName + " in use"
                else -> "Optional, none downloaded"
            }
        }
        FoldCard("answer", "Answer model (optional)", llmSummary) { AnswerModelSection(app, tick) }
        // Cloud answer models with the person's own API key (v0.3.3), folded like the other optional parts.
        FoldCard("cloud", "Cloud models (optional)", remember(tick) { cloudSummary(app) }) { CloudSection(app, tick) }
        FoldCard("voice", "Voice (optional)", remember(tick) { voiceSummary(app) }) { VoiceSection(app, tick) }
        PhoneAdviceCard(app, tick)
        HuggingFaceCard(app, tick)
        // For people who script the app: folded away until opened.
        FoldCard("api", "Local REST API", if (apiOn) "On, at 127.0.0.1:${app.settings.apiPort}, this device only" else "Off") {
            run {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Serve on 127.0.0.1:${app.settings.apiPort} (this device only)", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = apiOn, onCheckedChange = { apiOn = it; app.settings.apiEnabled = it; BrainService.start(context, BrainService.ACTION_RESTART_API) })
                }
                OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Access token (optional)") },
                    supportingText = { Text("When set, requests must send: Authorization: Bearer <token>") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedButton(onClick = { app.settings.apiToken = token; BrainService.start(context, BrainService.ACTION_RESTART_API) }) { Text("Save token") }
            }
            BrainService.apiError?.let { Notice("API problem: $it", error = true) }
        }
        val cloudOn = remember(tick) { app.cloud.active() }
        FoldCard("privacy", "Privacy", if (cloudOn) "Cloud answers are on: questions and found passages go to ${app.cloud.provider.name}" else "Files are only read; nothing leaves this phone but model downloads") {
            Text("Your files are only read, never modified, moved or uploaded. The index stays in this app's private storage and is excluded from backups. With All files access the models are kept in the LocalSecondBrain folder so they survive an uninstall; that folder is not indexed. The only network use is the one-time model downloads and, when you search Hugging Face, your search words; answers and translations are written on this device, unless you turn on cloud answers.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Cloud answers (off unless you turn them on in Cloud models): your question, the passages search found for it and chat messages go to NVIDIA or OpenRouter, whichever you chose. Your API key is encrypted with a key held in Android Keystore, kept only on this phone, left out of backups, and never shown again or given out by the REST API.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("privacy_cloud"))
            Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
    Text("A language model that runs on this device and writes the answer from the files that search found, naming each file. Search works without it. " +
        "Suggested for this device: ${app.llm.recommended.displayName}.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Write answers with the model", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = enabled, onCheckedChange = { enabled = it; app.llm.enabled = it }, modifier = Modifier.testTag("llm_enabled"))
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Describe pictures while indexing (models that read pictures; slow, best while charging)", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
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
        Card(Modifier.fillMaxWidth().testTag("llm_list"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(vertical = 6.dp)) {
                LlmCatalog.families.forEach { fam ->
                    Text(fam, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).testTag("llm_family_$fam"))
                    LlmCatalog.models.filter { it.family == fam }.forEach { m ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                expanded = false; shown = m.id
                                // Picking a model that is on the phone puts it in use; one to download is shown below with its Download button.
                                if (m.id in installed && m.id != selected && !m.translationOnly) { selected = m.id; app.llm.selectedId = m.id }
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
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.displayName, style = MaterialTheme.typography.titleMedium)
                Text("${m.bytes / 1_000_000} MB, ${m.license}. ${m.note}", style = MaterialTheme.typography.bodyMedium)
                Pill(standing(m), if (m.id in installed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                    if (m.id in installed) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer, Modifier.testTag("llm_state_${m.id}"))
                if (st.running && st.model == m.id) {
                    Text("${st.phase ?: ""} ${st.file ?: ""} ${st.bytesDone / 1_000_000} of ${st.bytesTotal / 1_000_000} MB")
                    LinearProgressIndicator(progress = { if (st.bytesTotal > 0) st.bytesDone.toFloat() / st.bytesTotal else 0f }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { app.llm.cancelInstall() }) { Text("Cancel") }
                } else if (m.id in installed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (m.id != selected && !m.translationOnly) Button(onClick = { selected = m.id; app.llm.selectedId = m.id }, modifier = Modifier.testTag("llm_use_${m.id}")) { Text("Use") }
                        if (m.translationOnly) Text("Choose it in Chat, Translate.", style = MaterialTheme.typography.bodySmall)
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
    if (!st.running) st.error?.let { Notice("Last attempt failed: $it", error = true) }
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
    var translate by rememberSaveable { mutableStateOf(false) }
    var shownId by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val reports = remember(tick / 5, refresh) { app.bench.list().map { it.nameWithoutExtension } }
    val reportId = shownId ?: reports.firstOrNull()
    val report = remember(reportId, refresh, st.running) { reportId?.let { app.bench.read(it) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      VoiceCompareCard(app)
      SectionCard("Compare models", "Every chosen model answers the same questions from the same search results and describes the same pictures; translation models only translate. Time, speed and memory are measured on this phone; you rate the answers. Results are kept in ${app.bench.dir().absolutePath}.") {
        if (installed.isEmpty()) Notice("Install answer models in Setup first.", error = true)
        installed.forEach { m ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = m.id in chosen, onCheckedChange = { c -> chosen = if (c) chosen + m.id else chosen - m.id }, modifier = Modifier.testTag("bench_pick_${m.id}"))
                Text(m.displayName.substringBefore(" ("), style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedTextField(value = questions, onValueChange = { questions = it }, label = { Text("Questions, one per line") }, modifier = Modifier.fillMaxWidth().testTag("bench_questions"))
        OutlinedTextField(value = pictures, onValueChange = { pictures = it.filter(Char::isDigit).take(2) }, label = { Text("Pictures to describe") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Also translate one sentence from English into the 10 other translator languages", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = translate, onCheckedChange = { translate = it }, modifier = Modifier.testTag("bench_translate"))
        }
        if (st.running) {
            Text("Running: ${st.step ?: ""} (${st.done} of ${st.total})", modifier = Modifier.testTag("bench_progress"))
            LinearProgressIndicator(progress = { if (st.total > 0) st.done.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { app.bench.cancel() }) { Text("Stop") }
        } else {
            st.error?.let { Text("Last run failed: $it", color = MaterialTheme.colorScheme.error) }
            Button(onClick = { if (app.bench.start(chosen.toList(), questions.lines(), pictures.toIntOrNull() ?: 0, translate)) shownId = null },
                enabled = chosen.isNotEmpty(), modifier = Modifier.testTag("bench_run")) { Text("Run comparison") }
            Text("Each model takes a few minutes on a phone; keep the screen on and the phone charging.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
        if (report != null) {
          SectionCard("Results", reportId) {
            val summary = report.optJSONArray("summary")
            for (i in 0 until (summary?.length() ?: 0)) {
                val s = summary!!.getJSONObject(i)
                val name = LlmCatalog.byId(s.getString("model"))?.displayName?.substringBefore(" (") ?: s.getString("model")
                val line = if (!s.optBoolean("loaded")) "$name: did not load" else buildString {
                    append("$name: ${s.optInt("answers")} of ${s.optInt("answers_asked")} answered")
                    if (!s.isNull("answer_ms_median")) append(", ${"%.0f".format(s.getLong("answer_ms_median") / 1000.0)} s each")
                    if (!s.isNull("output_tokens_per_s_median")) append(", ${s.getDouble("output_tokens_per_s_median")} tokens per second")
                    if (s.optInt("descriptions") > 0) append(", ${s.optInt("descriptions")} pictures at ${"%.0f".format(s.optLong("describe_ms_median") / 1000.0)} s each")
                    if (s.optInt("translations") > 0) append(", ${s.optInt("translations_checked")} of ${s.optInt("translations")} translations name Friday, ${"%.0f".format(s.optLong("translate_ms_median") / 1000.0)} s each")
                    if (!s.isNull("peak_memory_mb")) append(", up to ${s.getLong("peak_memory_mb")} MB")
                    if (s.optInt("rated") > 0) append(". Your score ${s.optInt("rating_score")} from ${s.optInt("rated")} ratings")
                    append(".")
                }
                Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("bench_summary_$i"))
            }
          }
            val rows = report.optJSONArray("rows")
            for (i in 0 until (rows?.length() ?: 0)) {
                val r = rows!!.getJSONObject(i)
                if (r.getString("kind") == "load") continue
                Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val name = LlmCatalog.byId(r.getString("model"))?.displayName?.substringBefore(" (") ?: r.getString("model")
                        Text((if (r.getString("kind") == "describe") "Picture ${r.getString("input")}" else r.getString("input")) + " - $name", style = MaterialTheme.typography.titleSmall)
                        val rtl = r.getString("kind") == "translate" && r.optString("input").startsWith("en->ar")
                        Text(if (r.optBoolean("ok")) r.optString("text") else "No answer: " + r.optString("error"),
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = if (rtl) androidx.compose.ui.text.style.TextDirection.Rtl else androidx.compose.ui.text.style.TextDirection.Content))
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
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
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
