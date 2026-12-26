package cc.sshshssh.halo

import android.net.Uri
import androidx.activity.BackEventCompat
import android.provider.OpenableColumns
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mohamedrejeb.richeditor.model.HeadingStyle
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.BasicRichTextEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

// Editor design (apple-design review): Notes-like content layer (opaque grouped
// background, 17sp body / 28sp title, monochrome controls, accent only for the
// selected segment, active format state and the single prominent Publish
// action); formatting toolbar is a floating functional layer above the
// keyboard with 44dp targets; settings live in a sheet, not on the canvas.

enum class EditorMode { Rich, Markdown }

/** App-scoped publish job: publishing runs in the background so the editor
 *  can be minimized (back) without interrupting it. The floating pill in
 *  MainActivity observes this state (Apple-style progress feedback in the
 *  interface, not an alert). On failure the local draft is kept and the
 *  pill offers retry. */
object PublishCenter {
    sealed interface State {
        data object Idle : State
        data class Running(val label: String) : State
        data class Done(val label: String) : State
        data class Failed(val label: String) : State
    }
    var state by mutableStateOf<State>(State.Idle)
        private set
    /** Set by the app shell: a background job hitting a dead session
     *  sends the user straight back to the login screen. */
    @Volatile var onAuthExpired: (() -> Unit)? = null
    private var retryAction: (() -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Run work that must survive leaving the editor / switching tabs
     *  (save draft, unpublish, menu publish/delete, list reload). */
    fun launch(block: suspend () -> Unit) { scope.launch { block() } }

    fun start(label: String, job: suspend () -> String) {
        state = State.Running(label)
        retryAction = { start(label, job) }
        scope.launch {
            try {
                val done = job()
                state = State.Done(done)
                delay(4000)
                if (state is State.Done) state = State.Idle
            } catch (e: CancellationException) {
                // App-scoped scope should not cancel; if it ever does,
                // show Chinese + retry, never the raw coroutine message.
                state = State.Failed(HaloApi.friendlyError(e))
            } catch (e: AuthExpiredException) {
                state = State.Idle
                onAuthExpired?.invoke()
            } catch (e: Exception) {
                state = State.Failed(HaloApi.friendlyError(e))
            }
        }
    }
    fun retry() { retryAction?.invoke() }
    fun dismiss() { state = State.Idle }
}


/** Editor liquid glass (apple-design): glass only on functional layer
 *  (top capsules, segmented, floating toolbar), never on body content.
 *  Content is recorded via layerBackdrop; glass controls live outside it. */
@Composable
private fun Modifier.editorGlass(level: Int, backdrop: Backdrop,
                                 shape: RoundedCornerShape): Modifier {
    val dark = isSystemInDarkTheme()
    return if (level == 0) {
        this.shadow(8.dp, shape).clip(shape)
            .background(if (dark) Color(0xFF1C1C1E) else Color.White)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
    } else {
        this.drawBackdrop(
            backdrop = backdrop, shape = { shape },
            effects = {
                vibrancy()
                if (level == 2) {
                    blur(6f.dp.toPx())
                    lens(24f.dp.toPx(), 32f.dp.toPx(), depthEffect = true, chromaticAberration = true)
                } else {
                    blur(10f.dp.toPx())
                    lens(18f.dp.toPx(), 22f.dp.toPx())
                }
            },
            highlight = { Highlight.Default.copy(alpha = if (level == 2) 1f else 0.8f) },
            shadow = { Shadow.Default },
            innerShadow = if (level == 2) ({ InnerShadow(radius = 8.dp, alpha = 0.6f) }) else null,
            onDrawSurface = {
                drawRect(if (dark) Color(0xFF121212).copy(alpha = 0.35f)
                         else Color(0xFFFAFAFA).copy(alpha = 0.4f))
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    store: Store, site: Site, cookie: String,
    detail: PostDetail?, localDraft: LocalDraft?,
    onClose: () -> Unit, onDone: (String) -> Unit,
    onMinimize: () -> Unit = onClose,
    glassLevel: Int = 1
) {
    val editorBackdrop = rememberLayerBackdrop()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val accent = MaterialTheme.colorScheme.primary

    // Deterministic per article so re-editing the same post reuses one draft.
    val draftId = remember {
        detail?.name?.let { "post-$it" } ?: localDraft?.id ?: UUID.randomUUID().toString()
    }
    var title by remember { mutableStateOf(localDraft?.title ?: detail?.title ?: "") }
    var slug by remember {
        mutableStateOf(localDraft?.slug ?: detail?.slug ?: "")
    }
    var mode by remember {
        mutableStateOf(
            when {
                localDraft != null -> if (localDraft.mode == "rich") EditorMode.Rich else EditorMode.Markdown
                detail?.rawType?.contains("markdown", true) == true -> EditorMode.Markdown
                else -> EditorMode.Rich
            }
        )
    }
    val initialMarkdown = remember {
        when {
            localDraft != null -> localDraft.markdown
            detail == null -> ""
            detail.rawType.contains("markdown", true) -> detail.raw
            else -> RichTextState().setHtml(detail.content.ifBlank { detail.raw }).toMarkdown()
        }
    }
    var mdValue by remember { mutableStateOf(TextFieldValue(initialMarkdown)) }
    val richState = rememberRichTextState()
    var richReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (initialMarkdown.isNotBlank()) richState.setMarkdown(initialMarkdown)
        richState.config.linkColor = accent
        richState.config.codeSpanBackgroundColor =
            if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
        richState.config.codeBlockBackgroundColor =
            if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
        richReady = true
    }

    var categories by remember { mutableStateOf<List<Taxon>>(emptyList()) }
    var tags by remember { mutableStateOf<List<Taxon>>(emptyList()) }
    var selectedCategories by remember {
        mutableStateOf((localDraft?.categories ?: detail?.categories ?: emptyList()).toSet())
    }
    var selectedTags by remember {
        mutableStateOf((localDraft?.tags ?: detail?.tags ?: emptyList()).toSet())
    }
    LaunchedEffect(site.url) {
        categories = try { HaloApi.categories(site.url, cookie) } catch (e: Exception) { emptyList() }
        tags = try { HaloApi.tags(site.url, cookie) } catch (e: Exception) { emptyList() }
    }

    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedLabel by remember { mutableStateOf(if (localDraft != null) "本地草稿" else "") }
    var showSettings by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var postSettings by remember {
        mutableStateOf(PostSettings.fromPostJson(detail?.postJson))
    }
    var newCategory by remember { mutableStateOf("") }
    var newTag by remember { mutableStateOf("") }
    var creatingTaxon by remember { mutableStateOf<String?>(null) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var linkUrl by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var historyVersions by remember { mutableStateOf<List<PostVersion>>(emptyList()) }
    var previewVersion by remember { mutableStateOf<PostVersion?>(null) }
    var pendingDeleteVersion by remember { mutableStateOf<PostVersion?>(null) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backEdgeSign by remember { mutableFloatStateOf(1f) }

    fun currentMarkdown(): String =
        if (mode == EditorMode.Markdown) mdValue.text else richState.toMarkdown()

    fun switchMode(target: EditorMode) {
        if (target == mode) return
        if (target == EditorMode.Markdown) {
            mdValue = TextFieldValue(richState.toMarkdown())
        } else {
            richState.setMarkdown(mdValue.text)
        }
        mode = target
    }

    // ---- History versions ----
    // Snapshots are throttled during typing (at most one per 60s) and forced
    // at meaningful moments: opening, manual save, before publish, leaving
    // the editor, and before restoring an older version. The store dedupes
    // identical content and keeps the newest 20 per article.
    val historyKey = remember { versionKey(detail?.name ?: localDraft?.postName, draftId) }
    var lastSnapshotAt by remember { mutableLongStateOf(0L) }

    fun snapshot(source: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSnapshotAt < 60_000) return
        val md = currentMarkdown()
        if (title.isBlank() && md.isBlank()) return
        val stored = store.addVersion(
            PostVersion(
                id = UUID.randomUUID().toString(), siteUrl = site.url,
                postName = detail?.name ?: localDraft?.postName, key = historyKey,
                title = title, slug = slug, markdown = md,
                mode = if (mode == EditorMode.Rich) "rich" else "markdown",
                categories = selectedCategories.toList(), tags = selectedTags.toList(),
                updatedAt = now, source = source
            )
        )
        if (stored || force) lastSnapshotAt = now
    }

    fun refreshHistory() { historyVersions = store.versions(site.url, historyKey) }

    fun restoreVersion(v: PostVersion) {
        // Current content is snapshotted first, so restoring is reversible.
        snapshot("恢复前", force = true)
        title = v.title
        slug = v.slug
        selectedCategories = v.categories.toSet()
        selectedTags = v.tags.toSet()
        mdValue = TextFieldValue(v.markdown)
        richState.setMarkdown(v.markdown)
        mode = if (v.mode == "rich") EditorMode.Rich else EditorMode.Markdown
        savedLabel = "已恢复历史版本"
        previewVersion = null
        showHistory = false
    }

    fun closeEditor() {
        snapshot("退出编辑", force = true)
        onClose()
    }

    // Snapshot the content as opened, so the pre-edit state is recoverable.
    LaunchedEffect(richReady) {
        if (richReady) snapshot("打开编辑", force = true)
    }

    // Local autosave: debounce edits, persist per site; restored from draft box.
    LaunchedEffect(Unit) {
        snapshotFlow {
            Triple(title, mode, if (mode == EditorMode.Markdown) mdValue.text
                else richState.annotatedString.text)
        }.collectLatest { (t, m, _) ->
            delay(700)
            val md = currentMarkdown()
            if (t.isBlank() && md.isBlank()) return@collectLatest
            store.saveDraft(
                LocalDraft(
                    id = draftId, siteUrl = site.url, postName = detail?.name,
                    title = t, slug = slug, markdown = md,
                    mode = if (m == EditorMode.Rich) "rich" else "markdown",
                    categories = selectedCategories.toList(), tags = selectedTags.toList(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            snapshot("自动保存")
            savedLabel = "已自动保存 " +
                SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
        }
    }

    fun effectiveSlug(): String {
        val s = slug.trim().lowercase()
            .replace(Regex("[^a-z0-9\\-_]"), "-").trim('-')
        if (s.isNotBlank()) return s
        return "post-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date())
    }

    fun save(publish: Boolean) {
        if (title.isBlank()) { error = "先写个标题吧"; return }
        error = null
        snapshot(if (publish) "发布前" else "手动保存", force = true)
        // Snapshot everything now: the editor may be minimized/closed while
        // the background job runs.
        val md = currentMarkdown()
        val (raw, content, rawType) = if (mode == EditorMode.Markdown) {
            Triple(md, RichTextState().setMarkdown(md).toHtml(), "markdown")
        } else {
            val html = richState.toHtml()
            Triple(html, html, "html")
        }
        val titleSnapshot = title.trim()
        val slugSnapshot = effectiveSlug()
        val catsSnapshot = selectedCategories.toList()
        val tagsSnapshot = selectedTags.toList()
        val settingsSnapshot = postSettings
        if (publish) {
            // Minimizable publish: hand off to the app-scoped job and return
            // to the list immediately; progress shows in the floating pill.
            // Local draft is deleted only on success, kept for retry on
            // failure (timeout included).
            var savedName: String? = null
            PublishCenter.start("正在发布「$titleSnapshot」…") {
                val name = savedName ?: HaloApi.savePost(
                    site.url, cookie, detail, titleSnapshot, slugSnapshot,
                    catsSnapshot, tagsSnapshot, raw, content, rawType, settingsSnapshot
                ).also { savedName = it }
                HaloApi.publishPost(site.url, cookie, name)
                store.rekeyVersions(site.url, historyKey, name)
                store.deleteDraft(draftId)
                "文章已发布"
            }
            onMinimize()
            return
        }
        busy = "保存中…"
        PublishCenter.launch {
            try {
                val savedName = HaloApi.savePost(
                    site.url, cookie, detail, titleSnapshot, slugSnapshot,
                    catsSnapshot, tagsSnapshot, raw, content, rawType, settingsSnapshot
                )
                store.rekeyVersions(site.url, historyKey, savedName)
                store.deleteDraft(draftId)
                onDone("草稿已保存到博客")
            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke() }
            catch (e: Exception) {
                error = HaloApi.friendlyError(e)
            }
            busy = null
        }
    }

    fun unpublish() {
        val name = detail?.name ?: return
        busy = "处理中…"; error = null
        PublishCenter.launch {
            try {
                HaloApi.unpublishPost(site.url, cookie, name)
                onDone("已取消发布，文章回到草稿")
            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke() }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            busy = null
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "图片上传中…"; error = null
        scope.launch {
            try {
                val (fileName, mime, bytes) = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    var name = "image.jpg"
                    resolver.query(uri, null, null, null, null)?.use { c ->
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
                    }
                    val type = resolver.getType(uri) ?: "image/jpeg"
                    val data = resolver.openInputStream(uri)?.readBytes()
                        ?: throw ApiException("读不到这张图片")
                    Triple(name, type, data)
                }
                val url = HaloApi.uploadImage(site.url, cookie, fileName, mime, bytes)
                if (mode == EditorMode.Markdown) {
                    mdValue = insertAtCursor(mdValue, "\n![]($url)\n")
                } else {
                    richState.insertHtmlAfterSelection("<p><img src=\"$url\" alt=\"\" /></p>")
                }
            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke() }
            catch (e: Exception) {
                error = HaloApi.friendlyError(e)
            }
            busy = null
        }
    }

    // Predictive back inside the editor: the gesture previews the editor
    // shrinking/sliding away (cancellable, apple-design motion), releasing
    // returns to the post list on the current tab instead of exiting the
    // app. If a sheet/dialog is open, back closes only that layer. The
    // tab-level handler in MainActivity is disabled while editing, so the
    // two never conflict; sheets composed later also win if they handle
    // back themselves.
    PredictiveBackHandler(enabled = true) { flow ->
        try {
            flow.collect { event ->
                if (!showSettings && !showHistory && !showLinkDialog && !showPreview) {
                    backProgress = event.progress
                    backEdgeSign =
                        if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                }
            }
            when {
                showPreview -> showPreview = false
                pendingDeleteVersion != null -> pendingDeleteVersion = null
                showLinkDialog -> showLinkDialog = false
                showHistory -> { previewVersion = null; showHistory = false }
                showSettings -> showSettings = false
                else -> closeEditor()
            }
        } catch (e: Exception) {
            // gesture cancelled: preview springs back via progress reset
        } finally {
            backProgress = 0f
        }
    }

    // No opaque background on the outer box: the editor is overlaid on the
    // list, so during the predictive-back swipe the list shows around the
    // shrinking editor card (real follow-the-finger depth, iOS style).
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val p = backProgress
                scaleX = 1f - 0.08f * p; scaleY = 1f - 0.08f * p
                alpha = 1f - 0.08f * p
                translationX = size.width * 0.42f * p * backEdgeSign
                shadowElevation = 24f * p
            }
            .clip(RoundedCornerShape((28f * backProgress).dp))
            .background(MaterialTheme.colorScheme.background)
            .layerBackdrop(editorBackdrop)
            .statusBarsPadding().imePadding()
    ) {
        Spacer(Modifier.height(112.dp))
        if (error != null) {
            Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        }

        // Canvas: title + body scroll together, Notes-style.
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            BasicTextField(
                value = title, onValueChange = { title = it.replace("\n", "") },
                textStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground, lineHeight = 34.sp),
                cursorBrush = SolidColor(accent),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) Text("标题", fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                        inner()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            if (mode == EditorMode.Rich) {
                if (richReady) {
                    BasicRichTextEditor(
                        state = richState,
                        textStyle = TextStyle(fontSize = 17.sp, lineHeight = 28.sp,
                            color = MaterialTheme.colorScheme.onBackground),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp)
                    )
                }
            } else {
                BasicTextField(
                    value = mdValue, onValueChange = { mdValue = it },
                    textStyle = TextStyle(fontSize = 16.sp, lineHeight = 26.sp,
                        fontFamily = FontFamily.Default,
                        color = MaterialTheme.colorScheme.onBackground),
                    cursorBrush = SolidColor(accent),
                    decorationBox = { inner ->
                        Box {
                            if (mdValue.text.isEmpty()) Text("用 Markdown 写正文…",
                                fontSize = 16.sp, fontFamily = FontFamily.Default,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                            inner()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp)
                )
            }
            Spacer(Modifier.height(40.dp))
        }

        Spacer(Modifier.height(72.dp))
    }
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        // Top bar: back + autosave status | settings + prominent publish.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Back: standalone glass circle capsule
            Box(Modifier.size(44.dp).editorGlass(glassLevel, editorBackdrop, RoundedCornerShape(22.dp))
                .clickable { closeEditor() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    busy != null -> busy!!
                    savedLabel.isNotBlank() -> savedLabel
                    detail != null -> if (detail.phase == "PUBLISHED") "已发布" else "草稿"
                    else -> "新文章"
                },
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Row(Modifier.editorGlass(glassLevel, editorBackdrop, RoundedCornerShape(22.dp))
                .padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { showPreview = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Visibility, "预览文章", Modifier.size(22.dp))
            }
            IconButton(
                onClick = { refreshHistory(); previewVersion = null; showHistory = true },
                modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.History, "历史版本", Modifier.size(22.dp))
            }
            IconButton(onClick = { showSettings = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Tune, "文章设置", Modifier.size(22.dp))
            }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { save(publish = true) }, enabled = busy == null,
                shape = CircleShape, contentPadding = PaddingValues(horizontal = 18.dp),
                modifier = Modifier.height(44.dp)
            ) { Text("发布", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        }

        // iOS segmented control (apple-design materials/liquid-glass):
        // outer glass capsule, selected segment is a sliding rounded
        // capsule thumb (white/dark fill + hairline + soft shadow),
        // monochrome labels, accent reserved for Publish. The old
        // primary-tinted block + square shadow read as a blue rectangle.
        BoxWithConstraints(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth()
                .editorGlass(glassLevel, editorBackdrop, RoundedCornerShape(20.dp))
                .padding(3.dp)
        ) {
            val segW = maxWidth / 2
            val thumbX by animateFloatAsState(
                targetValue = if (mode == EditorMode.Rich) 0f else 1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                label = "segmentThumb")
            Box(
                Modifier.offset(x = segW * thumbX).width(segW).height(34.dp)
                    .shadow(3.dp, RoundedCornerShape(17.dp))
                    .clip(RoundedCornerShape(17.dp))
                    .background(if (dark) Color(0xFF636366).copy(alpha = 0.55f)
                                else Color.White.copy(alpha = 0.92f))
                    .border(0.5.dp,
                        (if (dark) Color.White else Color.Black).copy(alpha = 0.08f),
                        RoundedCornerShape(17.dp))
            )
            Row(Modifier.fillMaxWidth()) {
                listOf(EditorMode.Rich to "富文本", EditorMode.Markdown to "Markdown")
                    .forEach { (m, label) ->
                        val selected = mode == m
                        Box(
                            Modifier.weight(1f).height(34.dp)
                                .clip(RoundedCornerShape(17.dp))
                                .clickable { switchMode(m) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold
                                             else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
            }
        }
        Spacer(Modifier.height(8.dp))

    }
    Box(Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding()
        .padding(horizontal = 12.dp, vertical = 10.dp)) {
        // Formatting toolbar (functional layer above keyboard).
        EditorToolbar(
            mode = mode, richState = richState,
            onMarkdownWrap = { before, after -> mdValue = wrapSelection(mdValue, before, after) },
            onMarkdownLinePrefix = { prefix -> mdValue = prefixLine(mdValue, prefix) },
            onImage = { imagePicker.launch("image/*") },
            onLink = { linkUrl = ""; showLinkDialog = true },
            glassLevel = glassLevel, backdrop = editorBackdrop
        )
    }
    }

    if (showLinkDialog) {
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            title = { Text("添加链接") },
            text = {
                OutlinedTextField(linkUrl, { linkUrl = it }, singleLine = true,
                    label = { Text("链接地址") }, placeholder = { Text("https://") },
                    shape = RoundedCornerShape(12.dp))
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = linkUrl.trim()
                    if (url.isNotBlank()) {
                        if (mode == EditorMode.Markdown) {
                            mdValue = wrapSelection(mdValue, "[", "]($url)")
                        } else if (richState.selection.collapsed) {
                            richState.addLink(url, url)
                        } else {
                            richState.addLinkToSelection(url)
                        }
                    }
                    showLinkDialog = false
                }) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showLinkDialog = false }) { Text("取消") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                Modifier.imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 36.dp)
            ) {
                Text("文章设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable {
                            showSettings = false
                            refreshHistory(); previewVersion = null; showHistory = true
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.History, null,
                        tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("历史版本", fontSize = 17.sp)
                        Text("自动保存的本地快照，可预览和恢复", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.ChevronRight, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(20.dp))
                Text("链接别名（slug）", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    slug, { slug = it }, singleLine = true,
                    placeholder = { Text("留空自动生成") },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(20.dp))
                Text("分类", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if (categories.isNotEmpty()) ChipFlow(categories, selectedCategories) { taxon ->
                    selectedCategories = selectedCategories.toggle(taxon.name)
                }
                Spacer(Modifier.height(10.dp))
                NewTaxonRow(
                    value = newCategory, onValueChange = { newCategory = it },
                    placeholder = "新建分类", busy = creatingTaxon == "category",
                    onCreate = {
                        val name = newCategory.trim()
                        if (name.isBlank()) return@NewTaxonRow
                        categories.firstOrNull { it.displayName == name }?.let {
                            selectedCategories = selectedCategories + it.name
                            newCategory = ""; return@NewTaxonRow
                        }
                        creatingTaxon = "category"
                        scope.launch {
                            try {
                                val created = HaloApi.createCategory(site.url, cookie, name)
                                categories = categories + created
                                selectedCategories = selectedCategories + created.name
                                newCategory = ""
                            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke() }
                            catch (e: Exception) { error = HaloApi.friendlyError(e) }
                            creatingTaxon = null
                        }
                    }
                )
                Spacer(Modifier.height(20.dp))
                Text("标签", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if (tags.isNotEmpty()) ChipFlow(tags, selectedTags) { taxon ->
                    selectedTags = selectedTags.toggle(taxon.name)
                }
                Spacer(Modifier.height(10.dp))
                NewTaxonRow(
                    value = newTag, onValueChange = { newTag = it },
                    placeholder = "新建标签", busy = creatingTaxon == "tag",
                    onCreate = {
                        val name = newTag.trim()
                        if (name.isBlank()) return@NewTaxonRow
                        tags.firstOrNull { it.displayName == name }?.let {
                            selectedTags = selectedTags + it.name
                            newTag = ""; return@NewTaxonRow
                        }
                        creatingTaxon = "tag"
                        scope.launch {
                            try {
                                val created = HaloApi.createTag(site.url, cookie, name)
                                tags = tags + created
                                selectedTags = selectedTags + created.name
                                newTag = ""
                            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke() }
                            catch (e: Exception) { error = HaloApi.friendlyError(e) }
                            creatingTaxon = null
                        }
                    }
                )

                Spacer(Modifier.height(24.dp))
                Text("封面图", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    postSettings.cover,
                    { postSettings = postSettings.copy(cover = it.trim()) },
                    singleLine = true,
                    placeholder = { Text("封面图片地址，留空无封面") },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动生成摘要", fontSize = 17.sp)
                        Text("关闭后可手动填写摘要", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = postSettings.excerptAuto, onCheckedChange = {
                        postSettings = postSettings.copy(excerptAuto = it)
                    })
                }
                if (!postSettings.excerptAuto) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        postSettings.excerptRaw,
                        { postSettings = postSettings.copy(excerptRaw = it) },
                        placeholder = { Text("文章摘要") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("置顶文章", fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(checked = postSettings.pinned, onCheckedChange = {
                        postSettings = postSettings.copy(pinned = it)
                    })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("允许评论", fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(checked = postSettings.allowComment, onCheckedChange = {
                        postSettings = postSettings.copy(allowComment = it)
                    })
                }
                Spacer(Modifier.height(12.dp))
                Text("可见性", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(2.dp)
                ) {
                    listOf("PUBLIC" to "公开", "INTERNAL" to "登录可见", "PRIVATE" to "仅自己")
                        .forEach { (value, label) ->
                            val selected = postSettings.visible == value
                            Box(
                                Modifier.weight(1f).height(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) MaterialTheme.colorScheme.surface
                                                else Color.Transparent)
                                    .clickable {
                                        postSettings = postSettings.copy(visible = value)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold
                                                 else FontWeight.Normal)
                            }
                        }
                }
                Spacer(Modifier.height(28.dp))
                Button(
                    onClick = { showSettings = false; save(publish = true) },
                    enabled = busy == null, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) { Text("发布文章", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { showSettings = false; save(publish = false) },
                    enabled = busy == null, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) { Text("存为草稿", fontSize = 17.sp) }
            }
        }
    }

    if (showPreview) {
        // Full-screen in-app preview (never an external browser): the
        // article rendered like a blog post page inside Halo Studio,
        // back closes only this layer.
        val bodyHtml = remember(showPreview, mode, mdValue.text) {
            if (mode == EditorMode.Markdown)
                RichTextState().setMarkdown(mdValue.text).toHtml()
            else richState.toHtml()
        }
        val meta = listOf(
            categories.filter { it.name in selectedCategories }
                .joinToString(" · ") { it.displayName },
            tags.filter { it.name in selectedTags }
                .joinToString("  ") { "#" + it.displayName }
        ).filter { it.isNotBlank() }.joinToString("　")
        ArticlePreview(
            title = title.ifBlank { "无标题" },
            meta = meta,
            cover = postSettings.cover,
            bodyHtml = bodyHtml,
            baseUrl = site.url,
            onClose = { showPreview = false }
        )
    }
    if (showHistory) {
        ModalBottomSheet(
            onDismissRequest = { previewVersion = null; showHistory = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                Modifier.imePadding().padding(horizontal = 20.dp).padding(bottom = 36.dp)
            ) {
                val preview = previewVersion
                if (preview == null) {
                    Text("历史版本", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("编辑时自动保存的本地快照，每篇保留最近 20 份。点开可预览和恢复。",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(16.dp))
                    if (historyVersions.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Outlined.History, null, Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(12.dp))
                            Text("暂无历史版本", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text("写一会儿或保存一次，这里就会出现可恢复的快照。",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Column(
                            Modifier.heightIn(max = 520.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            historyVersions.forEach { v ->
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .clickable { previewVersion = v }
                                        .padding(14.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                                                .format(Date(v.updatedAt)),
                                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f))
                                        if (v.source.isNotBlank()) {
                                            Text(v.source, fontSize = 12.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary
                                                        .copy(alpha = 0.12f))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp))
                                        }
                                        IconButton(
                                            onClick = { pendingDeleteVersion = v },
                                            modifier = Modifier.size(44.dp)) {
                                            Icon(Icons.Outlined.DeleteOutline, "删除此版本",
                                                Modifier.size(20.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Text(v.title.ifBlank { "无标题" }, fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    val summary = v.markdown
                                        .replace(Regex("[#>*`\\[\\]()!]"), " ")
                                        .replace(Regex("\\s+"), " ").trim()
                                    if (summary.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(summary, fontSize = 14.sp, lineHeight = 20.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        Modifier.heightIn(min = 44.dp).clickable { previewVersion = null },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.ChevronLeft, "返回历史列表",
                            tint = MaterialTheme.colorScheme.primary)
                        Text("历史版本", fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                            .format(Date(preview.updatedAt)) +
                            if (preview.source.isNotBlank()) " · " + preview.source else "",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Text(preview.title.ifBlank { "无标题" }, fontSize = 22.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier.fillMaxWidth().heightIn(max = 380.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        SelectionContainer {
                            Text(preview.markdown.ifBlank { "（正文为空）" },
                                fontSize = 15.sp, lineHeight = 23.sp)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { restoreVersion(preview) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp)
                    ) {
                        Text("恢复此版本", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("恢复前会把当前内容先存一份历史版本，可以再恢复回来。",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { pendingDeleteVersion = preview },
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Text("删除此版本", fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (pendingDeleteVersion != null) {
        val target = pendingDeleteVersion!!
        AlertDialog(
            onDismissRequest = { pendingDeleteVersion = null },
            title = { Text("删除这个历史版本？") },
            text = {
                Text(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                    .format(Date(target.updatedAt)) + " 的快照将被删除，无法恢复。")
            },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteVersion(target.id)
                    if (previewVersion?.id == target.id) previewVersion = null
                    pendingDeleteVersion = null
                    refreshHistory()
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteVersion = null }) { Text("取消") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }

}

private fun Set<String>.toggle(item: String): Set<String> =
    if (item in this) this - item else this + item

/** Inline create row in the settings sheet: type a name, tap 添加, the new
 *  category/tag is created on the blog and auto-selected. */
@Composable
private fun NewTaxonRow(
    value: String, onValueChange: (String) -> Unit,
    placeholder: String, busy: Boolean, onCreate: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value, onValueChange, singleLine = true,
            placeholder = { Text(placeholder) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Button(
            onClick = onCreate, enabled = !busy && value.isNotBlank(),
            shape = CircleShape, contentPadding = PaddingValues(horizontal = 18.dp),
            modifier = Modifier.height(44.dp)
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White)
            else Text("添加", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipFlow(items: List<Taxon>, selected: Set<String>, onToggle: (Taxon) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { taxon ->
            val on = taxon.name in selected
            Row(
                Modifier.heightIn(min = 44.dp).clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onToggle(taxon) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (on) {
                    Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Color.White)
                    Spacer(Modifier.width(4.dp))
                }
                Text(taxon.displayName, fontSize = 15.sp,
                    color = if (on) Color.White else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun EditorToolbar(
    mode: EditorMode, richState: RichTextState,
    onMarkdownWrap: (String, String) -> Unit,
    onMarkdownLinePrefix: (String) -> Unit,
    onImage: () -> Unit, onLink: () -> Unit,
    glassLevel: Int = 1, backdrop: Backdrop? = null
) {
    val span = richState.currentSpanStyle
    val heading = richState.currentHeadingStyle
    Row(
        Modifier.fillMaxWidth()
            .then(if (backdrop != null) Modifier.editorGlass(glassLevel, backdrop, RoundedCornerShape(26.dp))
                  else Modifier.clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ToolButton("H1", null, mode == EditorMode.Rich && heading == HeadingStyle.H1) {
            if (mode == EditorMode.Rich) richState.setHeadingStyle(
                if (heading == HeadingStyle.H1) HeadingStyle.Normal else HeadingStyle.H1)
            else onMarkdownLinePrefix("# ")
        }
        ToolButton("H2", null, mode == EditorMode.Rich && heading == HeadingStyle.H2) {
            if (mode == EditorMode.Rich) richState.setHeadingStyle(
                if (heading == HeadingStyle.H2) HeadingStyle.Normal else HeadingStyle.H2)
            else onMarkdownLinePrefix("## ")
        }
        ToolDivider()
        ToolButton(null, Icons.Filled.FormatBold,
            mode == EditorMode.Rich && span.fontWeight == FontWeight.Bold) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(fontWeight = FontWeight.Bold))
            else onMarkdownWrap("**", "**")
        }
        ToolButton(null, Icons.Filled.FormatItalic,
            mode == EditorMode.Rich && span.fontStyle == FontStyle.Italic) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(fontStyle = FontStyle.Italic))
            else onMarkdownWrap("*", "*")
        }
        ToolButton(null, Icons.Filled.FormatUnderlined,
            mode == EditorMode.Rich && span.textDecoration == TextDecoration.Underline) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(textDecoration = TextDecoration.Underline))
            else onMarkdownWrap("<u>", "</u>")
        }
        ToolButton(null, Icons.Filled.FormatStrikethrough,
            mode == EditorMode.Rich && span.textDecoration == TextDecoration.LineThrough) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(textDecoration = TextDecoration.LineThrough))
            else onMarkdownWrap("~~", "~~")
        }
        ToolDivider()
        ToolButton(null, Icons.Filled.FormatListBulleted,
            mode == EditorMode.Rich && richState.isUnorderedList) {
            if (mode == EditorMode.Rich) richState.toggleUnorderedList()
            else onMarkdownLinePrefix("- ")
        }
        ToolButton(null, Icons.Filled.FormatListNumbered,
            mode == EditorMode.Rich && richState.isOrderedList) {
            if (mode == EditorMode.Rich) richState.toggleOrderedList()
            else onMarkdownLinePrefix("1. ")
        }
        ToolButton(null, Icons.Filled.FormatQuote, false) {
            if (mode == EditorMode.Rich)
                richState.insertHtmlAfterSelection("<blockquote><p>引用</p></blockquote>")
            else onMarkdownLinePrefix("> ")
        }
        ToolButton(null, Icons.Filled.Code, mode == EditorMode.Rich && richState.isCodeSpan) {
            if (mode == EditorMode.Rich) richState.toggleCodeSpan()
            else onMarkdownWrap("`", "`")
        }
        ToolDivider()
        ToolButton(null, Icons.Outlined.Link, mode == EditorMode.Rich && richState.selectedLinkUrl != null) { onLink() }
        ToolButton(null, Icons.Outlined.Image, false) { onImage() }
        if (mode == EditorMode.Rich) {
            ToolDivider()
            ToolButton(null, Icons.Filled.Undo, false, enabled = richState.history.canUndo) {
                richState.history.undo()
            }
            ToolButton(null, Icons.Filled.Redo, false, enabled = richState.history.canRedo) {
                richState.history.redo()
            }
        }
    }
}

@Composable
private fun ToolButton(
    label: String?, icon: ImageVector?, active: Boolean,
    enabled: Boolean = true, onClick: () -> Unit
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        else Color.Transparent)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) Icon(icon, label, Modifier.size(22.dp), tint = tint)
        else Text(label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

@Composable
private fun ToolDivider() {
    Box(Modifier.padding(horizontal = 4.dp).width(0.5.dp).height(24.dp)
        .background(MaterialTheme.colorScheme.outlineVariant))
}

// ---- Markdown text helpers ----
private fun wrapSelection(value: TextFieldValue, before: String, after: String): TextFieldValue {
    val sel = value.selection
    val selected = value.text.substring(sel.start, sel.end)
    val replacement = before + selected + after
    val newText = value.text.replaceRange(sel.start, sel.end, replacement)
    val cursor = if (selected.isEmpty()) sel.start + before.length
        else sel.start + replacement.length
    return TextFieldValue(newText, TextRange(cursor))
}

private fun prefixLine(value: TextFieldValue, prefix: String): TextFieldValue {
    val start = value.selection.start
    val lineStart = value.text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)) + 1
    val newText = value.text.replaceRange(lineStart, lineStart, prefix)
    return TextFieldValue(newText, TextRange(start + prefix.length))
}

private fun insertAtCursor(value: TextFieldValue, text: String): TextFieldValue {
    val sel = value.selection
    val newText = value.text.replaceRange(sel.start, sel.end, text)
    return TextFieldValue(newText, TextRange(sel.start + text.length))
}

/** Full-screen immersive article preview embedded in the app, rendered
 *  natively with Compose (no WebView, no external browser): cover, title,
 *  meta and body typeset like the blog's article page, Apple typography,
 *  system font, 44dp back target. Same component inside the editor and
 *  from the post list long-press menu. */
sealed interface PreviewBlock {
    data class Text(val text: androidx.compose.ui.text.AnnotatedString,
                    val kind: String) : PreviewBlock
    data class Image(val url: String) : PreviewBlock
    data object Divider : PreviewBlock
}

fun parsePreviewHtml(html: String, baseUrl: String): List<PreviewBlock> {
    val clean = html
        .replace(Regex("(?is)<script.*?</script>"), "")
        .replace(Regex("(?is)<style.*?</style>"), "")
    val blocks = mutableListOf<PreviewBlock>()
    var builder = androidx.compose.ui.text.AnnotatedString.Builder()
    var kind = "p"
    val styleStack = mutableListOf<androidx.compose.ui.text.SpanStyle>()
    var listKind: String? = null
    var listIndex = 0
    fun flush() {
        val text = builder.toAnnotatedString()
        if (text.text.isNotBlank()) blocks += PreviewBlock.Text(text, kind)
        builder = androidx.compose.ui.text.AnnotatedString.Builder()
    }
    fun decode(t: String) = t
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.let { it.toChar().toString() } ?: ""
        }
    val token = Regex("(?is)<(/?)([a-zA-Z0-9]+)([^>]*)>|([^<]+)")
    for (m in token.findAll(clean)) {
        val textPart = m.groupValues[4]
        if (textPart.isNotEmpty()) {
            val t = decode(textPart)
            if (t.isBlank() && builder.toAnnotatedString().text.isEmpty()) continue
            if (styleStack.isEmpty()) builder.append(t)
            else { builder.pushStyle(styleStack.reduce { a, b -> a.merge(b) }); builder.append(t); builder.pop() }
            continue
        }
        val closing = m.groupValues[1] == "/"
        val tag = m.groupValues[2].lowercase()
        val attrs = m.groupValues[3]
        when (tag) {
            "br" -> if (!closing) builder.append("\n")
            "hr" -> if (!closing) { flush(); blocks += PreviewBlock.Divider }
            "img" -> if (!closing) {
                flush()
                val src = Regex("""src\s*=\s*["']([^"']+)["']""")
                    .find(attrs)?.groupValues?.get(1).orEmpty()
                if (src.isNotBlank()) {
                    val url = when {
                        src.startsWith("http") -> src
                        src.startsWith("/") -> baseUrl.trimEnd('/') + src
                        else -> baseUrl.trimEnd('/') + "/" + src
                    }
                    blocks += PreviewBlock.Image(url)
                }
            }
            "ul", "ol" -> {
                flush()
                if (closing) { listKind = null; listIndex = 0 }
                else { listKind = tag; listIndex = 0 }
            }
            "li" -> {
                flush()
                if (!closing) {
                    kind = "li"
                    listIndex++
                    builder.append(if (listKind == "ol") "$listIndex.  " else "•  ")
                }
            }
            "p", "div", "section", "article", "figure", "figcaption",
            "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre", "tr" -> {
                flush()
                if (!closing) kind = tag
            }
            "b", "strong" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    fontWeight = FontWeight.Bold)
            "i", "em" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    fontStyle = FontStyle.Italic)
            "u" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    textDecoration = TextDecoration.Underline)
            "s", "del", "strike" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    textDecoration = TextDecoration.LineThrough)
            "code" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    fontSize = 15.sp)
            "a" -> if (closing) styleStack.removeLastOrNull()
                else styleStack += androidx.compose.ui.text.SpanStyle(
                    color = Color(0xFF0A84FF),
                    textDecoration = TextDecoration.Underline)
        }
    }
    flush()
    return blocks
}

@Composable
fun PreviewImage(url: String, modifier: Modifier = Modifier) {
    var bmp by remember(url) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(url) {
        bmp = withContext(Dispatchers.IO) {
            try {
                val c = java.net.URL(url).openConnection()
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) HaloStudio")
                c.connectTimeout = 10000; c.readTimeout = 15000
                android.graphics.BitmapFactory.decodeStream(c.getInputStream())
                    ?.asImageBitmap()
            } catch (e: Exception) { null }
        }
    }
    val image = bmp
    if (image != null) {
        androidx.compose.foundation.Image(
            bitmap = image, contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
            modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        )
    }
}

@Composable
fun ArticlePreview(title: String, meta: String, cover: String,
                   bodyHtml: String, baseUrl: String, onClose: () -> Unit) {
    val blocks = remember(bodyHtml, baseUrl) { parsePreviewHtml(bodyHtml, baseUrl) }
    val coverUrl = cover.takeIf { it.isNotBlank() }?.let {
        when {
            it.startsWith("http") -> it
            it.startsWith("/") -> baseUrl.trimEnd('/') + it
            else -> baseUrl.trimEnd('/') + "/" + it
        }
    }
    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Text("预览", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
        }
        SelectionContainer {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 64.dp)
            ) {
                if (coverUrl != null) {
                    PreviewImage(coverUrl)
                    Spacer(Modifier.height(18.dp))
                }
                Text(title, fontSize = 30.sp, lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Default)
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(meta, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(22.dp))
                blocks.forEach { block ->
                    when (block) {
                        is PreviewBlock.Image -> {
                            PreviewImage(block.url)
                            Spacer(Modifier.height(16.dp))
                        }
                        PreviewBlock.Divider -> {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant
                                    .copy(alpha = 0.6f))
                            Spacer(Modifier.height(16.dp))
                        }
                        is PreviewBlock.Text -> {
                            when (block.kind) {
                                "h1" -> Text(block.text, fontSize = 26.sp,
                                    lineHeight = 34.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 12.dp))
                                "h2" -> Text(block.text, fontSize = 22.sp,
                                    lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
                                "h3", "h4", "h5", "h6" -> Text(block.text,
                                    fontSize = 19.sp, lineHeight = 27.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
                                "blockquote" -> Row(
                                    Modifier.padding(bottom = 16.dp)) {
                                    Box(Modifier.width(3.dp)
                                        .heightIn(min = 28.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme
                                            .outlineVariant))
                                    Spacer(Modifier.width(14.dp))
                                    Text(block.text, fontSize = 17.sp,
                                        lineHeight = 29.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant)
                                }
                                "pre" -> Column(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .padding(16.dp)
                                        .padding(bottom = 0.dp)) {
                                    Text(block.text, fontSize = 14.sp,
                                        lineHeight = 22.sp)
                                    Spacer(Modifier.height(0.dp))
                                }.also { Spacer(Modifier.height(16.dp)) }
                                "li" -> Text(block.text, fontSize = 17.sp,
                                    lineHeight = 29.sp,
                                    modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
                                else -> Text(block.text, fontSize = 17.sp,
                                    lineHeight = 30.sp,
                                    modifier = Modifier.padding(bottom = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
