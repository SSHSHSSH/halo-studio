package cc.sshshssh.halo

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import android.os.Build
import android.view.WindowManager
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.ComponentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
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

// Apple HIG tokens: Large Title 34 / Title2 22 / Headline 17 semibold / Body 17 /
// Footnote 13 / Caption 12; 44dp touch targets; grouped background + card surfaces;
// accent systemBlue; liquid glass only on the floating tab bar (functional layer).
private val AccentLight = Color(0xFF0066CC) // accessible blue: white text 5.57:1 (007AFF was 4.02:1)
private val AccentDark = Color(0xFF0A84FF)

@Composable
fun HaloTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = AccentDark, onPrimary = Color.Black, // white on 0A84FF is 3.65:1; black is 5.76:1
        background = Color(0xFF000000), surface = Color(0xFF1C1C1E),
        surfaceVariant = Color(0xFF2C2C2E), onBackground = Color.White, onSurface = Color.White,
        onSurfaceVariant = Color(0xFFAEAEB2), outlineVariant = Color(0xFF38383A),
        error = Color(0xFFFF6961), onError = Color.Black
    ) else lightColorScheme(
        primary = AccentLight, onPrimary = Color.White,
        background = Color(0xFFF2F2F7), surface = Color.White,
        surfaceVariant = Color(0xFFE5E5EA), onBackground = Color.Black, onSurface = Color.Black,
        onSurfaceVariant = Color(0xFF636366), outlineVariant = Color(0xFFD1D1D6),
        error = Color(0xFFD70015), onError = Color.White
    )
    // System default font throughout (no bundled/custom typeface), sizes
    // and weights follow the Apple type scale.
    val typography = Typography(
        displayLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 34.sp, fontWeight = FontWeight.Bold),
        headlineLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 28.sp, fontWeight = FontWeight.Bold),
        headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 22.sp, fontWeight = FontWeight.Bold),
        titleLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 22.sp, fontWeight = FontWeight.Bold),
        titleMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 17.sp, fontWeight = FontWeight.Normal),
        bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 15.sp, fontWeight = FontWeight.Normal),
        bodySmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, fontWeight = FontWeight.Normal),
        labelLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 12.sp, fontWeight = FontWeight.Normal)
    )
    MaterialTheme(colorScheme = scheme, typography = typography) {
        Surface(color = scheme.background, contentColor = scheme.onBackground) { content() }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        // Legacy local drafts of existing posts become history versions;
        // saved sites and login sessions are untouched by the upgrade.
        // Startup must never die on legacy local data: migration is
        // best-effort, saved sites/sessions are read independently.
        try { store.migrateDraftsToVersions() } catch (e: Exception) { }
        setContent { HaloTheme { App(store, this) } }
    }

    fun authenticate(onSuccess: () -> Unit, onFail: () -> Unit) {
        val prompt = BiometricPrompt.Builder(this)
            .setTitle("解锁 Halo Studio")
            .setSubtitle("使用指纹验证身份")
            .setNegativeButton("取消", ContextCompat.getMainExecutor(this)) { _, _ -> onFail() }
            .build()
        prompt.authenticate(CancellationSignal(), ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = onSuccess()
                override fun onAuthenticationError(code: Int, msg: CharSequence) = onFail()
            })
    }

    fun biometricAvailable(): Boolean =
        getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
}

enum class Tab(val label: String, val icon: ImageVector) {
    Home("首页", Icons.Filled.Home), Posts("文章", Icons.Filled.Article),
    Comments("评论", Icons.Filled.ChatBubble), Files("附件", Icons.Filled.Folder),
    More("更多", Icons.Filled.MoreHoriz)
}

/** In-memory screen cache for instant tab switching (老大: 切换底部
 *  Tab 要加载一秒, 无感比较好): pages stay composed (keep-alive) and
 *  show cached data first, then refresh in the background
 *  (stale-while-revalidate). Cache is per site, memory only. */
object ScreenCache {
    val overview = mutableMapOf<String, Overview>()
    val posts = mutableMapOf<String, List<PostItem>>()
}

