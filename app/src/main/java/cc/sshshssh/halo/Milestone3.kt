package cc.sshshssh.halo

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mohamedrejeb.richeditor.model.HeadingStyle
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.model.rememberRichTextState
import com.mohamedrejeb.richeditor.ui.BasicRichTextEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged

// Milestone 3 (v0.3.0): comments, attachments, categories/tags, pages.
// Apple-design review notes: content layer stays opaque grouped cards
// (liquid-glass.md two-layer model); glass only on floating functional
// controls (top bars, sheets, dialogs, segmented) following the
// 无/标准/极致 setting; 44dp targets; search field + segmented status
// filter (searching.md / segmented-controls.md); destructive actions
// confirm with the consequence named (alerts.md); empty states invite
// the next action; status is text + color, never color alone.

fun fmtTime(iso: String): String {
    if (iso.isBlank()) return ""
    return try {
        val instant = java.time.Instant.parse(iso)
        val zone = java.time.ZoneId.systemDefault()
        val date = instant.atZone(zone)
        val today = java.time.LocalDate.now(zone)
        when (date.toLocalDate()) {
            today -> "今天 " + date.format(
                java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> "昨天 " + date.format(
                java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            else -> date.format(
                java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        }
    } catch (e: Exception) { iso.take(16).replace("T", " ") }
}

@Composable
fun StatusBadge(text: String, color: Color) {
    // Apple accessibility/color: 12sp status text needs 4.5:1. The raw
    // iOS green/orange on a 14% tint fail in light mode, so map known
    // status hues to darker light / brighter dark variants. Status is
    // always text + color, never color alone.
    val dark = isSystemInDarkTheme()
    val fg = when (color) {
        Color(0xFF34C759) -> if (dark) Color(0xFF30D158) else Color(0xFF1F7A33)
        Color(0xFFFF9500) -> if (dark) Color(0xFFFF9F0A) else Color(0xFF8A5200)
        Color(0xFFFF3B30) -> if (dark) Color(0xFFFF6961) else Color(0xFFD70015)
        else -> color
    }
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Apple search field: rounded rect, magnifier, clear button. */
@Composable
fun AppleSearchField(value: String, onChange: (String) -> Unit,
                     placeholder: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(44.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        BasicTextField(value, onChange, singleLine = true,
            textStyle = TextStyle(fontSize = 17.sp,
                color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    inner()
                }
            },
            modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) {
            Box(Modifier.size(44.dp).clickable(role = Role.Button) { onChange("") },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Cancel, "清除搜索", Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Monochrome segmented control (selected = filled thumb), like the
 *  editor's 富文本/Markdown switch. */
@Composable
fun AppleSegmented(options: List<String>, selected: Int,
                   onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .padding(3.dp)) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            Box(Modifier.weight(1f).height(44.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (active) MaterialTheme.colorScheme.surface
                            else Color.Transparent)
                .selectable(selected = active, role = Role.Tab) { onSelect(i) },
                contentAlignment = Alignment.Center) {
                Text(label, fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
fun FilterChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            val active = i == selected
            Box(Modifier.heightIn(min = 44.dp).clip(CircleShape)
                .background(if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface)
                .selectable(selected = active, role = Role.Tab) { onSelect(i) }
                .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center) {
                Text(label, fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1)
            }
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(52.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(hint, fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String,
                  destructive: Boolean = true, glassLevel: Int = 1,
                  onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss,
        containerColor = glassSheetColor(glassLevel),
        title = { Text(title) }, text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        shape = RoundedCornerShape(24.dp))
}

@Composable
fun TextInputDialog(title: String, label: String, initial: String,
                    confirmLabel: String = "保存", glassLevel: Int = 1,
                    onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss,
        containerColor = glassSheetColor(glassLevel),
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true,
                label = { Text(label) }, shape = RoundedCornerShape(12.dp))
        },
        confirmButton = {
            TextButton(onClick = {
                if (text.isNotBlank()) onConfirm(text.trim())
            }, enabled = text.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        shape = RoundedCornerShape(24.dp))
}

/** Auto load-more when the list nears its end (pagination). */
@Composable
fun LoadMoreTrigger(state: LazyListState, enabled: Boolean, onLoad: () -> Unit) {
    LaunchedEffect(state, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= info.totalItemsCount - 3 && info.totalItemsCount > 0
        }.distinctUntilChanged().collect { nearEnd -> if (nearEnd) onLoad() }
    }
}

/** Glass top bar for overlay pages （页面/分类标签）: back circle +
 *  title + optional trailing action, floating over recorded content. */
@Composable
fun OverlayTopBar(title: String, glassLevel: Int, backdrop: Backdrop,
                  onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding()
        .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp)
            .liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
            .clickable(role = Role.Button) { onBack() }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
fun GlassActionButton(glassLevel: Int, backdrop: Backdrop, icon: ImageVector,
                      desc: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp)
        .liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
        .clickable(role = Role.Button) { onClick() }, contentAlignment = Alignment.Center) {
        Icon(icon, desc, Modifier.size(22.dp))
    }
}

// ================= Comments =================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsScreen(site: Site, cookie: String, active: Boolean,
                   glassLevel: Int = 1,
                   onAuthExpired: (String?) -> Unit = {},
                   onNotice: (String) -> Unit = {}) {
    var filter by remember(site.url) { mutableIntStateOf(0) } // 0全部 1待审核 2已通过
    var items by remember(site.url) { mutableStateOf<List<CommentItem>?>(null) }
    var total by remember(site.url) { mutableIntStateOf(0) }
    var page by remember(site.url) { mutableIntStateOf(1) }
    var loading by remember(site.url) { mutableStateOf(false) }
    var refreshing by remember(site.url) { mutableStateOf(false) }
    var error by remember(site.url) { mutableStateOf<String?>(null) }
    var busyName by remember { mutableStateOf<String?>(null) }
    var replyTarget by remember { mutableStateOf<CommentItem?>(null) }
    var deleteTarget by remember { mutableStateOf<CommentItem?>(null) }
    var detailTarget by remember { mutableStateOf<CommentItem?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    fun approvedParam(): Boolean? = when (filter) { 1 -> false; 2 -> true; else -> null }

    fun load(reset: Boolean) {
        if (loading) return
        loading = true
        scope.launch {
            try {
                val p = if (reset) 1 else page + 1
                val (t, list) = HaloApi.comments(site.url, cookie, p, 20, approvedParam())
                total = t; page = p
                items = if (reset) list
                    else ((items ?: emptyList()) + list).distinctBy { it.name }
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            loading = false; refreshing = false
        }
    }
    LaunchedEffect(site.url, active, filter) { if (active) load(true) }

    fun act(item: CommentItem, done: String, block: suspend () -> Unit) {
        busyName = item.name
        scope.launch {
            try {
                block(); onNotice(done); load(true)
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            busyName = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        LargeTitle("评论")
        AppleSegmented(listOf("全部", "待审核", "已通过"), filter,
            { filter = it },
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error,
            fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        PullToRefreshBox(isRefreshing = refreshing,
            onRefresh = { refreshing = true; load(true) },
            modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 104.dp)) {
                when {
                    items == null -> item {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                            repeat(3) {
                                Box(Modifier.fillMaxWidth().height(96.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.surface
                                        .copy(alpha = 0.55f)))
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    items!!.isEmpty() -> item {
                        EmptyState(Icons.Outlined.ChatBubbleOutline,
                            when (filter) {
                                1 -> "没有待审核的评论"
                                2 -> "还没有已通过的评论"
                                else -> "还没有评论"
                            },
                            "读者在博客留言后会出现在这里，下拉可以刷新。")
                    }
                    else -> {
                        items(items!!.filter { it.name.isNotBlank() }.distinctBy { it.name }, key = { it.name }) { item ->
                            CommentRow(item, busy = busyName == item.name,
                                onApprove = {
                                    act(item, "评论已通过审核") {
                                        HaloApi.approveComment(site.url, cookie, item.name)
                                    }
                                },
                                onReply = { replyTarget = item },
                                onDelete = { deleteTarget = item },
                                onDetail = { detailTarget = item })
                        }
                        if ((items?.size ?: 0) < total) item {
                            Box(Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center) {
                                if (loading) CircularProgressIndicator(Modifier.size(24.dp))
                                else TextButton(onClick = { load(false) }) {
                                    Text("加载更多（${items!!.size} / $total）")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    LoadMoreTrigger(listState,
        enabled = !loading && (items?.size ?: 0) < total) { load(false) }

    replyTarget?.let { item ->
        ReplyDialog(item, glassLevel, onDismiss = { replyTarget = null }) { text ->
            replyTarget = null
            act(item, "回复已发送") {
                HaloApi.replyToComment(site.url, cookie, item.name, text)
            }
        }
    }
    deleteTarget?.let { item ->
        ConfirmDialog("删除这条评论？",
            "「${item.author}」的评论将从博客删除，它的回复也会一并消失，这个操作不能撤销。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteTarget = null }) {
            deleteTarget = null
            act(item, "评论已删除") {
                HaloApi.deleteComment(site.url, cookie, item.name)
            }
        }
    }
    detailTarget?.let { item ->
        CommentDetailSheet(site, cookie, item, glassLevel,
            onDismiss = { detailTarget = null },
            onAuthExpired = onAuthExpired, onNotice = onNotice,
            onChanged = { load(true) })
    }
}

@Composable
fun CommentRow(item: CommentItem, busy: Boolean, onApprove: () -> Unit,
               onReply: () -> Unit, onDelete: () -> Unit, onDetail: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface)
        .clickable { onDetail() }
        .padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center) {
                if (item.avatar.isNotBlank())
                    PreviewImage(item.avatar, Modifier.fillMaxSize())
                else Text(item.author.take(1), fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.author, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(fmtTime(item.creationTime),
                    item.subjectTitle.takeIf { it.isNotBlank() }
                        ?.let { "《$it》" }).filterNotNull().joinToString(" · "),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (item.approved) StatusBadge("已通过", Color(0xFF34C759))
            else StatusBadge("待审核", Color(0xFFFF9500))
        }
        if (item.text.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(item.text, fontSize = 16.sp, lineHeight = 23.sp)
        }
        if (item.replyCount > 0 || item.pendingReplyCount > 0) {
            Spacer(Modifier.height(8.dp))
            Text(buildString {
                append("${item.replyCount} 条回复")
                if (item.pendingReplyCount > 0)
                    append(" · ${item.pendingReplyCount} 条待审核")
                append(" · 点开查看")
            }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!item.approved) {
                Button(onClick = onApprove, enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(44.dp)) {
                    Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("通过")
                }
                Spacer(Modifier.width(10.dp))
            }
            OutlinedButton(onClick = onReply, enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(44.dp)) {
                Icon(Icons.Outlined.Reply, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("回复")
            }
            Spacer(Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(22.dp))
            else IconButton(onClick = onDelete, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.DeleteOutline, "删除评论", Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun ReplyDialog(item: CommentItem, glassLevel: Int,
                onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss,
        containerColor = glassSheetColor(glassLevel),
        title = { Text("回复 ${item.author}") },
        text = {
            Column {
                if (item.text.isNotBlank()) {
                    Text(item.text, fontSize = 14.sp, maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedTextField(text, { text = it },
                    label = { Text("你的回复") }, minLines = 3,
                    shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.height(8.dp))
                Text("回复会以博客管理员身份发出，并自动通过这条评论的审核。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onSend(text.trim()) },
                enabled = text.isNotBlank()) { Text("发送回复") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        shape = RoundedCornerShape(24.dp))
}

/** Comment detail: full text + replies with approve/delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentDetailSheet(site: Site, cookie: String, item: CommentItem,
                       glassLevel: Int, onDismiss: () -> Unit,
                       onAuthExpired: (String?) -> Unit,
                       onNotice: (String) -> Unit, onChanged: () -> Unit) {
    var replies by remember(item.name) { mutableStateOf<List<ReplyItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleteReply by remember { mutableStateOf<ReplyItem?>(null) }
    val scope = rememberCoroutineScope()
    fun reload() {
        scope.launch {
            try { replies = HaloApi.commentReplies(site.url, cookie, item.name) }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    LaunchedEffect(item.name) { reload() }
    ModalBottomSheet(onDismissRequest = onDismiss,
        containerColor = glassSheetColor(glassLevel)) {
        GlassWindowBlur(glassLevel)
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.author, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                if (item.approved) StatusBadge("已通过", Color(0xFF34C759))
                else StatusBadge("待审核", Color(0xFFFF9500))
            }
            Spacer(Modifier.height(4.dp))
            Text(listOf(fmtTime(item.creationTime),
                item.subjectTitle.takeIf { it.isNotBlank() }?.let { "《$it》" })
                .filterNotNull().joinToString(" · "),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Text(item.text.ifBlank { "（无正文）" }, fontSize = 16.sp, lineHeight = 24.sp)
            Spacer(Modifier.height(20.dp))
            Text("回复", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            when {
                error != null -> Text(error!!,
                    color = MaterialTheme.colorScheme.error, fontSize = 15.sp)
                replies == null -> CircularProgressIndicator(Modifier.size(24.dp))
                replies!!.isEmpty() -> Text("还没有回复，回到列表点「回复」就能回他。",
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> replies!!.forEach { reply ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant
                            .copy(alpha = 0.45f))
                        .padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(reply.author, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f))
                            Text(fmtTime(reply.creationTime), fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            if (reply.approved) StatusBadge("已通过", Color(0xFF34C759))
                            else StatusBadge("待审核", Color(0xFFFF9500))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(reply.text, fontSize = 15.sp, lineHeight = 22.sp)
                        Row {
                            if (!reply.approved) TextButton(onClick = {
                                scope.launch {
                                    try {
                                        HaloApi.approveReply(site.url, cookie, reply.name)
                                        onNotice("回复已通过审核"); reload(); onChanged()
                                    } catch (e: Exception) {
                                        error = HaloApi.friendlyError(e)
                                    }
                                }
                            }) { Text("通过") }
                            TextButton(onClick = { deleteReply = reply }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
    deleteReply?.let { reply ->
        ConfirmDialog("删除这条回复？", "「${reply.author}」的回复将从博客删除，不能撤销。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteReply = null }) {
            deleteReply = null
            scope.launch {
                try {
                    HaloApi.deleteReply(site.url, cookie, reply.name)
                    onNotice("回复已删除"); reload(); onChanged()
                } catch (e: Exception) { error = HaloApi.friendlyError(e) }
            }
        }
    }
}

// ================= Attachments =================

/** 附件 Tab full management: paged list, folder filter + folder
 *  create/rename/delete, upload (any file, into chosen folder),
 *  rename, move, copy link, delete. Editor upload linkage kept:
 *  becoming active refreshes, so just-uploaded images appear. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AttachmentsScreen(site: Site, cookie: String, active: Boolean,
                      glassLevel: Int = 1, uploadTick: Int = 0,
                      onAuthExpired: (String?) -> Unit = {},
                      onNotice: (String) -> Unit = {}) {
    var items by remember(site.url) { mutableStateOf<List<AttachmentItem>?>(null) }
    var groups by remember(site.url) { mutableStateOf<List<AttachmentGroup>>(emptyList()) }
    var filterGroup by remember(site.url) { mutableStateOf<String?>(null) } // null全部 ""未分组
    var query by remember(site.url) { mutableStateOf("") }
    var total by remember(site.url) { mutableIntStateOf(0) }
    var page by remember(site.url) { mutableIntStateOf(1) }
    var loading by remember(site.url) { mutableStateOf(false) }
    var refreshing by remember(site.url) { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var error by remember(site.url) { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<AttachmentItem?>(null) }
    var deleteTarget by remember { mutableStateOf<AttachmentItem?>(null) }
    var moveTarget by remember { mutableStateOf<AttachmentItem?>(null) }
    var newGroup by remember { mutableStateOf(false) }
    var groupMenu by remember { mutableStateOf<AttachmentGroup?>(null) }
    var renameGroup by remember { mutableStateOf<AttachmentGroup?>(null) }
    var deleteGroup by remember { mutableStateOf<AttachmentGroup?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    fun load(reset: Boolean) {
        if (loading) return
        loading = true
        scope.launch {
            try {
                groups = HaloApi.attachmentGroups(site.url, cookie)
                val p = if (reset) 1 else page + 1
                val (t, list) = HaloApi.attachmentsPage(
                    site.url, cookie, p, 30, filterGroup)
                total = t; page = p
                items = if (reset) list
                    else ((items ?: emptyList()) + list).distinctBy { it.name }
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            loading = false; refreshing = false
        }
    }
    LaunchedEffect(site.url, active, filterGroup) { if (active) load(true) }

    fun act(done: String, block: suspend () -> Unit) {
        scope.launch {
            try { block(); onNotice(done); load(true) }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        scope.launch {
            try {
                var fileName = "upload-${System.currentTimeMillis()}"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) fileName = c.getString(idx) ?: fileName
                }
                val mime = context.contentResolver.getType(uri)
                    ?: "application/octet-stream"
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() }
                    ?: throw ApiException("读不到这个文件，换一个试试")
                HaloApi.uploadImage(site.url, cookie, fileName, mime, bytes,
                    groupName = filterGroup?.ifBlank { null })
                onNotice("「$fileName」已上传到附件")
                load(true)
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            uploading = false
        }
    }

    // Upload button is hoisted to the App overlay (glass must stay
    // outside the recorded backdrop, see MainActivity); it bumps
    // uploadTick to launch this picker.
    LaunchedEffect(uploadTick) {
        if (uploadTick > 0 && !uploading) picker.launch("*/*")
    }

    val shown = (items ?: emptyList()).filter {
        (query.isBlank() || it.displayName.contains(query, ignoreCase = true)) &&
        when (filterGroup) {
            null -> true
            "" -> it.groupName.isBlank()
            else -> it.groupName == filterGroup
        }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        LargeTitle("附件")
        AppleSearchField(query, { query = it }, "搜索附件名称",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        // Folder chips: 全部 / 未分组 / folders / 新建. Long-press a
        // folder chip to rename or delete it.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val chips = listOf<Pair<String?, String>>(
                null to "全部", "" to "未分组") +
                groups.map { it.name to it.displayName }
            chips.forEach { (value, label) ->
                val selected = filterGroup == value
                Box(Modifier.heightIn(min = 44.dp).clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surface)
                    .combinedClickable(onClick = { filterGroup = value },
                        onLongClick = {
                            groups.firstOrNull { it.name == value }
                                ?.let { groupMenu = it }
                        })
                    .padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text(label, fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold
                                     else FontWeight.Normal,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1)
                }
            }
            Box(Modifier.heightIn(min = 44.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .clickable(role = Role.Button) { newGroup = true }
                .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Add, null, Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Text("新建文件夹", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (groups.isNotEmpty()) Text("长按文件夹可以改名或删除",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp))
        if (uploading) Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("正在上传附件…", fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error,
            fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        PullToRefreshBox(isRefreshing = refreshing,
            onRefresh = { refreshing = true; load(true) },
            modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 120.dp)) {
                when {
                    items == null -> item {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                            repeat(3) {
                                Box(Modifier.fillMaxWidth().height(80.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.surface
                                        .copy(alpha = 0.55f)))
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    shown.isEmpty() -> item {
                        EmptyState(Icons.Outlined.FolderOpen,
                            if (query.isNotBlank()) "没找到「$query」"
                            else "这里还没有附件",
                            "点右下角按钮上传图片或文件；编辑器里插入的图片也会出现在这里。")
                    }
                    else -> {
                        items(shown.filter { it.name.isNotBlank() }.distinctBy { it.name }, key = { it.name }) { item ->
                            AttachmentRow(item,
                                groupLabel = groups.firstOrNull {
                                    it.name == item.groupName }?.displayName,
                                onCopyLink = {
                                    clipboard.setText(AnnotatedString(item.permalink))
                                    onNotice("链接已复制")
                                },
                                onRename = { renameTarget = item },
                                onMove = { moveTarget = item },
                                onDelete = { deleteTarget = item })
                        }
                        if ((items?.size ?: 0) < total && query.isBlank()) item {
                            Box(Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center) {
                                if (loading) CircularProgressIndicator(Modifier.size(24.dp))
                                else TextButton(onClick = { load(false) }) {
                                    Text("加载更多（${items!!.size} / $total）")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
    LoadMoreTrigger(listState,
        enabled = !loading && query.isBlank() && (items?.size ?: 0) < total) {
        load(false)
    }

    renameTarget?.let { item ->
        TextInputDialog("附件改名", "名称", item.displayName,
            glassLevel = glassLevel, onDismiss = { renameTarget = null }) { name ->
            renameTarget = null
            act("附件已改名") {
                HaloApi.renameAttachment(site.url, cookie, item.name, name)
            }
        }
    }
    deleteTarget?.let { item ->
        ConfirmDialog("删除这个附件？",
            "「${item.displayName.ifBlank { item.name }}」将从博客删除，文章里引用它的图片会失效，不能撤销。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteTarget = null }) {
            deleteTarget = null
            act("附件已删除") {
                HaloApi.deleteAttachment(site.url, cookie, item.name)
            }
        }
    }
    moveTarget?.let { item ->
        PickerSheet("移动到文件夹", glassLevel,
            options = listOf("" to "未分组") + groups.map { it.name to it.displayName },
            selected = item.groupName,
            onDismiss = { moveTarget = null }) { value ->
            moveTarget = null
            act("附件已移动") {
                HaloApi.moveAttachment(site.url, cookie, item.name, value)
            }
        }
    }
    if (newGroup) {
        TextInputDialog("新建文件夹", "文件夹名称", "", confirmLabel = "创建",
            glassLevel = glassLevel, onDismiss = { newGroup = false }) { name ->
            newGroup = false
            act("文件夹「$name」已创建") {
                val g = HaloApi.createAttachmentGroup(site.url, cookie, name)
                filterGroup = g.name
            }
        }
    }
    groupMenu?.let { group ->
        PickerSheet("文件夹「${group.displayName}」", glassLevel,
            options = listOf("rename" to "改名", "delete" to "删除文件夹"),
            selected = null, onDismiss = { groupMenu = null }) { value ->
            groupMenu = null
            if (value == "rename") renameGroup = group else deleteGroup = group
        }
    }
    renameGroup?.let { group ->
        TextInputDialog("文件夹改名", "名称", group.displayName,
            glassLevel = glassLevel, onDismiss = { renameGroup = null }) { name ->
            renameGroup = null
            act("文件夹已改名") {
                HaloApi.renameAttachmentGroup(site.url, cookie, group.name, name)
            }
        }
    }
    deleteGroup?.let { group ->
        ConfirmDialog("删除文件夹「${group.displayName}」？",
            "只删文件夹本身，里面的附件不会被删除，会回到未分组。",
            "删除文件夹", glassLevel = glassLevel,
            onDismiss = { deleteGroup = null }) {
            deleteGroup = null
            if (filterGroup == group.name) filterGroup = null
            act("文件夹已删除") {
                HaloApi.deleteAttachmentGroup(site.url, cookie, group.name)
            }
        }
    }
}

@Composable
fun AttachmentRow(item: AttachmentItem, groupLabel: String?,
                  onCopyLink: () -> Unit, onRename: () -> Unit,
                  onMove: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface)
        .clickable { onCopyLink() }
        .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (item.mediaType.startsWith("image") && item.permalink.isNotBlank()) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)) {
                PreviewImage(item.permalink, Modifier.fillMaxSize())
            }
        } else {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.InsertDriveFile, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.displayName.ifBlank { item.name }, fontSize = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(listOfNotNull(groupLabel,
                if (item.size > 0) when {
                    item.size >= 1024 * 1024 ->
                        "%.1f MB".format(item.size / 1048576.0)
                    else -> "%.1f KB".format(item.size / 1024.0)
                } else null,
                "点按复制链接").joinToString(" · "),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.MoreHoriz, "附件操作", Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("复制链接") },
                    leadingIcon = { Icon(Icons.Outlined.Link, null) },
                    onClick = { menu = false; onCopyLink() })
                DropdownMenuItem(text = { Text("改名") },
                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                    onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("移动到文件夹") },
                    leadingIcon = { Icon(Icons.Outlined.DriveFileMove, null) },
                    onClick = { menu = false; onMove() })
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(Icons.Outlined.DeleteOutline, null,
                            tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = { menu = false; onDelete() })
            }
        }
    }
}

/** Glass bottom-sheet picker: one task, obvious way out (sheets.md). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerSheet(title: String, glassLevel: Int,
                options: List<Pair<String, String>>, selected: String?,
                onDismiss: () -> Unit, onPick: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss,
        containerColor = glassSheetColor(glassLevel)) {
        GlassWindowBlur(glassLevel)
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface)) {
                options.forEachIndexed { i, (value, label) ->
                    if (i > 0) HorizontalDivider(
                        Modifier.padding(start = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                            .copy(alpha = 0.5f))
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .clickable { onPick(value) }
                        .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        if (value == selected)
                            Icon(Icons.Filled.Check, "当前",
                                tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

// ================= Categories & tags =================

/** 分类标签管理 (overlay from 更多）: category tree with hierarchy
 *  (create / rename / set parent / delete), tags (create / rename /
 *  delete). Editor article settings load the same lists, so changes
 *  show up there immediately. */
@Composable
fun TaxonomyScreen(site: Site, cookie: String, glassLevel: Int,
                   onBack: () -> Unit,
                   onAuthExpired: (String?) -> Unit = {},
                   onNotice: (String) -> Unit = {}) {
    var segment by remember { mutableIntStateOf(0) } // 0分类 1标签
    var categories by remember(site.url) { mutableStateOf<List<CategoryNode>?>(null) }
    var tags by remember(site.url) { mutableStateOf<List<Taxon>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var newItem by remember { mutableStateOf(false) }
    var renameCat by remember { mutableStateOf<CategoryNode?>(null) }
    var deleteCat by remember { mutableStateOf<CategoryNode?>(null) }
    var parentCat by remember { mutableStateOf<CategoryNode?>(null) }
    var renameTag by remember { mutableStateOf<Taxon?>(null) }
    var deleteTag by remember { mutableStateOf<Taxon?>(null) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()

    fun load() {
        scope.launch {
            try {
                categories = HaloApi.categoryTree(site.url, cookie)
                tags = HaloApi.tags(site.url, cookie)
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    LaunchedEffect(site.url) { load() }
    fun act(done: String, block: suspend () -> Unit) {
        scope.launch {
            try { block(); onNotice(done); load() }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    PredictiveBackHandler { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onBack()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            AppleSegmented(listOf("分类", "标签"), segment, { segment = it },
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (error != null) Text(error!!,
                color = MaterialTheme.colorScheme.error, fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp)) {
                if (segment == 0) {
                    when {
                        categories == null -> item { SkeletonCards() }
                        categories!!.isEmpty() -> item {
                            EmptyState(Icons.Outlined.FolderOpen, "还没有分类",
                                "点右上角 + 新建第一个分类，写文章时就能选它。")
                        }
                        else -> items(categories!!.filter { it.name.isNotBlank() }.distinctBy { it.name }, key = { it.name }) { cat ->
                            TaxonRow(
                                title = cat.displayName,
                                subtitle = if (cat.depth == 0) "顶级分类"
                                    else "子分类 · ${cat.slug}",
                                indent = cat.depth,
                                icon = Icons.Outlined.FolderOpen,
                                onRename = { renameCat = cat },
                                onParent = { parentCat = cat },
                                onDelete = { deleteCat = cat })
                        }
                    }
                } else {
                    when {
                        tags == null -> item { SkeletonCards() }
                        tags!!.isEmpty() -> item {
                            EmptyState(Icons.Outlined.LocalOffer, "还没有标签",
                                "点右上角 + 新建第一个标签，写文章时就能选它。")
                        }
                        else -> items(tags!!.filter { it.name.isNotBlank() }.distinctBy { it.name }, key = { it.name }) { tag ->
                            TaxonRow(title = tag.displayName, subtitle = "标签",
                                indent = 0, icon = Icons.Outlined.LocalOffer,
                                onRename = { renameTag = tag },
                                onParent = null,
                                onDelete = { deleteTag = tag })
                        }
                    }
                }
            }
        }
        OverlayTopBar("分类标签", glassLevel, backdrop, onBack) {
            GlassActionButton(glassLevel, backdrop, Icons.Filled.Add,
                if (segment == 0) "新建分类" else "新建标签") { newItem = true }
        }
    }

    if (newItem) {
        TextInputDialog(if (segment == 0) "新建分类" else "新建标签",
            "名称", "", confirmLabel = "创建", glassLevel = glassLevel,
            onDismiss = { newItem = false }) { name ->
            newItem = false
            if (segment == 0) act("分类「$name」已创建") {
                HaloApi.createCategory(site.url, cookie, name)
            } else act("标签「$name」已创建") {
                HaloApi.createTag(site.url, cookie, name)
            }
        }
    }
    renameCat?.let { cat ->
        TextInputDialog("分类改名", "名称", cat.displayName,
            glassLevel = glassLevel, onDismiss = { renameCat = null }) { name ->
            renameCat = null
            act("分类已改名") { HaloApi.renameCategory(site.url, cookie, cat.name, name) }
        }
    }
    deleteCat?.let { cat ->
        ConfirmDialog("删除分类「${cat.displayName}」？",
            "分类本身会被删除，文章不会被删；子分类会变成顶级分类。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteCat = null }) {
            deleteCat = null
            act("分类已删除") { HaloApi.deleteCategory(site.url, cookie, cat.name) }
        }
    }
    parentCat?.let { cat ->
        // Parent candidates: every category except itself and its
        // descendants (would create a cycle).
        val descendants = mutableSetOf<String>()
        var changed = true
        val all = categories ?: emptyList()
        while (changed) {
            changed = false
            all.forEach {
                if ((it.parentName == cat.name || it.parentName in descendants) &&
                    descendants.add(it.name)) changed = true
            }
        }
        PickerSheet("「${cat.displayName}」的上级分类", glassLevel,
            options = listOf("" to "顶级（没有上级）") + all
                .filter { it.name != cat.name && it.name !in descendants }
                .map { it.name to ("　".repeat(it.depth.coerceIn(0, 10)) + it.displayName) },
            selected = cat.parentName ?: "",
            onDismiss = { parentCat = null }) { value ->
            parentCat = null
            act(if (value.isBlank()) "已设为顶级分类" else "上级分类已更新") {
                HaloApi.setCategoryParent(site.url, cookie, cat.name,
                    value.ifBlank { null })
            }
        }
    }
    renameTag?.let { tag ->
        TextInputDialog("标签改名", "名称", tag.displayName,
            glassLevel = glassLevel, onDismiss = { renameTag = null }) { name ->
            renameTag = null
            act("标签已改名") { HaloApi.renameTag(site.url, cookie, tag.name, name) }
        }
    }
    deleteTag?.let { tag ->
        ConfirmDialog("删除标签「${tag.displayName}」？",
            "标签本身会被删除，文章不会被删。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteTag = null }) {
            deleteTag = null
            act("标签已删除") { HaloApi.deleteTag(site.url, cookie, tag.name) }
        }
    }
}

@Composable
fun SkeletonCards() {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
        repeat(3) {
            Box(Modifier.fillMaxWidth().height(72.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)))
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
fun TaxonRow(title: String, subtitle: String, indent: Int,
             icon: ImageVector, onRename: () -> Unit,
             onParent: (() -> Unit)?, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.padding(start = (20 + indent.coerceIn(0, 10) * 24).dp, end = 20.dp,
        top = 6.dp, bottom = 6.dp).fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface)
        .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.MoreHoriz, "操作", Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("改名") },
                    leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                    onClick = { menu = false; onRename() })
                if (onParent != null) DropdownMenuItem(
                    text = { Text("设置上级分类") },
                    leadingIcon = { Icon(Icons.Outlined.AccountTree, null) },
                    onClick = { menu = false; onParent() })
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(Icons.Outlined.DeleteOutline, null,
                            tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = { menu = false; onDelete() })
            }
        }
    }
}

// ================= Single pages =================

/** 页面管理 (overlay from 更多）: list, search, publish/unpublish,
 *  delete; tap opens the page editor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesScreen(site: Site, cookie: String, glassLevel: Int, refreshKey: Int,
                onBack: () -> Unit,
                onOpenPage: (PageItem) -> Unit, onNewPage: () -> Unit,
                onAuthExpired: (String?) -> Unit = {},
                onNotice: (String) -> Unit = {}) {
    var items by remember(site.url) { mutableStateOf<List<PageItem>?>(null) }
    var total by remember(site.url) { mutableIntStateOf(0) }
    var page by remember(site.url) { mutableIntStateOf(1) }
    var query by remember(site.url) { mutableStateOf("") }
    var loading by remember(site.url) { mutableStateOf(false) }
    var refreshing by remember(site.url) { mutableStateOf(false) }
    var error by remember(site.url) { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<PageItem?>(null) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()
    val listState = rememberLazyListState()

    fun load(reset: Boolean) {
        if (loading) return
        loading = true
        scope.launch {
            try {
                val p = if (reset) 1 else page + 1
                val (t, list) = HaloApi.singlePages(
                    site.url, cookie, p, 30, query.trim())
                total = t; page = p
                items = if (reset) list
                    else ((items ?: emptyList()) + list).distinctBy { it.name }
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            loading = false; refreshing = false
        }
    }
    LaunchedEffect(site.url, refreshKey) { load(true) }
    LaunchedEffect(query) {
        if (query.isNotEmpty() || items != null) { delay(400); load(true) }
    }
    fun act(done: String, block: suspend () -> Unit) {
        scope.launch {
            try { block(); onNotice(done); load(true) }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    PredictiveBackHandler { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onBack()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            AppleSearchField(query, { query = it }, "搜索页面",
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            if (error != null) Text(error!!,
                color = MaterialTheme.colorScheme.error, fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            PullToRefreshBox(isRefreshing = refreshing,
                onRefresh = { refreshing = true; load(true) },
                modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp)) {
                    when {
                        items == null -> item { SkeletonCards() }
                        items!!.isEmpty() -> item {
                            EmptyState(Icons.Outlined.Description,
                                if (query.isNotBlank()) "没找到「$query」"
                                else "还没有页面",
                                "页面是关于、友链这类独立页，点右上角 + 新建。")
                        }
                        else -> {
                            items(items!!.filter { it.name.isNotBlank() }.distinctBy { it.name }, key = { it.name }) { item ->
                                PageRow(item,
                                    onClick = { onOpenPage(item) },
                                    onTogglePublish = {
                                        if (item.phase == "PUBLISHED")
                                            act("页面已取消发布，回到草稿") {
                                                HaloApi.unpublishSinglePage(
                                                    site.url, cookie, item.name)
                                            }
                                        else act("页面已发布") {
                                            HaloApi.publishSinglePage(
                                                site.url, cookie, item.name)
                                        }
                                    },
                                    onDelete = { deleteTarget = item })
                            }
                            if ((items?.size ?: 0) < total) item {
                                Box(Modifier.fillMaxWidth().padding(16.dp),
                                    contentAlignment = Alignment.Center) {
                                    if (loading)
                                        CircularProgressIndicator(Modifier.size(24.dp))
                                    else TextButton(onClick = { load(false) }) {
                                        Text("加载更多（${items!!.size} / $total）")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        OverlayTopBar("页面", glassLevel, backdrop, onBack) {
            GlassActionButton(glassLevel, backdrop, Icons.Filled.Add, "新建页面") {
                onNewPage()
            }
        }
    }
    LoadMoreTrigger(listState,
        enabled = !loading && (items?.size ?: 0) < total) { load(false) }
    deleteTarget?.let { item ->
        ConfirmDialog("删除页面「${item.title}」？",
            "页面将移入回收站，博客上不再显示。",
            "删除", glassLevel = glassLevel,
            onDismiss = { deleteTarget = null }) {
            deleteTarget = null
            act("页面已删除") {
                HaloApi.deleteSinglePage(site.url, cookie, item.name)
            }
        }
    }
}

@Composable
fun PageRow(item: PageItem, onClick: () -> Unit,
            onTogglePublish: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface)
        .clickable { onClick() }
        .padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text("/${item.slug}" +
                    if (item.publishTime.isNotBlank()) " · ${item.publishTime}" else "",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val published = item.phase == "PUBLISHED"
            when {
                published && item.hasUnpublishedChanges ->
                    StatusBadge("已发布 · 有修改未发布", Color(0xFFFF9500))
                published -> StatusBadge("已发布", Color(0xFF34C759))
                else -> StatusBadge("草稿", Color(0xFFFF9500))
            }
            Box {
                IconButton(onClick = { menu = true },
                    modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.MoreHoriz, "页面操作", Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("编辑") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        onClick = { menu = false; onClick() })
                    DropdownMenuItem(
                        text = { Text(if (published) "取消发布" else "发布") },
                        leadingIcon = {
                            Icon(if (published) Icons.Outlined.Unpublished
                                 else Icons.Outlined.Publish, null)
                        },
                        onClick = { menu = false; onTogglePublish() })
                    DropdownMenuItem(
                        text = { Text("删除",
                            color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Outlined.DeleteOutline, null,
                                tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = { menu = false; onDelete() })
                }
            }
        }
        if (item.excerpt.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(item.excerpt, fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 12.dp))
        }
    }
}

/** Page editor: reuses the article editor's dual-mode core
 *  （富文本/Markdown segmented, glass format toolbar, native+web
 *  preview, image upload to attachments) with page settings
 *  (slug/cover/visibility/comments/pinned). Publishing goes through
 *  PublishCenter so progress shows in the floating pill. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PageEditorScreen(store: Store, site: Site, cookie: String,
                     detail: PageDetail?, glassLevel: Int = 1,
                     onClose: () -> Unit, onDone: (String) -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val accent = MaterialTheme.colorScheme.primary
    var title by remember { mutableStateOf(detail?.title ?: "") }
    var slug by remember { mutableStateOf(detail?.slug ?: "") }
    var settings by remember {
        mutableStateOf(detail?.settings ?: PostSettings()) }
    var mode by remember {
        mutableStateOf(
            if (detail?.rawType?.contains("markdown", true) == true)
                EditorMode.Markdown else EditorMode.Rich) }
    val initialMarkdown = remember {
        when {
            detail == null -> ""
            detail.rawType.contains("markdown", true) -> detail.raw
            else -> RichTextState().setHtml(
                detail.content.ifBlank { detail.raw }).toMarkdown()
        }
    }
    var mdValue by remember { mutableStateOf(TextFieldValue(initialMarkdown)) }
    val richState = rememberRichTextState()
    var richReady by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(if (detail == null) "新页面 · 还没保存" else "") }
    var error by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var savedName by remember { mutableStateOf(detail?.name) }
    var currentDetail by remember { mutableStateOf(detail) }

    LaunchedEffect(Unit) {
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
                fontWeight = FontWeight.SemiBold))
        richState.config.linkColor = accent
        richState.config.codeSpanBackgroundColor =
            if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
        richState.config.codeSpanStrokeColor = Color.Transparent
        richState.config.codeSpanStrokeWidth = 0.sp
        richState.config.codeSpanCornerRadius = 4.sp
        richState.config.codeBlockBackgroundColor =
            if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
        if (initialMarkdown.isNotBlank())
            loadMarkdownIntoRich(richState, initialMarkdown)
        richReady = true
    }

    fun currentContent(): Triple<String, String, String> =
        if (mode == EditorMode.Markdown) {
            val md = mdValue.text
            Triple(md, sanitizeImgHtmlForServer(
                RichTextState().setMarkdown(md).toHtml()), "markdown")
        } else {
            val html = sanitizeImgHtmlForServer(richState.toHtml())
            Triple(html, html, "html")
        }

    fun switchMode(target: EditorMode) {
        if (target == mode) return
        if (target == EditorMode.Markdown) {
            mdValue = TextFieldValue(richState.toMarkdown())
        } else {
            loadMarkdownIntoRich(richState, mdValue.text)
        }
        mode = target
    }

    suspend fun saveDraft(): String {
        val (raw, content, rawType) = currentContent()
        val finalSlug = slug.trim().lowercase()
            .replace(Regex("[^a-z0-9\\-_]"), "-").trim('-')
            .ifBlank { "page-" + System.currentTimeMillis() / 1000 }
        slug = finalSlug
        val name = HaloApi.saveSinglePage(site.url, cookie, currentDetail,
            title.trim().ifBlank { "无标题页面" }, finalSlug,
            raw, content, rawType, settings)
        savedName = name
        // Refresh detail so a second save updates instead of recreating.
        currentDetail = try {
            HaloApi.singlePageDetail(site.url, cookie,
                PageItem(name, title, finalSlug, "DRAFT", "", ""))
        } catch (e: Exception) { currentDetail }
        return name
    }

    fun saveOnly() {
        if (title.isBlank()) { error = "先给页面起个标题"; return }
        error = null; status = "正在保存草稿…"
        PublishCenter.launch(site.url) {
            try {
                saveDraft()
                status = "已保存到博客草稿"
            } catch (e: AuthExpiredException) { throw e }
            catch (e: Exception) {
                error = HaloApi.friendlyError(e); status = "保存失败，内容还在"
            }
        }
    }

    fun publish() {
        if (title.isBlank()) { error = "先给页面起个标题"; return }
        error = null
        val pageTitle = title.trim()
        PublishCenter.start(site.url + "|page|" + (savedName ?: pageTitle),
            "正在发布页面「$pageTitle」…", site.url) {
            val name = saveDraft()
            HaloApi.publishSinglePage(site.url, cookie, name)
            "页面「$pageTitle」已发布"
        }
        onDone("页面正在后台发布")
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = "正在上传图片…"
        scope.launch {
            try {
                var fileName = "image-${System.currentTimeMillis()}.jpg"
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) fileName = c.getString(idx) ?: fileName
                }
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val bytes = context.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() }
                    ?: throw ApiException("读不到这张图片，换一张试试")
                val url = HaloApi.uploadImage(site.url, cookie, fileName, mime, bytes)
                if (mode == EditorMode.Markdown) {
                    mdValue = insertAtCursor(mdValue, "\n![]($url)\n")
                } else {
                    richState.insertHtmlAfterSelection(
                        "<p><img src=\"$url\" width=\"320\" height=\"240\" /></p>")
                }
                status = "图片已上传并插入（附件里也能看到）"
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) {
                PublishCenter.onAuthExpired?.invoke(e.siteUrl ?: site.url)
            } catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }

    PredictiveBackHandler { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onClose()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)
            .imePadding()) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            Row(Modifier.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AppleSegmented(listOf("富文本", "Markdown"),
                    if (mode == EditorMode.Rich) 0 else 1,
                    { switchMode(if (it == 0) EditorMode.Rich
                                 else EditorMode.Markdown) },
                    Modifier.weight(1f))
            }
            if (status.isNotBlank() || error != null) {
                Text(error ?: status, fontSize = 12.sp,
                    color = if (error != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)) {
                BasicTextField(title, { title = it.replace("\n", "") },
                    textStyle = TextStyle(fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        lineHeight = 34.sp),
                    cursorBrush = SolidColor(accent),
                    decorationBox = { inner ->
                        Box {
                            if (title.isEmpty()) Text("页面标题", fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.6f))
                            inner()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant
                    .copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))
                if (mode == EditorMode.Rich) {
                    if (richReady) BasicRichTextEditor(state = richState,
                        textStyle = TextStyle(fontSize = 17.sp, lineHeight = 28.sp,
                            color = MaterialTheme.colorScheme.onBackground),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp))
                } else {
                    BasicTextField(mdValue, { mdValue = it },
                        textStyle = TextStyle(fontSize = 16.sp, lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onBackground),
                        cursorBrush = SolidColor(accent),
                        decorationBox = { inner ->
                            Box {
                                if (mdValue.text.isEmpty())
                                    Text("用 Markdown 写页面内容…", fontSize = 16.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant.copy(alpha = 0.6f))
                                inner()
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp))
                }
                Spacer(Modifier.height(40.dp))
            }
            Spacer(Modifier.height(76.dp))
        }
        // Floating glass format toolbar: functional layer OUTSIDE the
        // recorded backdrop column above — drawBackdrop inside
        // layerBackdrop content samples itself and crashes.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            EditorToolbar(mode, richState,
                onMarkdownWrap = { b, a -> mdValue = wrapSelection(mdValue, b, a) },
                onMarkdownLinePrefix = { p -> mdValue = prefixLine(mdValue, p) },
                onImage = { imagePicker.launch("image/*") },
                onLink = {
                    if (mode == EditorMode.Markdown)
                        mdValue = wrapSelection(mdValue, "[", "](https://)")
                    else richState.insertHtmlAfterSelection(
                        "<a href=\"https://\">链接</a>")
                },
                glassLevel = glassLevel, backdrop = backdrop)
        }
        // Top bar: glass back | glass tools | prominent publish.
        Row(Modifier.fillMaxWidth().statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
                .clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
                .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showPreview = true },
                    modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Visibility, "预览页面", Modifier.size(22.dp))
                }
                IconButton(onClick = { showSettings = true },
                    modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Tune, "页面设置", Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Button(onClick = { publish() }, shape = RoundedCornerShape(22.dp),
                modifier = Modifier.height(44.dp)) {
                Text("发布", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false },
            containerColor = glassSheetColor(glassLevel)) {
            GlassWindowBlur(glassLevel)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState())) {
                Text("页面设置", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(slug, { slug = it }, singleLine = true,
                    label = { Text("链接名（slug）") },
                    supportingText = { Text("页面地址 /你的链接名，留空自动生成") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(settings.cover,
                    { settings = settings.copy(cover = it) }, singleLine = true,
                    label = { Text("封面图地址") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text("可见性", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                AppleSegmented(listOf("公开", "登录可见", "仅自己"),
                    listOf("PUBLIC", "INTERNAL", "PRIVATE")
                        .indexOf(settings.visible).coerceAtLeast(0),
                    { settings = settings.copy(
                        visible = listOf("PUBLIC", "INTERNAL", "PRIVATE")[it]) })
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("允许评论", fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(settings.allowComment,
                        { settings = settings.copy(allowComment = it) })
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("置顶", fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Switch(settings.pinned,
                        { settings = settings.copy(pinned = it) })
                }
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { showSettings = false; saveOnly() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("保存为草稿", fontSize = 16.sp)
                }
            }
        }
    }
    if (showPreview) {
        val (_, content, _) = currentContent()
        ArticlePreview(
            title = title.ifBlank { "无标题页面" },
            meta = if (detail?.phase == "PUBLISHED") "已发布" else "草稿",
            cover = settings.cover,
            bodyHtml = content,
            baseUrl = site.url,
            onClose = { showPreview = false },
            webPreviewUrl = savedName?.let {
                site.url.trimEnd('/') + "/preview/singlepages/" + it } ?: "",
            webCookie = HaloApi.currentCookie(site.url, cookie),
            initialMode = store.previewMode,
            onModeChange = { store.previewMode = it },
            glassLevel = glassLevel)
    }
}
