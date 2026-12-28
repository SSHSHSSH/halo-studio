package cc.sshshssh.halo

import android.net.Uri
import android.os.Build
import android.view.View
import android.view.WindowManager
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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.DialogWindowProvider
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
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
        data class Failed(val label: String, val canRebuild: Boolean = false) : State
    }
    var state by mutableStateOf<State>(State.Idle)
        private set

    /** Instant list feedback (老大真机反馈: 文章已发送, 列表徽章却还停在
     *  「已同步·草稿」): every publish / unpublish / delete / sync success
     *  broadcasts a change here. The post list and home observe it,
     *  optimistically flip the badge the moment the job succeeds, then
     *  re-pull from the server to calibrate. Before this, editor publish
     *  minimized to the list, the list reloaded while the job was still
     *  running, and nothing refreshed it again when the job finished. */
    enum class PostChangeKind { Published, Unpublished, Deleted, Synced }
    data class PostChange(
        val seq: Long, val siteUrl: String, val postName: String,
        val kind: PostChangeKind, val title: String = "", val slug: String = ""
    )
    var lastPostChange by mutableStateOf<PostChange?>(null)
        private set
    private var postChangeSeq = 0L

    fun notifyPostChanged(siteUrl: String, postName: String, kind: PostChangeKind,
                          title: String = "", slug: String = "") {
        lastPostChange = PostChange(++postChangeSeq, siteUrl, postName, kind, title, slug)
    }
    /** Set by the app shell: a background job hitting a dead session
     *  sends the user straight back to the login screen. Carries the
     *  expired site's URL so only that site's session is cleared. */
    @Volatile var onAuthExpired: ((String?) -> Unit)? = null
    private var retryAction: (() -> Unit)? = null
    private var rebuildAction: (() -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    // Single-flight: one running job per key (site + article), so tapping
    // publish repeatedly never stacks duplicate jobs or overwrites the
    // pill state of the job actually running.
    private val running = mutableMapOf<String, Job>()
    private var currentKey: String? = null
    private const val TIMEOUT_MS = 90_000L

    fun isRunning(key: String): Boolean = running[key]?.isActive == true

    /** Run work that must survive leaving the editor / switching tabs
     *  (save draft, unpublish, menu publish/delete, list reload). */
    fun launch(siteUrl: String? = null, block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired?.invoke(e.siteUrl ?: siteUrl) }
        }
    }

    fun start(key: String, label: String, siteUrl: String? = null,
              onRebuild: (suspend (RebuildCandidate) -> String)? = null,
              job: suspend () -> String) {
        if (isRunning(key)) return // single-flight: same article already going
        state = State.Running(label)
        currentKey = key
        retryAction = { start(key, label, siteUrl, onRebuild, job) }
        rebuildAction = null
        val launched = scope.launch {
            try {
                // Hard total timeout: the pill can never spin forever.
                val done = withTimeoutOrNull(TIMEOUT_MS) { job() }
                if (done == null) {
                    state = State.Failed("操作超时（90 秒），草稿已保留，点重试")
                } else {
                    state = State.Done(done)
                    delay(4000)
                    if (state is State.Done) state = State.Idle
                }
            } catch (e: PublishNeedsRebuildException) {
                // Damaged-draft repair path: only runs after the user
                // taps 重建发布 in the pill; old draft is kept.
                if (onRebuild != null) {
                    rebuildAction = {
                        start("$key:rebuild", "正在重建发布…", siteUrl, null) {
                            onRebuild(e.candidate)
                        }
                    }
                    state = State.Failed(HaloApi.friendlyError(e), canRebuild = true)
                } else {
                    state = State.Failed(HaloApi.friendlyError(e))
                }
            } catch (e: CancellationException) {
                state = State.Failed("已取消，草稿已保留，点重试可再来")
            } catch (e: AuthExpiredException) {
                state = State.Idle
                onAuthExpired?.invoke(e.siteUrl ?: siteUrl)
            } catch (e: Exception) {
                state = State.Failed(HaloApi.friendlyError(e))
            } finally {
                running.remove(key)
                if (currentKey == key) currentKey = null
            }
        }
        running[key] = launched
    }

    /** Cancel the job shown in the pill (user tapped 取消). */
    fun cancelCurrent() {
        currentKey?.let { running[it]?.cancel() }
    }
    fun retry() { retryAction?.invoke() }
    fun rebuild() { rebuildAction?.invoke() }
    fun dismiss() { if (state !is State.Running) state = State.Idle }
}



/** Rich-editor image sizing (老大真机: 附件上传了但富文本/预览都不显示图).
 *  Server evidence: head raw contained
 *  <img src="https://.../upload/6252.jpg" width="0.0" height="0.0">.
 *  The rich library turns width/height attrs into the inline placeholder
 *  size, and inserting an <img> without dimensions makes it emit 0.0 --
 *  a zero-size image in the editor, and width=0 on the web page too.
 *  Fix both directions: give the editor positive dimensions when loading,
 *  and strip dimensions (responsive style instead) when exporting HTML
 *  to the server / native preview. */
fun fixImgHtmlForEditor(html: String): String =
    Regex("(?is)<img\\b([^>]*)>").replace(html) { m ->
        var attrs = m.groupValues[1].trim().removeSuffix("/")
        fun dim(name: String): Double? =
            Regex("(?i)\\b$name\\s*=\\s*[\"']([0-9.]+)").find(attrs)
                ?.groupValues?.get(1)?.toDoubleOrNull()
        val w = dim("width"); val h = dim("height")
        attrs = attrs.replace(Regex("(?i)\\s*\\b(width|height)\\s*=\\s*[\"'][^\"']*[\"']"), "")
        val ew = if (w != null && w > 0) w.coerceAtMost(320.0) else 320.0
        val eh = if (h != null && h > 0 && w != null && w > 0)
            (h * ew / w).coerceIn(40.0, 480.0) else 240.0
        "<img $attrs width=\"${ew.toInt()}\" height=\"${eh.toInt()}\" />"
    }

fun sanitizeImgHtmlForServer(html: String): String =
    Regex("(?is)<img\\b([^>]*)>").replace(html) { m ->
        var attrs = m.groupValues[1].trim().removeSuffix("/")
        attrs = attrs.replace(Regex("(?i)\\s*\\b(width|height)\\s*=\\s*[\"'][^\"']*[\"']"), "")
        if (!Regex("(?i)\\bstyle\\s*=").containsMatchIn(attrs))
            attrs += " style=\"max-width:100%;height:auto\""
        "<img $attrs />"
    }

/** Load Markdown into the rich editor keeping images visible: Markdown
 *  image syntax carries no dimensions, so route through HTML with
 *  positive placeholder sizes when the text contains an image. */
fun loadMarkdownIntoRich(state: RichTextState, markdown: String) {
    if (markdown.contains("![")) {
        val html = RichTextState().setMarkdown(markdown).toHtml()
        state.setHtml(fixImgHtmlForEditor(html))
    } else {
        state.setMarkdown(markdown)
    }
}

/** Editor liquid glass (apple-design): glass only on functional layer
 *  (top capsules, segmented, floating toolbar), never on body content.
 *  Content is recorded via layerBackdrop; glass controls live outside it. */
