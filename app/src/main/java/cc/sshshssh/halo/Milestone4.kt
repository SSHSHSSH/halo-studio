package cc.sshshssh.halo

import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Milestone 4 (v0.4.0): theme settings / plugin management / system
// settings / user profile, completing the 更多 tab.
// Apple-design review notes (settings.md / lists-and-tables.md /
// toggles.md / alerts.md / liquid-glass.md): grouped opaque cards in
// the content layer, glass only on floating functional controls
// (overlay top bar, save pill) OUTSIDE the layerBackdrop recording
// layer and following 无/标准/极致 — a glass control inside the
// recording layer samples itself and crashes (v0.3.0 vc26 lesson).
// 44dp targets, status is text + color, destructive / site-wide
// actions (switch theme, disable plugin, reset config, change
// email/password) confirm first with the consequence named, errors
// are plain Chinese, empty states say what to do next.

/** Resolve a possibly-relative Halo asset URL against the site. */
fun m4Url(base: String, raw: String): String = when {
    raw.isBlank() -> ""
    raw.startsWith("http://") || raw.startsWith("https://") -> raw
    raw.startsWith("/") -> base.trimEnd('/') + raw
    else -> base.trimEnd('/') + "/" + raw
}

@Composable
fun M4Thumb(url: String, size: Int = 48, circle: Boolean = false,
            fallback: ImageVector = Icons.Outlined.Image) {
    var bmp by remember(url) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            try {
                val c = java.net.URL(url).openConnection()
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) HaloStudio")
                c.connectTimeout = 8000; c.readTimeout = 12000
                val bytes = c.getInputStream().readBytes()
                val bounds = android.graphics.BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 512) sample *= 2
                val opts = android.graphics.BitmapFactory.Options()
                    .apply { inSampleSize = sample }
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    ?.asImageBitmap()
            } catch (e: Exception) { null }
        }
    }
    val shape = if (circle) CircleShape else RoundedCornerShape(12.dp)
    Box(Modifier.size(size.dp).clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center) {
        val image = bmp
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(fallback, null, Modifier.size((size / 2).dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun M4ErrorBar(error: String?, onRetry: (() -> Unit)? = null) {
    if (error == null) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
        .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.ErrorOutline, null, Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text(error, fontSize = 14.sp, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f))
        if (onRetry != null) TextButton(onClick = onRetry) { Text("重试") }
    }
}

// ================= Generic Setting form (FormKit schema) =================
// Halo theme/plugin/system settings all share one shape: a Setting
// definition (spec.forms[] = group + label + FormKit formSchema) and
// JSON values {group: {field: value}}. One renderer covers all three,
// like the console's FormKit; unknown/complex fields fall back to a
// JSON text editor so nothing is uneditable.

data class SettingField(
    val path: List<String>,          // nested path inside the group
    val type: String,                // $formkit type
    val label: String,
    val help: String = "",
    val options: List<Pair<String, Any>> = emptyList(),
    val defaultValue: Any? = null,
    val required: Boolean = false,
    val multiple: Boolean = false
) {
    val key: String get() = path.joinToString(".")
    val isSection: Boolean get() = type == "__section"
}

data class SettingGroupDef(
    val group: String, val label: String, val fields: List<SettingGroupDefField>
)
typealias SettingGroupDefField = SettingField


/** Chinese display label: schema label wins when it has Chinese;
 *  English camelCase keys (rightMenuEnable…) get a known mapping or
 *  a readable fallback instead of showing the raw key. */
private fun chineseSettingLabel(name: String, label: String): String {
    if (label.any { it in '\u4e00'..'\u9fff' }) return label
    val known = mapOf(
        "rightMenuEnable" to "启用右键菜单",
        "rightsideEnable" to "启用右下角悬浮按钮",
        "readingMode" to "阅读模式", "musicEnable" to "启用音乐",
        "siteName" to "站点名称", "siteUrl" to "站点地址",
        "logo" to "站点 Logo", "favicon" to "站点图标",
        "title" to "标题", "description" to "描述",
        "keywords" to "关键词", "author" to "作者",
        "enable" to "启用", "enabled" to "启用",
        "show" to "显示", "visible" to "可见",
        "darkMode" to "深色模式", "lightMode" to "浅色模式",
        "commentEnable" to "允许评论", "searchEnable" to "启用搜索",
        "tocEnable" to "显示目录", "shareEnable" to "启用分享",
        "likeEnable" to "启用点赞", "rewardEnable" to "启用打赏",
        "copyright" to "版权信息", "icp" to "ICP 备案",
        "customCss" to "自定义 CSS", "customJs" to "自定义 JS",
        "headHtml" to "头部 HTML", "footerHtml" to "页脚 HTML"
    )
    known[name]?.let { return it }
    if (label.isNotBlank() && label != name) return label
    val words = name.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .replace('_', ' ').trim()
    return when {
        words.endsWith(" Enable", true) ->
            "启用" + words.dropLast(7).trim().ifBlank { "此功能" }
        words.endsWith(" Enabled", true) ->
            "启用" + words.dropLast(8).trim().ifBlank { "此功能" }
        else -> words.replaceFirstChar { it.uppercase() }
    }
}

fun parseSettingGroups(setting: JSONObject): List<SettingGroupDef> {
    val forms = setting.optJSONObject("spec")?.optJSONArray("forms")
        ?: return emptyList()
    val out = mutableListOf<SettingGroupDef>()
    for (i in 0 until forms.length()) {
        val form = forms.optJSONObject(i) ?: continue
        val group = form.optString("group")
        if (group.isBlank()) continue
        val fields = mutableListOf<SettingField>()
        form.optJSONArray("formSchema")?.let {
            parseSchemaNodes(it, emptyList(), fields)
        }
        out += SettingGroupDef(group,
            form.optString("label").ifBlank { group }, fields)
    }
    return out
}

private fun parseSchemaNodes(nodes: JSONArray, prefix: List<String>,
                             out: MutableList<SettingField>) {
    for (i in 0 until nodes.length()) {
        val node = nodes.optJSONObject(i) ?: continue
        val type = node.optString("\$formkit")
        val name = node.optString("name")
        val label = node.optString("label")
        val children = node.optJSONArray("children")
        when {
            // Named group container: values nest under its name.
            type == "group" && name.isNotBlank() && children != null -> {
                if (label.isNotBlank()) out += SettingField(
                    prefix + name, "__section", label)
                parseSchemaNodes(children, prefix + name, out)
            }
            // Unnamed container / layout node: flatten children.
            children != null && (type.isBlank() || type in setOf(
                "group", "list", "form", "div", "section")) -> {
                if (label.isNotBlank() && type == "group") out += SettingField(
                    prefix, "__section", label)
                parseSchemaNodes(children, prefix, out)
            }
            name.isNotBlank() -> {
                val options = mutableListOf<Pair<String, Any>>()
                node.optJSONArray("options")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val item = arr.opt(j)
                        when (item) {
                            is JSONObject -> {
                                val v = item.opt("value")
                                if (v != null && v != JSONObject.NULL) options +=
                                    item.optString("label").ifBlank { v.toString() } to v
                            }
                            is String -> options += item to item
                            is Number, is Boolean -> options += item.toString() to item
                        }
                    }
                }
                val validation = node.optString("validation")
                out += SettingField(
                    path = prefix + name,
                    type = type.ifBlank { "text" },
                    label = chineseSettingLabel(name, label),
                    help = node.optString("help"),
                    options = options,
                    defaultValue = node.opt("value")?.takeIf { it != JSONObject.NULL },
                    required = validation.split("|").any {
                        it.trim().startsWith("required") },
                    multiple = node.optBoolean("multiple") ||
                        (type == "checkbox" && options.isNotEmpty())
                )
            }
            // Pure text/heading nodes ($el) carry no value: skip.
            else -> children?.let { parseSchemaNodes(it, prefix, out) }
        }
    }
}

