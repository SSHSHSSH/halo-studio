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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import android.os.Build
import android.view.WindowManager
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
private val AccentLight = Color(0xFF007AFF)
private val AccentDark = Color(0xFF0A84FF)

@Composable
fun HaloTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = AccentDark, onPrimary = Color.White,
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
        store.migrateDraftsToVersions()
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
    var prompting by remember { mutableStateOf(false) }
    var coldStartPromptDone by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<PostDetail?, LocalDraft?>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var loginNotice by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    // Content layer recorded for the liquid-glass tab bar (Kyant0 backdrop).
    val backdrop = rememberLayerBackdrop()

    // Session expired anywhere (home/posts/editor/background publish):
    // clear only this site's session and go straight back to the login
    // screen, keeping the site card + remembered username so the user
    // just re-enters the password. Never strand them on red home text.
    fun onAuthExpired() {
        store.clearSession(site.url)
        HaloApi.forgetCookie(site.url)
        editing = null
        loginNotice = "登录已过期，请重新登录"
        cookie = null
    }
    val siteState = rememberUpdatedState(site)
    DisposableEffect(store) {
        // Persist every remember-me/session rotation the server sends,
        // otherwise the stale token is later judged cookie theft and
        // the whole session is killed server-side (see Api.kt).
        HaloApi.onCookieUpdated = { origin, merged ->
            store.sites().firstOrNull { it.url.trimEnd('/') == origin }?.let { s ->
                store.saveSession(s.url, merged)
                if (s.url == siteState.value.url) cookie = merged
            }
        }
        PublishCenter.onAuthExpired = { onAuthExpired() }
        onDispose {
            HaloApi.onCookieUpdated = null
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
            } catch (e: AuthExpiredException) { onAuthExpired() }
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
    PredictiveBackHandler(enabled = cookie != null && unlocked && tab != Tab.Home && editing == null && !showSwitcher) { flow ->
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
            // Page transition: fade + a short directional drift in the
            // direction of travel (280ms easeOut, no bounce), matching the
            // sliding capsule. Content stays inside the recorded backdrop
            // layer, so the glass bar refracts the transitioning page.
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                    (fadeIn(tween(280, easing = EaseOutCubic)) +
                        slideInHorizontally(tween(300, easing = EaseOutCubic)) {
                            dir * it / 20
                        }) togetherWith
                        (fadeOut(tween(180, easing = EaseOutCubic)) +
                            slideOutHorizontally(tween(220, easing = EaseOutCubic)) {
                                -dir * it / 24
                            })
                },
                label = "tabPage"
            ) { currentTab ->
            when (currentTab) {
                Tab.Home -> HomeScreen(site, cookie!!, refreshKey,
                    onWrite = { editing = null to null },
                    onOpenPost = { openPost(it) },
                    onAuthExpired = { onAuthExpired() })
                Tab.Posts -> PostsScreen(store, site, cookie!!, refreshKey, glassLevel, backdrop,
                    onWrite = { editing = null to null },
                    onOpenPost = { openPost(it) },
                    onOpenDraft = { draft -> editing = null to draft },
                    onAuthExpired = { onAuthExpired() })
                Tab.Comments -> Placeholder("评论", "评论审核、回复与删除将在里程碑 3 上线", Icons.Outlined.ChatBubbleOutline)
                Tab.Files -> Placeholder("附件", "附件浏览、上传与删除将在里程碑 3 上线", Icons.Outlined.FolderOpen)
                Tab.More -> MoreScreen(store, activity, site, glassLevel,
                    onGlassLevel = { glassLevel = it; store.glassLevel = it },
                    onLogout = {
                        // Only the current site's session is cleared; if another
                        // site is still logged in, switch straight to it.
                        store.clearSession(site.url)
                        val next = sites.firstOrNull { it.url != site.url && store.hasSession(it.url) }
                        if (next != null) switchTo(next) else cookie = null
                    },
                    onSwitchSite = { showSwitcher = true })
            }
            }
        }
        if (notice != null) {
            Row(
                Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        RoundedCornerShape(16.dp))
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
        PublishPill(Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp))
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
fun PublishPill(modifier: Modifier = Modifier) {
    val state = PublishCenter.state
    if (state is PublishCenter.State.Idle) return
    val dark = isSystemInDarkTheme()
    Row(
        modifier.padding(horizontal = 20.dp)
            .shadow(16.dp, CircleShape)
            .clip(CircleShape)
            .background(if (dark) Color(0xFF2C2C2E) else Color.White)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), CircleShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (state) {
            is PublishCenter.State.Running -> {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(state.label, fontSize = 15.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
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
                        .clickable { onSelect(t) }
                        .padding(vertical = 4.dp)
                        .graphicsLayer {
                            scaleX = iconScale; scaleY = iconScale
                            alpha = contentAlpha
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(t.icon, t.label, Modifier.size(22.dp), tint = tint)
                    Text(t.label, fontSize = 10.sp, lineHeight = 12.sp,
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
    startAdding: Boolean = false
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

    ModalBottomSheet(onDismissRequest = onDismiss, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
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

@Composable
fun HomeScreen(site: Site, cookie: String, refreshKey: Int, onWrite: () -> Unit,
               onOpenPost: (PostItem) -> Unit, onAuthExpired: () -> Unit = {}) {
    var data by remember { mutableStateOf<Overview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(site.url, refreshKey) {
        try { data = HaloApi.overview(site.url, cookie) }
        catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired() }
        catch (e: Exception) { error = HaloApi.friendlyError(e) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 104.dp)) {
        item { LargeTitle(site.name.ifBlank { "首页" }, site.url.removePrefix("https://")) }
        item {
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp))
            else if (data == null) Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator()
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
                    Button(onClick = onWrite, shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp)) {
                        Icon(Icons.Filled.Edit, null); Spacer(Modifier.width(8.dp))
                        Text("写文章", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("最近文章", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                }
            }
            items(d.recent) { PostRow(it) { onOpenPost(it) } }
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
fun PostRow(post: PostItem, onLongPress: (() -> Unit)? = null, onClick: () -> Unit = {}) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
        .combinedClickable(
            onClick = onClick,
            onLongClick = onLongPress?.let { action ->
                { haptics.performHapticFeedback(HapticFeedbackType.LongPress); action() }
            }
        ).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(post.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val published = post.phase == "PUBLISHED"
            Text(if (published) "已发布" else "草稿", fontSize = 12.sp,
                color = if (published) Color(0xFF34C759) else Color(0xFFFF9500),
                modifier = Modifier.clip(CircleShape)
                    .background((if (published) Color(0xFF34C759) else Color(0xFFFF9500)).copy(alpha = 0.14f))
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
fun PostsScreen(store: Store, site: Site, cookie: String, refreshKey: Int,
                glassLevel: Int, backdrop: Backdrop,
                onWrite: () -> Unit, onOpenPost: (PostItem) -> Unit,
                onOpenDraft: (LocalDraft) -> Unit, onAuthExpired: () -> Unit = {}) {
    var posts by remember { mutableStateOf<List<PostItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menuPost by remember { mutableStateOf<PostItem?>(null) }
    var confirmDelete by remember { mutableStateOf<PostItem?>(null) }
    var menuBusy by remember { mutableStateOf(false) }
    var previewPost by remember { mutableStateOf<Pair<PostItem, PostDetail>?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun reload() {
        // App-scoped: a list reload must not die (or surface a raw
        // cancellation error) when the user switches tab / opens editor.
        PublishCenter.launch {
            try { posts = HaloApi.posts(site.url, cookie, 1, 50).second; error = null }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired() }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    // Long-press publish/unpublish/delete go through PublishCenter so the
    // tap reacts immediately with the floating progress pill, the work
    // survives leaving the list, and failure offers retry in Chinese.
    // (Before: rememberCoroutineScope + an unused menuBusy flag meant
    // tapping 发布 looked like nothing happened.)
    fun menuAction(label: String, doneLabel: String, action: suspend () -> Unit) {
        menuPost = null; menuBusy = true; error = null
        PublishCenter.start(label) {
            try {
                action()
                posts = HaloApi.posts(site.url, cookie, 1, 50).second
                doneLabel
            } finally { menuBusy = false }
        }
    }
    // Only unpublished new-post drafts get a list entry. Local copies of
    // existing articles live in that article's history versions instead,
    // so the list shows server posts without duplicate draft cards.
    fun unpublishedDrafts() = store.drafts(site.url).filter { it.postName == null }
    var drafts by remember { mutableStateOf(unpublishedDrafts()) }
    LaunchedEffect(site.url, refreshKey) {
        drafts = unpublishedDrafts()
        try {
            val fetched = HaloApi.posts(site.url, cookie, 1, 50).second
            posts = fetched
            store.migrateTitleMatchedDrafts(site.url, fetched.map { it.name to it.title })
            drafts = unpublishedDrafts()
        } catch (e: CancellationException) { throw e }
        catch (e: AuthExpiredException) { onAuthExpired() }
        catch (e: Exception) { error = HaloApi.friendlyError(e) }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 104.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { LargeTitle("文章") }
                // Glass write button is hoisted to the App overlay (functional
                // layer, outside the recorded backdrop): drawBackdrop inside
                // layerBackdrop content samples itself and crashes.
                Spacer(Modifier.size(60.dp))
            }
        }
        // Unpublished new-post drafts only (same card style, orange
        // 未发布草稿 badge, tap to continue, trash to delete).
        items(drafts) { draft ->
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface)
                .clickable { onOpenDraft(draft) }.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(draft.title.ifBlank { "无标题草稿" }, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("未发布草稿", fontSize = 12.sp, color = Color(0xFFFF9500),
                        modifier = Modifier.clip(CircleShape)
                            .background(Color(0xFFFF9500).copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp))
                    IconButton(onClick = {
                        store.deleteDraft(draft.id); drafts = unpublishedDrafts()
                    }, modifier = Modifier.size(44.dp)) {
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
                        .format(java.util.Date(draft.updatedAt)) + " 未发布 · 自动保存 · 点开接着写",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp))
                posts == null -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                    CircularProgressIndicator()
                }
                posts!!.isEmpty() && drafts.isEmpty() -> Text("还没有文章，点右上角写文章开始第一篇。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
        items(posts ?: emptyList()) { post -> PostRow(post, onLongPress = { menuPost = post }) { onOpenPost(post) } }
    }
    // iOS-style context menu (apple-design context-menus): the long-pressed
    // card lifts above a dimmed/blurred backdrop, menu is a grouped
    // frosted-glass card under it, label left / symbol right, destructive
    // action separated in its own group.
    menuPost?.let { post ->
        val published = post.phase == "PUBLISHED"
        PostContextMenu(
            post = post, published = published,
            glassLevel = glassLevel, backdrop = backdrop,
            onDismiss = { menuPost = null },
            onPreview = {
                menuPost = null; error = null
                PublishCenter.launch {
                    try {
                        val detail = HaloApi.postDetail(site.url, cookie, post)
                        previewPost = post to detail
                    } catch (e: Exception) { error = HaloApi.friendlyError(e) }
                }
            },
            onEdit = { menuPost = null; onOpenPost(post) },
            onTogglePublish = {
                if (published) menuAction("正在取消发布「${post.title}」…", "已取消发布，文章回到草稿") {
                    HaloApi.unpublishPost(site.url, cookie, post.name) }
                else menuAction("正在发布「${post.title}」…", "文章已发布") {
                    HaloApi.publishPost(site.url, cookie, post.name) }
            },
            onHistory = { menuPost = null; onOpenPost(post) },
            onDelete = { confirmDelete = post; menuPost = null }
        )
    }
    // In-app full-screen preview from the list (never external browser).
    previewPost?.let { (post, detail) ->
        PredictiveBackHandler(enabled = true) { flow ->
            try { flow.collect { } } catch (e: Exception) { }
            previewPost = null
        }
        val bodyHtml = if (detail.rawType == "markdown" || detail.content.isBlank())
            com.mohamedrejeb.richeditor.model.RichTextState()
                .setMarkdown(detail.raw).toHtml()
        else detail.content
        Box(Modifier.fillMaxSize()) {
            ArticlePreview(
                title = post.title,
                meta = listOf(post.publishTime,
                    if (post.phase == "PUBLISHED") "已发布" else "草稿")
                    .joinToString(" · "),
                cover = PostSettings.fromPostJson(detail.postJson).cover,
                bodyHtml = bodyHtml,
                baseUrl = site.url,
                onClose = { previewPost = null }
            )
        }
    }
    confirmDelete?.let { post ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除这篇文章？") },
            text = { Text("「${post.title}」将从博客删除，此操作不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    menuAction("正在删除「${post.title}」…", "文章已删除") {
                        HaloApi.deletePost(site.url, cookie, post.name) }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("取消") }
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
    onGlassLevel: (Int) -> Unit, onLogout: () -> Unit, onSwitchSite: () -> Unit) {
    var fingerprint by remember { mutableStateOf(store.fingerprintEnabled) }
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
                            Text("底部导航栏的玻璃强度", fontSize = 12.sp,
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
                Text("博客", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)) {
                    SettingRow(Icons.Outlined.SwapHoriz, "切换博客", onSwitchSite)
                    HorizontalDivider(Modifier.padding(start = 52.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingRow(Icons.Outlined.Logout, "退出登录", onLogout, destructive = true)
                }
                Spacer(Modifier.height(24.dp))
                Text("页面、分类标签、主题设置、插件与系统设置将在里程碑 3-4 上线。",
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

/** iOS context menu: lifted card preview + grouped frosted menu. */
@Composable
fun PostContextMenu(post: PostItem, published: Boolean, glassLevel: Int,
                    backdrop: Backdrop, onDismiss: () -> Unit,
                    onPreview: () -> Unit, onEdit: () -> Unit,
                    onTogglePublish: () -> Unit, onHistory: () -> Unit,
                    onDelete: () -> Unit) {
    val dark = isSystemInDarkTheme()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.92f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "ctxScale")
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(220, easing = EaseOutCubic), label = "ctxAlpha")
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Real glass: blur the window behind the dialog (Android 12+)
        // so the menu groups below are translucent frosted material
        // over the blurred list, iOS context-menu style. Older Android
        // falls back to the dim + translucent fill.
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            if (Build.VERSION.SDK_INT >= 31) {
                dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                dialogWindow?.attributes = dialogWindow.attributes?.apply {
                    blurBehindRadius = if (glassLevel == 2) 64 else 42
                }
            }
            onDispose { }
        }
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = if (dark) 0.38f else 0.20f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 360.dp)
                    .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
                    .clickable(enabled = false) { }
            ) {
                // Lifted preview of the pressed card.
                Column(Modifier.fillMaxWidth()
                    .shadow(28.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(post.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f), maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        Text(if (published) "已发布" else "草稿", fontSize = 12.sp,
                            color = if (published) Color(0xFF34C759) else Color(0xFFFF9500),
                            modifier = Modifier.clip(CircleShape)
                                .background((if (published) Color(0xFF34C759) else Color(0xFFFF9500))
                                    .copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                    if (post.excerpt.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(post.excerpt, fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("${post.publishTime}  ·  访问 ${post.visits}  ·  评论 ${post.comments}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                // Grouped frosted menu card.
                val menuShape = RoundedCornerShape(18.dp)
                var menuModifier = Modifier.fillMaxWidth()
                // Dialog = separate window; backdrop sampling is unsafe here.
                // Regular frosted material per apple-design (text-heavy surface).
                menuModifier = menuModifier.shadow(24.dp, menuShape).clip(menuShape)
                    .background(Brush.verticalGradient(listOf(
                        (if (dark) Color(0xFF3A3A3C) else Color.White)
                            .copy(alpha = if (glassLevel == 0) 0.98f else 0.72f),
                        (if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7))
                            .copy(alpha = if (glassLevel == 0) 0.98f else 0.66f))))
                    .border(0.5.dp, Color.White.copy(alpha = if (dark) 0.18f else 0.55f), menuShape)
                Column(menuModifier) {
                    @Composable
                    fun Row2(label: String, icon: ImageVector, danger: Boolean = false,
                             onClick: () -> Unit) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(onClick = onClick)
                            .padding(horizontal = 18.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 17.sp,
                                color = if (danger) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f))
                            Icon(icon, null, Modifier.size(21.dp),
                                tint = if (danger) MaterialTheme.colorScheme.error
                                       else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    @Composable
                    fun Sep() = HorizontalDivider(
                        Modifier.padding(start = 18.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    Row2("预览", Icons.Outlined.Visibility, onClick = onPreview); Sep()
                    Row2("编辑", Icons.Outlined.Edit, onClick = onEdit); Sep()
                    if (published) Row2("取消发布", Icons.Outlined.VisibilityOff, onClick = onTogglePublish)
                    else Row2("发布", Icons.Outlined.Publish, onClick = onTogglePublish)
                    Sep()
                    Row2("历史版本", Icons.Outlined.History, onClick = onHistory)
                }
                Spacer(Modifier.height(10.dp))
                // Destructive group, separated like iOS.
                val delShape = RoundedCornerShape(18.dp)
                var delModifier = Modifier.fillMaxWidth()
                delModifier = delModifier.shadow(24.dp, delShape).clip(delShape)
                    .background(Brush.verticalGradient(listOf(
                        (if (dark) Color(0xFF3A3A3C) else Color.White)
                            .copy(alpha = if (glassLevel == 0) 0.98f else 0.72f),
                        (if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7))
                            .copy(alpha = if (glassLevel == 0) 0.98f else 0.66f))))
                    .border(0.5.dp, Color.White.copy(alpha = if (dark) 0.18f else 0.55f), delShape)
                Row(delModifier.heightIn(min = 52.dp).clickable(onClick = onDelete)
                    .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("删除文章", fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f))
                    Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