@Composable
fun Modifier.liquidGlass(level: Int, backdrop: Backdrop,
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
            highlight = { Highlight.Default.copy(alpha = when { dark && level == 2 -> 0.55f; dark -> 0.42f; level == 2 -> 1f; else -> 0.8f }) },
            shadow = { Shadow.Default },
            innerShadow = if (level == 2) ({ InnerShadow(radius = 8.dp, alpha = if (dark) 0.35f else 0.6f) }) else null,
            onDrawSurface = {
                drawRect(if (dark) Color(0xFF121212).copy(alpha = 0.28f)
                         else Color(0xFFFAFAFA).copy(alpha = 0.4f))
            }
        ).border(0.5.dp,
            (if (dark) Color.White else Color.Black).copy(alpha = if (dark) 0.10f else 0.05f),
            shape)
    }
}


/** Sheet/dialog glass (functional layer, text-heavy => regular variant):
 *  translucent container over a blurred window behind, following the
 *  无/标准/极致 setting. 无 = opaque, no blur (Reduce Transparency). */
@Composable
fun glassSheetColor(level: Int): Color {
    val base = MaterialTheme.colorScheme.surface
    return when (level) {
        0 -> base
        2 -> base.copy(alpha = 0.80f)
        else -> base.copy(alpha = 0.90f)
    }
}