private fun jsonGetPath(root: JSONObject, path: List<String>): Any? {
    var cur: Any? = root
    for (p in path) {
        cur = (cur as? JSONObject)?.opt(p) ?: return null
        if (cur == JSONObject.NULL) return null
    }
    return cur
}

private fun jsonSetPath(root: JSONObject, path: List<String>, value: Any?) {
    var cur = root
    for (p in path.dropLast(1)) {
        val next = cur.optJSONObject(p) ?: JSONObject().also { cur.put(p, it) }
        cur = next
    }
    if (value == null) cur.remove(path.last()) else cur.put(path.last(), value)
}

private fun deepCopyJson(o: JSONObject): JSONObject = JSONObject(o.toString())

/** Initial editable value for a field: stored value, else schema default. */
private fun initialFieldValue(field: SettingField, groupValues: JSONObject): Any? {
    val stored = jsonGetPath(groupValues, field.path) ?: field.defaultValue
    return when {
        field.type in setOf("switch", "checkbox") && field.options.isEmpty() ->
            stored as? Boolean ?: stored?.toString()?.toBooleanStrictOrNull() ?: false
        field.multiple && field.options.isEmpty() -> when (stored) {
            is JSONArray -> (0 until stored.length())
                .map { stored.opt(it)?.toString() ?: "" }
                .filter { it.isNotBlank() }.joinToString(", ")
            null -> ""
            else -> stored.toString()
        }
        field.multiple -> when (stored) {
            is JSONArray -> (0 until stored.length()).map { stored.opt(it) }
                .filter { it != null && it != JSONObject.NULL }
            null -> emptyList<Any>()
            else -> listOf(stored)
        }
        field.type in COMPLEX_TYPES -> when (stored) {
            null -> ""
            is JSONObject -> stored.toString(2)
            is JSONArray -> stored.toString(2)
            else -> stored.toString()
        }
        else -> stored?.toString() ?: ""
    }
}

private val COMPLEX_TYPES = setOf("array", "repeater", "object", "json",
    "code", "richText", "markdown")

/** Convert an edited value back to JSON for saving; throws with a
 *  plain-Chinese message naming the field when it cannot. */