@Composable
fun App(store: Store, activity: MainActivity) {
    val scope = rememberCoroutineScope()
    // Only real saved sites; a blank-url placeholder never reaches the UI.
    var sites by remember { mutableStateOf(store.sites().filter { it.url.isNotBlank() }) }
    var site by remember {
        mutableStateOf(
            sites.firstOrNull { it.url == store.currentSiteUrl } ?: sites.firstOrNull()
                ?: Site("", "添加你的博客", "")
        )
    }
    var cookie by remember { mutableStateOf(store.session(site.url)) }
    var unlocked by remember { mutableStateOf(!(store.fingerprintEnabled && cookie != null)) }
    var tab by remember { mutableStateOf(Tab.Home) }
    var glassLevel by remember { mutableIntStateOf(store.glassLevel) }
    var dashboardSection by remember { mutableStateOf(store.dashboardSection) }
    var prompting by remember { mutableStateOf(false) }
    var coldStartPromptDone by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<PostDetail?, LocalDraft?>?>(null) }
    // Milestone 3 overlays from 更多: 页面管理 / 分类标签, page editor.
    var overlay by remember { mutableStateOf<String?>(null) }
    var editingPage by remember { mutableStateOf<Pair<Boolean, PageDetail?>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var loginNotice by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    // Attachment upload trigger: the glass upload button lives in the App
    // overlay (outside the recorded backdrop); bumping this tick makes
    // AttachmentsScreen launch its file picker.
    var filesUploadTick by remember { mutableIntStateOf(0) }
    // Content layer recorded for the liquid-glass tab bar (Kyant0 backdrop).
    val backdrop = rememberLayerBackdrop()

    // Session expired anywhere (home/posts/editor/background publish):
    // clear only this site's session and go straight back to the login
    // screen, keeping the site card + remembered username so the user
    // just re-enters the password. Never strand them on red home text.
    fun onAuthExpired(expiredSiteUrl: String? = null) {
        // Only the expired site's session is cleared. A background job
        // for site A expiring must not log the user out of site B.
        val target = expiredSiteUrl?.trimEnd('/') ?: site.url
        val match = sites.firstOrNull { it.url.trimEnd('/') == target }
        store.clearSession(match?.url ?: target)
        HaloApi.forgetCookie(match?.url ?: target)
        if (match == null || match.url == site.url) {
            editing = null
            loginNotice = "登录已过期，请重新登录"
            cookie = null
        } else {
            notice = "「${match.name}」登录已过期，切过去时需重新登录"
        }
    }
    val siteState = rememberUpdatedState(site)
    DisposableEffect(store) {
        HaloApi.diagEnabled = store.diagEnabled
        // Persist every remember-me/session rotation the server sends,
        // otherwise the stale token is later judged cookie theft and
        // the whole session is killed server-side (see Api.kt).
        HaloApi.onCookieUpdated = { origin, merged ->
            store.sites().firstOrNull { it.url.trimEnd('/') == origin }?.let { s ->
                store.saveSession(s.url, merged)
                if (s.url == siteState.value.url) cookie = merged
            }
        }
        PublishCenter.onAuthExpired = { expired -> onAuthExpired(expired) }
        // Auto re-login credential (only when user enabled it in 设置).
        HaloApi.credentialProvider = { origin ->
            if (!store.autoReloginEnabled) null
            else store.sites().firstOrNull { it.url.trimEnd('/') == origin }
                ?.let { store.credential(it.url) }
        }
        onDispose {
            HaloApi.onCookieUpdated = null
            HaloApi.credentialProvider = null
            PublishCenter.onAuthExpired = null
        }
    }

    // Switch to a site: reuse its saved encrypted session when present,
    // only fall through to the login screen for sites never logged in.
    fun switchTo(target: Site) {
        site = target
        store.currentSiteUrl = target.url
        cookie = store.session(target.url)
        tab = Tab.Home
        showSwitcher = false
    }


    // Open a server post in the editor. If this session left unsaved local
    // edits for the same article, resume them; older copies live in the
    // article's history versions inside the editor.
    fun openPost(item: PostItem) {
        scope.launch {
            try {
                val detail = HaloApi.postDetail(site.url, cookie!!, item)
                val local = store.drafts(site.url).firstOrNull { it.postName == item.name }
                editing = detail to local
            } catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { notice = HaloApi.friendlyError(e) }
        }
    }

    fun openPage(item: PageItem) {
        scope.launch {
            try {
                val detail = HaloApi.singlePageDetail(site.url, cookie!!, item)
                editingPage = true to detail
            } catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { notice = HaloApi.friendlyError(e) }
        }
    }

    // Fingerprint unlock only on cold start (first open): once unlocked the
    // app stays unlocked when backgrounded and resumed. Prompt from the
    // first ON_RESUME so the prompt does not race onResume and fail silently;
    // cancelling leaves the lock screen with a manual retry button.
    val cookieState = rememberUpdatedState(cookie)
    val unlockedState = rememberUpdatedState(unlocked)
    val promptingState = rememberUpdatedState(prompting)
    val coldStartPromptDoneState = rememberUpdatedState(coldStartPromptDone)
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                !coldStartPromptDoneState.value && !unlockedState.value &&
                cookieState.value != null && !promptingState.value
            ) {
                coldStartPromptDone = true
                prompting = true
                activity.authenticate(
                    { prompting = false; unlocked = true },
                    { prompting = false /* stay locked; button retries */ })
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    // Predictive back: from any tab, gesture previews shrinking toward home.
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(enabled = cookie != null && unlocked && tab != Tab.Home && editing == null && overlay == null && editingPage == null && !showSwitcher) { flow ->
        try {
            flow.collect { backProgress = it.progress }
            tab = Tab.Home
        } catch (e: Exception) {
            // gesture cancelled
        } finally {
            backProgress = 0f
        }
    }

    if (cookie == null) {
        LoginScreen(store, sites, site, loginNotice,
            onSiteChange = { site = it; store.currentSiteUrl = it.url; cookie = store.session(it.url) },
            onSitesChanged = { sites = store.sites().filter { it.url.isNotBlank() } },
            onLoggedIn = { c -> cookie = c; unlocked = true; loginNotice = null })
        return
    }
    if (!unlocked) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Filled.Fingerprint, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("已锁定", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { activity.authenticate({ unlocked = true }, {}) },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) { Text("指纹解锁", fontSize = 17.sp) }
        }
        return
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)
            .graphicsLayer {
                val p = backProgress
                scaleX = 1f - 0.08f * p; scaleY = 1f - 0.08f * p
                alpha = 1f - 0.12f * p
                translationX = size.width * 0.38f * p
            }) {
            // Instant tab switching (老大: 无感比较好): every tab page
            // stays composed and preloaded, switching only flips
            // visibility (brief 120ms fade, active page on top), data
            // is cached and refreshed in the background — no page
            // rebuild, no full-screen spinner on switch.
            key(site.url) {
            Box(Modifier.fillMaxSize()) {
            Tab.entries.forEach { page ->
                val active = page == tab
                val pageAlpha by animateFloatAsState(
                    targetValue = if (active) 1f else 0f,
                    animationSpec = tween(120, easing = EaseOutCubic),
                    label = "tabPageAlpha")
                Box(Modifier.fillMaxSize()
                    .zIndex(if (active) 1f else 0f)
                    .graphicsLayer { alpha = pageAlpha }
                    .background(MaterialTheme.colorScheme.background)
                    // Consume taps that fall through empty areas so an
                    // inactive page underneath never receives them.
                    .clickable(
                        interactionSource = remember(page) { MutableInteractionSource() },
                        indication = null) { }
                ) {
                when (page) {
                Tab.Home -> HomeScreen(site, cookie!!, refreshKey,
                    onWrite = { editing = null to null },
                    onOpenPost = { openPost(it) },
                    onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                    dashboardSection = dashboardSection,
                    onQuickTab = { tab = it })
                Tab.Posts -> PostsScreen(store, site, cookie!!, refreshKey, glassLevel, backdrop,
                    onWrite = { editing = null to null },
                    onOpenPost = { openPost(it) },
                    onOpenDraft = { draft -> editing = null to draft },
                    onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) })
                Tab.Comments -> CommentsScreen(site, cookie!!, active, glassLevel,
                    onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                    onNotice = { notice = it })
                Tab.Files -> AttachmentsScreen(site, cookie!!, active, glassLevel, filesUploadTick,
                    onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                    onNotice = { notice = it })
                Tab.More -> MoreScreen(store, activity, site, glassLevel,
                    onGlassLevel = { glassLevel = it; store.glassLevel = it },
                    onLogout = {
                        // Only the current site's session is cleared; if another
                        // site is still logged in, switch straight to it.
                        store.clearSession(site.url)
                        HaloApi.forgetCookie(site.url)
                        val next = sites.firstOrNull { it.url != site.url && store.hasSession(it.url) }
                        if (next != null) switchTo(next) else cookie = null
                    },
                    onSwitchSite = { showSwitcher = true },
                    dashboardSection = dashboardSection,
                    onDashboardSection = { dashboardSection = it; store.dashboardSection = it },
                    onOpenPages = { overlay = "pages" },
                    onOpenTaxonomy = { overlay = "taxonomy" },
                    onOpenThemes = { overlay = "themes" },
                    onOpenPlugins = { overlay = "plugins" },
                    onOpenSystem = { overlay = "system" },
                    onOpenProfile = { overlay = "profile" })
                }
                }
            }
            }
            }
        }
        if (notice != null) {
            Row(
                Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
                    .liquidGlass(glassLevel, backdrop, RoundedCornerShape(16.dp))
                    .clickable { notice = null }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp),
                    tint = Color(0xFF34C759))
                Spacer(Modifier.width(8.dp))
                Text(notice!!, fontSize = 15.sp)
            }
        }
        if (tab == Tab.Posts && editing == null) {
            GlassCircleButton(glassLevel, backdrop, { editing = null to null },
                Modifier.align(Alignment.TopEnd).statusBarsPadding()
                    .padding(top = 14.dp, end = 16.dp))
        }
        // Attachment upload glass button hoisted here (functional layer,
        // outside the recorded backdrop). Inside AttachmentsScreen it sat
        // within layerBackdrop content and drawBackdrop sampled itself,
        // crashing on startup because all tabs stay pre-composed.
        if (tab == Tab.Files && editing == null && overlay == null && editingPage == null) {
            Box(Modifier.align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 104.dp)
                .size(56.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(28.dp))
                .clickable { filesUploadTick++ },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Upload, "上传附件", Modifier.size(26.dp))
            }
        }
        PublishPill(glassLevel, backdrop, Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp))
        GlassTabBar(tab, { tab = it }, glassLevel, backdrop, Modifier.align(Alignment.BottomCenter))
        // Editor overlays the list (not a screen replacement) so the
        // predictive-back swipe reveals the list behind the shrinking
        // editor card — the follow-the-finger depth iOS/ColorOS expect.
        if (editing != null) {
            EditorScreen(store, site, cookie!!, editing!!.first, editing!!.second,
                onClose = { editing = null; refreshKey++ },
                onDone = { msg -> editing = null; notice = msg; refreshKey++ },
                onMinimize = { editing = null; refreshKey++ }, glassLevel = glassLevel)
        }
        if (overlay == "pages") {
            PagesScreen(site, cookie!!, glassLevel, refreshKey,
                onBack = { overlay = null },
                onOpenPage = { openPage(it) },
                onNewPage = { editingPage = true to null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (overlay == "taxonomy") {
            TaxonomyScreen(site, cookie!!, glassLevel,
                onBack = { overlay = null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (overlay == "themes") {
            ThemesScreen(site, cookie!!, glassLevel,
                onBack = { overlay = null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (overlay == "plugins") {
            PluginsScreen(site, cookie!!, glassLevel,
                onBack = { overlay = null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (overlay == "system") {
            SystemSettingsScreen(site, cookie!!, glassLevel,
                onBack = { overlay = null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (overlay == "profile") {
            ProfileScreen(site, cookie!!, glassLevel,
                onBack = { overlay = null },
                onAuthExpired = { expired -> onAuthExpired(expired ?: site.url) },
                onNotice = { notice = it })
        }
        if (editingPage != null) {
            PageEditorScreen(store, site, cookie!!, editingPage!!.second,
                glassLevel = glassLevel,
                onClose = { editingPage = null; refreshKey++ },
                onDone = { msg -> editingPage = null; notice = msg; refreshKey++ })
        }
        if (showSwitcher) {
            SitePickerSheet(store, sites, site,
                onDismiss = { showSwitcher = false },
                onPick = { switchTo(it) },
                onSitesChanged = { sites = store.sites().filter { it.url.isNotBlank() } })
        }
    }
}

/** Floating publish progress pill (functional layer above the tab bar):
 *  spinner while publishing in the background, check on success, error with
 *  retry on failure. Feedback in the interface, not an alert. */
@Composable
fun PublishPill(glassLevel: Int, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val state = PublishCenter.state
    var showDiag by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    if (showDiag) {
        AlertDialog(
            onDismissRequest = { showDiag = false },
            containerColor = glassSheetColor(glassLevel),
            title = { Text("诊断日志") },
            text = {
                Text(HaloApi.diagText(), fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(HaloApi.diagText()))
                }) { Text("复制日志") }
            },
            dismissButton = {
                TextButton(onClick = { showDiag = false }) { Text("关闭") }
            }
        )
    }
    if (state is PublishCenter.State.Idle) return
    val dark = isSystemInDarkTheme()
    Row(
        modifier.padding(horizontal = 20.dp)
            .liquidGlass(glassLevel, backdrop, CircleShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (state) {
            is PublishCenter.State.Running -> {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(state.label, fontSize = 15.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = { PublishCenter.cancelCurrent() }) {
                    Text("取消", fontSize = 15.sp)
                }
            }
            is PublishCenter.State.Done -> {
                Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = Color(0xFF34C759))
                Spacer(Modifier.width(10.dp))
                Text(state.label, fontSize = 15.sp)
            }
            is PublishCenter.State.Failed -> {
                Icon(Icons.Filled.Error, null, Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(10.dp))
                Text(state.label, fontSize = 15.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                if (state.canRebuild) {
                    TextButton(onClick = { PublishCenter.rebuild() }) {
                        Text("重建发布", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = { showDiag = true }) { Text("日志", fontSize = 15.sp) }
                TextButton(onClick = { PublishCenter.retry() }) { Text("重试", fontSize = 15.sp) }
                IconButton(onClick = { PublishCenter.dismiss() }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Close, "关闭", Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            PublishCenter.State.Idle -> Unit
        }
    }
}

@Composable
fun GlassTabBar(current: Tab, onSelect: (Tab) -> Unit, glassLevel: Int,
                backdrop: Backdrop, modifier: Modifier = Modifier) {
    // Real Liquid Glass via Kyant0/AndroidLiquidGlass (backdrop): the content
    // layer is recorded with layerBackdrop and this floating functional layer
    // refracts it (vibrancy + blur + lens). Per apple-design liquid-glass
    // guide: glass only here, never in content; labels monochrome with the
    // accent reserved for the selected tab; targets >= 44dp.
    // Levels: 0 none = opaque surface, 1 standard = regular glass,
    // 2 extreme = clearer glass, stronger lens + chromatic aberration.
    val dark = isSystemInDarkTheme()
    // True iPhone floating tab bar proportions (iOS 26 / HIG tab-bars):
    // a flat full-pill capsule, ~56dp tall, selected item is an elongated
    // capsule wrapping icon + label. Glass only on this functional layer.
    val shape = RoundedCornerShape(percent = 50)
    val containerColor = when {
        glassLevel == 0 -> if (dark) Color(0xFF1C1C1E) else Color.White
        dark -> Color(0xFF121212).copy(alpha = if (glassLevel == 2) 0.28f else 0.42f)
        else -> Color(0xFFFAFAFA).copy(alpha = if (glassLevel == 2) 0.30f else 0.45f)
    }
    var barModifier = modifier.padding(horizontal = 14.dp, vertical = 14.dp)
    barModifier = if (glassLevel == 0) {
        barModifier.shadow(18.dp, shape).clip(shape).background(containerColor)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
    } else {
        barModifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                if (glassLevel == 2) {
                    blur(6f.dp.toPx())
                    lens(28f.dp.toPx(), 36f.dp.toPx(), depthEffect = true, chromaticAberration = true)
                } else {
                    blur(10f.dp.toPx())
                    lens(20f.dp.toPx(), 24f.dp.toPx())
                }
            },
            highlight = { Highlight.Default.copy(alpha = if (glassLevel == 2) 1f else 0.8f) },
            shadow = { Shadow.Default },
            innerShadow = if (glassLevel == 2) ({ InnerShadow(radius = 10.dp, alpha = 0.6f) }) else null,
            onDrawSurface = { drawRect(containerColor) }
        )
    }
    // Selected capsule slides to the target tab (spring, ~300ms, critically
    // damped enough to stay calm; apple-design motion: purposeful, brief,
    // cancellable). It is a single absolutely-positioned capsule under the
    // items, so the liquid-glass drawBackdrop simply re-samples the recorded
    // content layer at its animated position each frame.
    val selectedIndex = Tab.entries.indexOf(current)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(
            dampingRatio = 0.86f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tabCapsule"
    )
    BoxWithConstraints(barModifier.padding(horizontal = 5.dp, vertical = 4.dp)) {
        val itemWidth = maxWidth / Tab.entries.size
        var capsuleModifier: Modifier = Modifier
            .offset(x = itemWidth * animatedIndex)
            .width(itemWidth)
            .height(48.dp)
        capsuleModifier = if (glassLevel > 0) {
            capsuleModifier.drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(percent = 50) },
                effects = {
                    vibrancy()
                    lens(
                        if (glassLevel == 2) 14f.dp.toPx() else 10f.dp.toPx(),
                        if (glassLevel == 2) 20f.dp.toPx() else 14f.dp.toPx(),
                        chromaticAberration = glassLevel == 2
                    )
                },
                highlight = { Highlight.Default.copy(alpha = 0.9f) },
                shadow = { Shadow(alpha = 0.5f) },
                onDrawSurface = {
                    drawRect(if (dark) Color.White.copy(0.12f) else Color.Black.copy(0.07f))
                }
            )
        } else {
            capsuleModifier.clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
        }
        Box(capsuleModifier)
        Row(horizontalArrangement = Arrangement.SpaceEvenly) {
            Tab.entries.forEach { t ->
                val selected = t == current
                val tint by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(260, easing = EaseOutCubic),
                    label = "tabTint"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1.08f else 1f,
                    animationSpec = spring(
                        dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                    label = "tabIconScale"
                )
                val contentAlpha by animateFloatAsState(
                    targetValue = if (selected) 1f else 0.82f,
                    animationSpec = tween(260, easing = EaseOutCubic),
                    label = "tabAlpha"
                )
                Column(
                    Modifier.weight(1f).height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .selectable(selected = selected, role = Role.Tab) { onSelect(t) }
                        .padding(vertical = 4.dp)
                        .graphicsLayer {
                            scaleX = iconScale; scaleY = iconScale
                            alpha = contentAlpha
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(t.icon, t.label, Modifier.size(22.dp), tint = tint)
                    Text(t.label, fontSize = 11.sp, lineHeight = 13.sp,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}
@Composable
fun SiteAvatar(base: String, size: Int = 52) {
    var bmp by remember(base) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(base) {
        bmp = withContext(Dispatchers.IO) {
            var result: androidx.compose.ui.graphics.ImageBitmap? = null
            for (url in HaloApi.faviconUrls(base)) {
                result = try {
                    val c = URL(url).openConnection()
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) HaloAdmin/0.1")
                    BitmapFactory.decodeStream(c.getInputStream())?.asImageBitmap()
                } catch (e: Exception) { null }
                if (result != null) break
            }
            result
        }
    }
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) Image(bmp!!, null, Modifier.fillMaxSize())
        else Icon(Icons.Filled.Language, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    store: Store, sites: List<Site>, site: Site, loginNotice: String? = null,
    onSiteChange: (Site) -> Unit, onSitesChanged: () -> Unit, onLoggedIn: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var username by remember(site.url) { mutableStateOf(site.username) }
    var password by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    // Arriving here from an expired session explains itself in place
    // (apple-design feedback: say what happened where the fix happens).
    var error by remember(site.url) { mutableStateOf(loginNotice) }
    var showPicker by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    val hasSite = sites.any { it.url.isNotBlank() } && site.url.isNotBlank()

    if (!hasSite) {
        // True empty state (apple-design onboarding/feedback: an empty
        // screen invites the next action). No fake site card, no login
        // form until a real blog has been added.
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp).statusBarsPadding()
                .navigationBarsPadding().padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(96.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Language, null, Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(24.dp))
            Text("添加你的博客", fontSize = 28.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(10.dp))
            Text("连接你的 Halo 博客后，就能在这里写文章、管理评论和附件。先添加博客地址，再登录管理员账号。",
                fontSize = 15.sp, lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = { showPicker = true },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加博客", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
            Text("添加后在这里输入管理员账号登录，密码不会保存在手机上。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showPicker) {
            SitePickerSheet(store, sites, site,
                onDismiss = { showPicker = false },
                onPick = { onSiteChange(it); showPicker = false },
                onSitesChanged = onSitesChanged,
                startAdding = true)
        }
        return
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .imePadding().verticalScroll(rememberScrollState())
    ) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = maxHeight)
            .padding(horizontal = 20.dp).statusBarsPadding()
            .navigationBarsPadding().padding(vertical = 24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Halo Studio", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text("登录你的博客后台", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))

        // Site card: tap to open Apple-style bottom sheet picker (no bare URL field here).
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface).clickable { showPicker = true }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SiteAvatar(site.url)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(site.name.ifBlank { "我的博客" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(site.url.removePrefix("https://").removePrefix("http://").ifBlank { "点这里添加博客地址" },
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.UnfoldMore, "选择博客", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(16.dp))

        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp)
        ) {
            TextField(username, { username = it }, label = { Text("用户名") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            TextField(password, { password = it }, label = { Text("密码") }, singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None
                    else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible },
                        modifier = Modifier.size(44.dp)) {
                        Icon(
                            if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { remember = !remember }) {
            Checkbox(remember, { remember = it })
            Text("记住账号", fontSize = 15.sp, color = MaterialTheme.colorScheme.onBackground)
        }
        if (error != null) {
            Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val c = HaloApi.login(site.url, username.trim(), password)
                        if (remember) store.saveSite(site.copy(username = username.trim()))
                        store.currentSiteUrl = site.url
                        store.saveSession(site.url, c)
                        if (store.autoReloginEnabled)
                            store.saveCredential(site.url, username.trim(), password)
                        onSitesChanged(); onLoggedIn(c)
                    } catch (e: Exception) { error = HaloApi.friendlyError(e) }
                    busy = false
                }
            },
            enabled = !busy && site.url.isNotBlank() && username.isNotBlank() && password.isNotEmpty(),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp)
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White)
            else Text("登录", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        Text("密码只用于本次登录换取会话，不会保存在手机上。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    }

    if (showPicker) {
        SitePickerSheet(store, sites, site,
            onDismiss = { showPicker = false },
            onPick = { onSiteChange(it); showPicker = false },
            onSitesChanged = onSitesChanged)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SitePickerSheet(
    store: Store, sites: List<Site>, current: Site,
    onDismiss: () -> Unit, onPick: (Site) -> Unit, onSitesChanged: () -> Unit,
    startAdding: Boolean = false, glassLevel: Int = store.glassLevel
) {
    val scope = rememberCoroutineScope()
    // Only real saved sites: a blank-url placeholder is never listed, and
    // with no sites the sheet is just the add form (single short task,
    // apple-design sheets/modality), no site rows or login badges.
    val all = (sites + current).filter { it.url.isNotBlank() }.distinctBy { it.url }
    var adding by remember { mutableStateOf(startAdding || all.isEmpty()) }
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Back gesture closes the sheet, never the screen behind it.
    PredictiveBackHandler(enabled = true) { flow ->
        try {
            flow.collect { }
            onDismiss()
        } catch (e: Exception) {
            // gesture cancelled, sheet stays
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = glassSheetColor(glassLevel)) {
        GlassWindowBlur(glassLevel)
        Column(Modifier.imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 36.dp)) {
            Text(if (all.isEmpty()) "添加博客" else "选择博客",
                fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (all.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("输入你的 Halo 博客地址，校验通过后就能登录管理。",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
            if (all.isNotEmpty()) {
            Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                all.forEachIndexed { i, s ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onPick(s) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SiteAvatar(s.url, 44)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name.ifBlank { "我的博客" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(s.url.removePrefix("https://"), fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val loggedIn = store.hasSession(s.url)
                        Text(if (loggedIn) "已登录" else "未登录", fontSize = 12.sp,
                            color = if (loggedIn) Color(0xFF34C759)
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clip(CircleShape)
                                .background((if (loggedIn) Color(0xFF34C759)
                                             else MaterialTheme.colorScheme.onSurfaceVariant)
                                    .copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp))
                        Spacer(Modifier.width(8.dp))
                        if (s.url == current.url)
                            Icon(Icons.Filled.Check, "当前", tint = MaterialTheme.colorScheme.primary)
                    }
                    if (i < all.lastIndex)
                        HorizontalDivider(Modifier.padding(start = 72.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
            Spacer(Modifier.height(16.dp))
            }
            if (!adding) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface).clickable { adding = true }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.AddCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("添加新博客", fontSize = 17.sp, color = MaterialTheme.colorScheme.primary)
                }
            } else {
                Column(Modifier.clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                    Text("博客地址", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextField(address, { address = it }, singleLine = true,
                        placeholder = { Text("例如 blog.example.com") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent))
                    if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            busy = true; error = null
                            scope.launch {
                                try {
                                    val probed = HaloApi.probeSite(HaloApi.normalize(address))
                                    store.saveSite(probed); onSitesChanged(); onPick(probed)
                                } catch (e: Exception) { error = HaloApi.friendlyError(e) }
                                busy = false
                            }
                        },
                        enabled = !busy && address.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White)
                        else Text("校验并添加", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun LargeTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(horizontal = 20.dp).statusBarsPadding().padding(top = 12.dp, bottom = 8.dp)) {
        Text(title, fontSize = 34.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Optimistic post-list state (老大: 显示文章已发送, 这个就应该立即改变):
 *  apply a PublishCenter change over whatever list is on screen right
 *  now, so the badge flips in the same frame the job succeeds. A later
 *  server re-pull calibrates; [postChangeReflected] tells when the
 *  server list already agrees and the optimistic entry can retire, so
 *  a stale in-flight fetch can never flip a badge back. */
fun applyPostChange(posts: List<PostItem>, change: PublishCenter.PostChange): List<PostItem> {
    val existing = posts.firstOrNull { it.name == change.postName }
    return when (change.kind) {
        PublishCenter.PostChangeKind.Deleted ->
            posts.filterNot { it.name == change.postName }
        PublishCenter.PostChangeKind.Published ->
            if (existing != null) posts.map {
                if (it.name == change.postName) it.copy(
                    phase = "PUBLISHED", deleted = false,
                    title = change.title.ifBlank { it.title }) else it
            } else listOf(PostItem(change.postName, change.title, change.slug,
                "PUBLISHED", "", "", 0, 0)) + posts
        PublishCenter.PostChangeKind.Unpublished ->
            if (existing != null) posts.map {
                if (it.name == change.postName) it.copy(
                    phase = "DRAFT", deleted = false,
                    title = change.title.ifBlank { it.title }) else it
            } else listOf(PostItem(change.postName, change.title, change.slug,
                "DRAFT", "", "", 0, 0)) + posts
        PublishCenter.PostChangeKind.Synced ->
            // Synced to a server draft: a recycled/local-only card becomes
            // 已同步·草稿; an already-published article keeps its phase.
            if (existing != null) posts.map {
                if (it.name == change.postName) it.copy(
                    phase = if (it.deleted) "DRAFT" else it.phase, deleted = false,
                    title = change.title.ifBlank { it.title }) else it
            } else listOf(PostItem(change.postName, change.title, change.slug,
                "DRAFT", "", "", 0, 0)) + posts
    }
}

fun applyPostChanges(posts: List<PostItem>,
                     changes: Map<String, PublishCenter.PostChange>): List<PostItem> =
    changes.values.sortedBy { it.seq }.fold(posts) { acc, c -> applyPostChange(acc, c) }

/** True when the freshly pulled server list already shows this change,
 *  so the optimistic override for it can be dropped. */
fun postChangeReflected(posts: List<PostItem>, change: PublishCenter.PostChange): Boolean {
    val item = posts.firstOrNull { it.name == change.postName }
    return when (change.kind) {
        PublishCenter.PostChangeKind.Published ->
            item != null && item.phase == "PUBLISHED" && !item.deleted
        PublishCenter.PostChangeKind.Unpublished ->
            item != null && item.phase != "PUBLISHED" && !item.deleted
        PublishCenter.PostChangeKind.Deleted ->
            item == null || item.deleted
        PublishCenter.PostChangeKind.Synced ->
            item != null && !item.deleted
    }
}

@Composable
fun HomeScreen(site: Site, cookie: String, refreshKey: Int, onWrite: () -> Unit,
               onOpenPost: (PostItem) -> Unit, onAuthExpired: (String?) -> Unit = {},
               dashboardSection: String = "recent",
               onQuickTab: (Tab) -> Unit = {}) {
    var data by remember { mutableStateOf(ScreenCache.overview[site.url]) }
    var error by remember { mutableStateOf<String?>(null) }
    var optimistic by remember {
        mutableStateOf<Map<String, PublishCenter.PostChange>>(emptyMap()) }
    LaunchedEffect(site.url, refreshKey) {
        try {
            val fetched = HaloApi.overview(site.url, cookie)
            optimistic = optimistic.filterValues { !postChangeReflected(fetched.recent, it) }
            data = fetched.copy(recent = applyPostChanges(fetched.recent, optimistic))
        }
        catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
        catch (e: Exception) { error = HaloApi.friendlyError(e) }
    }
    // Publish/unpublish/delete/sync finished somewhere (editor pill or
    // long-press menu): flip the recent-article badge immediately, then
    // re-pull the overview to calibrate.
    LaunchedEffect(data) { data?.let { ScreenCache.overview[site.url] = it } }
    val seenChangeSeq = remember { PublishCenter.lastPostChange?.seq ?: 0L }
    LaunchedEffect(PublishCenter.lastPostChange) {
        val change = PublishCenter.lastPostChange ?: return@LaunchedEffect
        if (change.seq <= seenChangeSeq || change.siteUrl != site.url) return@LaunchedEffect
        optimistic = optimistic + (change.postName to change)
        data = data?.let { it.copy(recent = applyPostChange(it.recent, change)) }
        try {
            val fetched = HaloApi.overview(site.url, cookie)
            optimistic = optimistic.filterValues { !postChangeReflected(fetched.recent, it) }
            data = fetched.copy(recent = applyPostChanges(fetched.recent, optimistic))
        } catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
        catch (e: Exception) { /* optimistic state stays; next refresh calibrates */ }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 104.dp)) {
        item { LargeTitle(site.name.ifBlank { "首页" }, site.url.removePrefix("https://")) }
        item {
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp))
            else if (data == null) Column(Modifier.padding(horizontal = 20.dp)) {
                // First load only (later switches show cache instantly):
                // quiet skeleton cards, no full-screen spinner.
                repeat(2) {
                    Box(Modifier.fillMaxWidth().height(92.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)))
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        data?.let { d ->
            item {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCard("文章", d.posts, Icons.Outlined.Article, Modifier.weight(1f))
                        StatCard("评论", d.comments, Icons.Outlined.ChatBubbleOutline, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCard("附件", d.attachments, Icons.Outlined.FolderOpen, Modifier.weight(1f))
                        StatCard("访问", d.visits, Icons.Outlined.Visibility, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(16.dp))
                    if (dashboardSection != "quick") {
                        Button(onClick = onWrite, shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(54.dp)) {
                            Icon(Icons.Filled.Edit, null); Spacer(Modifier.width(8.dp))
                            Text("写文章", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    // Dashboard lower section, chosen in settings
                    // (老大: 仪表盘可以选快捷访问或者最近文章).
                    Text(if (dashboardSection == "quick") "快捷访问" else "最近文章",
                        fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    if (dashboardSection == "quick") {
                        val entries = listOf(
                            Triple(Icons.Filled.Edit, "写文章", "新建一篇文章") to onWrite,
                            Triple(Icons.Outlined.Article, "文章管理", "草稿与已发布") to { onQuickTab(Tab.Posts) },
                            Triple(Icons.Outlined.ChatBubbleOutline, "评论", "审核与回复") to { onQuickTab(Tab.Comments) },
                            Triple(Icons.Outlined.FolderOpen, "附件", "图片与文件") to { onQuickTab(Tab.Files) },
                            Triple(Icons.Outlined.Tune, "设置", "外观、工具栏与诊断") to { onQuickTab(Tab.More) },
                            Triple(Icons.Outlined.SwapHoriz, "切换博客", "多站点管理") to { onQuickTab(Tab.More) }
                        )
                        entries.chunked(2).forEach { rowEntries ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                rowEntries.forEach { (entry, action) ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .clickable { action() }
                                            .padding(16.dp)
                                    ) {
                                        Icon(entry.first, null,
                                            tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.height(10.dp))
                                        Text(entry.second, fontSize = 17.sp,
                                            fontWeight = FontWeight.SemiBold)
                                        Text(entry.third, fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (rowEntries.size == 1) Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
            if (dashboardSection != "quick") {
                items(d.recent) { PostRow(it) { onOpenPost(it) } }
            }
        }
    }
}

@Composable
fun StatCard(label: String, value: Int, icon: ImageVector, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(10.dp))
        Text(value.toString(), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PostRow(post: PostItem, onLongPress: ((Rect) -> Unit)? = null, onClick: () -> Unit = {}) {
    val haptics = LocalHapticFeedback.current
    // Window bounds of this card, handed to the context menu so the
    // preview lifts from exactly where the card sits (iOS style),
    // instead of a menu floating in the middle of the screen.
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .onGloballyPositioned { bounds = it.boundsInWindow() }
        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
        .combinedClickable(
            onClick = onClick,
            onLongClick = onLongPress?.let { action ->
                { haptics.performHapticFeedback(HapticFeedbackType.LongPress); action(bounds) }
            }
        ).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(post.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val published = post.phase == "PUBLISHED"
            val badge = when {
                post.deleted -> "回收站" to Color(0xFFFF3B30)
                published && post.hasUnpublishedChanges ->
                    "已发布 · 有修改未发布" to Color(0xFFFF9500)
                published -> "已发布" to Color(0xFF34C759)
                else -> "已同步 · 草稿" to Color(0xFFFF9500)
            }
            Text(badge.first, fontSize = 12.sp,
                color = badge.second,
                modifier = Modifier.clip(CircleShape)
                    .background(badge.second.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp))
        }
        if (post.excerpt.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(post.excerpt, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Text("${post.publishTime}  ·  访问 ${post.visits}  ·  评论 ${post.comments}",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun FilterChipButton(label: String, active: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(CircleShape)
        .background(if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surface)
        .clickable { onClick() }
        .padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp),
                tint = if (active) MaterialTheme.colorScheme.onPrimary
                       else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostsScreen(store: Store, site: Site, cookie: String, refreshKey: Int,
                glassLevel: Int, backdrop: Backdrop,
                onWrite: () -> Unit, onOpenPost: (PostItem) -> Unit,
                onOpenDraft: (LocalDraft) -> Unit, onAuthExpired: (String?) -> Unit = {}) {
    var posts by remember { mutableStateOf(ScreenCache.posts[site.url]) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuPost by remember { mutableStateOf<PostItem?>(null) }
    var menuAnchor by remember { mutableStateOf(Rect.Zero) }
    var confirmDelete by remember { mutableStateOf<PostItem?>(null) }
    var confirmDeleteDraft by remember { mutableStateOf<LocalDraft?>(null) }
    var menuBusy by remember { mutableStateOf(false) }
    var previewPost by remember { mutableStateOf<Pair<PostItem, PostDetail>?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Milestone 3: search + status/category/tag filters + pagination.
    var query by remember(site.url) { mutableStateOf("") }
    var phaseFilter by remember(site.url) { mutableIntStateOf(0) } // 0全部 1已发布 2草稿
    var catFilter by remember(site.url) { mutableStateOf<Taxon?>(null) }
    var tagFilter by remember(site.url) { mutableStateOf<Taxon?>(null) }
    var filterTouched by remember(site.url) { mutableStateOf(false) }
    var catOptions by remember(site.url) { mutableStateOf<List<Taxon>>(emptyList()) }
    var tagOptions by remember(site.url) { mutableStateOf<List<Taxon>>(emptyList()) }
    var showCatPicker by remember { mutableStateOf(false) }
    var showTagPicker by remember { mutableStateOf(false) }
    var postTotal by remember(site.url) { mutableIntStateOf(0) }
    var postPage by remember(site.url) { mutableIntStateOf(1) }
    var loadingMore by remember(site.url) { mutableStateOf(false) }
    var refreshing by remember(site.url) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val filtering = query.isNotBlank() || phaseFilter != 0 ||
        catFilter != null || tagFilter != null
    LaunchedEffect(site.url) {
        catOptions = try { HaloApi.categories(site.url, cookie) }
            catch (e: Exception) { emptyList() }
        tagOptions = try { HaloApi.tags(site.url, cookie) }
            catch (e: Exception) { emptyList() }
    }
    // Only unpublished new-post drafts get a list entry. Local copies of
    // existing articles live in that article's history versions instead,
    // so the list shows server posts without duplicate draft cards.
    fun unpublishedDrafts() = store.drafts(site.url).filter { it.postName == null }
    var drafts by remember { mutableStateOf(unpublishedDrafts()) }
    var syncing by remember { mutableStateOf(false) }
    // Optimistic overrides from just-finished publish/unpublish/delete/
    // sync jobs. Applied over every list assignment until a server pull
    // reflects them, so badges change immediately and a stale fetch
    // that started before the job finished cannot flip them back.
    var optimistic by remember {
        mutableStateOf<Map<String, PublishCenter.PostChange>>(emptyMap()) }
    fun visiblePosts(fetched: List<PostItem>): List<PostItem> {
        optimistic = optimistic.filterValues { !postChangeReflected(fetched, it) }
        // 摘要优先最新草稿: status.excerpt is the RELEASE excerpt and
        // stays stale while edits sit in head/local (老大:「标题下面
        // 内容怎么是固定的」). Overlay the local draft excerpt.
        val draftExcerpts = store.drafts(site.url)
            .filter { it.postName != null }
            .associate { it.postName!! to it.markdown
                .replace(Regex("""[#>*`\[\]()!]"""), " ")
                .replace(Regex("""\s+"""), " ").trim().take(120) }
        return applyPostChanges(
            fetched.filterNot { it.deleted && !store.hasLocalContent(site.url, it.name) }
                .map { p -> draftExcerpts[p.name]?.takeIf { it.isNotBlank() }
                    ?.let { p.copy(excerpt = it) } ?: p },
            optimistic)
    }
    suspend fun fetchAndApply(loadPage: Int = 1, append: Boolean = false) {
        val (total, fetched) = HaloApi.posts(site.url, cookie, loadPage, 20,
            keyword = query.trim(),
            published = when (phaseFilter) { 1 -> true; 2 -> false; else -> null },
            category = catFilter?.name, tag = tagFilter?.name)
        postTotal = total; postPage = loadPage
        posts = if (append) {
            val merged = ((posts ?: emptyList()) + fetched).distinctBy { it.name }
            visiblePosts(merged)
        } else visiblePosts(fetched)
        drafts = unpublishedDrafts()
    }
    fun loadMorePosts() {
        if (loadingMore || (posts?.size ?: 0) >= postTotal) return
        loadingMore = true
        PublishCenter.launch(site.url) {
            try { fetchAndApply(postPage + 1, append = true) }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            loadingMore = false
        }
    }
    // Search/filter changes reload from page 1 (debounced for typing).
    LaunchedEffect(query, phaseFilter, catFilter, tagFilter) {
        if (!filterTouched) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        try { fetchAndApply(); error = null }
        catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
        catch (e: Exception) { error = HaloApi.friendlyError(e) }
    }
    fun reload() {
        // App-scoped: a list reload must not die (or surface a raw
        // cancellation error) when the user switches tab / opens editor.
        PublishCenter.launch(site.url) {
            try { fetchAndApply(); error = null }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    // A job finished (editor publish pill, long-press menu, autosync):
    // flip the badge now, then re-pull to calibrate. This is the fix
    // for 「文章已发送」while the list still said 已同步·草稿.
    LaunchedEffect(posts) { posts?.let { ScreenCache.posts[site.url] = it } }
    val seenChangeSeq = remember { PublishCenter.lastPostChange?.seq ?: 0L }
    LaunchedEffect(PublishCenter.lastPostChange) {
        val change = PublishCenter.lastPostChange ?: return@LaunchedEffect
        if (change.seq <= seenChangeSeq || change.siteUrl != site.url) return@LaunchedEffect
        optimistic = optimistic + (change.postName to change)
        posts = posts?.let { applyPostChange(it, change) }
        drafts = unpublishedDrafts()
        try { fetchAndApply() }
        catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
        catch (e: Exception) { /* optimistic badge stays; next pull calibrates */ }
    }
    // Long-press publish/unpublish/delete go through PublishCenter so the
    // tap reacts immediately with the floating progress pill, the work
    // survives leaving the list, and failure offers retry in Chinese.
    // (Before: rememberCoroutineScope + an unused menuBusy flag meant
    // tapping 发布 looked like nothing happened.)
    fun menuAction(key: String, label: String, doneLabel: String,
                   changeKind: PublishCenter.PostChangeKind? = null,
                   changeTitle: String = "", changeSlug: String = "",
                   onRebuild: (suspend (RebuildCandidate) -> String)? = null,
                   action: suspend () -> Unit) {
        menuPost = null; menuBusy = true; error = null
        PublishCenter.start(site.url + "|" + key, label, site.url,
            onRebuild = onRebuild?.let { rebuild ->
                { candidate: RebuildCandidate ->
                    val msg = rebuild(candidate)
                    try { fetchAndApply() }
                    catch (e: AuthExpiredException) { throw e }
                    catch (e: Exception) { /* list refresh only */ }
                    msg
                }
            }) {
            try {
                action()
                // Success: broadcast first so the badge flips in this
                // frame, then calibrate with a server pull. A refresh
                // failure must not misreport the action as failed.
                if (changeKind != null) PublishCenter.notifyPostChanged(
                    site.url, key, changeKind, changeTitle, changeSlug)
                try { fetchAndApply() }
                catch (e: AuthExpiredException) { throw e }
                catch (e: Exception) { error = "操作成功，但列表刷新失败，下拉或切页再看" }
                doneLabel
            } finally { menuBusy = false }
        }
    }
    LaunchedEffect(site.url, refreshKey) {
        drafts = unpublishedDrafts()
        try {
            val (fetchedTotal, fetchedList) = HaloApi.posts(site.url, cookie, 1, 50)
            var fetched = fetchedList
            postTotal = fetchedTotal; postPage = 1
            posts = visiblePosts(fetched.take(20))
            store.migrateTitleMatchedDrafts(site.url, fetched.map { it.name to it.title })
            drafts = unpublishedDrafts()
            // Auto-sync on entering the list (老大定版): local drafts
            // become server drafts, recycle-bin posts are restored to
            // drafts, so 后台草稿里能看到, 再由他点发布.
            // Offline deletes queued earlier:补删 now that we're online.
            for (name in store.pendingDeletes(site.url)) {
                try {
                    HaloApi.deletePost(site.url, cookie, name)
                    store.clearPendingDelete(site.url, name)
                    HaloApi.diag("delete-sync: 离线排队删除已补删 $name")
                } catch (e: ApiException) {
                    if (e.code == 404) store.clearPendingDelete(site.url, name)
                } catch (e: Exception) { /* still offline, keep queued */ }
            }
            // Server-side deletion syncs down: a synced local draft
            // whose server post is gone (and list is complete) is
            // cleared locally too.
            if (fetched.size < 50) {
                val serverNames = fetched.map { it.name }.toSet()
                store.drafts(site.url)
                    .filter { it.postName != null && it.postName !in serverNames }
                    .forEach {
                        HaloApi.diag("delete-sync: 服务器草稿 ${it.postName} 已不存在，清除本地草稿")
                        store.deleteDraft(it.id)
                    }
            }
            val localOnly = drafts.filter { it.title.isNotBlank() }
            // Restore recycle-bin drafts only when local content still
            // exists (本地有 -> 同步上去); otherwise respect the
            // server-side deletion and clear local copies.
            val recycledAll = fetched.filter { it.deleted }
            val recycled = recycledAll.filter { store.hasLocalContent(site.url, it.name) }
            recycledAll.filterNot { it in recycled }.forEach {
                store.deleteDraftsForPost(site.url, it.name)
            }
            if (recycledAll.isNotEmpty() && recycled.isEmpty()) {
                posts = visiblePosts(fetched)
            }
            if (localOnly.isNotEmpty() || recycled.isNotEmpty()) {
                syncing = true
                try {
                    for (draft in localOnly) {
                        val slug = draft.slug.trim().lowercase()
                            .replace(Regex("[^a-z0-9\\-_]"), "-").trim('-')
                            .ifBlank { "post-" + draft.updatedAt / 1000 }
                        val html = sanitizeImgHtmlForServer(
                            com.mohamedrejeb.richeditor.model.RichTextState()
                                .setMarkdown(draft.markdown).toHtml())
                        val name = HaloApi.savePost(site.url, cookie, null,
                            draft.title.trim(), slug, draft.categories, draft.tags,
                            draft.markdown, html, "markdown")
                        HaloApi.diag("autosync: 本地草稿「${draft.title}」已同步为服务器草稿 $name")
                        store.deleteDraft(draft.id)
                        // Local-only card becomes 已同步·草稿 right away.
                        drafts = unpublishedDrafts()
                        PublishCenter.notifyPostChanged(site.url, name,
                            PublishCenter.PostChangeKind.Synced, draft.title.trim(), slug)
                    }
                    for (post in recycled) {
                        val detail = HaloApi.postDetail(site.url, cookie, post,
                            requirePostJson = true)
                        HaloApi.savePost(site.url, cookie, detail, detail.title,
                            detail.slug, detail.categories, detail.tags,
                            detail.raw, sanitizeImgHtmlForServer(detail.content), detail.rawType,
                            PostSettings.fromPostJson(detail.postJson))
                        HaloApi.diag("autosync: 回收站文章「${post.title}」已恢复为服务器草稿")
                        PublishCenter.notifyPostChanged(site.url, post.name,
                            PublishCenter.PostChangeKind.Synced, post.title, post.slug)
                    }
                    val (t2, f2) = HaloApi.posts(site.url, cookie, 1, 50)
                    fetched = f2; postTotal = t2; postPage = 1
                    posts = visiblePosts(fetched.take(20))
                    drafts = unpublishedDrafts()
                } catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
                catch (e: Exception) {
                    error = "草稿自动同步失败：" + HaloApi.friendlyError(e)
                } finally { syncing = false }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
        catch (e: Exception) { error = HaloApi.friendlyError(e) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { LargeTitle("文章") }
            // Glass write button is hoisted to the App overlay (functional
            // layer, outside the recorded backdrop): drawBackdrop inside
            // layerBackdrop content samples itself and crashes.
            Spacer(Modifier.size(60.dp))
        }
        AppleSearchField(query, { query = it; filterTouched = true }, "搜索文章",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        AppleSegmented(listOf("全部", "已发布", "草稿"), phaseFilter,
            { phaseFilter = it; filterTouched = true },
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChipButton(catFilter?.let { "分类 · ${it.displayName}" } ?: "分类",
                catFilter != null) { showCatPicker = true }
            FilterChipButton(tagFilter?.let { "标签 · ${it.displayName}" } ?: "标签",
                tagFilter != null) { showTagPicker = true }
            if (filtering) FilterChipButton("清除筛选", false) {
                query = ""; phaseFilter = 0; catFilter = null; tagFilter = null
                filterTouched = true
            }
        }
        PullToRefreshBox(isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                PublishCenter.launch(site.url) {
                    try { fetchAndApply(); error = null }
                    catch (e: CancellationException) { throw e }
                    catch (e: AuthExpiredException) {
                        onAuthExpired(e.siteUrl ?: site.url)
                    } catch (e: Exception) { error = HaloApi.friendlyError(e) }
                    refreshing = false
                }
            }, modifier = Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp)) {
        // Unpublished new-post drafts only (same card style, orange
        // 未发布草稿 badge, tap to continue, trash to delete).
        items(if (filtering) emptyList() else drafts) { draft ->
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface)
                .clickable { onOpenDraft(draft) }.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(draft.title.ifBlank { "无标题草稿" }, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (syncing) "同步中…" else "仅本地 · 未同步", fontSize = 12.sp, color = Color(0xFFFF9500),
                        modifier = Modifier.clip(CircleShape)
                            .background(Color(0xFFFF9500).copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp))
                    IconButton(onClick = { confirmDeleteDraft = draft },
                        modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, "删除草稿", Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (draft.markdown.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(draft.markdown.replace(Regex("[#>*`-]"), "").trim(), fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date(draft.updatedAt)) + " 仅本地 · 点开点发布同步到博客",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            when {
                syncing -> Text("正在把本地草稿同步到博客…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp))
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp))
                posts == null -> Column(Modifier.padding(horizontal = 20.dp)) {
                    repeat(3) {
                        Box(Modifier.fillMaxWidth().height(92.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)))
                        Spacer(Modifier.height(12.dp))
                    }
                }
                posts!!.isEmpty() && (drafts.isEmpty() || filtering) -> Text(
                    if (filtering) "没有符合条件的文章，换个关键词或清除筛选试试。"
                    else "还没有文章，点右上角写文章开始第一篇。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
        items(posts ?: emptyList()) { post -> PostRow(post, onLongPress = { anchor -> menuAnchor = anchor; menuPost = post }) { onOpenPost(post) } }
        if ((posts?.size ?: 0) < postTotal) item {
            Box(Modifier.fillMaxWidth().padding(16.dp),
                contentAlignment = Alignment.Center) {
                if (loadingMore) CircularProgressIndicator(Modifier.size(24.dp))
                else TextButton(onClick = { loadMorePosts() }) {
                    Text("加载更多（${posts!!.size} / $postTotal）")
                }
            }
        }
        }
        }
    }
    LoadMoreTrigger(listState,
        enabled = !loadingMore && (posts?.size ?: 0) < postTotal) { loadMorePosts() }
    if (showCatPicker) {
        PickerSheet("按分类筛选", glassLevel,
            options = listOf("" to "全部分类") +
                catOptions.map { it.name to it.displayName },
            selected = catFilter?.name ?: "",
            onDismiss = { showCatPicker = false }) { value ->
            showCatPicker = false
            catFilter = catOptions.firstOrNull { it.name == value }
            filterTouched = true
        }
    }
    if (showTagPicker) {
        PickerSheet("按标签筛选", glassLevel,
            options = listOf("" to "全部标签") +
                tagOptions.map { it.name to it.displayName },
            selected = tagFilter?.name ?: "",
            onDismiss = { showTagPicker = false }) { value ->
            showTagPicker = false
            tagFilter = tagOptions.firstOrNull { it.name == value }
            filterTouched = true
        }
    }
    // iOS-style context menu (apple-design context-menus): the long-pressed
    // card lifts above a dimmed/blurred backdrop, menu is a grouped
    // frosted-glass card under it, label left / symbol right, destructive
    // action separated in its own group.
    menuPost?.let { post ->
        val published = post.phase == "PUBLISHED"
        PostContextMenu(
            post = post, published = published, anchor = menuAnchor,
            glassLevel = glassLevel, backdrop = backdrop,
            onDismiss = { menuPost = null },
            onPreview = {
                menuPost = null; error = null
                PublishCenter.launch(site.url) {
                    try {
                        val detail = HaloApi.postDetail(site.url, cookie, post)
                        previewPost = post to detail
                    } catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
                    catch (e: Exception) { error = HaloApi.friendlyError(e) }
                }
            },
            onEdit = { menuPost = null; onOpenPost(post) },
            onTogglePublish = {
                if (published) menuAction(post.name, "正在取消发布「${post.title}」…", "已取消发布，文章回到草稿",
                    changeKind = PublishCenter.PostChangeKind.Unpublished,
                    changeTitle = post.title, changeSlug = post.slug) {
                    HaloApi.unpublishPost(site.url, cookie, post.name) }
                else menuAction(post.name, "正在发布「${post.title}」…", "文章已发布",
                    changeKind = PublishCenter.PostChangeKind.Published,
                    changeTitle = post.title, changeSlug = post.slug,
                    onRebuild = { candidate ->
                        val newName = HaloApi.rebuildPublish(site.url, cookie, candidate)
                        PublishCenter.notifyPostChanged(site.url, newName,
                            PublishCenter.PostChangeKind.Published, post.title, post.slug)
                        "文章已重建发布，旧草稿已保留"
                    }) {
                    HaloApi.publishPost(site.url, cookie, post.name) }
            },
            onHistory = { menuPost = null; onOpenPost(post) },
            onVisibilityChange = { value ->
                val old = post.visible
                posts = posts?.map {
                    if (it.name == post.name) it.copy(visible = value) else it }
                menuAction(post.name, "正在更新可见性…",
                    "可见性已更新为${visibilityLabel(value)}",
                    changeKind = PublishCenter.PostChangeKind.Synced,
                    changeTitle = post.title, changeSlug = post.slug) {
                    try {
                        HaloApi.setPostVisibility(site.url, cookie, post, value)
                    } catch (e: Exception) {
                        posts = posts?.map {
                            if (it.name == post.name) it.copy(visible = old) else it }
                        throw e
                    }
                }
            },
            onDelete = { confirmDelete = post; menuPost = null }
        )
    }
    // In-app full-screen preview from the list (never external browser).
    previewPost?.let { (post, detail) ->
        PredictiveBackHandler(enabled = true) { flow ->
            try { flow.collect { } } catch (e: Exception) { }
            previewPost = null
        }
        val bodyHtml = sanitizeImgHtmlForServer(
            if (detail.rawType == "markdown" || detail.content.isBlank())
                com.mohamedrejeb.richeditor.model.RichTextState()
                    .setMarkdown(detail.raw).toHtml()
            else detail.content)
        Box(Modifier.fillMaxSize()) {
            ArticlePreview(
                title = post.title,
                meta = listOf(post.publishTime,
                    if (post.phase == "PUBLISHED") "已发布" else "草稿")
                    .joinToString(" · "),
                cover = PostSettings.fromPostJson(detail.postJson).cover,
                bodyHtml = bodyHtml,
                baseUrl = site.url,
                onClose = { previewPost = null },
                webPreviewUrl = site.url.trimEnd('/') + "/preview/posts/" + post.name,
                webCookie = HaloApi.currentCookie(site.url, cookie),
                initialMode = store.previewMode,
                onModeChange = { store.previewMode = it },
                glassLevel = glassLevel
            )
        }
    }
    confirmDelete?.let { post ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = glassSheetColor(glassLevel),
            title = { Text("删除这篇文章？") },
            text = { Text("「${post.title}」的本地草稿和博客上的文章将一起删除。离线时先删本地，联网后自动补删服务器。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    store.deleteDraftsForPost(site.url, post.name)
                    // Card leaves the list the moment delete is confirmed;
                    // server delete (or offline queue) runs behind it.
                    posts = posts?.filterNot { it.name == post.name }
                    drafts = unpublishedDrafts()
                    menuAction(post.name, "正在删除「${post.title}」…", "文章已删除，本地和博客都已清除",
                        changeKind = PublishCenter.PostChangeKind.Deleted,
                        changeTitle = post.title, changeSlug = post.slug) {
                        try {
                            HaloApi.deletePost(site.url, cookie, post.name)
                        } catch (e: AuthExpiredException) { throw e }
                        catch (e: Exception) {
                            // Offline: queue the server delete, local is
                            // already cleared;补删 on next list load.
                            store.queueDelete(site.url, post.name)
                            HaloApi.diag("delete-sync: 离线删除已排队 ${post.name}")
                        }
                    }
                }) { Text("两边都删", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("取消") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }
    confirmDeleteDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { confirmDeleteDraft = null },
            containerColor = glassSheetColor(glassLevel),
            title = { Text("删除这篇草稿？") },
            text = { Text("「${draft.title.ifBlank { "无标题草稿" }}」的本地草稿将删除；如果它已同步到博客，博客上的草稿也会一起删除。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteDraft = null
                    val postName = draft.postName
                    store.deleteDraft(draft.id)
                    drafts = unpublishedDrafts()
                    if (postName != null) {
                        posts = posts?.filterNot { it.name == postName }
                        PublishCenter.launch(site.url) {
                            try { HaloApi.deletePost(site.url, cookie, postName) }
                            catch (e: Exception) { store.queueDelete(site.url, postName) }
                            PublishCenter.notifyPostChanged(site.url, postName,
                                PublishCenter.PostChangeKind.Deleted, draft.title, draft.slug)
                        }
                    }
                }) { Text("两边都删", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDraft = null }) { Text("取消") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }
}

@Composable
fun Placeholder(title: String, hint: String, icon: ImageVector) {
    Column(Modifier.fillMaxSize()) {
        LargeTitle(title)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            Text(hint, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 40.dp))
        }
    }
}

@Composable
fun MoreScreen(store: Store, activity: MainActivity, site: Site, glassLevel: Int,
    onGlassLevel: (Int) -> Unit, onLogout: () -> Unit, onSwitchSite: () -> Unit,
    dashboardSection: String = "recent",
    onDashboardSection: (String) -> Unit = {},
    onOpenPages: () -> Unit = {}, onOpenTaxonomy: () -> Unit = {},
    onOpenThemes: () -> Unit = {}, onOpenPlugins: () -> Unit = {},
    onOpenSystem: () -> Unit = {}, onOpenProfile: () -> Unit = {}) {
    var fingerprint by remember { mutableStateOf(store.fingerprintEnabled) }
    var diagOn by remember { mutableStateOf(store.diagEnabled) }
    var autoRelogin by remember { mutableStateOf(store.autoReloginEnabled) }
    var showReloginDialog by remember { mutableStateOf(false) }
    var reloginPassword by remember { mutableStateOf("") }
    var showDiag by remember { mutableStateOf(false) }
    var showToolbarCustomize by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    if (showToolbarCustomize) {
        ToolbarCustomizeSheet(store, onDismiss = { showToolbarCustomize = false }, glassLevel = glassLevel)
    }
    if (showDiag) {
        AlertDialog(
            onDismissRequest = { showDiag = false },
            containerColor = glassSheetColor(glassLevel),
            title = { Text("诊断日志") },
            text = {
                Text(HaloApi.diagText(), fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(HaloApi.diagText()))
                }) { Text("复制") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { HaloApi.clearDiag(); showDiag = false }) { Text("清空") }
                    TextButton(onClick = { showDiag = false }) { Text("关闭") }
                }
            }
        )
    }
    if (showReloginDialog) {
        AlertDialog(
            onDismissRequest = { showReloginDialog = false; reloginPassword = "" },
            title = { Text("开启自动重登") },
            text = {
                Column {
                    Text("登录过期且静默续期失败时，用这里保存的密码自动重新登录。密码加密保存在本机，关掉开关立即删除。",
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(reloginPassword, { reloginPassword = it },
                        singleLine = true, label = { Text("博客密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (reloginPassword.isNotEmpty()) {
                        store.saveCredential(site.url, site.username, reloginPassword)
                        store.autoReloginEnabled = true; autoRelogin = true
                    }
                    reloginPassword = ""; showReloginDialog = false
                }) { Text("保存并开启") }
            },
            dismissButton = {
                TextButton(onClick = {
                    reloginPassword = ""; showReloginDialog = false
                }) { Text("取消") }
            },
            shape = RoundedCornerShape(24.dp))
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 104.dp)) {
        item { LargeTitle("更多") }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SiteAvatar(site.url)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(site.name.ifBlank { "我的博客" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("${site.username} · ${site.url.removePrefix("https://")}", fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text("内容管理", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    SettingRow(Icons.Outlined.Description, "页面管理", onOpenPages)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.LocalOffer, "分类标签", onOpenTaxonomy)
                }
                Spacer(Modifier.height(24.dp))
                Text("博客管理", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    SettingRow(Icons.Outlined.Palette, "主题设置", onOpenThemes)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Extension, "插件管理", onOpenPlugins)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Settings, "系统设置", onOpenSystem)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Person, "用户资料", onOpenProfile)
                }
                Spacer(Modifier.height(24.dp))
                Text("安全", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Fingerprint, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("指纹登录", fontSize = 17.sp)
                            Text(if (activity.biometricAvailable()) "打开 App 时指纹解锁" else "此设备未设置指纹",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(fingerprint, { v ->
                            fingerprint = v; store.fingerprintEnabled = v
                        }, enabled = activity.biometricAvailable())
                    }
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Login, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("登录过期自动重登", fontSize = 17.sp)
                            Text("过期先静默续期，失败用加密保存的密码自动登录",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(autoRelogin, { v ->
                            if (v) showReloginDialog = true
                            else {
                                autoRelogin = false; store.autoReloginEnabled = false
                                store.clearCredential(site.url)
                            }
                        })
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text("外观", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WaterDrop, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("液态玻璃", fontSize = 17.sp)
                            Text("导航、工具栏与菜单的玻璃强度", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    listOf(0 to "无", 1 to "标准", 2 to "极致").forEachIndexed { i, (level, label) ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable { onGlassLevel(level) }
                            .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 17.sp, modifier = Modifier.weight(1f)
                                .padding(start = 36.dp))
                            if (glassLevel == level)
                                Icon(Icons.Filled.Check, "当前", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text("首页仪表盘", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Dashboard, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("仪表盘下方显示", fontSize = 17.sp)
                            Text("切换立即生效", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    listOf("quick" to "快捷访问", "recent" to "最近文章")
                        .forEachIndexed { i, (value, label) ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .clickable { onDashboardSection(value) }
                                .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(label, fontSize = 17.sp, modifier = Modifier.weight(1f)
                                    .padding(start = 36.dp))
                                if (dashboardSection == value)
                                    Icon(Icons.Filled.Check, "当前",
                                        tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                }
                Spacer(Modifier.height(24.dp))
                Text("编辑器", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    SettingRow(Icons.Outlined.Tune, "自定义工具栏", onClick = { showToolbarCustomize = true })
                }
                Spacer(Modifier.height(24.dp))
                Text("诊断", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.BugReport, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("诊断日志", fontSize = 17.sp)
                            Text("记录同步/发布/登录每步请求与结果，不记密码和令牌",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(diagOn, { v ->
                            diagOn = v; store.diagEnabled = v; HaloApi.diagEnabled = v
                            if (v) HaloApi.diag("诊断日志已开启")
                        })
                    }
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Description, "查看诊断日志", onClick = { showDiag = true })
                }
                Spacer(Modifier.height(24.dp))
                Text("博客", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    SettingRow(Icons.Outlined.SwapHoriz, "切换博客", onSwitchSite)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Logout, "退出登录", onLogout, destructive = true)
                }
                Spacer(Modifier.height(24.dp))
                Text("Halo Studio v0.4.3 · 苹果审查与主题三设备预览。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingRow(icon: ImageVector, label: String, onClick: () -> Unit, destructive: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onClick() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 17.sp,
            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f))
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Liquid-glass circular toolbar button (functional layer, Kyant0 backdrop,
 *  follows the 无/标准/极致 glass setting like the tab bar). */
@Composable
fun GlassCircleButton(glassLevel: Int, backdrop: Backdrop,
                      onClick: () -> Unit, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val shape = CircleShape
    var m = modifier.size(44.dp)
    m = if (glassLevel == 0) {
        m.shadow(10.dp, shape).clip(shape)
            .background(if (dark) Color(0xFF1C1C1E) else Color.White)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
    } else {
        m.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                if (glassLevel == 2) {
                    blur(6f.dp.toPx())
                    lens(24f.dp.toPx(), 32f.dp.toPx(), depthEffect = true, chromaticAberration = true)
                } else {
                    blur(10f.dp.toPx())
                    lens(18f.dp.toPx(), 22f.dp.toPx())
                }
            },
            highlight = { Highlight.Default.copy(alpha = if (glassLevel == 2) 1f else 0.8f) },
            shadow = { Shadow.Default },
            innerShadow = if (glassLevel == 2) ({ InnerShadow(radius = 8.dp, alpha = 0.6f) }) else null,
            onDrawSurface = {
                drawRect(if (dark) Color(0xFF121212).copy(alpha = 0.35f)
                         else Color(0xFFFAFAFA).copy(alpha = 0.4f))
            }
        )
    }
    Box(m.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.EditNote, "写文章", Modifier.size(23.dp),
            tint = MaterialTheme.colorScheme.primary)
    }
}

/** iOS context menu (apple-design: context-menus.md + menus.md +
 *  liquid-glass.md + motion.md), per 老大真机反馈: the article card is
 *  NOT duplicated as a preview — the original card stays exactly where
 *  it sits, kept sharp and bright through a cut-out in the dimmed
 *  scrim with a highlight ring, and the grouped glass menu pops
 *  directly below it (above it when there is no room below). Menu
 *  material is regular Liquid Glass (text-heavy functional layer)
 *  following the glass three levels (无 = opaque, 标准/极致 = more
 *  translucent fill + highlight). No window blur-behind: that would
 *  blur the original card too. Rows are 50dp with 17sp labels left
 *  and SF-Symbol-style icons right; separators are hairlines inset
 *  from the leading edge; the destructive action sits last in its
 *  own red group. Brief spring scale/fade from the card edge; tap
 *  outside or swipe down dismisses. */
@Composable
fun PostContextMenu(post: PostItem, published: Boolean, anchor: Rect,
                    glassLevel: Int, backdrop: Backdrop, onDismiss: () -> Unit,
                    onPreview: () -> Unit, onEdit: () -> Unit,
                    onTogglePublish: () -> Unit, onHistory: () -> Unit,
                    onVisibilityChange: (String) -> Unit = {},
                    onDelete: () -> Unit) {
    var menuPage by remember(post.name) { mutableStateOf("main") }
    val dark = isSystemInDarkTheme()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
        label = "ctxScale")
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(200, easing = EaseOutCubic), label = "ctxAlpha")
    var dragY by remember { mutableFloatStateOf(0f) }
    val dragAnim by animateFloatAsState(
        targetValue = dragY,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
        label = "ctxDrag")
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        var origin by remember { mutableStateOf(Rect.Zero) }
        BoxWithConstraints(Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.boundsInWindow() }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onDismiss)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (dragY > 90f) onDismiss() else dragY = 0f },
                    onDragCancel = { dragY = 0f }
                ) { _, dy -> if (dy > 0 || dragY > 0) dragY = (dragY + dy).coerceAtLeast(0f) }
            }) {
            val screenW = maxWidth
            val screenH = maxHeight
            with(density) {
                val anchorLeft = if (anchor.width > 0) (anchor.left - origin.left).toDp() else 20.dp
                val anchorTop = if (anchor.height > 0) (anchor.top - origin.top).toDp() else 160.dp
                val anchorW = if (anchor.width > 0) anchor.width.toDp() else screenW - 40.dp
                val anchorH = if (anchor.height > 0) anchor.height.toDp() else 96.dp
                // Dim everything except the original card: scrim with a
                // rounded-rect cut-out over the card + highlight ring, so
                // the card itself stays in place, sharp and bright.
                val scrimAlpha = (if (dark) 0.55f else 0.32f) * alpha
                Canvas(Modifier.fillMaxSize()) {
                    val cardLeft = anchorLeft.toPx(); val cardTop = anchorTop.toPx()
                    val cardW = anchorW.toPx(); val cardH = anchorH.toPx()
                    val radius = 20.dp.toPx()
                    val path = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(0f, 0f, size.width, size.height))
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(
                            cardLeft, cardTop, cardLeft + cardW, cardTop + cardH,
                            CornerRadius(radius, radius)))
                    }
                    drawPath(path, Color.Black.copy(alpha = scrimAlpha))
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.35f * alpha),
                        topLeft = androidx.compose.ui.geometry.Offset(cardLeft, cardTop),
                        size = androidx.compose.ui.geometry.Size(cardW, cardH),
                        cornerRadius = CornerRadius(radius, radius),
                        style = Stroke(width = 1.dp.toPx()))
                }
                val menuW = minOf(252.dp, anchorW)
                val rows = if (menuPage == "visibility") 4 else 5
                val menuH = 50.dp * rows + 4.dp
                val deleteH = 50.dp
                val gap = 10.dp
                val blockH = menuH + 8.dp + deleteH
                val left = anchorLeft.coerceIn(16.dp, maxOf(16.dp, screenW - menuW - 16.dp))
                // Directly below the original card; flip above it when
                // there is no room below, clamp only as a last resort.
                val belowTop = anchorTop + anchorH + gap
                val aboveTop = anchorTop - gap - blockH
                val top = when {
                    belowTop + blockH <= screenH - 24.dp -> belowTop
                    aboveTop >= 48.dp -> aboveTop
                    else -> belowTop.coerceIn(48.dp, maxOf(48.dp, screenH - blockH - 24.dp))
                }
                val originX = ((anchorLeft + anchorW / 2 - left) / menuW).coerceIn(0f, 1f)
                val originY = if (top >= anchorTop) 0f else 1f
                Column(
                    Modifier.offset { IntOffset(left.roundToPx(), top.roundToPx()) }
                        .width(menuW)
                        .offset { IntOffset(0, dragAnim.roundToInt()) }
                        .graphicsLayer {
                            scaleX = scale; scaleY = scale; this.alpha = alpha
                            transformOrigin = TransformOrigin(originX, originY)
                        }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = { if (dragY > 90f) onDismiss() else dragY = 0f },
                                onDragCancel = { dragY = 0f }
                            ) { _, dy -> if (dy > 0 || dragY > 0) dragY = (dragY + dy).coerceAtLeast(0f) }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null) { }
                ) {
                    val menuShape = RoundedCornerShape(20.dp)
                    val fillAlpha = when (glassLevel) { 0 -> 0.98f; 2 -> 0.68f; else -> 0.80f }
                    fun glassModifier(shape: RoundedCornerShape) = Modifier
                        .shadow(28.dp, shape).clip(shape)
                        .background(Brush.verticalGradient(listOf(
                            (if (dark) Color(0xFF48484A) else Color.White)
                                .copy(alpha = fillAlpha),
                            (if (dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F7))
                                .copy(alpha = (fillAlpha - 0.06f).coerceAtLeast(0.55f)))))
                        .border(0.5.dp,
                            Color.White.copy(alpha = when {
                                glassLevel == 0 -> if (dark) 0.10f else 0.35f
                                dark -> 0.22f
                                else -> 0.65f
                            }), shape)
                    @Composable
                    fun MenuRow(label: String, icon: ImageVector,
                                danger: Boolean = false, trailingText: String? = null,
                                onClick: () -> Unit) {
                        val interaction = remember { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        Row(Modifier.fillMaxWidth().height(50.dp)
                            .background(if (pressed)
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                else Color.Transparent)
                            .clickable(interactionSource = interaction,
                                indication = null, onClick = onClick)
                            .padding(start = 16.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 17.sp,
                                color = if (danger) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f))
                            if (trailingText != null) {
                                Text(trailingText, fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(4.dp))
                            }
                            Icon(icon, null, Modifier.size(20.dp),
                                tint = if (danger) MaterialTheme.colorScheme.error
                                       else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    @Composable
                    fun Sep() = HorizontalDivider(
                        Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                    Column(glassModifier(menuShape).fillMaxWidth()) {
                        if (menuPage == "visibility") {
                            MenuRow("可见性", Icons.Filled.ArrowBackIosNew,
                                onClick = { menuPage = "main" }); Sep()
                            VISIBILITY_OPTIONS.forEachIndexed { i, (value, label) ->
                                if (i > 0) Sep()
                                MenuRow(label, visibilityIcon(value),
                                    trailingText = if (post.visible == value) "✓" else null,
                                    onClick = { onVisibilityChange(value) })
                            }
                        } else {
                            MenuRow("预览", Icons.Outlined.Visibility, onClick = onPreview); Sep()
                            MenuRow("编辑", Icons.Outlined.Edit, onClick = onEdit); Sep()
                            if (published) MenuRow("取消发布", Icons.Outlined.VisibilityOff,
                                onClick = onTogglePublish)
                            else MenuRow("发布", Icons.Outlined.Publish, onClick = onTogglePublish)
                            Sep()
                            MenuRow("可见性", Icons.Filled.ChevronRight,
                                trailingText = visibilityLabel(post.visible),
                                onClick = { menuPage = "visibility" }); Sep()
                            MenuRow("历史版本", Icons.Outlined.History, onClick = onHistory)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(glassModifier(menuShape).fillMaxWidth()) {
                        MenuRow("删除文章", Icons.Outlined.DeleteOutline,
                            danger = true, onClick = onDelete)
                    }
                }
            }
        }
    }
}