@Composable
fun GlassWindowBlur(level: Int) {
    val view = LocalView.current
    DisposableEffect(view, level) {
        var parent: android.view.ViewParent? = view.parent
        while (parent != null && parent !is DialogWindowProvider) {
            parent = (parent as? View)?.parent
        }
        val window = (parent as? DialogWindowProvider)?.window
        if (Build.VERSION.SDK_INT >= 31 && level > 0) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window?.attributes = window.attributes?.apply {
                blurBehindRadius = if (level == 2) 64 else 40
            }
        }
        onDispose { }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
        // Configure BEFORE setMarkdown so parsed content uses our styles.
        // Apple typography matching native preview (body 17sp): library
        // defaults are em-based (H1 2em=34sp, H2 1.5em) and look夸张.
        richState.config.headingTextStyles = mapOf(
            HeadingStyle.H1 to TextStyle(fontSize = 26.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.Bold),
            HeadingStyle.H2 to TextStyle(fontSize = 22.sp, lineHeight = 30.sp,
                fontWeight = FontWeight.Bold),
            HeadingStyle.H3 to TextStyle(fontSize = 19.sp, lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold),
            HeadingStyle.H4 to TextStyle(fontSize = 17.sp, lineHeight = 25.sp,
                fontWeight = FontWeight.SemiBold),
            HeadingStyle.H5 to TextStyle(fontSize = 16.sp, lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold),
            HeadingStyle.H6 to TextStyle(fontSize = 15.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold)
        )
        richState.config.linkColor = accent
        // Code span: subtle fill only. Library default draws a stroked
        // rounded box around every code span (老大截图的框选样式).
        richState.config.codeSpanBackgroundColor =
            if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
        richState.config.codeSpanStrokeColor = Color.Transparent
        richState.config.codeSpanStrokeWidth = 0.sp
        richState.config.codeSpanCornerRadius = 4.sp
        richState.config.codeBlockBackgroundColor =
            if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
        if (initialMarkdown.isNotBlank()) loadMarkdownIntoRich(richState, initialMarkdown)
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
        categories = try { HaloApi.categories(site.url, cookie) }
            catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(e.siteUrl ?: site.url); emptyList()
            } catch (e: Exception) { emptyList() }
        tags = try { HaloApi.tags(site.url, cookie) }
            catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(e.siteUrl ?: site.url); emptyList()
            } catch (e: Exception) { emptyList() }
    }

    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedLabel by remember { mutableStateOf(if (localDraft != null) "仅本地 · 待同步" else "") }
    var syncedName by remember { mutableStateOf(detail?.name ?: localDraft?.postName) }
    var showSettings by remember { mutableStateOf(false) }
    var showVisibilityMenu by remember { mutableStateOf(false) }
    var showToolbarCustomize by remember { mutableStateOf(false) }
    var toolbarTools by remember { mutableStateOf(store.toolbarTools()) }
    var showPreview by remember { mutableStateOf(false) }
    var postSettings by remember {
        mutableStateOf(PostSettings.fromPostJson(detail?.postJson))
    }
    var newCategory by remember { mutableStateOf("") }
    var newTag by remember { mutableStateOf("") }
    var creatingTaxon by remember { mutableStateOf<String?>(null) }
    var showLinkDialog by remember { mutableStateOf(false) }
    // Pending image upload (老大: 上传与附件联动, 选文件夹/改名再上传)
    var pendingImage by remember { mutableStateOf<Triple<String, String, ByteArray>?>(null) }
    var uploadName by remember { mutableStateOf("") }
    var uploadGroups by remember { mutableStateOf<List<AttachmentGroup>>(emptyList()) }
    var uploadGroup by remember { mutableStateOf<String?>(null) }
    var newGroupName by remember { mutableStateOf("") }
    var uploading by remember { mutableStateOf(false) }
    var uploadError by remember { mutableStateOf<String?>(null) }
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
            loadMarkdownIntoRich(richState, mdValue.text)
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
        loadMarkdownIntoRich(richState, v.markdown)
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
                    id = draftId, siteUrl = site.url, postName = syncedName ?: detail?.name ?: localDraft?.postName,
                    title = t, slug = slug, markdown = md,
                    mode = if (m == EditorMode.Rich) "rich" else "markdown",
                    categories = selectedCategories.toList(), tags = selectedTags.toList(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            snapshot("自动保存")
            // Auto-sync local draft -> server draft (老大定版: 本地草稿
            // 自动同步上去成为服务器草稿, 再由他点发布). Debounced by
            // collectLatest; only for new/local-draft articles, never
            // silently rewrites a published post being viewed.
            if (t.isBlank() || (detail != null && localDraft == null)) {
                savedLabel = "已自动保存 " +
                    SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
                return@collectLatest
            }
            savedLabel = "同步中…"
            delay(1800)
            try {
                if (slug.isBlank()) slug = "post-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date())
                val mdNow = currentMarkdown()
                val (raw, content, rawType) = if (mode == EditorMode.Markdown) {
                    Triple(mdNow, sanitizeImgHtmlForServer(RichTextState().setMarkdown(mdNow).toHtml()), "markdown")
                } else {
                    val html = sanitizeImgHtmlForServer(richState.toHtml()); Triple(html, html, "html")
                }
                val existing = syncedName?.let { name ->
                    try {
                        HaloApi.postDetail(site.url, cookie,
                            PostItem(name, t.trim(), slug, "DRAFT", "", "", 0, 0,
                                selectedCategories.toList(), selectedTags.toList()),
                            requirePostJson = true)
                    } catch (e: ApiException) {
                        if (e.code == 404) null else throw e
                    }
                }
                val name = HaloApi.savePost(site.url, cookie, existing, t.trim(), slug,
                    selectedCategories.toList(), selectedTags.toList(),
                    raw, content, rawType, postSettings)
                syncedName = name
                store.saveDraft(LocalDraft(
                    id = draftId, siteUrl = site.url, postName = name,
                    title = t, slug = slug, markdown = mdNow,
                    mode = if (mode == EditorMode.Rich) "rich" else "markdown",
                    categories = selectedCategories.toList(),
                    tags = selectedTags.toList(),
                    updatedAt = System.currentTimeMillis()))
                HaloApi.diag("autosync: 本地草稿已同步为服务器草稿 $name")
                PublishCenter.notifyPostChanged(site.url, name,
                    PublishCenter.PostChangeKind.Synced, t.trim(), slug)
                savedLabel = "已同步到博客草稿 " +
                    SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
            } catch (e: AuthExpiredException) {
                savedLabel = "登录过期，草稿仅本地"
                PublishCenter.onAuthExpired?.invoke(e.siteUrl ?: site.url)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                savedLabel = "同步失败，仅本地：" + HaloApi.friendlyError(e)
            }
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
            Triple(md, sanitizeImgHtmlForServer(RichTextState().setMarkdown(md).toHtml()), "markdown")
        } else {
            val html = sanitizeImgHtmlForServer(richState.toHtml())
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
            var savedName: String? = syncedName ?: detail?.name ?: localDraft?.postName
            // Record the server name into the local draft as soon as the
            // post exists, so a failed/killed publish never creates a
            // duplicate article on the next attempt.
            fun rememberServerName(name: String) {
                savedName = name
                store.saveDraft(LocalDraft(
                    id = draftId, siteUrl = site.url, postName = name,
                    title = titleSnapshot, slug = slugSnapshot, markdown = md,
                    mode = if (mode == EditorMode.Rich) "rich" else "markdown",
                    categories = catsSnapshot, tags = tagsSnapshot,
                    updatedAt = System.currentTimeMillis()))
            }
            val jobKey = site.url + "|" + (savedName ?: draftId)
            PublishCenter.start(jobKey, "正在发布「$titleSnapshot」…", site.url,
                onRebuild = { candidate ->
                    val newName = HaloApi.rebuildPublish(site.url, cookie, candidate)
                    store.rekeyVersions(site.url, historyKey, newName)
                    store.deleteDraft(draftId)
                    PublishCenter.notifyPostChanged(site.url, newName,
                        PublishCenter.PostChangeKind.Published, titleSnapshot, slugSnapshot)
                    "文章已重建发布，旧草稿已保留"
                }) {
                // Local draft sync: if the recorded server post no
                // longer exists (404, e.g. permanently deleted), fall
                // back to creating it so local content always lands
                // on the server. Recycle-bin posts are restored by
                // savePost/publishPost clearing spec.deleted.
                val existingDetail = detail ?: savedName?.let {
                    try {
                        HaloApi.postDetail(site.url, cookie,
                            PostItem(it, titleSnapshot, slugSnapshot, "DRAFT", "", "", 0, 0,
                                catsSnapshot, tagsSnapshot), requirePostJson = true)
                    } catch (e: ApiException) {
                        if (e.code == 404) {
                            HaloApi.diag("sync: 服务器文章 $it 不存在，改为新建同步")
                            null
                        } else throw e
                    }
                }
                val name = try {
                    HaloApi.savePost(
                        site.url, cookie, existingDetail, titleSnapshot, slugSnapshot,
                        catsSnapshot, tagsSnapshot, raw, content, rawType, settingsSnapshot
                    )
                } catch (e: ApiException) {
                    if (e.code == 404 && existingDetail != null) {
                        HaloApi.diag("sync: 更新时服务器文章不存在，改为新建同步")
                        HaloApi.savePost(site.url, cookie, null, titleSnapshot,
                            slugSnapshot, catsSnapshot, tagsSnapshot, raw, content,
                            rawType, settingsSnapshot)
                    } else throw e
                }.also { rememberServerName(it) }
                HaloApi.publishPost(site.url, cookie, name)
                store.rekeyVersions(site.url, historyKey, name)
                store.deleteDraft(draftId)
                // Badge flips to 已发布 the moment publish succeeds,
                // before the pill even finishes; list then re-pulls.
                PublishCenter.notifyPostChanged(site.url, name,
                    PublishCenter.PostChangeKind.Published, titleSnapshot, slugSnapshot)
                "文章已发布"
            }
            onMinimize()
            return
        }
        busy = "保存中…"
        PublishCenter.launch(site.url) {
            try {
                val savedName = HaloApi.savePost(
                    site.url, cookie, detail, titleSnapshot, slugSnapshot,
                    catsSnapshot, tagsSnapshot, raw, content, rawType, settingsSnapshot
                )
                store.saveDraft(LocalDraft(
                    id = draftId, siteUrl = site.url, postName = savedName,
                    title = titleSnapshot, slug = slugSnapshot, markdown = md,
                    mode = if (mode == EditorMode.Rich) "rich" else "markdown",
                    categories = catsSnapshot, tags = tagsSnapshot,
                    updatedAt = System.currentTimeMillis()))
                store.rekeyVersions(site.url, historyKey, savedName)
                store.deleteDraft(draftId)
                PublishCenter.notifyPostChanged(site.url, savedName,
                    PublishCenter.PostChangeKind.Synced, titleSnapshot, slugSnapshot)
                onDone("草稿已保存到博客")
            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke(site.url) }
            catch (e: Exception) {
                error = HaloApi.friendlyError(e)
            }
            busy = null
        }
    }

    fun unpublish() {
        val name = detail?.name ?: return
        busy = "处理中…"; error = null
        PublishCenter.launch(site.url) {
            try {
                HaloApi.unpublishPost(site.url, cookie, name)
                PublishCenter.notifyPostChanged(site.url, name,
                    PublishCenter.PostChangeKind.Unpublished, detail.title, detail.slug)
                onDone("已取消发布，文章回到草稿")
            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke(site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            busy = null
        }
    }

    // Visibility from the top bar (老大: 可见性放进上方工具栏直接切换):
    // applies locally at once and, when the article already exists on
    // the server, writes spec.visible there immediately too.
    fun persistVisibility(value: String) {
        postSettings = postSettings.copy(visible = value)
        val name = syncedName ?: detail?.name ?: localDraft?.postName
        if (name == null) {
            savedLabel = "可见性：${visibilityLabel(value)}（同步后生效）"
            return
        }
        savedLabel = "可见性更新中…"
        PublishCenter.launch(site.url) {
            try {
                HaloApi.setPostVisibility(site.url, cookie,
                    PostItem(name, title, slug, detail?.phase ?: "DRAFT", "", "", 0, 0), value)
                PublishCenter.notifyPostChanged(site.url, name,
                    PublishCenter.PostChangeKind.Synced, title.trim(), slug)
                savedLabel = "可见性：${visibilityLabel(value)}"
            } catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(e.siteUrl ?: site.url)
            } catch (e: Exception) {
                error = "可见性更新失败：" + HaloApi.friendlyError(e)
            }
        }
    }

    fun doUploadImage() {
        val pending = pendingImage ?: return
        uploading = true; uploadError = null
        scope.launch {
            try {
                var group = uploadGroup
                if (newGroupName.isNotBlank()) {
                    group = HaloApi.createAttachmentGroup(
                        site.url, cookie, newGroupName.trim()).name
                        .takeIf { it.isNotBlank() } ?: group
                    newGroupName = ""
                }
                val ext = pending.first.substringAfterLast('.', "")
                val baseName = uploadName.trim().ifBlank { pending.first }
                val fileName = if (ext.isNotBlank() &&
                    !baseName.endsWith(".$ext", true)) "$baseName.$ext" else baseName
                val url = HaloApi.uploadImage(site.url, cookie, fileName,
                    pending.second, pending.third, group)
                if (mode == EditorMode.Markdown) {
                    mdValue = insertAtCursor(mdValue, "\n![]($url)\n")
                } else {
                    // Positive dimensions are required: without them the
                    // library stores a 0x0 image (invisible everywhere).
                    val bounds = android.graphics.BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(
                        pending.third, 0, pending.third.size, bounds)
                    val iw = bounds.outWidth.takeIf { it > 0 } ?: 320
                    val ih = bounds.outHeight.takeIf { it > 0 } ?: 240
                    val ew = minOf(iw, 320)
                    val eh = (ih.toLong() * ew / iw).toInt().coerceIn(40, 480)
                    richState.insertHtmlAfterSelection(
                        "<p><img src=\"$url\" alt=\"\" " +
                            "width=\"$ew\" height=\"$eh\" /></p>")
                }
                pendingImage = null
                savedLabel = "图片已上传到附件并插入正文"
            } catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(site.url)
            } catch (e: Exception) {
                uploadError = HaloApi.friendlyError(e)
            }
            uploading = false
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        error = null
        scope.launch {
            try {
                val picked = withContext(Dispatchers.IO) {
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
                pendingImage = picked
                uploadName = picked.first.substringBeforeLast('.')
                uploadError = null
                uploadGroups = try {
                    HaloApi.attachmentGroups(site.url, cookie)
                } catch (e: Exception) { emptyList() }
            } catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(site.url)
            } catch (e: Exception) { error = HaloApi.friendlyError(e) }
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
        Spacer(Modifier.height(140.dp))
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
            Box(Modifier.size(44.dp).liquidGlass(glassLevel, editorBackdrop, RoundedCornerShape(22.dp))
                .clickable { closeEditor() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            if (toolbarTools.any { it in setOf("preview", "history", "settings", "visibility") }) {
            Row(Modifier.liquidGlass(glassLevel, editorBackdrop, RoundedCornerShape(22.dp))
                .combinedClickable(onClick = {},
                    onLongClick = { showToolbarCustomize = true })
                .padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if ("preview" in toolbarTools)
            IconButton(onClick = { showPreview = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Visibility, "预览文章", Modifier.size(22.dp))
            }
            if ("visibility" in toolbarTools)
            IconButton(onClick = { showVisibilityMenu = true }, modifier = Modifier.size(44.dp)) {
                Icon(visibilityIcon(postSettings.visible),
                    "可见性：${visibilityLabel(postSettings.visible)}", Modifier.size(22.dp))
            }
            if ("history" in toolbarTools)
            IconButton(
                onClick = { refreshHistory(); previewVersion = null; showHistory = true },
                modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.History, "历史版本", Modifier.size(22.dp))
            }
            if ("settings" in toolbarTools)
            IconButton(onClick = { showSettings = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Tune, "文章设置", Modifier.size(22.dp))
            }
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
                .liquidGlass(glassLevel, editorBackdrop, RoundedCornerShape(20.dp))
                .padding(3.dp)
        ) {
            val segW = maxWidth / 2
            val thumbX by animateFloatAsState(
                targetValue = if (mode == EditorMode.Rich) 0f else 1f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                label = "segmentThumb")
            Box(
                Modifier.offset(x = segW * thumbX).width(segW).height(44.dp)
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
                            Modifier.weight(1f).height(44.dp)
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
        // Autosave/sync status lives under the segmented control, not in
        // the top toolbar (老大: 工具多的话显示就奇怪了): a quiet status
        // dot + one short line, toolbar keeps only tools. Dot colour is
        // never the only signal — the text says the state in words.
        val statusText = when {
            busy != null -> busy!!
            savedLabel.isNotBlank() -> savedLabel
            detail != null -> if (detail.phase == "PUBLISHED") "已发布" else "草稿"
            else -> "新文章"
        }
        val statusColor = when {
            busy != null || "同步中" in statusText || "更新中" in statusText ->
                MaterialTheme.colorScheme.primary
            "失败" in statusText || "仅本地" in statusText || "过期" in statusText ->
                Color(0xFFFF9500)
            "已同步" in statusText || "已自动保存" in statusText || statusText == "已发布" ->
                Color(0xFF34C759)
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(7.dp))
            Text(statusText, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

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
            glassLevel = glassLevel, backdrop = editorBackdrop,
            tools = toolbarTools,
            onLongPress = { showToolbarCustomize = true }
        )
    }
    }

    if (showLinkDialog) {
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            containerColor = glassSheetColor(glassLevel),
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

    if (showVisibilityMenu) {
        ModalBottomSheet(
            onDismissRequest = { showVisibilityMenu = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = glassSheetColor(glassLevel)
        ) {
            GlassWindowBlur(glassLevel)
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 36.dp)) {
                Text("可见性", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("谁能看到这篇文章，切换立即生效。",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    VISIBILITY_OPTIONS.forEachIndexed { i, (value, label) ->
                        if (i > 0) HorizontalDivider(
                            Modifier.padding(start = 52.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clickable {
                                    showVisibilityMenu = false
                                    persistVisibility(value)
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(visibilityIcon(value), null,
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, fontSize = 17.sp)
                                Text(when (value) {
                                        "INTERNAL" -> "登录博客后可见"
                                        "PRIVATE" -> "只有你自己能看到"
                                        else -> "所有人都能看到"
                                    }, fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (postSettings.visible == value)
                                Icon(Icons.Filled.Check, "当前",
                                    tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
    if (showToolbarCustomize) {
        ToolbarCustomizeSheet(store,
            onDismiss = { showToolbarCustomize = false },
            onChanged = { toolbarTools = it }, glassLevel = glassLevel)
    }

    if (pendingImage != null) {
        ModalBottomSheet(
            onDismissRequest = { if (!uploading) pendingImage = null },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = glassSheetColor(glassLevel)
        ) {
            GlassWindowBlur(glassLevel)
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 36.dp)
                .verticalScroll(rememberScrollState())) {
                Text("上传图片", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("上传到博客附件后插入正文，在附件里也能找到它。",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(uploadName, { uploadName = it }, singleLine = true,
                    label = { Text("文件名（可改名）") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text("附件文件夹", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)) {
                    val options = listOf<AttachmentGroup?>(null) + uploadGroups
                    options.forEachIndexed { i, g ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable { uploadGroup = g?.name; newGroupName = "" }
                            .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Folder, null,
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text(g?.displayName ?: "未分组", fontSize = 17.sp,
                                modifier = Modifier.weight(1f))
                            if (uploadGroup == g?.name && newGroupName.isBlank())
                                Icon(Icons.Filled.Check, "当前",
                                    tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(newGroupName, { newGroupName = it }, singleLine = true,
                    label = { Text("或新建文件夹") },
                    placeholder = { Text("填了就建新文件夹并放进去") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth())
                if (uploadError != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(uploadError!!, color = MaterialTheme.colorScheme.error,
                        fontSize = 14.sp)
                }
                Spacer(Modifier.height(20.dp))
                Button(onClick = { doUploadImage() }, enabled = !uploading,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    if (uploading) {
                        CircularProgressIndicator(Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("上传中…", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    } else Text(if (uploadError != null) "重试上传" else "上传并插入",
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = glassSheetColor(glassLevel)
        ) {
            GlassWindowBlur(glassLevel)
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
                            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke(site.url) }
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
                            } catch (e: AuthExpiredException) { PublishCenter.onAuthExpired?.invoke(site.url) }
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
                                Modifier.weight(1f).height(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) MaterialTheme.colorScheme.surface
                                                else Color.Transparent)
                                    .clickable { persistVisibility(value) },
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
        // Keyed only on opening: rich-mode edits do not change mdValue,
        // so keying on it served a stale body (inserted image missing).
        val bodyHtml = remember(showPreview) {
            sanitizeImgHtmlForServer(
                if (mode == EditorMode.Markdown)
                    RichTextState().setMarkdown(mdValue.text).toHtml()
                else richState.toHtml())
        }
        val meta = listOf(
            categories.filter { it.name in selectedCategories }
                .joinToString(" · ") { it.displayName },
            tags.filter { it.name in selectedTags }
                .joinToString("  ") { "#" + it.displayName }
        ).filter { it.isNotBlank() }.joinToString("　")
        val previewName = syncedName ?: detail?.name ?: localDraft?.postName
        ArticlePreview(
            title = title.ifBlank { "无标题" },
            meta = meta,
            cover = postSettings.cover,
            bodyHtml = bodyHtml,
            baseUrl = site.url,
            onClose = { showPreview = false },
            webPreviewUrl = previewName?.let {
                site.url.trimEnd('/') + "/preview/posts/" + it },
            webCookie = HaloApi.currentCookie(site.url, cookie),
            initialMode = store.previewMode,
            onModeChange = { store.previewMode = it },
            glassLevel = glassLevel
        )
    }
    if (showHistory) {
        ModalBottomSheet(
            onDismissRequest = { previewVersion = null; showHistory = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = glassSheetColor(glassLevel)
        ) {
            GlassWindowBlur(glassLevel)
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
            containerColor = glassSheetColor(glassLevel),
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EditorToolbar(
    mode: EditorMode, richState: RichTextState,
    onMarkdownWrap: (String, String) -> Unit,
    onMarkdownLinePrefix: (String) -> Unit,
    onImage: () -> Unit, onLink: () -> Unit,
    glassLevel: Int = 1, backdrop: Backdrop? = null,
    tools: Set<String> = DEFAULT_TOOLBAR_TOOLS,
    onLongPress: () -> Unit = {}
) {
    val span = richState.currentSpanStyle
    val heading = richState.currentHeadingStyle
    val styleTools = listOf("bold", "italic", "underline", "strike")
    val blockTools = listOf("lists", "quote", "code")
    val insertTools = listOf("link", "image")
    Row(
        Modifier.fillMaxWidth()
            .then(if (backdrop != null) Modifier.liquidGlass(glassLevel, backdrop, RoundedCornerShape(26.dp))
                  else Modifier.clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface))
            // Long-press the toolbar to customize which tools show.
            .combinedClickable(onClick = {}, onLongClick = onLongPress)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if ("heading" in tools) {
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
        }
        if ("heading" in tools && styleTools.any { it in tools }) ToolDivider()
        if ("bold" in tools)
        ToolButton(null, Icons.Filled.FormatBold,
            mode == EditorMode.Rich && span.fontWeight == FontWeight.Bold) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(fontWeight = FontWeight.Bold))
            else onMarkdownWrap("**", "**")
        }
        if ("italic" in tools)
        ToolButton(null, Icons.Filled.FormatItalic,
            mode == EditorMode.Rich && span.fontStyle == FontStyle.Italic) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(fontStyle = FontStyle.Italic))
            else onMarkdownWrap("*", "*")
        }
        if ("underline" in tools)
        ToolButton(null, Icons.Filled.FormatUnderlined,
            mode == EditorMode.Rich && span.textDecoration == TextDecoration.Underline) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(textDecoration = TextDecoration.Underline))
            else onMarkdownWrap("<u>", "</u>")
        }
        if ("strike" in tools)
        ToolButton(null, Icons.Filled.FormatStrikethrough,
            mode == EditorMode.Rich && span.textDecoration == TextDecoration.LineThrough) {
            if (mode == EditorMode.Rich)
                richState.toggleSpanStyle(span.copy(textDecoration = TextDecoration.LineThrough))
            else onMarkdownWrap("~~", "~~")
        }
        if (styleTools.any { it in tools } && blockTools.any { it in tools }) ToolDivider()
        if ("lists" in tools) {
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
        }
        if ("quote" in tools)
        ToolButton(null, Icons.Filled.FormatQuote, false) {
            if (mode == EditorMode.Rich)
                richState.insertHtmlAfterSelection("<blockquote><p>引用</p></blockquote>")
            else onMarkdownLinePrefix("> ")
        }
        if ("code" in tools)
        ToolButton(null, Icons.Filled.Code, mode == EditorMode.Rich && richState.isCodeSpan) {
            if (mode == EditorMode.Rich) richState.toggleCodeSpan()
            else onMarkdownWrap("`", "`")
        }
        if (blockTools.any { it in tools } && insertTools.any { it in tools }) ToolDivider()
        if ("link" in tools)
        ToolButton(null, Icons.Outlined.Link, mode == EditorMode.Rich && richState.selectedLinkUrl != null) { onLink() }
        if ("image" in tools)
        ToolButton(null, Icons.Outlined.Image, false) { onImage() }
        if (mode == EditorMode.Rich && "undo" in tools) {
            if (insertTools.any { it in tools }) ToolDivider()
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
    enabled: Boolean = true, desc: String? = label, onClick: () -> Unit
) {
    val a11yDesc = desc ?: when (icon) {
        Icons.Filled.FormatBold -> "粗体"
        Icons.Filled.FormatItalic -> "斜体"
        Icons.Filled.FormatUnderlined -> "下划线"
        Icons.Filled.FormatStrikethrough -> "删除线"
        Icons.Filled.FormatListBulleted -> "无序列表"
        Icons.Filled.FormatListNumbered -> "有序列表"
        Icons.Filled.FormatQuote -> "引用"
        Icons.Filled.Code -> "代码"
        Icons.Outlined.Link -> "插入链接"
        Icons.Outlined.Image -> "插入图片"
        Icons.Filled.Undo -> "撤销"
        Icons.Filled.Redo -> "重做"
        else -> "格式工具"
    }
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
        if (icon != null) Icon(icon, a11yDesc, Modifier.size(22.dp), tint = tint)
        else Text(label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = tint)
    }
}

@Composable
private fun ToolDivider() {
    Box(Modifier.padding(horizontal = 4.dp).width(0.5.dp).height(24.dp)
        .background(MaterialTheme.colorScheme.outlineVariant))
}

// ---- Markdown text helpers ----
fun wrapSelection(value: TextFieldValue, before: String, after: String): TextFieldValue {
    val sel = value.selection
    val selected = value.text.substring(sel.start, sel.end)
    // Toggle off when already wrapped (inside or outside the selection),
    // instead of stacking ** ** ** markers.
    if (selected.length >= before.length + after.length &&
        selected.startsWith(before) && selected.endsWith(after)) {
        val inner = selected.substring(before.length, selected.length - after.length)
        return TextFieldValue(value.text.replaceRange(sel.start, sel.end, inner),
            TextRange(sel.start, sel.start + inner.length))
    }
    if (sel.start >= before.length &&
        value.text.substring(sel.start - before.length, sel.start) == before &&
        value.text.substring(sel.end, minOf(value.text.length, sel.end + after.length)) == after) {
        val newText = value.text.removeRange(sel.end, sel.end + after.length)
            .removeRange(sel.start - before.length, sel.start)
        return TextFieldValue(newText,
            TextRange(sel.start - before.length, sel.end - before.length))
    }
    val replacement = before + selected + after
    val newText = value.text.replaceRange(sel.start, sel.end, replacement)
    val cursor = if (selected.isEmpty()) sel.start + before.length
        else sel.start + replacement.length
    return TextFieldValue(newText, TextRange(cursor))
}

fun prefixLine(value: TextFieldValue, prefix: String): TextFieldValue {
    val start = value.selection.start
    val lineStart = value.text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)) + 1
    val lineEnd = value.text.indexOf('\n', lineStart).let {
        if (it < 0) value.text.length else it }
    val line = value.text.substring(lineStart, lineEnd)
    // Replace an existing block prefix (heading/list/quote) instead of
    // stacking ("# ## text"); same prefix again toggles it off, so
    // H1/H2 are mutually exclusive like rich mode.
    val existing = Regex("^(#{1,6} |[-*+] |\\d+\\. |> )").find(line)?.value ?: ""
    val newPrefix = if (existing == prefix) "" else prefix
    val newText = value.text.replaceRange(lineStart, lineStart + existing.length, newPrefix)
    val delta = newPrefix.length - existing.length
    return TextFieldValue(newText,
        TextRange((start + delta).coerceAtLeast(lineStart)))
}

fun insertAtCursor(value: TextFieldValue, text: String): TextFieldValue {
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
                val bytes = c.getInputStream().readBytes()
                // Downsample big photos: full-size decode can OOM/fail
                // silently and the image just never appears.
                val bounds = android.graphics.BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1600) sample *= 2
                val opts = android.graphics.BitmapFactory.Options()
                    .apply { inSampleSize = sample }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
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

/** UA matching the preview device class so UA-sniffing themes also
 *  serve the right layout, not just CSS-width responsive ones. */
fun webPreviewUa(device: String): String = when (device) {
    "desktop" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"
    "tablet" -> "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
    else -> "Mozilla/5.0 (Linux; Android 14) HaloStudio"
}

/** Article preview with two modes (老大定版):
 *  - 原生: in-app native rendering of the Markdown/HTML (fast, offline,
 *    shows unsaved edits exactly as typed).
 *  - 网页: Halo 后台同款预览 — the theme-rendered page Halo itself
 *    serves at /preview/posts/{name} (verified route in Halo 2.x),
 *    embedded with the login session so drafts render, with
 *    桌面/平板/手机 viewport widths like the web console. Trade-off:
 *    it shows the last synced server version (not unsaved keystrokes)
 *    and needs network; in return it is pixel-true to the blog theme.
 *  The web view is framed and scaled to the chosen device width
 *  instead of a raw full-bleed embed, so it reads as a device preview,
 *  not a劣质内嵌网页. */
@Composable
fun ArticlePreview(title: String, meta: String, cover: String,
                   bodyHtml: String, baseUrl: String, onClose: () -> Unit,
                   webPreviewUrl: String? = null, webCookie: String = "",
                   initialMode: String = "native",
                   onModeChange: (String) -> Unit = {},
                   glassLevel: Int = 1) {
    var mode by remember { mutableStateOf(if (initialMode == "web") "web" else "native") }
    var device by remember { mutableStateOf("phone") } // desktop|tablet|phone
    var webProgress by remember { mutableIntStateOf(0) }
    var webError by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<android.webkit.WebView?>(null) }
    // vc25 mask scheme (老大: 加个遮罩): the theme cover glow flickers
    // while the page loads/settles, and vc24's global animation kill
    // stuck the theme loader. Cover the WebView with an opaque mask
    // from load start until the page has finished + settled, then fade.
    var webMaskVisible by remember { mutableStateOf(true) }
    var webMaskToken by remember { mutableIntStateOf(0) }
    val previewScope = rememberCoroutineScope()
    // Emergency lift: never trap the user behind the mask if
    // onPageFinished never fires (network stall etc.).
    LaunchedEffect(webMaskVisible, mode) {
        if (webMaskVisible && mode == "web") {
            delay(15000)
            webMaskVisible = false
        }
    }
    val blocks = remember(bodyHtml, baseUrl) { parsePreviewHtml(bodyHtml, baseUrl) }
    val coverUrl = cover.takeIf { it.isNotBlank() }?.let {
        when {
            it.startsWith("http") -> it
            it.startsWith("/") -> baseUrl.trimEnd('/') + it
            else -> baseUrl.trimEnd('/') + "/" + it
        }
    }
    val previewBackdrop = rememberLayerBackdrop()
    val dark = isSystemInDarkTheme()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    // vc29 flicker audit (老大真机, 备用一加13): ALL preview glass
    // (back/segmented/refresh/device/hint/loading capsule) sampled
    // previewBackdrop, and that recorded layer CONTAINED the WebView.
    // A WebView is a hardware surface that repaints on its own clock
    // (theme loader, cover glow, progress), so the recorded layer was
    // re-recorded frame after frame and every drawBackdrop glass
    // re-sampled blur+lens against a moving/partially-capturable
    // surface -> all glass flickered together, even at rest while the
    // loading spinner kept invalidating. Fix: glass now samples ONLY
    // this static gradient layer (never invalidates after first draw);
    // the WebView/native content below is NOT recorded at all.
    // Trade-off: preview glass no longer refracts the article text
    // scrolling under it; stability wins (apple-design: glass is a
    // functional material, it must not shimmer at rest).
    Box(
        Modifier.fillMaxSize().layerBackdrop(previewBackdrop)
            .background(Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                MaterialTheme.colorScheme.background)))
    )
    Column(
        Modifier.fillMaxSize()
            .statusBarsPadding()
            .padding(top = if (mode == "web") 112.dp else 64.dp)
    ) {
        if (mode == "web") {
            if (webPreviewUrl == null) {
                Column(Modifier.fillMaxSize().padding(40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Outlined.CloudOff, null, Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Text("这篇还没同步到博客", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("网页预览需要服务器上的文章。等自动同步完成（编辑器里显示已同步到博客草稿）后再来看，或先用原生预览。",
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                BoxWithConstraints(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                ) {
                    val deviceWidth = when (device) {
                        "desktop" -> 1280; "tablet" -> 834; else -> 390
                    }
                    // vc21 真机根因: measuring the WebView at 1280dp wide
                    // and maxHeight/scale tall made a ~3500x7200px surface
                    // (past GPU texture limits) -> 正文区空白/闪烁, and
                    // update{} compared view.url (redirected) with the
                    // preview URL, calling loadUrl on every progress
                    // recomposition -> reload loop 一直闪. Now the
                    // WebView stays screen-sized; the device width is
                    // forced through the viewport meta + initial-scale,
                    // which is how desktop-mode browsers do it.
                    val initialScale = maxWidth.value / deviceWidth
                    Box(
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        androidx.compose.runtime.key(device, webPreviewUrl) {
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { ctx ->
                                android.webkit.WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.setSupportZoom(true)
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.textZoom = 100
                                    setInitialScale(0)
                                    settings.userAgentString = webPreviewUa(device)
                                    tag = device
                                    val cm = android.webkit.CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    webCookie.split(";").map { it.trim() }
                                        .filter { it.contains("=") }
                                        .forEach { pair ->
                                            cm.setCookie(baseUrl, "$pair; Path=/")
                                        }
                                    cm.flush()
                                    webChromeClient = object : android.webkit.WebChromeClient() {
                                        override fun onProgressChanged(
                                            view: android.webkit.WebView?, newProgress: Int) {
                                            // Throttle: progress ticks
                                            // recompose the whole preview.
                                            if (newProgress == 100 ||
                                                kotlin.math.abs(newProgress - webProgress) >= 10)
                                                webProgress = newProgress
                                        }
                                    }
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    // Force device-width layout + reveal
                                    // scroll-animation content (Hao .wow
                                    // blocks stay opacity:0 in a scaled
                                    // viewport that never scrolls them in).
                                    // vc25: vc24 injected a global
                                    // animation/transition kill + cancelled
                                    // all Web Animations to stop the yellow
                                    // cover-glow flicker; 真机 result was
                                    // 卡在主题加载头像页进不去 (the Hao
                                    // loader dismisses on animation end, so
                                    // killing animations traps it) and the
                                    // flicker remained. Reverted to the
                                    // vc22 minimal injection (viewport +
                                    // .wow visible only). Flicker is now
                                    // handled by the opaque mask overlay
                                    // (load start -> finished + settle ->
                                    // fade out), plus a delayed narrow
                                    // freeze of just the cover glow below,
                                    // applied well after the loader is gone.
                                    // 不动 App 液态玻璃.
                                    val fixCss =
                                        ".wow{visibility:visible!important;opacity:1!important;" +
                                        "transform:none!important}"
                                    val fixJs = "(function(){var m=document.querySelector('meta[name=viewport]');" +
                                        "if(!m){m=document.createElement('meta');m.name='viewport';" +
                                        "document.head.appendChild(m);}" +
                                        "m.setAttribute('content','width=$deviceWidth,initial-scale=$initialScale," +
                                        "minimum-scale=0.1,maximum-scale=5,user-scalable=yes');" +
                                        "var st=document.getElementById('halo-preview-fix');" +
                                        "if(!st){st=document.createElement('style');st.id='halo-preview-fix';" +
                                        "document.head.appendChild(st);}" +
                                        "st.textContent='" + fixCss + "';" +
                                        "window.dispatchEvent(new Event('resize'));})();"
                                    // Delayed, narrow cover-glow freeze:
                                    // only header/cover glow pseudo-elements
                                    // and cover img, 1.2s after page finished
                                    // (loader long gone, mask still up), so
                                    // a continuously repainting glow cannot
                                    // flicker after the mask fades. No global
                                    // animation/transition kill, no
                                    // getAnimations().cancel().
                                    val freezeJs = "setTimeout(function(){" +
                                        "var st=document.getElementById('halo-preview-freeze');" +
                                        "if(!st){st=document.createElement('style');" +
                                        "st.id='halo-preview-freeze';document.head.appendChild(st);}" +
                                        "st.textContent='#page-header::before,#page-header::after," +
                                        "#post-header::before,#post-header::after," +
                                        ".post-cover::before,.post-cover::after," +
                                        ".cover::before,.cover::after,.banner::before,.banner::after," +
                                        "[class*=cover]::before,[class*=cover]::after," +
                                        "[class*=banner]::before,[class*=banner]::after{" +
                                        "animation:none!important;filter:none!important;" +
                                        "-webkit-filter:none!important;backdrop-filter:none!important;" +
                                        "-webkit-backdrop-filter:none!important;" +
                                        "mix-blend-mode:normal!important;will-change:auto!important}" +
                                        "#page-header img,#post-header img,.post-cover img," +
                                        ".cover img,.banner img,[class*=cover] img{" +
                                        "animation:none!important;filter:none!important;" +
                                        "-webkit-filter:none!important;will-change:auto!important}';" +
                                        "},1200);"
                                    webViewClient = object : android.webkit.WebViewClient() {
                                        override fun onPageStarted(
                                            view: android.webkit.WebView?, url: String?,
                                            favicon: android.graphics.Bitmap?) {
                                            webMaskToken++
                                            webMaskVisible = true
                                            view?.evaluateJavascript(fixJs, null)
                                        }
                                        override fun onReceivedError(
                                            view: android.webkit.WebView?,
                                            request: android.webkit.WebResourceRequest?,
                                            error: android.webkit.WebResourceError?) {
                                            if (request?.isForMainFrame == true) {
                                                webMaskVisible = false
                                                webError = "网页预览加载失败：" +
                                                    (error?.description?.toString() ?: "网络错误")
                                            }
                                        }
                                        override fun onPageFinished(
                                            view: android.webkit.WebView?, url: String?) {
                                            view?.evaluateJavascript(fixJs, null)
                                            view?.evaluateJavascript(freezeJs, null)
                                            webProgress = 100
                                            // Keep the mask up while the
                                            // theme loader dismisses and the
                                            // cover glow settles/freezes,
                                            // then fade it out. Token guard:
                                            // a newer load (device switch /
                                            // refresh) keeps its own mask.
                                            val token = webMaskToken
                                            previewScope.launch {
                                                delay(1800)
                                                if (webMaskToken == token)
                                                    webMaskVisible = false
                                            }
                                        }
                                    }
                                    webViewRef = this
                                    clearCache(true)
                                    // Cache-bust: preview must show the
                                    // latest synced draft, not a cached
                                    // release page (小标题2 不显示).
                                    val bust = webPreviewUrl +
                                        (if ("?" in webPreviewUrl) "&" else "?") +
                                        "_halo_preview=" + System.currentTimeMillis()
                                    loadUrl(bust, mapOf("Cookie" to webCookie))
                                }
                            },
                            // No update{} reloads: key(device,url)
                            // recreates the WebView exactly once per
                            // device/URL; recompositions (progress,
                            // glass) must never reload the page.
                            update = { },
                            modifier = Modifier.fillMaxSize()
                        )
                        }
                        if (webError != null) {
                            Column(
                                Modifier.fillMaxSize().background(
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.94f))
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(webError!!, fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(16.dp))
                                Button(onClick = {
                                    webError = null; webMaskVisible = true
                                    webViewRef?.reload()
                                },
                                    shape = RoundedCornerShape(14.dp)) { Text("重试") }
                            }
                        }
                    }
                }
            }
        } else {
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
                                ) {
                                    Text(block.text, fontSize = 14.sp, lineHeight = 22.sp)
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
    // vc25 mask overlay (老大: 加个遮罩): opaque scrim over the WebView
    // area only (top glass controls stay visible/usable), with a liquid
    // glass loading capsule. Lives outside the recorded content layer,
    // like the other glass controls, so backdrop sampling cannot feed
    // back into itself. Fades out once the page is finished + settled;
    // the cover-glow flicker never reaches the eye.
    val webMaskAlpha by animateFloatAsState(
        targetValue = if (mode == "web" && webMaskVisible) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(350),
        label = "webPreviewMask")
    if (webMaskAlpha > 0.01f) {
        Box(
            Modifier.fillMaxSize().statusBarsPadding()
                .padding(top = 112.dp)
                .graphicsLayer { alpha = webMaskAlpha }
                .background(MaterialTheme.colorScheme.background)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null) { },
            contentAlignment = Alignment.Center
        ) {
            // Spinner isolated from the glass layer: the glass is a
            // sibling background, so the infinite spinner animation
            // invalidates only its own layer, never the drawBackdrop.
            Box {
                Box(Modifier.matchParentSize()
                    .liquidGlass(glassLevel, previewBackdrop, CircleShape))
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在加载最新已同步草稿", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    // Floating functional layer (老大: 预览的地方也得液态玻璃, 包括刷新):
    // back, 原生/网页 segmented, refresh and the device switch are all
    // Liquid Glass over the recorded content, following the three levels.
    // Labels stay monochrome; the selected segment is a sliding thumb.
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(44.dp)
                .liquidGlass(glassLevel, previewBackdrop, RoundedCornerShape(22.dp))
                .clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            BoxWithConstraints(
                Modifier.width(212.dp)
                    .liquidGlass(glassLevel, previewBackdrop, RoundedCornerShape(22.dp))
                    .padding(3.dp)
            ) {
                val segW = maxWidth / 2
                val thumbX by animateFloatAsState(
                    targetValue = if (mode == "native") 0f else 1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                    label = "previewSegmentThumb")
                Box(
                    Modifier.offset(x = segW * thumbX).width(segW).height(44.dp)
                        .shadow(3.dp, RoundedCornerShape(19.dp))
                        .clip(RoundedCornerShape(19.dp))
                        .background(if (dark) Color(0xFF636366).copy(alpha = 0.55f)
                                    else Color.White.copy(alpha = 0.92f))
                        .border(0.5.dp,
                            (if (dark) Color.White else Color.Black).copy(alpha = 0.08f),
                            RoundedCornerShape(19.dp))
                )
                Row(Modifier.fillMaxWidth()) {
                    listOf("native" to "原生预览", "web" to "网页预览")
                        .forEach { (value, label) ->
                            val selected = mode == value
                            Box(
                                Modifier.weight(1f).height(44.dp)
                                    .clip(RoundedCornerShape(19.dp))
                                    .clickable {
                                        if (value == "web" && mode != "web")
                                            webMaskVisible = true
                                        mode = value; onModeChange(value)
                                    },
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
            Spacer(Modifier.weight(1f))
            if (mode == "web") {
                Box(Modifier.size(44.dp)
                    .liquidGlass(glassLevel, previewBackdrop, RoundedCornerShape(22.dp))
                    .clickable { webError = null; webMaskVisible = true
                        webViewRef?.let { v ->
                            v.clearCache(true)
                            val u = webPreviewUrl ?: return@let
                            v.loadUrl(u + (if ("?" in u) "&" else "?") +
                                "_halo_preview=" + System.currentTimeMillis(),
                                mapOf("Cookie" to webCookie))
                        } },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Refresh, "刷新网页预览", Modifier.size(21.dp))
                }
            } else Spacer(Modifier.size(44.dp))
        }
        if (mode == "web") {
            // Device width switch in one glass capsule, mirroring the
            // web console preview; selected item is a monochrome thumb.
            Row(
                Modifier.fillMaxWidth().padding(top = 0.dp, end = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Row(
                    Modifier.liquidGlass(glassLevel, previewBackdrop, CircleShape)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        Triple("desktop", "桌面", Icons.Outlined.DesktopWindows),
                        Triple("tablet", "平板", Icons.Outlined.TabletMac),
                        Triple("phone", "手机", Icons.Outlined.PhoneIphone)
                    ).forEach { (value, label, icon) ->
                        val selected = device == value
                        Row(
                            Modifier.height(44.dp).clip(CircleShape)
                                .background(if (selected)
                                    if (dark) Color(0xFF636366).copy(alpha = 0.55f)
                                    else Color.White.copy(alpha = 0.92f)
                                    else Color.Transparent)
                                .clickable {
                                    if (device != value) webMaskVisible = true
                                    device = value
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(icon, label, Modifier.size(18.dp),
                                tint = if (selected) MaterialTheme.colorScheme.onSurface
                                       else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(5.dp))
                            Text(label, fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold
                                             else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onSurface
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    }
}

/** Article visibility options (Halo spec.visible). */
val VISIBILITY_OPTIONS = listOf(
    "PUBLIC" to "公开", "INTERNAL" to "登录可见", "PRIVATE" to "仅自己")

fun visibilityLabel(value: String): String =
    VISIBILITY_OPTIONS.firstOrNull { it.first == value }?.second ?: "公开"

fun visibilityIcon(value: String): ImageVector = when (value) {
    "INTERNAL" -> Icons.Outlined.People
    "PRIVATE" -> Icons.Outlined.Lock
    else -> Icons.Outlined.Public
}

/** Toolbar tools the user can show/hide (老大: 工具栏可设置展示哪些工具).
 *  Grouped 顶栏 / 格式工具; back and 发布 are essential and not listed. */
val TOOLBAR_TOOL_DEFS: List<Triple<String, String, String>> = listOf(
    Triple("preview", "预览", "编辑器顶栏"),
    Triple("history", "历史版本", "编辑器顶栏"),
    Triple("settings", "文章设置", "编辑器顶栏"),
    Triple("visibility", "可见性", "编辑器顶栏"),
    Triple("heading", "标题 H1/H2", "格式工具栏"),
    Triple("bold", "粗体", "格式工具栏"),
    Triple("italic", "斜体", "格式工具栏"),
    Triple("underline", "下划线", "格式工具栏"),
    Triple("strike", "删除线", "格式工具栏"),
    Triple("lists", "列表", "格式工具栏"),
    Triple("quote", "引用", "格式工具栏"),
    Triple("code", "代码", "格式工具栏"),
    Triple("link", "链接", "格式工具栏"),
    Triple("image", "图片", "格式工具栏"),
    Triple("undo", "撤销/重做", "格式工具栏")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolbarCustomizeSheet(store: Store, onDismiss: () -> Unit,
                          onChanged: (Set<String>) -> Unit = {},
                          glassLevel: Int = store.glassLevel) {
    var tools by remember { mutableStateOf(store.toolbarTools()) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = glassSheetColor(glassLevel)
    ) {
        GlassWindowBlur(glassLevel)
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 36.dp)
        ) {
            Text("自定义工具栏", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("勾选要在编辑器里显示的工具，立即生效并记住。返回和发布按钮始终显示。",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TOOLBAR_TOOL_DEFS.groupBy { it.third }.forEach { (group, defs) ->
                Spacer(Modifier.height(20.dp))
                Text(group, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    defs.forEachIndexed { i, (id, label, _) ->
                        if (i > 0) HorizontalDivider(
                            Modifier.padding(start = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .clickable {
                                    tools = if (id in tools) tools - id else tools + id
                                    store.saveToolbarTools(tools); onChanged(tools)
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                            Switch(checked = id in tools, onCheckedChange = { on ->
                                tools = if (on) tools + id else tools - id
                                store.saveToolbarTools(tools); onChanged(tools)
                            })
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(
                onClick = {
                    tools = DEFAULT_TOOLBAR_TOOLS
                    store.saveToolbarTools(tools); onChanged(tools)
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text("恢复默认", fontSize = 16.sp) }
        }
    }
}