private fun fieldValueToJson(field: SettingField, value: Any?): Any? {
    return when {
        field.type in setOf("switch", "checkbox") && field.options.isEmpty() ->
            value as? Boolean ?: false
        field.multiple -> JSONArray().apply {
            when (value) {
                is List<*> -> value.forEach { put(it) }
                is String -> value.split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }.forEach { put(it) }
            }
        }
        field.type == "number" -> {
            val s = (value as? String)?.trim().orEmpty()
            if (s.isEmpty()) null
            else s.toLongOrNull() ?: s.toDoubleOrNull()
                ?: throw ApiException("「${field.label}」要填数字，检查一下再保存")
        }
        field.type in COMPLEX_TYPES -> {
            val s = (value as? String)?.trim().orEmpty()
            if (s.isEmpty()) null else try {
                when {
                    s.startsWith("[") -> JSONArray(s)
                    s.startsWith("{") -> JSONObject(s)
                    field.type == "code" || field.type == "markdown" ||
                        field.type == "richText" -> s
                    else -> s
                }
            } catch (e: Exception) {
                throw ApiException("「${field.label}」的 JSON 格式不对，检查括号和引号再保存")
            }
        }
        field.options.isNotEmpty() -> {
            // Select/radio: keep the option's original JSON type.
            val s = value as? String ?: return null
            if (s.isEmpty()) null
            else field.options.firstOrNull { it.second.toString() == s }?.second ?: s
        }
        else -> (value as? String)?.takeIf { it.isNotEmpty() }
            ?: if (field.required) "" else null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingFieldRow(field: SettingField, value: Any?, baseUrl: String,
                    extraOptions: List<Pair<String, Any>> = emptyList(),
                    onUploadImage: (() -> Unit)? = null,
                    onChange: (Any?) -> Unit) {
    if (field.isSection) {
        Text(field.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        val options = field.options.ifEmpty { extraOptions }
        when {
            field.type in setOf("switch", "checkbox") && options.isEmpty() -> {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(field.label, fontSize = 17.sp)
                        if (field.help.isNotBlank()) Text(field.help, fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = value as? Boolean ?: false,
                        onCheckedChange = { onChange(it) })
                }
            }
            field.multiple && options.isNotEmpty() -> {
                Text(field.label, fontSize = 17.sp)
                if (field.help.isNotBlank()) Text(field.help, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                val selected = (value as? List<*>)?.map { it.toString() } ?: emptyList()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { (label, v) ->
                        val active = v.toString() in selected
                        Box(Modifier.clip(CircleShape)
                            .background(if (active) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .clickable {
                                val cur = (value as? List<*>)?.toList() ?: emptyList()
                                onChange(if (active)
                                    cur.filter { it.toString() != v.toString() }
                                    else cur + v)
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp)) {
                            Text(label, fontSize = 14.sp,
                                color = if (active) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
            options.isNotEmpty() && field.type in setOf(
                "select", "radio", "attachmentPolicySelect",
                "attachmentGroupSelect", "roleSelect", "singlePageSelect",
                "menuSelect", "categorySelect", "tagSelect") -> {
                Text(field.label, fontSize = 17.sp)
                if (field.help.isNotBlank()) Text(field.help, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                val current = value as? String ?: ""
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { (label, v) ->
                        val active = current == v.toString()
                        Box(Modifier.clip(CircleShape)
                            .background(if (active) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .clickable { onChange(v.toString()) }
                            .padding(horizontal = 14.dp, vertical = 9.dp)) {
                            Text(label, fontSize = 14.sp,
                                fontWeight = if (active) FontWeight.SemiBold
                                             else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                if (current.isNotBlank() &&
                    options.none { it.second.toString() == current }) {
                    Spacer(Modifier.height(6.dp))
                    Text("当前值：$current", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            else -> {
                val text = value as? String ?: ""
                val multiline = field.type in setOf("textarea", "code",
                    "markdown", "richText") || field.type in COMPLEX_TYPES
                if (field.type == "attachment") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (text.isNotBlank()) {
                            M4Thumb(m4Url(baseUrl, text), 44)
                            Spacer(Modifier.width(10.dp))
                            Text("当前图片", fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f))
                        } else Spacer(Modifier.weight(1f))
                        if (onUploadImage != null) OutlinedButton(
                            onClick = onUploadImage,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(44.dp)) {
                            Icon(Icons.Outlined.Upload, null,
                                Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("上传图片")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (field.type == "color" && text.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val parsed = try {
                            Color(android.graphics.Color.parseColor(
                                if (text.startsWith("#")) text else "#$text"))
                        } catch (e: Exception) { null }
                        if (parsed != null) Box(Modifier.size(28.dp)
                            .clip(CircleShape).background(parsed)
                            .border(0.5.dp,
                                MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(text, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                var showPassword by remember(field.key) { mutableStateOf(false) }
                OutlinedTextField(
                    value = text, onValueChange = { onChange(it) },
                    label = { Text(field.label +
                        if (field.required) "（必填）" else "") },
                    placeholder = {
                        Text(when (field.type) {
                            "attachment" -> "图片地址，如 /upload/logo.png"
                            "color" -> "#007AFF"
                            "number" -> "数字"
                            else -> ""
                        })
                    },
                    supportingText = if (field.help.isNotBlank())
                        ({ Text(field.help) }) else null,
                    singleLine = !multiline,
                    minLines = if (multiline) 3 else 1,
                    visualTransformation = if (field.type == "password" && !showPassword)
                        PasswordVisualTransformation() else VisualTransformation.None,
                    trailingIcon = if (field.type == "password") ({
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(if (showPassword) Icons.Outlined.VisibilityOff
                                 else Icons.Outlined.Visibility,
                                if (showPassword) "隐藏" else "显示")
                        }
                    }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = when (field.type) {
                        "number" -> KeyboardType.Number
                        "email" -> KeyboardType.Email
                        "url", "attachment" -> KeyboardType.Uri
                        "tel" -> KeyboardType.Phone
                        "password" -> KeyboardType.Password
                        else -> KeyboardType.Text
                    }),
                    textStyle = if (field.type in COMPLEX_TYPES || field.type == "code")
                        LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp)
                        else LocalTextStyle.current,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Full-screen setting editor shared by theme / plugin / system.
 *  [load] returns group definitions + current values per group;
 *  [onSave] receives only the changed groups (merged JSON each). */
@Composable
fun SettingEditorScreen(
    title: String, site: Site, glassLevel: Int, cookie: String = "",
    load: suspend () -> Pair<List<SettingGroupDef>, Map<String, JSONObject>>,
    extraOptions: Map<String, List<Pair<String, Any>>> = emptyMap(),
    onSave: suspend (Map<String, JSONObject>) -> Unit,
    onBack: () -> Unit,
    onAuthExpired: (String?) -> Unit = {},
    onNotice: (String) -> Unit = {},
    showSitePreview: Boolean = false
) {
    var groups by remember(site.url, title) {
        mutableStateOf<List<SettingGroupDef>?>(null) }
    var originals by remember(site.url, title) {
        mutableStateOf<Map<String, JSONObject>>(emptyMap()) }
    val values = remember(site.url, title) {
        mutableStateMapOf<String, Any?>() }
    val dirtyGroups = remember(site.url, title) {
        mutableStateListOf<String>() }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var savedMsg by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    // Group selector (老大): chips auto-generated from the schema's
    // groups (theme/plugin/system alike, nothing hard-coded to Hao);
    // null = 全部, otherwise only that group is shown. Dirty state is
    // per-group and preserved across switching.
    var selectedGroup by remember(site.url, title) {
        mutableStateOf<String?>(null) }
    var pendingUploadKey by remember { mutableStateOf<String?>(null) }
    var previewOpen by remember { mutableStateOf(false) }
    var previewReloadToken by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()
    val context = LocalContext.current
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        val key = pendingUploadKey
        pendingUploadKey = null
        if (uri == null || key == null || cookie.isBlank()) {
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val ext = when (mime) {
                    "image/png" -> "png"; "image/gif" -> "gif"
                    "image/webp" -> "webp"; else -> "jpg"
                }
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.readBytes()
                } ?: throw ApiException("读不到这张图片，换一张试试")
                val url = HaloApi.uploadImage(site.url, cookie,
                    "setting-${System.currentTimeMillis()}.$ext", mime, bytes)
                values[key] = url
                val group = key.substringBefore("|")
                if (group !in dirtyGroups) dirtyGroups += group
                savedMsg = "图片已上传，点保存设置生效"
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "图片上传失败：" + HaloApi.friendlyError(e)
            }
        }
    }

    fun doLoad() {
        scope.launch {
            try {
                val (defs, vals) = load()
                groups = defs
                originals = vals
                values.clear(); dirtyGroups.clear()
                defs.forEach { g ->
                    val gv = vals[g.group] ?: JSONObject()
                    g.fields.forEach { f ->
                        values["${g.group}|${f.key}"] =
                            initialFieldValue(f, gv)
                    }
                }
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    LaunchedEffect(site.url, title) { doLoad() }

    fun tryLeave() {
        if (dirtyGroups.isNotEmpty() && !saving) confirmLeave = true else onBack()
    }
    PredictiveBackHandler { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        tryLeave()
    }

    fun save() {
        if (saving || dirtyGroups.isEmpty()) return
        val defs = groups ?: return
        // Validate + build changed groups first; nothing is sent when
        // a field is invalid, so a bad value cannot half-save.
        val changed = mutableMapOf<String, JSONObject>()
        try {
            defs.filter { it.group in dirtyGroups }.forEach { g ->
                val merged = deepCopyJson(originals[g.group] ?: JSONObject())
                g.fields.filter { !it.isSection }.forEach { f ->
                    val v = values["${g.group}|${f.key}"]
                    if (f.required && (v == null ||
                            (v is String && v.isBlank())))
                        throw ApiException("「${f.label}」是必填项，填好再保存")
                    jsonSetPath(merged, f.path, fieldValueToJson(f, v))
                }
                changed[g.group] = merged
            }
        } catch (e: Exception) {
            error = HaloApi.friendlyError(e); return
        }
        saving = true
        scope.launch {
            try {
                onSave(changed)
                originals = originals + changed
                dirtyGroups.clear()
                error = null
                savedMsg = "设置已保存"
                previewReloadToken++ // 保存后预览自动刷新
                onNotice("设置已保存")
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "保存失败：" + HaloApi.friendlyError(e) +
                    "。改动还留在这页，检查网络后点保存重试。"
            } finally { saving = false }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(
                if ((groups?.size ?: 0) > 1) 116.dp else 64.dp))
            M4ErrorBar(error) { if (groups == null) doLoad() }
            if (error == null && savedMsg != null) {
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF34C759).copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp),
                        tint = Color(0xFF248A3D))
                    Spacer(Modifier.width(8.dp))
                    Text(savedMsg!!, fontSize = 14.sp)
                }
            }
            val defs = groups
            when {
                defs == null && error == null -> SkeletonCards()
                defs != null && defs.all { g ->
                    g.fields.none { !it.isSection } } ->
                    EmptyState(Icons.Outlined.Tune, "没有可编辑的设置项",
                        "这个设置没有提供表单字段，不用在这里改。")
                defs != null -> LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 110.dp)) {
                    defs.filter { selectedGroup == null ||
                        it.group == selectedGroup }.forEach { g ->
                        item(key = "group-${g.group}") {
                            Column(Modifier.padding(horizontal = 20.dp)) {
                                Spacer(Modifier.height(18.dp))
                                Text(g.label, fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Column(Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    g.fields.forEachIndexed { idx, f ->
                                        if (idx > 0 && !f.isSection)
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme
                                                    .outlineVariant.copy(alpha = 0.4f))
                                        SettingFieldRow(
                                            field = f,
                                            value = values["${g.group}|${f.key}"],
                                            baseUrl = site.url,
                                            extraOptions = extraOptions[f.type]
                                                ?: emptyList(),
                                            onUploadImage = if (
                                                f.type == "attachment" &&
                                                cookie.isNotBlank()) ({
                                                pendingUploadKey =
                                                    "${g.group}|${f.key}"
                                                imagePicker.launch("image/*")
                                            }) else null,
                                            onChange = { v ->
                                                values["${g.group}|${f.key}"] = v
                                                savedMsg = null
                                                if (g.group !in dirtyGroups)
                                                    dirtyGroups += g.group
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth()) {
            OverlayTopBar(title, glassLevel, backdrop,
                onBack = { tryLeave() }) {
                if (saving) CircularProgressIndicator(Modifier.size(24.dp))
                if (showSitePreview) {
                    Spacer(Modifier.width(8.dp))
                    GlassActionButton(glassLevel, backdrop,
                        Icons.Outlined.Visibility, "预览博客") {
                        previewOpen = true
                    }
                }
            }
            val chipGroups = groups
            if (chipGroups != null && chipGroups.size > 1) {
                Row(Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val chips = listOf<Pair<String?, String>>(
                        null to "全部") +
                        chipGroups.map { it.group to it.label }
                    chips.forEach { (value, label) ->
                        val selected = selectedGroup == value
                        Row(Modifier.height(44.dp)
                            .liquidGlass(glassLevel, backdrop, CircleShape)
                            .clip(CircleShape)
                            .background(if (selected)
                                MaterialTheme.colorScheme.primary
                                    .copy(alpha = 0.88f)
                                else Color.Transparent)
                            .selectable(selected = selected, role = Role.Tab) { selectedGroup = value }
                            .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 14.sp,
                                fontWeight = if (selected)
                                    FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) Color.White
                                    else MaterialTheme.colorScheme.onSurface)
                            if (value != null && value in dirtyGroups) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(7.dp).clip(CircleShape)
                                    .background(if (selected) Color.White
                                        else MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                }
            }
        }
        // Floating save pill: always visible (老大), bright only
        // when there are unsaved changes, grey otherwise. Functional
        // layer, outside the recording layer.
        run {
            val dirty = dirtyGroups.isNotEmpty()
            Box(Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(28.dp))
                .clickable(enabled = dirty && !saving) { save() }
                .padding(horizontal = 28.dp, vertical = 15.dp),
                contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.size(18.dp),
                            strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("保存中…", fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Filled.Check, null, Modifier.size(20.dp),
                            tint = if (dirty) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.55f))
                        Spacer(Modifier.width(6.dp))
                        Text(if (dirty) "保存设置" else "无改动",
                            fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                            color = if (dirty) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.55f))
                    }
                }
            }
        }
    }
    if (previewOpen) {
        SitePreviewScreen(site, cookie, glassLevel, previewReloadToken,
            dirty = dirtyGroups.isNotEmpty(), saving = saving,
            onSave = { save() }, onClose = { previewOpen = false })
    }
    if (confirmLeave) {
        ConfirmDialog("改动还没保存", "离开这页，未保存的设置改动会丢掉。",
            "放弃改动", glassLevel = glassLevel,
            onDismiss = { confirmLeave = false }) {
            confirmLeave = false; onBack()
        }
    }
}

// ================= Themes =================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemesScreen(site: Site, cookie: String, glassLevel: Int,
                 onBack: () -> Unit,
                 onAuthExpired: (String?) -> Unit = {},
                 onNotice: (String) -> Unit = {}) {
    var themes by remember(site.url) { mutableStateOf<List<ThemeItem>?>(null) }
    var activeName by remember(site.url) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyName by remember { mutableStateOf<String?>(null) }
    var confirmActivate by remember { mutableStateOf<ThemeItem?>(null) }
    var confirmReset by remember { mutableStateOf<ThemeItem?>(null) }
    var editingSettings by remember { mutableStateOf<ThemeItem?>(null) }
    var previewOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()

    fun load() {
        scope.launch {
            try {
                val (active, list) = HaloApi.themes(site.url, cookie)
                activeName = active; themes = list; error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            finally { refreshing = false }
        }
    }
    LaunchedEffect(site.url) { load() }
    PredictiveBackHandler(enabled = editingSettings == null) { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onBack()
    }

    fun act(theme: ThemeItem, done: String, block: suspend () -> Unit) {
        if (busyName != null) return
        busyName = theme.name
        scope.launch {
            try { block(); onNotice(done); load() }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "操作失败：" + HaloApi.friendlyError(e)
            } finally { busyName = null }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            AppleSearchField(query, { query = it }, "搜索主题",
                Modifier.padding(horizontal = 20.dp))
            M4ErrorBar(error) { load() }
            val list = themes
            val shown = list?.filter {
                query.isBlank() || it.displayName.contains(query, true) ||
                    it.name.contains(query, true) ||
                    it.description.contains(query, true)
            }
            PullToRefreshBox(isRefreshing = refreshing,
                onRefresh = { refreshing = true; load() },
                modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp)) {
                    when {
                        list == null && error == null -> item { SkeletonCards() }
                        shown != null && shown.isEmpty() -> item {
                            EmptyState(Icons.Outlined.Palette, "没有找到主题",
                                if (query.isBlank())
                                    "博客里还没有安装主题，去 Halo 后台主题页安装后再回来。"
                                else "换个关键词试试。")
                        }
                        shown != null -> {
                            val active = shown.firstOrNull { it.name == activeName }
                            val others = shown.filter { it.name != activeName }
                            if (active != null) {
                                item(key = "active-head") {
                                    Text("当前主题", fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            start = 20.dp, top = 16.dp, bottom = 8.dp))
                                }
                                item(key = "theme-${active.name}") {
                                    ThemeCard(active, site.url, isActive = true,
                                        busy = busyName == active.name,
                                        onActivate = {},
                                        onSettings = { editingSettings = active },
                                        onReset = { confirmReset = active })
                                }
                            }
                            if (others.isNotEmpty()) {
                                item(key = "others-head") {
                                    Text("已安装主题", fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            start = 20.dp, top = 20.dp, bottom = 8.dp))
                                }
                                items(others, key = { "theme-${it.name}" }) { theme ->
                                    ThemeCard(theme, site.url, isActive = false,
                                        busy = busyName == theme.name,
                                        onActivate = { confirmActivate = theme },
                                        onSettings = { editingSettings = theme },
                                        onReset = { confirmReset = theme })
                                }
                            }
                            item(key = "hint") {
                                Text("切换主题会立即改变博客前台的样子；" +
                                    "每个主题的设置互相独立，切回来还在。",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 20.dp, vertical = 16.dp))
                            }
                        }
                    }
                }
            }
        }
        OverlayTopBar("主题设置", glassLevel, backdrop, onBack) {
            GlassActionButton(glassLevel, backdrop,
                Icons.Outlined.Visibility, "预览博客") { previewOpen = true }
        }
    }

    confirmActivate?.let { theme ->
        ConfirmDialog("切换到「${theme.displayName}」？",
            "博客前台会立即换成这个主题的样子，访客马上就能看到。" +
                "文章和设置不会丢，之后可以随时切回来。",
            "切换主题", destructive = false, glassLevel = glassLevel,
            onDismiss = { confirmActivate = null }) {
            confirmActivate = null
            act(theme, "已切换到主题「${theme.displayName}」") {
                HaloApi.activateTheme(site.url, cookie, theme.name)
            }
        }
    }
    confirmReset?.let { theme ->
        ConfirmDialog("重置「${theme.displayName}」的设置？",
            "这个主题的全部设置会恢复成默认值，自己改过的内容会丢掉，不能撤销。",
            "重置设置", glassLevel = glassLevel,
            onDismiss = { confirmReset = null }) {
            confirmReset = null
            act(theme, "主题设置已重置") {
                HaloApi.resetThemeConfig(site.url, cookie, theme.name)
            }
        }
    }
    if (previewOpen) {
        SitePreviewScreen(site, cookie, glassLevel, 0,
            onClose = { previewOpen = false })
    }
    editingSettings?.let { theme ->
        SettingEditorScreen(
            title = "${theme.displayName} 设置", site = site,
            glassLevel = glassLevel, cookie = cookie,
            load = {
                val setting = HaloApi.themeSetting(site.url, cookie, theme.name)
                val config = HaloApi.themeJsonConfig(site.url, cookie, theme.name)
                val defs = parseSettingGroups(setting)
                defs to defs.associate { g ->
                    g.group to (config.optJSONObject(g.group) ?: JSONObject())
                }
            },
            onSave = { changed ->
                // Merge changed groups into the full config, like the
                // console UI, so untouched groups are preserved.
                val whole = HaloApi.themeJsonConfig(site.url, cookie, theme.name)
                changed.forEach { (g, v) -> whole.put(g, v) }
                HaloApi.saveThemeJsonConfig(site.url, cookie, theme.name, whole)
            },
            onBack = { editingSettings = null },
            onAuthExpired = onAuthExpired, onNotice = onNotice,
            showSitePreview = true)
    }
}

@Composable
fun ThemeCard(theme: ThemeItem, baseUrl: String, isActive: Boolean,
              busy: Boolean, onActivate: () -> Unit,
              onSettings: () -> Unit, onReset: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
        .fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        if (theme.screenshot.isNotBlank()) {
            // Screenshot banner, full width like article covers.
            PreviewImage(m4Url(baseUrl, theme.screenshot))
            Spacer(Modifier.height(12.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            M4Thumb(m4Url(baseUrl, theme.logo), 48,
                fallback = Icons.Outlined.Palette)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(theme.displayName, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (isActive) {
                        Spacer(Modifier.width(8.dp))
                        StatusBadge("使用中", Color(0xFF34C759))
                    }
                    if (theme.phase == "FAILED") {
                        Spacer(Modifier.width(8.dp))
                        StatusBadge("加载失败", MaterialTheme.colorScheme.error)
                    }
                }
                Text(listOf(theme.version.takeIf { it.isNotBlank() }
                        ?.let { "版本 $it" },
                    theme.author.takeIf { it.isNotBlank() },
                    theme.name).filterNotNull().joinToString(" · "),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp),
                strokeWidth = 2.dp)
        }
        if (theme.description.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(theme.description, fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!isActive) {
                Button(onClick = onActivate, enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(44.dp)) { Text("切换到此主题") }
            }
            val hasSettings = theme.settingName.isNotBlank() &&
                theme.configMapName.isNotBlank()
            OutlinedButton(onClick = onSettings, enabled = !busy && hasSettings,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(44.dp)) {
                Text(if (hasSettings) "主题设置" else "无设置项")
            }
            if (hasSettings) {
                OutlinedButton(onClick = onReset, enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(44.dp)) {
                    Text("重置", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

// ================= Plugins =================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(site: Site, cookie: String, glassLevel: Int,
                  onBack: () -> Unit,
                  onAuthExpired: (String?) -> Unit = {},
                  onNotice: (String) -> Unit = {}) {
    var plugins by remember(site.url) { mutableStateOf<List<PluginItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyName by remember { mutableStateOf<String?>(null) }
    var confirmToggle by remember { mutableStateOf<PluginItem?>(null) }
    var confirmReset by remember { mutableStateOf<PluginItem?>(null) }
    var editingSettings by remember { mutableStateOf<PluginItem?>(null) }
    var query by remember { mutableStateOf("") }
    var segment by remember { mutableIntStateOf(0) } // 0全部 1已启用 2已停用
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()

    fun load() {
        scope.launch {
            try {
                plugins = HaloApi.plugins(site.url, cookie); error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
            finally { refreshing = false }
        }
    }
    LaunchedEffect(site.url) { load() }
    PredictiveBackHandler(enabled = editingSettings == null) { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onBack()
    }

    fun act(plugin: PluginItem, done: String, block: suspend () -> Unit) {
        if (busyName != null) return
        busyName = plugin.name
        scope.launch {
            try { block(); onNotice(done); load() }
            catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "操作失败：" + HaloApi.friendlyError(e)
            } finally { busyName = null }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            AppleSearchField(query, { query = it }, "搜索插件",
                Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(10.dp))
            AppleSegmented(listOf("全部", "已启用", "已停用"), segment,
                { segment = it }, Modifier.padding(horizontal = 20.dp))
            M4ErrorBar(error) { load() }
            val list = plugins
            val shown = list?.filter {
                (segment == 0 || (segment == 1) == it.enabled) &&
                    (query.isBlank() ||
                        it.displayName.contains(query, true) ||
                        it.name.contains(query, true) ||
                        it.description.contains(query, true))
            }
            PullToRefreshBox(isRefreshing = refreshing,
                onRefresh = { refreshing = true; load() },
                modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp)) {
                    when {
                        list == null && error == null -> item { SkeletonCards() }
                        shown != null && shown.isEmpty() -> item {
                            EmptyState(Icons.Outlined.Extension, "没有找到插件",
                                if (query.isBlank() && segment == 0)
                                    "博客里还没有安装插件，去 Halo 后台插件页安装后再回来。"
                                else "换个筛选或关键词试试。")
                        }
                        shown != null -> {
                            item(key = "count") {
                                Text("共 ${list!!.size} 个插件 · " +
                                    "已启用 ${list.count { it.enabled }} 个",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        start = 20.dp, top = 16.dp, bottom = 4.dp))
                            }
                            items(shown, key = { "plugin-${it.name}" }) { plugin ->
                                PluginCard(plugin, site.url,
                                    busy = busyName == plugin.name,
                                    onToggle = { confirmToggle = plugin },
                                    onSettings = { editingSettings = plugin },
                                    onReset = { confirmReset = plugin })
                            }
                        }
                    }
                }
            }
        }
        OverlayTopBar("插件管理", glassLevel, backdrop, onBack)
    }

    confirmToggle?.let { plugin ->
        val enabling = !plugin.enabled
        ConfirmDialog(
            if (enabling) "启用「${plugin.displayName}」？"
            else "停用「${plugin.displayName}」？",
            if (enabling)
                "插件会立即开始运行，它提供的功能马上在博客上生效。"
            else
                "插件会立即停止，它提供的功能（评论、搜索、统计等）会暂时消失，" +
                    "访客能看到变化。插件和它的设置不会被删，之后可以再启用。",
            if (enabling) "启用" else "停用",
            destructive = !enabling, glassLevel = glassLevel,
            onDismiss = { confirmToggle = null }) {
            confirmToggle = null
            act(plugin, if (enabling) "插件「${plugin.displayName}」已启用"
                        else "插件「${plugin.displayName}」已停用") {
                HaloApi.setPluginEnabled(site.url, cookie, plugin.name, enabling)
            }
        }
    }
    confirmReset?.let { plugin ->
        ConfirmDialog("重置「${plugin.displayName}」的设置？",
            "这个插件的全部设置会恢复成默认值，自己改过的内容会丢掉，不能撤销。",
            "重置设置", glassLevel = glassLevel,
            onDismiss = { confirmReset = null }) {
            confirmReset = null
            act(plugin, "插件设置已重置") {
                HaloApi.resetPluginConfig(site.url, cookie, plugin.name)
            }
        }
    }
    editingSettings?.let { plugin ->
        SettingEditorScreen(
            title = "${plugin.displayName} 设置", site = site,
            glassLevel = glassLevel, cookie = cookie,
            load = {
                val setting = HaloApi.pluginSetting(site.url, cookie, plugin.name)
                val config = HaloApi.pluginJsonConfig(site.url, cookie, plugin.name)
                val defs = parseSettingGroups(setting)
                defs to defs.associate { g ->
                    g.group to (config.optJSONObject(g.group) ?: JSONObject())
                }
            },
            onSave = { changed ->
                val whole = HaloApi.pluginJsonConfig(site.url, cookie, plugin.name)
                changed.forEach { (g, v) -> whole.put(g, v) }
                HaloApi.savePluginJsonConfig(site.url, cookie, plugin.name, whole)
            },
            onBack = { editingSettings = null },
            onAuthExpired = onAuthExpired, onNotice = onNotice,
            showSitePreview = true)
    }
}

@Composable
fun PluginCard(plugin: PluginItem, baseUrl: String, busy: Boolean,
               onToggle: () -> Unit, onSettings: () -> Unit,
               onReset: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
        .fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            M4Thumb(m4Url(baseUrl, plugin.logo), 48,
                fallback = Icons.Outlined.Extension)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(plugin.displayName, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    when {
                        plugin.phase == "FAILED" ->
                            StatusBadge("启动失败", MaterialTheme.colorScheme.error)
                        plugin.enabled ->
                            StatusBadge("已启用", Color(0xFF34C759))
                        else -> StatusBadge("已停用",
                            MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(listOf(plugin.version.takeIf { it.isNotBlank() }
                        ?.let { "版本 $it" },
                    plugin.author.takeIf { it.isNotBlank() },
                    plugin.name).filterNotNull().joinToString(" · "),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (busy) CircularProgressIndicator(Modifier.size(22.dp),
                strokeWidth = 2.dp)
        }
        if (plugin.description.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(plugin.description, fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Toggle reflects desired state; flipping it asks first
            // (site-wide effect), per alerts.md destructive guidance.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (plugin.enabled) "已启用" else "已停用", fontSize = 15.sp)
                Spacer(Modifier.width(8.dp))
                Switch(checked = plugin.enabled, enabled = !busy,
                    onCheckedChange = { onToggle() })
            }
            Spacer(Modifier.weight(1f))
            val hasSettings = plugin.settingName.isNotBlank() &&
                plugin.configMapName.isNotBlank()
            OutlinedButton(onClick = onSettings, enabled = !busy && hasSettings,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(44.dp)) {
                Text(if (hasSettings) "设置" else "无设置项")
            }
            if (hasSettings) {
                OutlinedButton(onClick = onReset, enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.height(44.dp)) {
                    Text("重置", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

// ================= System settings =================

@Composable
fun SystemSettingsScreen(site: Site, cookie: String, glassLevel: Int,
                         onBack: () -> Unit,
                         onAuthExpired: (String?) -> Unit = {},
                         onNotice: (String) -> Unit = {}) {
    var extraOptions by remember(site.url) {
        mutableStateOf<Map<String, List<Pair<String, Any>>>>(emptyMap()) }
    LaunchedEffect(site.url) {
        // Pickers for the attachment group (storage policy / folder),
        // like the console; failure just leaves the current value shown.
        try {
            val policies = HaloApi.attachmentPolicies(site.url, cookie)
            val groups = HaloApi.attachmentGroups(site.url, cookie)
            extraOptions = mapOf(
                "attachmentPolicySelect" to
                    policies.map { it.displayName to it.name as Any },
                "attachmentGroupSelect" to
                    (listOf("未分组" to "" as Any) +
                        groups.map { it.displayName to it.name as Any })
            )
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* pickers optional */ }
    }
    SettingEditorScreen(
        title = "系统设置", site = site, glassLevel = glassLevel, cookie = cookie,
        load = {
            val setting = HaloApi.systemSetting(site.url, cookie)
            val order = listOf("basic", "seo", "post", "comment", "user",
                "attachment", "routeRules", "codeInjection")
            val defs = parseSettingGroups(setting).sortedBy {
                order.indexOf(it.group).let { i -> if (i < 0) 99 else i }
            }
            val values = defs.associate { g ->
                g.group to HaloApi.systemConfigGroup(site.url, cookie, g.group)
            }
            defs to values
        },
        extraOptions = extraOptions,
        onSave = { changed ->
            // Per-group PUT, merged client-side (console UI way).
            changed.forEach { (group, config) ->
                HaloApi.saveSystemConfigGroup(site.url, cookie, group, config)
            }
        },
        onBack = onBack, onAuthExpired = onAuthExpired, onNotice = onNotice)
}

// ================= User profile =================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(site: Site, cookie: String, glassLevel: Int,
                  onBack: () -> Unit,
                  onAuthExpired: (String?) -> Unit = {},
                  onNotice: (String) -> Unit = {}) {
    var profile by remember(site.url) { mutableStateOf<UserProfile?>(null) }
    var displayName by remember(site.url) { mutableStateOf("") }
    var email by remember(site.url) { mutableStateOf("") }
    var phone by remember(site.url) { mutableStateOf("") }
    var bio by remember(site.url) { mutableStateOf("") }
    var avatar by remember(site.url) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmEmail by remember { mutableStateOf(false) }
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var confirmChangePassword by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()
    val context = LocalContext.current

    fun applyProfile(p: UserProfile) {
        profile = p; displayName = p.displayName; email = p.email
        phone = p.phone; bio = p.bio; avatar = p.avatar
    }
    fun load() {
        scope.launch {
            try {
                applyProfile(HaloApi.currentUser(site.url, cookie))
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) { error = HaloApi.friendlyError(e) }
        }
    }
    LaunchedEffect(site.url) { load() }
    PredictiveBackHandler { flow ->
        try { flow.collect { } } catch (e: Exception) { }
        onBack()
    }

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        val p = profile ?: return@rememberLauncherForActivityResult
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val ext = when (mime) {
                    "image/png" -> "png"; "image/gif" -> "gif"; else -> "jpg"
                }
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.readBytes()
                } ?: throw ApiException("读不到这张图片，换一张试试")
                if (bytes.size > 2 * 1024 * 1024)
                    throw ApiException("头像图片不能超过 2MB，换一张小一点的")
                HaloApi.uploadAvatar(site.url, cookie, p.name,
                    "avatar.$ext", mime, bytes)
                applyProfile(HaloApi.currentUser(site.url, cookie))
                error = null; onNotice("头像已更新")
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "头像上传失败：" + HaloApi.friendlyError(e)
            } finally { busy = false }
        }
    }

    fun saveProfile() {
        val p = profile ?: return
        if (busy) return
        if (displayName.isBlank()) { error = "显示名称不能为空"; return }
        if (email.isBlank() || !email.contains("@")) {
            error = "邮箱格式不对，检查一下再保存"; return
        }
        busy = true
        scope.launch {
            try {
                HaloApi.updateUserProfile(site.url, cookie, p.copy(
                    displayName = displayName.trim(), email = email.trim(),
                    phone = phone.trim(), bio = bio, avatar = avatar.trim()))
                applyProfile(HaloApi.currentUser(site.url, cookie))
                error = null; onNotice("用户资料已保存")
            } catch (e: CancellationException) { throw e }
            catch (e: AuthExpiredException) { onAuthExpired(e.siteUrl ?: site.url) }
            catch (e: Exception) {
                error = "保存失败：" + HaloApi.friendlyError(e)
            } finally { busy = false }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Spacer(Modifier.statusBarsPadding().height(64.dp))
            M4ErrorBar(error) { if (profile == null) load() }
            val p = profile
            if (p == null && error == null) {
                SkeletonCards()
            } else if (p != null) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 110.dp)) {
                    item {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            Spacer(Modifier.height(12.dp))
                            Row(Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                M4Thumb(m4Url(site.url, avatar), 64, circle = true,
                                    fallback = Icons.Outlined.Person)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(displayName.ifBlank { p.name },
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.SemiBold)
                                    Text("账号 ${p.name}", fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant)
                                    if (p.roles.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        FlowRow(
                                            horizontalArrangement =
                                                Arrangement.spacedBy(6.dp)) {
                                            p.roles.forEach { role ->
                                                StatusBadge(role,
                                                    MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = { avatarPicker.launch("image/*") },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.height(44.dp)) {
                                    Text("换头像")
                                }
                            }
                            Spacer(Modifier.height(24.dp))
                            Text("基本资料", fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Column(Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(16.dp)) {
                                OutlinedTextField(displayName,
                                    { displayName = it }, singleLine = true,
                                    label = { Text("显示名称") },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(email, { email = it },
                                    singleLine = true, label = { Text("邮箱") },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Email),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(phone, { phone = it },
                                    singleLine = true, label = { Text("手机号（可空）") },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Phone),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(bio, { bio = it },
                                    label = { Text("个人简介") }, minLines = 2,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(avatar, { avatar = it },
                                    singleLine = true,
                                    label = { Text("头像地址（也可点换头像上传）") },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(24.dp))
                            Text("修改密码", fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(8.dp))
                            Column(Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(16.dp)) {
                                OutlinedTextField(oldPassword,
                                    { oldPassword = it }, singleLine = true,
                                    label = { Text("原密码") },
                                    visualTransformation =
                                        PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(newPassword,
                                    { newPassword = it }, singleLine = true,
                                    label = { Text("新密码（至少 5 位）") },
                                    visualTransformation =
                                        PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(confirmPassword,
                                    { confirmPassword = it }, singleLine = true,
                                    label = { Text("再输一次新密码") },
                                    visualTransformation =
                                        PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(14.dp))
                                OutlinedButton(
                                    onClick = {
                                        when {
                                            oldPassword.isEmpty() ->
                                                error = "先填原密码"
                                            newPassword.length < 5 ->
                                                error = "新密码至少 5 位"
                                            newPassword != confirmPassword ->
                                                error = "两次输入的新密码不一样"
                                            else -> confirmChangePassword = true
                                        }
                                    },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)) {
                                    Text("修改密码",
                                        color = MaterialTheme.colorScheme.error)
                                }
                                Spacer(Modifier.height(8.dp))
                                Text("改完密码后，其他设备上已登录的会话可能会失效，" +
                                    "需要用新密码重新登录。",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        OverlayTopBar("用户资料", glassLevel, backdrop, onBack) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp))
        }
        // Floating save pill (functional layer, outside recording layer).
        if (profile != null) {
            Box(Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(28.dp))
                .clickable(enabled = !busy) {
                    val p = profile!!
                    if (email.trim() != p.email) confirmEmail = true
                    else saveProfile()
                }
                .padding(horizontal = 28.dp, vertical = 15.dp),
                contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, null, Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text("保存资料", fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    if (confirmEmail) {
        ConfirmDialog("更换邮箱？",
            "邮箱会从 ${profile?.email} 改成 ${email.trim()}。" +
                "之后找回密码、接收通知都会用新邮箱，确认新邮箱是你自己的。",
            "更换并保存", destructive = false, glassLevel = glassLevel,
            onDismiss = { confirmEmail = false }) {
            confirmEmail = false; saveProfile()
        }
    }
    if (confirmChangePassword) {
        ConfirmDialog("修改密码？",
            "改完后请记住新密码；其他设备可能需要重新登录。",
            "修改密码", glassLevel = glassLevel,
            onDismiss = { confirmChangePassword = false }) {
            confirmChangePassword = false
            if (!busy) {
                busy = true
                scope.launch {
                    try {
                        HaloApi.changeOwnPassword(site.url, cookie,
                            oldPassword, newPassword)
                        oldPassword = ""; newPassword = ""; confirmPassword = ""
                        error = null; onNotice("密码已修改")
                    } catch (e: CancellationException) { throw e }
                    catch (e: AuthExpiredException) {
                        onAuthExpired(e.siteUrl ?: site.url)
                    } catch (e: Exception) {
                        error = "修改密码失败：" + HaloApi.friendlyError(e)
                    } finally { busy = false }
                }
            }
        }
    }
}

/** Full-screen site preview for theme settings (老大): 首页/文章
 *  switch, glass controls sample only a static gradient (WebView is
 *  never recorded — vc29 flicker lesson), mask covers body only and
 *  merges with the loading capsule, fail-open after 15s. Saving from
 *  the preview (dirty pill) bumps reloadToken in the editor, which
 *  recreates the WebView with a cache-busted URL = auto refresh. */
@Composable
fun SitePreviewScreen(site: Site, cookie: String, glassLevel: Int,
                      reloadToken: Int, dirty: Boolean = false,
                      saving: Boolean = false,
                      onSave: () -> Unit = {}, onClose: () -> Unit) {
    var mode by remember { mutableStateOf("home") } // home|article
    var device by remember { mutableStateOf("phone") } // desktop|tablet|phone, same as article web preview
    var articleName by remember(site.url) { mutableStateOf<String?>(null) }
    var articleChecked by remember(site.url) { mutableStateOf(false) }
    var manualRefresh by remember { mutableIntStateOf(0) }
    var maskVisible by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val backdrop = rememberLayerBackdrop()
    val dark = isSystemInDarkTheme()
    LaunchedEffect(site.url) {
        articleName = try {
            HaloApi.posts(site.url, cookie, 1, 1, published = true)
                .second.firstOrNull()?.name
                ?: HaloApi.posts(site.url, cookie, 1, 1)
                    .second.firstOrNull()?.name
        } catch (e: Exception) { null }
        articleChecked = true
    }
    LaunchedEffect(maskVisible, mode, device, reloadToken, manualRefresh) {
        if (maskVisible) {
            kotlinx.coroutines.delay(15000)
            maskVisible = false
        }
    }
    val url = when {
        mode == "article" && articleName != null ->
            site.url.trimEnd('/') + "/preview/posts/" + articleName
        else -> site.url.trimEnd('/') + "/"
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)
            .background(Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                MaterialTheme.colorScheme.background))))
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 112.dp)) {
            if (mode == "article" && articleChecked && articleName == null) {
                Column(Modifier.fillMaxSize().padding(40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Outlined.Article, null, Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Text("博客里还没有文章", fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("先发一篇文章，这里就能预览文章页的样子；首页预览不受影响。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)) {
                    val deviceWidth = when (device) {
                        "desktop" -> 1280; "tablet" -> 834; else -> 390
                    }
                    val initialScale = maxWidth.value / deviceWidth
                    androidx.compose.runtime.key(mode, device, url, reloadToken,
                        manualRefresh) {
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
                                    val cm = android.webkit.CookieManager
                                        .getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    cookie.split(";").map { it.trim() }
                                        .filter { it.contains("=") }
                                        .forEach { pair ->
                                            cm.setCookie(site.url, "$pair; Path=/")
                                        }
                                    cm.flush()
                                    setBackgroundColor(
                                        android.graphics.Color.TRANSPARENT)
                                    // Same device-width viewport forcing as
                                    // article web preview: WebView stays
                                    // screen-sized, layout width comes from
                                    // viewport meta + initial-scale.
                                    val fixJs =
                                        "(function(){var m=document.querySelector('meta[name=viewport]');" +
                                        "if(!m){m=document.createElement('meta');m.name='viewport';" +
                                        "document.head.appendChild(m);}" +
                                        "m.setAttribute('content','width=$deviceWidth,initial-scale=$initialScale," +
                                        "minimum-scale=0.1,maximum-scale=5,user-scalable=yes');" +
                                        "var st=document.getElementById('halo-preview-fix');" +
                                        "if(!st){st=document.createElement('style');" +
                                        "st.id='halo-preview-fix';document.head.appendChild(st);}" +
                                        "st.textContent='.wow{visibility:visible!important;" +
                                        "opacity:1!important;transform:none!important}';" +
                                        "window.dispatchEvent(new Event('resize'));})();"
                                    webViewClient =
                                        object : android.webkit.WebViewClient() {
                                            override fun onPageStarted(
                                                view: android.webkit.WebView?,
                                                u: String?,
                                                favicon: android.graphics.Bitmap?) {
                                                maskVisible = true
                                                view?.evaluateJavascript(fixJs, null)
                                            }
                                            override fun onReceivedError(
                                                view: android.webkit.WebView?,
                                                request: android.webkit.WebResourceRequest?,
                                                err: android.webkit.WebResourceError?) {
                                                if (request?.isForMainFrame == true) {
                                                    maskVisible = false
                                                    error = "预览加载失败：" +
                                                        (err?.description?.toString()
                                                            ?: "网络错误")
                                                }
                                            }
                                            override fun onPageFinished(
                                                view: android.webkit.WebView?,
                                                u: String?) {
                                                view?.evaluateJavascript(fixJs, null)
                                                // Let theme loader/cover settle
                                                // under the mask, then reveal.
                                                postDelayed({ maskVisible = false }, 1200)
                                            }
                                        }
                                    clearCache(true)
                                    loadUrl(url + (if ("?" in url) "&" else "?") +
                                        "_halo_preview=" +
                                        System.currentTimeMillis(),
                                        mapOf("Cookie" to cookie))
                                }
                            },
                            update = { },
                            modifier = Modifier.fillMaxSize())
                    }
                    if (error != null) {
                        Column(Modifier.fillMaxSize().background(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.94f))
                            .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text(error!!, fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = {
                                error = null; maskVisible = true; manualRefresh++
                            }, shape = RoundedCornerShape(14.dp)) { Text("重试") }
                        }
                    }
                }
            }
        }
        // Mask + loading capsule merged, body only (top controls never
        // covered, so glass never flashes grey on reveal).
        val maskAlpha by animateFloatAsState(
            targetValue = if (maskVisible && error == null &&
                !(mode == "article" && articleChecked && articleName == null))
                1f else 0f,
            animationSpec = androidx.compose.animation.core.tween(350),
            label = "sitePreviewMask")
        if (maskAlpha > 0.01f) {
            Box(Modifier.fillMaxSize().statusBarsPadding()
                .padding(top = 112.dp)
                .graphicsLayer { alpha = maskAlpha }
                .background(MaterialTheme.colorScheme.background)
                .clickable(interactionSource =
                    remember { androidx.compose.foundation.interaction
                        .MutableInteractionSource() },
                    indication = null) { },
                contentAlignment = Alignment.Center) {
                Box {
                    Box(Modifier.matchParentSize()
                        .liquidGlass(glassLevel, backdrop, CircleShape))
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp),
                            strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在加载预览", fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        // Top functional layer: back + 首页/文章 + refresh, then
        // 桌面/平板/手机 device switch (老大: 主题预览也得三设备).
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
                .clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ArrowBackIosNew, "返回", Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.liquidGlass(glassLevel, backdrop, CircleShape)
                .padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("home" to "首页", "article" to "文章").forEach { (v, label) ->
                    val selected = mode == v
                    Box(Modifier.height(44.dp).width(76.dp).clip(CircleShape)
                        .background(if (selected)
                            if (dark) Color(0xFF636366).copy(alpha = 0.55f)
                            else Color.White.copy(alpha = 0.92f)
                            else Color.Transparent)
                        .selectable(selected = selected, role = Role.Tab) {
                            if (mode != v) { maskVisible = true; error = null }
                            mode = v
                        }, contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold
                                else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(44.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(22.dp))
                .clickable {
                    error = null; maskVisible = true; manualRefresh++
                }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Refresh, "刷新预览", Modifier.size(21.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = 12.dp),
            horizontalArrangement = Arrangement.End) {
            Row(Modifier.liquidGlass(glassLevel, backdrop, CircleShape)
                .padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    Triple("desktop", "桌面", Icons.Outlined.DesktopWindows),
                    Triple("tablet", "平板", Icons.Outlined.TabletMac),
                    Triple("phone", "手机", Icons.Outlined.PhoneIphone)
                ).forEach { (value, label, icon) ->
                    val selected = device == value
                    Row(Modifier.height(44.dp).clip(CircleShape)
                        .background(if (selected)
                            if (dark) Color(0xFF636366).copy(alpha = 0.55f)
                            else Color.White.copy(alpha = 0.92f)
                            else Color.Transparent)
                        .selectable(selected = selected, role = Role.Tab) {
                            if (device != value) {
                                maskVisible = true; error = null
                            }
                            device = value
                        }
                        .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, label, Modifier.size(18.dp),
                            tint = if (selected)
                                MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(5.dp))
                        Text(label, fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold
                                else FontWeight.Normal,
                            color = if (selected)
                                MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        }
        if (dirty) {
            Box(Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 28.dp)
                .liquidGlass(glassLevel, backdrop, RoundedCornerShape(28.dp))
                .clickable(enabled = !saving) { onSave() }
                .padding(horizontal = 28.dp, vertical = 15.dp),
                contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.size(18.dp),
                            strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("保存中…", fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold)
                    } else {
                        Icon(Icons.Filled.Check, null, Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text("保存并刷新预览", fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
