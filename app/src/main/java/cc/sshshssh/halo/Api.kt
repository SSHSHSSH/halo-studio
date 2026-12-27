package cc.sshshssh.halo

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.net.URL
import java.net.URLEncoder
import android.util.Base64
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

data class PostItem(
    val name: String, val title: String, val slug: String, val phase: String,
    val publishTime: String, val excerpt: String, val visits: Int, val comments: Int,
    val categories: List<String> = emptyList(), val tags: List<String> = emptyList(),
    val deleted: Boolean = false,
    /** PUBLIC | INTERNAL | PRIVATE (spec.visible). */
    val visible: String = "PUBLIC",
    /** headSnapshot != releaseSnapshot: 已发布但有修改未发布. */
    val hasUnpublishedChanges: Boolean = false
)

data class Taxon(val name: String, val displayName: String)

data class PostDetail(
    val name: String, val title: String, val slug: String, val phase: String,
    val categories: List<String>, val tags: List<String>,
    val raw: String, val content: String, val rawType: String,
    val postJson: JSONObject?, val deleted: Boolean = false
)

data class AttachmentGroup(val name: String, val displayName: String)
data class AttachmentItem(val name: String, val displayName: String,
    val permalink: String, val mediaType: String, val size: Long,
    val groupName: String)

data class CommentItem(
    val name: String, val author: String, val avatar: String, val text: String,
    val approved: Boolean, val creationTime: String, val subjectTitle: String,
    val replyCount: Int, val pendingReplyCount: Int
)

data class ReplyItem(
    val name: String, val author: String, val avatar: String, val text: String,
    val approved: Boolean, val creationTime: String
)

data class CategoryNode(
    val name: String, val displayName: String, val slug: String,
    val depth: Int, val parentName: String?
)

data class PageItem(
    val name: String, val title: String, val slug: String, val phase: String,
    val publishTime: String, val excerpt: String,
    val visible: String = "PUBLIC", val deleted: Boolean = false,
    val hasUnpublishedChanges: Boolean = false
)

data class PageDetail(
    val name: String, val title: String, val slug: String, val phase: String,
    val raw: String, val content: String, val rawType: String,
    val pageJson: JSONObject?, val settings: PostSettings = PostSettings()
)

data class Overview(val posts: Int, val comments: Int, val attachments: Int, val visits: Int, val recent: List<PostItem>)

/** Milestone 4: theme / plugin / system / profile (Halo 2.28 console API). */
data class ThemeItem(
    val name: String, val displayName: String, val description: String,
    val version: String, val author: String, val logo: String,
    val screenshot: String, val phase: String,
    val settingName: String, val configMapName: String,
    val homepage: String = "", val repo: String = ""
)

data class PluginItem(
    val name: String, val displayName: String, val description: String,
    val version: String, val author: String, val logo: String,
    val enabled: Boolean, val phase: String,
    val settingName: String, val configMapName: String,
    val homepage: String = "", val repo: String = ""
)

data class UserProfile(
    val name: String, val displayName: String, val email: String,
    val avatar: String, val phone: String, val bio: String,
    val roles: List<String> = emptyList(),
    val annotations: JSONObject = JSONObject()
)

open class ApiException(message: String, val code: Int = 0) : Exception(message)

/** Session is gone (401 / redirect to login). UI must clear the saved
 *  session and return to the login screen instead of showing red text
 *  on the home page. Network errors never raise this. */
class AuthExpiredException(val siteUrl: String? = null) :
    ApiException("登录已过期，请重新登录")

/** Publish kept failing with a server 5xx even after re-saving the head
 *  content: the draft snapshot itself is likely inconsistent. Carries
 *  everything needed for the user-confirmed rebuild path (create a fresh
 *  post from the same title/body/taxonomy and publish it; the old draft
 *  is kept, never deleted). */
data class RebuildCandidate(
    val oldName: String, val title: String, val slug: String,
    val categories: List<String>, val tags: List<String>,
    val raw: String, val content: String, val rawType: String,
    val settings: PostSettings
)
class PublishNeedsRebuildException(val candidate: RebuildCandidate, cause: ApiException) :
    ApiException("这篇草稿在服务器上可能已损坏，普通发布一直被服务器拒绝（${cause.code}）。" +
        "可以重建发布：用相同标题、正文、分类和标签新建一篇发布，旧草稿会保留不删。", cause.code)

/** Article settings mirroring the Halo console: cover, excerpt, pinned,
 *  allow-comment and visibility, alongside slug/categories/tags. */
data class PostSettings(
    val cover: String = "",
    val excerptAuto: Boolean = true,
    val excerptRaw: String = "",
    val pinned: Boolean = false,
    val allowComment: Boolean = true,
    val visible: String = "PUBLIC" // PUBLIC | INTERNAL | PRIVATE
) {
    companion object {
        fun fromPostJson(postJson: JSONObject?): PostSettings {
            val spec = postJson?.optJSONObject("spec") ?: return PostSettings()
            val excerpt = spec.optJSONObject("excerpt")
            return PostSettings(
                cover = spec.optString("cover"),
                excerptAuto = excerpt?.optBoolean("autoGenerate", true) ?: true,
                excerptRaw = excerpt?.optString("raw") ?: "",
                pinned = spec.optBoolean("pinned"),
                allowComment = spec.optBoolean("allowComment", true),
                visible = spec.optString("visible", "PUBLIC").ifBlank { "PUBLIC" }
            )
        }
    }
}

object HaloApi {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) HaloAdmin/0.1"

    // ---- Diagnostic log (v0.2.9 sync fix) ----
    // Publish failed for six versions without evidence: screenshots only
    // showed the pill. Every request now records method/path/status and
    // a short server-body summary (never cookies/passwords) so a failure
    // can be viewed/copied from the pill and diagnosed from facts.
    private val diagLines = java.util.Collections.synchronizedList(mutableListOf<String>())
    /** Opt-in only (设置 -> 诊断日志, default off). When off, nothing
     *  new is recorded. Logs never contain passwords/cookies/tokens:
     *  only method, path, status, duration and a redacted body summary. */
    @Volatile var diagEnabled: Boolean = false
    fun clearDiag() { synchronized(diagLines) { diagLines.clear() } }
    private fun redact(text: String): String = text
        .replace(Regex("(?i)(password|oldPassword|cookie|token|secret|api[_-]?key|authorization|_csrf|remember-me)[^,;\\s\"]*"), "$1=***")
        .replace(Regex("7656119\\d{10}"), "***")
    fun diag(message: String) {
        if (!diagEnabled) return
        val message = redact(message)
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
            .format(java.util.Date())
        synchronized(diagLines) {
            diagLines.add("$time $message")
            while (diagLines.size > 200) diagLines.removeAt(0)
        }
    }
    fun diagText(): String = synchronized(diagLines) {
        if (diagLines.isEmpty()) "暂无诊断日志（先在更多里打开诊断日志开关，再操作一次）" else diagLines.joinToString("\n")
    }

    fun normalize(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return s
    }

    // OkHttp transport: HttpURLConnection write requests were aborted
    // on-device behind proxy/VPN + Cloudflare Tunnel (GETs fine, PUT/POST
    // "Software caused connection abort", nothing reached Halo logs).
    // OkHttp handles proxy CONNECT, connection pooling/retry and fixed
    // Content-Length bodies correctly. HTTP/1.1 only: avoids HTTP/2
    // stream resets through some proxies/tunnels for write requests.
    private val client = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private data class Resp(val code: Int, val body: String, val headers: okhttp3.Headers)

    // ---- Session cookie tracking (v0.2.7 root-cause fix) ----
    // Halo/Spring rotates the remember-me token on every auto-login and
    // treats presenting an old token as cookie theft: it deletes ALL
    // tokens for the user (server log 2026-12-27 00:20 CST: "Cookie theft
    // detected for user 'admin'... Removing all tokens"). The app used to
    // store the login cookie once and never save Set-Cookie rotations, so
    // the next cold start presented a stale token, the session was killed
    // server-side, and publish/home then failed as 登录过期/连不上.
    // Fix: track the latest cookie per origin, merge every Set-Cookie
    // response into it, persist via callback, and serialize requests so
    // two concurrent calls can never race the same rotating token.
    private val latestCookies = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val execLock = java.util.concurrent.locks.ReentrantLock()
    @Volatile var onCookieUpdated: ((origin: String, cookie: String) -> Unit)? = null
    /** Supplies saved credential for auto re-login (null = not enabled /
     *  none saved). Set by MainActivity from Store; never logged. */
    @Volatile var credentialProvider: ((origin: String) -> Pair<String, String>?)? = null
    private val recovering = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Session-expiry recovery (老大: 登录过期自动重登):
     *  1) remember-me silent renewal: drop SESSION, keep remember-me +
     *     device_id, probe an authenticated endpoint; Spring auto-login
     *     issues a fresh SESSION (merged+persisted by exec).
     *  2) if that fails and the user enabled 自动重登 with a saved
     *     credential, RSA form login to restore the session.
     *  Returns true when the caller should retry the original request. */
    fun recoverSession(origin: String): Boolean {
        if (!recovering.add(origin)) return false
        try {
            diag("登录过期，尝试自动恢复会话")
            val cookie = latestCookies[origin] ?: ""
            val noSession = cookie.split(";").map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("SESSION=") }
                .joinToString("; ")
            if (noSession.contains("remember-me=")) {
                latestCookies[origin] = noSession
                try {
                    val probe = exec(reqBuilder(
                        "$origin/apis/api.console.halo.run/v1alpha1/posts?page=1&size=1",
                        noSession).build())
                    if (probe.code == 200) {
                        diag("remember-me 静默续期成功")
                        return true
                    }
                    diag("remember-me 续期失败（${probe.code}）")
                } catch (e: Exception) {
                    diag("remember-me 续期异常 ${e.javaClass.simpleName}")
                }
            }
            val cred = try { credentialProvider?.invoke(origin) } catch (e: Exception) { null }
            if (cred != null) {
                return try {
                    val fresh = loginSync(origin, cred.first, cred.second)
                    latestCookies[origin] = fresh
                    try { onCookieUpdated?.invoke(origin, fresh) } catch (e: Exception) {}
                    diag("自动重登成功")
                    true
                } catch (e: Exception) {
                    diag("自动重登失败：${e.message}")
                    false
                }
            }
            diag("无可用凭据，回到登录页")
            return false
        } finally { recovering.remove(origin) }
    }

    private fun originOf(url: String): String = try {
        val u = URL(url)
        val port = if (u.port == -1) "" else ":${u.port}"
        "${u.protocol}://${u.host}$port"
    } catch (e: Exception) { url }

    fun seedCookie(base: String, cookie: String?) {
        if (!cookie.isNullOrBlank()) latestCookies.putIfAbsent(originOf(base), cookie)
    }

    fun forgetCookie(base: String) { latestCookies.remove(originOf(base)) }

    /** Freshest session cookie for a site (for the in-app web preview,
     *  which needs the login session to render a draft). */
    fun currentCookie(base: String, fallback: String): String =
        latestCookies[originOf(base)] ?: fallback

    private fun mergeSetCookies(origin: String, headers: okhttp3.Headers) {
        val setCookies = headers.values("Set-Cookie")
        if (setCookies.isEmpty()) return
        val jar = linkedMapOf<String, String>()
        latestCookies[origin]?.split(";")?.forEach { part ->
            val p = part.trim(); val i = p.indexOf('=')
            if (i > 0) jar[p.substring(0, i)] = p.substring(i + 1)
        }
        var changed = false
        setCookies.forEach { h ->
            val pair = h.substringBefore(';').trim()
            val i = pair.indexOf('=')
            if (i > 0) {
                val name = pair.substring(0, i).trim()
                val value = pair.substring(i + 1).trim()
                val expired = h.contains("Max-Age=0", ignoreCase = true) || value.isEmpty()
                if (expired) { if (jar.remove(name) != null) changed = true }
                else if (jar[name] != value) { jar[name] = value; changed = true }
            }
        }
        if (changed && jar.isNotEmpty()) {
            val merged = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
            latestCookies[origin] = merged
            try { onCookieUpdated?.invoke(origin, merged) } catch (e: Exception) { /* persist best-effort */ }
        }
    }

    private fun exec(req: Request): Resp {
        // Serialize: remember-me rotation is not safe under concurrency.
        execLock.lock()
        try {
            val origin = originOf(req.url.toString())
            // Always send the freshest known cookie, not a stale snapshot
            // captured when a screen was composed.
            val fresh = latestCookies[origin]
            val finalReq = if (fresh != null && req.header("Cookie") != null) {
                val b = req.newBuilder().header("Cookie", fresh)
                // XSRF must follow the rotated cookie, not the snapshot
                // captured when the screen composed (stale token -> 403
                // that looks like "logged in but cannot publish").
                xsrf(fresh)?.let { b.header("X-XSRF-TOKEN", it) }
                b.build()
            } else req
            val startedAt = System.currentTimeMillis()
            val resp = try {
                client.newCall(finalReq).execute().use { r ->
                    Resp(r.code, r.body?.string() ?: "", r.headers)
                }
            } catch (e: IOException) {
                diag("${finalReq.method} ${finalReq.url.encodedPath} 网络异常 ${e.javaClass.simpleName}: ${e.message} (${System.currentTimeMillis() - startedAt}ms)")
                throw e
            }
            diag("${finalReq.method} ${finalReq.url.encodedPath} -> ${resp.code} (${System.currentTimeMillis() - startedAt}ms)" +
                if (resp.code !in 200..299)
                    " " + resp.body.replace(Regex("\\s+"), " ").take(240) else "")
            if (finalReq.header("Cookie") != null) mergeSetCookies(origin, resp.headers)
            return resp
        } finally { execLock.unlock() }
    }

    private fun reqBuilder(url: String, cookie: String? = null, accept: String = "application/json"): Request.Builder {
        if (cookie != null) seedCookie(url, cookie)
        return Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", accept)
            .apply { if (cookie != null) header("Cookie", latestCookies[originOf(url)] ?: cookie) }
    }

    /** True only for a genuinely dead session: 401, or a redirect to the
     *  login page. 403 stays a server refusal, network errors stay network. */
    private fun checkAuth(c: Resp, url: String? = null) {
        val location = c.headers["Location"] ?: ""
        if (c.code == 401 || (c.code in 300..399 && location.contains("/login")))
            throw AuthExpiredException(url?.let { originOf(it) })
    }

    /** Fetch site title + favicon URL from homepage; validates it looks like a Halo site. */
    suspend fun probeSite(base: String): Site = withContext(Dispatchers.IO) {
        val c = exec(reqBuilder(base, accept = "text/html").build())
        if (c.code !in 200..399) throw ApiException("无法访问该地址（${c.code}）")
        val html = c.body
        val title = Regex("<title>([^<]*)</title>").find(html)?.groupValues?.get(1)?.trim()
            ?: throw ApiException("该地址不像一个博客站点")
        // Confirm Halo by its public content API shape.
        val check = exec(reqBuilder("$base/apis/api.content.halo.run/v1alpha1/posts?page=1&size=1").build())
        if (check.code != 200) throw ApiException("未检测到 Halo 接口，请确认是 Halo 博客地址")
        Site(base, title, "")
    }

    // Generic build: no site is prefilled and no theme is assumed. Try the
    // standard favicon first, then the Hao theme logo as a fallback.
    fun faviconUrls(base: String): List<String> = listOf(
        "$base/favicon.ico",
        "$base/themes/theme-hao/assets/images/hao-logo.jpg"
    )

    /** Halo login page encrypts the password client-side with RSA (JSEncrypt,
     *  PKCS#1 v1.5) using the publicKey embedded in the page; plaintext is
     *  rejected as invalid-credential (401). Mirror that here. */
    private fun encryptPassword(html: String, password: String): String {
        val pub = Regex("const publicKey = \"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?.replace("\\/", "/") ?: return password
        val key = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.decode(pub, Base64.DEFAULT)))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return Base64.encodeToString(cipher.doFinal(password.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    /** Form login: GET /login for CSRF + RSA public key + cookies, POST
     *  RSA-encrypted credentials. Returns session cookie header value.
     *  Password is used once, never stored. */
    suspend fun login(base: String, username: String, password: String): String =
        withContext(Dispatchers.IO) { loginSync(base, username, password) }

    private fun loginSync(base: String, username: String, password: String): String {
        val get = exec(reqBuilder("$base/login", accept = "text/html").build())
        val html = get.body
        if (get.code != 200) throw ApiException("登录页打不开（${get.code}）")
        val csrf = Regex("name=\"_csrf\"[^>]*value=\"([^\"]*)\"").find(html)?.groupValues?.get(1)
            ?: throw ApiException("登录页缺少校验信息")
        val cookies = mutableMapOf<String, String>()
        fun collect(c: Resp) {
            c.headers.values("Set-Cookie").forEach { h ->
                val pair = h.substringBefore(';')
                val i = pair.indexOf('=')
                if (i > 0) cookies[pair.substring(0, i).trim()] = pair.substring(i + 1).trim()
            }
        }
        collect(get)
        val body = listOf(
            "username" to username, "password" to encryptPassword(html, password),
            "_csrf" to csrf, "remember-me" to "true"
        ).joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }
        val post = exec(reqBuilder("$base/login",
            cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }, accept = "text/html")
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType())).build())
        val respBody = post.body
        collect(post)
        val location = post.headers["Location"] ?: ""
        return when {
            location.contains("error=invalid-credential") -> throw ApiException("用户名或密码不正确")
            location.contains("error") -> throw ApiException("登录失败，请稍后重试")
            post.code == 401 -> throw ApiException(
                try { JSONObject(respBody).optString("detail").ifBlank { "用户名或密码不正确" } }
                catch (e: Exception) { "用户名或密码不正确" })
            post.code in 300..399 -> cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                .also { latestCookies[originOf(base)] = it }
            else -> throw ApiException("登录失败（${post.code}）")
        }
    }

    private fun getJson(url: String, cookie: String?): JSONObject {
        // Reads retry transient network failures too (proxy/VPN drops):
        // a single dropped GET must not surface as 连不上博客.
        var lastError: Exception? = null
        var recovered = false
        repeat(3) { attempt ->
            try {
                val c = exec(reqBuilder(url, cookie).build())
                checkAuth(c, url)
                if (c.code != 200) throw ApiException("请求失败（${c.code}）", c.code)
                return JSONObject(c.body)
            } catch (e: AuthExpiredException) {
                if (!recovered && cookie != null && recoverSession(originOf(url)))
                    recovered = true else throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) Thread.sleep(600L * (attempt + 1))
            }
        }
        throw ApiException(friendlyError(lastError ?: IOException("network")))
    }

    private fun parsePosts(json: JSONObject): List<PostItem> {
        val items = json.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map { i ->
            val o = items.getJSONObject(i)
            // Console API wraps each entry as {post:{spec,status,...},stats,...};
            // public content API returns spec/status at top level. Unwrap both.
            val post = o.optJSONObject("post") ?: o
            val spec = post.optJSONObject("spec") ?: JSONObject()
            val status = post.optJSONObject("status") ?: JSONObject()
            val stats = o.optJSONObject("stats") ?: JSONObject()
            fun strList(key: String): List<String> {
                val a = spec.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
            }
            PostItem(
                name = post.optJSONObject("metadata")?.optString("name") ?: "",
                title = spec.optString("title").ifBlank { "无标题" },
                slug = spec.optString("slug"),
                phase = status.optString("phase", if (spec.optBoolean("publish")) "PUBLISHED" else "DRAFT"),
                publishTime = spec.optString("publishTime").take(10),
                excerpt = status.optString("excerpt"),
                visits = stats.optInt("visit"),
                comments = stats.optInt("comment"),
                categories = strList("categories"), tags = strList("tags"),
                deleted = spec.optBoolean("deleted"),
                visible = spec.optString("visible", "PUBLIC").ifBlank { "PUBLIC" },
                hasUnpublishedChanges = spec.optString("releaseSnapshot").isNotBlank() &&
                    spec.optString("headSnapshot") != spec.optString("releaseSnapshot")
            )
        }
    }

    /** Post list; filters mirror the Halo console (keyword search,
     *  published labelSelector, spec.categories/spec.tags fieldSelector). */
    suspend fun posts(base: String, cookie: String, page: Int = 1, size: Int = 20,
                      keyword: String = "", published: Boolean? = null,
                      category: String? = null, tag: String? = null):
            Pair<Int, List<PostItem>> = withContext(Dispatchers.IO) {
        val q = StringBuilder(
            "$base/apis/api.console.halo.run/v1alpha1/posts?page=$page&size=$size")
        if (keyword.isNotBlank()) q.append("&keyword=").append(URLEncoder.encode(keyword, "UTF-8"))
        if (published != null) q.append("&labelSelector=").append(
            URLEncoder.encode("content.halo.run/published=$published", "UTF-8"))
        if (!category.isNullOrBlank()) q.append("&fieldSelector=").append(
            URLEncoder.encode("spec.categories=$category", "UTF-8"))
        if (!tag.isNullOrBlank()) q.append("&fieldSelector=").append(
            URLEncoder.encode("spec.tags=$tag", "UTF-8"))
        val json = getJson(q.toString(), cookie)
        json.optInt("total") to parsePosts(json)
    }

    private fun totalOf(url: String, cookie: String): Int =
        try { getJson(url, cookie).optInt("total") }
        catch (e: AuthExpiredException) { throw e }
        catch (e: Exception) { 0 }

    suspend fun overview(base: String, cookie: String): Overview = withContext(Dispatchers.IO) {
        val (postTotal, recent) = posts(base, cookie, 1, 5)
        val comments = totalOf("$base/apis/api.console.halo.run/v1alpha1/comments?page=1&size=1", cookie)
        val attachments = totalOf("$base/apis/storage.halo.run/v1alpha1/attachments?page=1&size=1", cookie)
        val visits = try {
            val pub = getJson("$base/apis/api.content.halo.run/v1alpha1/posts?page=1&size=50", null)
            parsePosts(pub).sumOf { it.visits }
        } catch (e: Exception) { recent.sumOf { it.visits } }
        Overview(postTotal, comments, attachments, visits, recent)
    }

    // ---- Write APIs (console) ----
    // Session-cookie auth needs the XSRF token echoed back as a header.
    private fun xsrf(cookie: String): String? =
        cookie.split(";").map { it.trim() }.firstOrNull { it.startsWith("XSRF-TOKEN=") }
            ?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") }

    /** Map raw network exceptions to plain Chinese the pill can show. */
    fun friendlyError(e: Exception): String = when (e) {
        // Never leak coroutine internals to the user (v0.2.5 screenshot:
        // "The coroutine was canceled because it left the composition").
        is CancellationException -> "操作被中断，草稿已保留，点重试"
        is AuthExpiredException -> "登录已过期，正在回到登录页"
        is ApiException -> e.message ?: "操作失败"
        is SocketTimeoutException -> "网络超时，草稿已保留，点重试"
        is SocketException -> "网络连接中断，草稿已保留；开着代理的话换个节点或关掉再点重试"
        is UnknownHostException -> "连不上博客：检查网络，或关掉/换个代理节点后重试"
        is SSLException -> "安全连接失败，请检查网络后重试"
        is IOException -> "网络异常，草稿已保留，点重试"
        else -> e.message ?: "操作失败，草稿已保留"
    }

    /** Turn Halo schema-violation details like
     *  "[/spec/title: must be at least 1 characters long, ...] of schema ..."
     *  into plain Chinese naming the field, instead of showing raw paths
     *  that get truncated in the pill (v0.2.7 screenshot). */
    private fun translateServerDetail(detail: String): String {
        when {
            detail.contains("configMapName is blank") ->
                return "这个主题/插件没有可编辑的设置项"
            detail.contains("Old password is incorrect") ->
                return "原密码不正确，请重新输入"
            detail.contains("display name is restricted", ignoreCase = true) ->
                return "这个显示名称被系统保留了，换一个试试"
            detail.contains("Theme not found") -> return "主题不存在，可能已被删除"
            detail.contains("Access Denied") || detail.contains("AccessDenied") ->
                return "当前账号没有权限做这个操作"
        }
        val fields = mapOf(
            "title" to "文章标题", "slug" to "链接名（slug）", "displayName" to "名称",
            "visible" to "可见性", "cover" to "封面图", "excerpt" to "摘要",
            "categories" to "分类", "tags" to "标签", "publish" to "发布状态"
        )
        val hits = Regex("/spec/(\\w+): ([^,\\]]+)").findAll(detail).toList()
        if (hits.isEmpty()) return detail
        return hits.joinToString("；") { m ->
            val label = fields[m.groupValues[1]] ?: m.groupValues[1]
            val reason = m.groupValues[2].trim()
            when {
                reason.contains("at least 1") || reason.contains("must not be blank") ->
                    "$label 不能为空"
                reason.contains("required") -> "$label 是必填项"
                else -> "$label 不符合要求（$reason）"
            }
        }
    }

    private fun requestJson(method: String, url: String, cookie: String, body: JSONObject?): JSONObject {
        // Transient connection aborts (tunnel/NAT closing sockets) are
        // retried on a fresh connection with backoff. PUT publish/update
        // are idempotent; POST create reuses the same slug, so a duplicate
        // attempt after a lost response is rejected by the server instead
        // of creating a second article.
        var lastError: Exception? = null
        var recovered = false
        repeat(3) { attempt ->
            try {
                return requestJsonOnce(method, url, cookie, body)
            } catch (e: AuthExpiredException) {
                if (!recovered && recoverSession(originOf(url)))
                    recovered = true else throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) Thread.sleep(600L * (attempt + 1))
            }
        }
        throw ApiException(friendlyError(lastError ?: IOException("network")))
    }

    private fun requestJsonOnce(method: String, url: String, cookie: String, body: JSONObject?): JSONObject {
        val builder = reqBuilder(url, cookie)
        xsrf(cookie)?.let { builder.header("X-XSRF-TOKEN", it) }
        val jsonType = "application/json".toMediaType()
        when {
            body != null -> builder.method(method, body.toString().toRequestBody(jsonType))
            method == "PUT" || method == "POST" ->
                builder.method(method, ByteArray(0).toRequestBody(jsonType))
            else -> builder.method(method, null)
        }
        val c = exec(builder.build())
        val text = c.body
        checkAuth(c, url)
        if (c.code !in 200..299) {
            val detail = try {
                val o = JSONObject(text)
                o.optString("detail").ifBlank { o.optString("title") }
            } catch (e: Exception) { "" }
            throw ApiException(
                if (detail.isBlank()) "请求失败（${c.code}），草稿已保留"
                else "服务器拒绝了这次操作：${translateServerDetail(detail)}（草稿已保留）",
                c.code
            )
        }
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun getJsonArray(url: String, cookie: String): JSONArray {
        val c = exec(reqBuilder(url, cookie).build())
        checkAuth(c, url)
        if (c.code != 200) throw ApiException("请求失败（${c.code}）")
        return JSONArray(c.body)
    }

    suspend fun categories(base: String, cookie: String): List<Taxon> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Taxon>()
        fun walk(nodes: JSONArray) {
            for (i in 0 until nodes.length()) {
                val node = nodes.optJSONObject(i) ?: continue
                val cat = node.optJSONObject("category") ?: node
                val name = cat.optJSONObject("metadata")?.optString("name") ?: ""
                val display = cat.optJSONObject("spec")?.optString("displayName") ?: ""
                if (name.isNotBlank()) out += Taxon(name, display.ifBlank { name })
                node.optJSONArray("children")?.let { walk(it) }
            }
        }
        walk(getJsonArray("$base/apis/api.console.halo.run/v1alpha1/categories/-/tree", cookie))
        out
    }

    suspend fun tags(base: String, cookie: String): List<Taxon> = withContext(Dispatchers.IO) {
        val json = getJson("$base/apis/api.console.halo.run/v1alpha1/tags?page=1&size=100", cookie)
        val items = json.optJSONArray("items") ?: JSONArray()
        (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            val tag = o.optJSONObject("tag") ?: o
            val name = tag.optJSONObject("metadata")?.optString("name") ?: ""
            val display = tag.optJSONObject("spec")?.optString("displayName") ?: ""
            if (name.isBlank()) null else Taxon(name, display.ifBlank { name })
        }
    }

    private fun slugify(displayName: String, fallbackPrefix: String): String {
        val slug = displayName.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return slug.ifBlank { fallbackPrefix + System.currentTimeMillis().toString(36) }
    }

    /** Create a category via the extension API; returns it for auto-select. */
    suspend fun createCategory(base: String, cookie: String, displayName: String): Taxon =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("apiVersion", "content.halo.run/v1alpha1")
                .put("kind", "Category")
                .put("metadata", JSONObject().put("name", "").put("generateName", "category-"))
                .put("spec", JSONObject()
                    .put("displayName", displayName.trim())
                    .put("slug", slugify(displayName, "category-"))
                    .put("description", "").put("cover", "").put("template", "")
                    .put("priority", 0).put("children", JSONArray()))
            val resp = requestJson("POST", "$base/apis/content.halo.run/v1alpha1/categories", cookie, body)
            val name = resp.optJSONObject("metadata")?.optString("name") ?: ""
            if (name.isBlank()) throw ApiException("分类创建成功但未返回标识")
            Taxon(name, displayName.trim())
        }

    /** Create a tag via the extension API; returns it for auto-select. */
    suspend fun createTag(base: String, cookie: String, displayName: String): Taxon =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("apiVersion", "content.halo.run/v1alpha1")
                .put("kind", "Tag")
                .put("metadata", JSONObject().put("name", "").put("generateName", "tag-"))
                .put("spec", JSONObject()
                    .put("displayName", displayName.trim())
                    .put("slug", slugify(displayName, "tag-"))
                    .put("color", "#007AFF").put("cover", ""))
            val resp = requestJson("POST", "$base/apis/content.halo.run/v1alpha1/tags", cookie, body)
            val name = resp.optJSONObject("metadata")?.optString("name") ?: ""
            if (name.isBlank()) throw ApiException("标签创建成功但未返回标识")
            Taxon(name, displayName.trim())
        }

    /** Full post + head content for editing. */
    suspend fun postDetail(base: String, cookie: String, item: PostItem,
                           requirePostJson: Boolean = false): PostDetail =
        withContext(Dispatchers.IO) {
            val postJson = try {
                getJson("$base/apis/content.halo.run/v1alpha1/posts/${item.name}", cookie)
            } catch (e: AuthExpiredException) { throw e }
            catch (e: Exception) { if (requirePostJson) throw e else null }
            val head = getJson(
                "$base/apis/api.console.halo.run/v1alpha1/posts/${item.name}/head-content", cookie)
            val contentObj = head.optJSONObject("content") ?: head
            // Title/slug/categories/tags must come from the fetched post
            // spec, not the list item: the publish fallback calls this with
            // a stub item (blank title), and trusting the stub re-saved the
            // article with an empty title -> 400 [/spec/title: must be at
            // least 1 characters long] (v0.2.7 screenshot, reproduced locally).
            val spec = postJson?.optJSONObject("spec")
            fun specList(key: String): List<String>? =
                spec?.optJSONArray(key)?.let { a ->
                    (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }
                }
            PostDetail(
                name = item.name,
                title = spec?.optString("title")?.ifBlank { null } ?: item.title,
                slug = spec?.optString("slug")?.ifBlank { null } ?: item.slug,
                phase = postJson?.optJSONObject("status")?.optString("phase")
                    ?.ifBlank { null } ?: item.phase,
                categories = specList("categories") ?: item.categories,
                tags = specList("tags") ?: item.tags,
                raw = contentObj.optString("raw"), content = contentObj.optString("content"),
                rawType = contentObj.optString("rawType", "html"),
                postJson = postJson,
                deleted = spec?.optBoolean("deleted") ?: item.deleted
            )
        }

    private fun postPayload(
        detail: PostDetail?, title: String, slug: String,
        categories: List<String>, tags: List<String>,
        raw: String, content: String, rawType: String,
        settings: PostSettings = PostSettings()
    ): JSONObject {
        val post = detail?.postJson?.let { JSONObject(it.toString()) } ?: JSONObject()
            .put("apiVersion", "content.halo.run/v1alpha1")
            .put("kind", "Post")
            .put("metadata", JSONObject().put("name", "").put("generateName", "post-"))
            .put("spec", JSONObject())
        val spec = post.optJSONObject("spec") ?: JSONObject().also { post.put("spec", it) }
        // Never blank out an existing title/slug: Halo schema requires
        // both at least 1 character (console always sends the full spec).
        if (title.isNotBlank() || spec.optString("title").isBlank()) spec.put("title", title)
        if (slug.isNotBlank() || spec.optString("slug").isBlank()) spec.put("slug", slug)
        if (!spec.has("template")) spec.put("template", "")
        if (!spec.has("cover")) spec.put("cover", "")
        // Saving/publishing from the app means "this article should
        // exist on the server": always clear the recycle-bin flag.
        // Root cause of the multi-version publish failure: the
        // article was in the server recycle bin (spec.deleted=true,
        // verified via MCP recycled list) and publish kept 500ing
        // while the payload preserved deleted=true.
        spec.put("deleted", false)
        // A recycled post may carry publish=true from failed publish
        // attempts; restoring it as-is would auto-publish via the
        // reconciler (locally verified). Sync/restore lands as a
        // server DRAFT; the user publishes explicitly.
        if (detail?.deleted == true) spec.put("publish", false)
        if (!spec.has("pinned")) spec.put("pinned", false)
        if (!spec.has("allowComment")) spec.put("allowComment", true)
        if (!spec.has("visible")) spec.put("visible", "PUBLIC")
        // Schema-required (Halo 2.28): omitting publish on create -> 400 Schema Violation.
        if (!spec.has("publish")) spec.put("publish", false)
        if (!spec.has("priority")) spec.put("priority", 0)
        if (!spec.has("excerpt")) spec.put("excerpt",
            JSONObject().put("autoGenerate", true).put("raw", ""))
        spec.put("cover", settings.cover)
        spec.put("pinned", settings.pinned)
        spec.put("allowComment", settings.allowComment)
        spec.put("visible", settings.visible)
        spec.put("excerpt", JSONObject()
            .put("autoGenerate", settings.excerptAuto)
            .put("raw", if (settings.excerptAuto) "" else settings.excerptRaw))
        spec.put("categories", JSONArray(categories))
        spec.put("tags", JSONArray(tags))
        if (!spec.has("htmlMetas")) spec.put("htmlMetas", JSONArray())
        return JSONObject()
            .put("post", post)
            .put("content", JSONObject()
                .put("raw", raw).put("content", content).put("rawType", rawType))
    }

    /** Create (detail == null) or update a post as draft content. Returns metadata.name. */
    suspend fun savePost(
        base: String, cookie: String, detail: PostDetail?,
        title: String, slug: String, categories: List<String>, tags: List<String>,
        raw: String, content: String, rawType: String,
        settings: PostSettings = PostSettings()
    ): String = withContext(Dispatchers.IO) {
        if (detail == null) {
            val payload = postPayload(null, title, slug, categories, tags, raw, content, rawType, settings)
            val resp = requestJson("POST", "$base/apis/api.console.halo.run/v1alpha1/posts", cookie, payload)
            return@withContext resp.optJSONObject("metadata")?.optString("name")?.ifBlank { null }
                ?: throw ApiException("保存成功但未返回文章标识")
        }
        // Update like the Halo console: PUT {post, content} to the console
        // endpoint. The server reconciler bumps metadata.version right
        // after saves, so a PUT can 409 on a stale version (reproduced
        // locally); refetch the fresh post object and retry, keeping the
        // caller's title/content (blank title/slug fall back to spec).
        val detailName = detail.name
        var current: PostDetail = detail
        var lastError: ApiException? = null
        repeat(3) { attempt ->
            try {
                val payload = postPayload(current,
                    title.ifBlank { current.title }, slug.ifBlank { current.slug },
                    categories, tags, raw, content, rawType, settings)
                val resp = requestJson("PUT",
                    "$base/apis/api.console.halo.run/v1alpha1/posts/$detailName", cookie, payload)
                return@withContext resp.optJSONObject("metadata")?.optString("name")
                    ?.ifBlank { detailName } ?: detailName
            } catch (e: ApiException) {
                if (e.code != 409) throw e
                lastError = e
                if (attempt < 2) {
                    Thread.sleep(700L * (attempt + 1))
                    current = postDetail(base, cookie,
                        PostItem(detailName, current.title, current.slug, current.phase,
                            "", "", 0, 0, current.categories, current.tags))
                }
            }
        }
        throw lastError ?: ApiException("保存失败，草稿已保留，点重试")
    }

    /** Current phase of a post, or null when it cannot be read. */
    suspend fun postPhase(base: String, cookie: String, name: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val json = getJson("$base/apis/content.halo.run/v1alpha1/posts/$name", cookie)
                json.optJSONObject("status")?.optString("phase")
            } catch (e: AuthExpiredException) { throw e }
            catch (e: Exception) { null }
        }

    suspend fun publishPost(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            // NEVER early-return on PUBLISHED: editing a published post
            // saves a new head, phase stays PUBLISHED, and the old code
            // returned here so release/excerpt/预览 stayed on the old
            // version forever (老大:「我已经点过了发布」摘要还是旧版).
            // Recycle-bin check: publishing a deleted post 500s forever
            // (the 测试 article sat in the recycle bin for six versions).
            // Restore it first by re-saving with deleted=false.
            val existing = try {
                postDetail(base, cookie,
                    PostItem(name, "", "", "DRAFT", "", "", 0, 0),
                    requirePostJson = true)
            } catch (e: AuthExpiredException) { throw e }
            catch (e: ApiException) {
                if (e.code == 404) throw ApiException(
                    "服务器上找不到这篇文章（可能已被彻底删除），本地内容还在，点重试会重新同步创建", 404)
                null
            } catch (e: Exception) { null }
            if (existing != null && existing.deleted) {
                diag("publish $name: 文章在回收站，先恢复再发布")
                savePost(base, cookie, existing, existing.title, existing.slug,
                    existing.categories, existing.tags, existing.raw,
                    existing.content, existing.rawType,
                    PostSettings.fromPostJson(existing.postJson))
                diag("publish $name: 已从回收站恢复")
            }
            try {
                requestJson("PUT",
                    "$base/apis/api.console.halo.run/v1alpha1/posts/$name/publish", cookie, null)
            } catch (e: AuthExpiredException) { throw e }
            catch (e: ApiException) {
                // Only a server 5xx gets the re-save fallback (stale /
                // inconsistent draft snapshot). 4xx and network errors
                // surface as-is; re-saving would mask the real error.
                if (e.code !in 500..599) throw e
                val detail = try {
                    postDetail(base, cookie,
                        PostItem(name, "", "", "DRAFT", "", "", 0, 0),
                        requirePostJson = true)
                } catch (fetch: AuthExpiredException) { throw fetch }
                catch (fetch: Exception) {
                    // Cannot read the article back: abort the fallback and
                    // keep the original publish error, never re-save
                    // guessed/empty data over the article.
                    throw e
                }
                if (detail.postJson == null || detail.title.isBlank()) throw e
                try {
                    savePost(base, cookie, detail, detail.title, detail.slug,
                        detail.categories, detail.tags, detail.raw, detail.content,
                        detail.rawType, PostSettings.fromPostJson(detail.postJson))
                    requestJson("PUT",
                        "$base/apis/api.console.halo.run/v1alpha1/posts/$name/publish", cookie, null)
                } catch (retry: AuthExpiredException) { throw retry }
                catch (retry: ApiException) {
                    if (retry.code in 500..599) {
                        // Still 5xx after a clean re-save: the draft itself
                        // is likely damaged. Offer the rebuild path with
                        // the freshly read content; old draft stays put.
                        throw PublishNeedsRebuildException(
                            RebuildCandidate(name, detail.title, detail.slug,
                                detail.categories, detail.tags, detail.raw,
                                detail.content, detail.rawType,
                                PostSettings.fromPostJson(detail.postJson)), retry)
                    }
                    throw retry
                }
            }
            // Confirm the RELEASE actually moved to the latest head
            // (phase alone stays PUBLISHED for edited posts and proved
            // nothing). Poll head==release; retry publish once if the
            // reconciler has not picked it up.
            suspend fun releaseCurrent(): Boolean = try {
                val spec = getJson(
                    "$base/apis/content.halo.run/v1alpha1/posts/$name", cookie)
                    .optJSONObject("spec")
                val head = spec?.optString("headSnapshot") ?: ""
                val release = spec?.optString("releaseSnapshot") ?: ""
                head.isNotBlank() && head == release &&
                    postPhase(base, cookie, name) == "PUBLISHED"
            } catch (e: AuthExpiredException) { throw e }
            catch (e: Exception) { false }
            var confirmed = false
            for (round in 0..1) {
                repeat(10) {
                    if (releaseCurrent()) { confirmed = true; return@repeat }
                    Thread.sleep(500)
                }
                if (confirmed) break
                if (round == 0) {
                    diag("publish $name: release 未跟上 head，重发 publish")
                    requestJson("PUT",
                        "$base/apis/api.console.halo.run/v1alpha1/posts/$name/publish",
                        cookie, null)
                }
            }
            if (!confirmed)
                throw ApiException("服务器没有确认发布到最新版本，草稿已保留，点重试")
        }
    }

    /** User-confirmed repair for a damaged draft: create a fresh post
     *  from the same title/body/categories/tags and publish it. The old
     *  draft is kept untouched. Slug collisions get a dated suffix.
     *  Returns the new post's metadata.name. */
    suspend fun rebuildPublish(base: String, cookie: String,
                               candidate: RebuildCandidate): String =
        withContext(Dispatchers.IO) {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                .format(java.util.Date())
            // Server does NOT reject duplicate slugs (locally verified:
            // two PUBLISHED posts can share one), so the rebuild must
            // dedupe itself: old draft keeps its slug, rebuilt post gets
            // a dated suffix.
            val slugs = if (candidate.slug.isBlank()) listOf("post-$stamp")
                else listOf("${candidate.slug}-rebuilt-$stamp")
            var lastError: ApiException? = null
            for (slug in slugs) {
                try {
                    val newName = savePost(base, cookie, null, candidate.title, slug,
                        candidate.categories, candidate.tags, candidate.raw,
                        candidate.content, candidate.rawType, candidate.settings)
                    publishPost(base, cookie, newName)
                    return@withContext newName
                } catch (e: AuthExpiredException) { throw e }
                catch (e: ApiException) { lastError = e }
            }
            throw lastError ?: ApiException("重建发布失败，旧草稿已保留，点重试")
        }

    suspend fun unpublishPost(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/posts/$name/unpublish", cookie, null)
            // Response phase lags (still PUBLISHED); poll until DRAFT.
            repeat(10) {
                if (postPhase(base, cookie, name) == "DRAFT") return@withContext
                Thread.sleep(500)
            }
        }
    }

    suspend fun deletePost(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            // PUT recycle moves to the recycle bin. DELETE on the
            // extension API is PERMANENT (locally verified: gone in
            // ~2s), which is not what 清除草稿 should do.
            try {
                requestJson("PUT",
                    "$base/apis/api.console.halo.run/v1alpha1/posts/$name/recycle",
                    cookie, null)
            } catch (e: ApiException) {
                if (e.code != 404) throw e // already gone = deleted
            }
        }
    }

    /** Change only spec.visible, preserving the server's current
     *  title/content/settings (editor top bar + long-press menu). */
    suspend fun setPostVisibility(base: String, cookie: String,
                                  item: PostItem, visible: String) {
        val detail = postDetail(base, cookie, item, requirePostJson = true)
        savePost(base, cookie, detail, detail.title, detail.slug,
            detail.categories, detail.tags, detail.raw, detail.content,
            detail.rawType,
            PostSettings.fromPostJson(detail.postJson).copy(visible = visible))
        diag("visibility: ${item.name} -> $visible")
    }

    /** Attachment groups (文件夹) for upload picker + 附件 Tab. */
    suspend fun attachmentGroups(base: String, cookie: String): List<AttachmentGroup> =
        withContext(Dispatchers.IO) {
            val items = getJson("$base/apis/storage.halo.run/v1alpha1/groups?page=1&size=100", cookie)
                .optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optJSONObject("metadata")?.optString("name") ?: ""
                val display = o.optJSONObject("spec")?.optString("displayName") ?: ""
                if (name.isBlank()) null else AttachmentGroup(name, display.ifBlank { name })
            }
        }

    suspend fun createAttachmentGroup(base: String, cookie: String,
                                      displayName: String): AttachmentGroup =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("apiVersion", "storage.halo.run/v1alpha1")
                .put("kind", "Group")
                .put("metadata", JSONObject().put("generateName", "group-"))
                .put("spec", JSONObject().put("displayName", displayName).put("priority", 0))
            val o = requestJson("POST",
                "$base/apis/storage.halo.run/v1alpha1/groups", cookie, body)
            AttachmentGroup(
                o.optJSONObject("metadata")?.optString("name") ?: "",
                o.optJSONObject("spec")?.optString("displayName") ?: displayName)
        }

    /** Storage policies for system attachment settings picker. */
    suspend fun attachmentPolicies(base: String, cookie: String): List<Taxon> =
        withContext(Dispatchers.IO) {
            val items = getJson("$base/apis/storage.halo.run/v1alpha1/policies?page=1&size=100", cookie)
                .optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optJSONObject("metadata")?.optString("name") ?: ""
                val display = o.optJSONObject("spec")?.optString("displayName") ?: ""
                if (name.isBlank()) null else Taxon(name, display.ifBlank { name })
            }
        }

    /** Default storage policy name; upload requires policyName. */
    suspend fun defaultPolicyName(base: String, cookie: String): String? =
        withContext(Dispatchers.IO) {
            val items = getJson("$base/apis/storage.halo.run/v1alpha1/policies?page=1&size=100", cookie)
                .optJSONArray("items") ?: JSONArray()
            var first: String? = null
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val meta = o.optJSONObject("metadata") ?: continue
                val name = meta.optString("name")
                if (first == null && name.isNotBlank()) first = name
                val ann = meta.optJSONObject("annotations")
                if (ann?.optString("storage.halo.run/is-default-policy") == "true")
                    return@withContext name
            }
            first
        }

    suspend fun listAttachments(base: String, cookie: String): List<AttachmentItem> =
        withContext(Dispatchers.IO) {
            val items = getJson(
                "$base/apis/storage.halo.run/v1alpha1/attachments?page=1&size=100" +
                "&sort=metadata.creationTimestamp,desc", cookie)
                .optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val spec = o.optJSONObject("spec") ?: JSONObject()
                val permalink = o.optJSONObject("status")?.optString("permalink") ?: ""
                AttachmentItem(
                    o.optJSONObject("metadata")?.optString("name") ?: "",
                    spec.optString("displayName"),
                    if (permalink.startsWith("http") || permalink.isBlank()) permalink
                    else base + permalink,
                    spec.optString("mediaType"), spec.optLong("size"),
                    spec.optString("groupName"))
            }
        }

    suspend fun renameAttachment(base: String, cookie: String,
                                 name: String, displayName: String) {
        withContext(Dispatchers.IO) {
            val url = "$base/apis/storage.halo.run/v1alpha1/attachments/$name"
            val o = getJson(url, cookie)
            o.optJSONObject("spec")?.put("displayName", displayName)
            requestJson("PUT", url, cookie, o)
        }
    }

    // ---- Milestone 3 APIs (v0.3.0) ----
    // Endpoints verified against halo-dev/halo source (ui/packages/
    // api-client generated clients + console UI usage, 2026-12-28):
    // comments console list/reply, extension PATCH/DELETE for approve/
    // delete (console does exactly this), singlepages console CRUD +
    // publish, extension PATCH spec.deleted for page delete, category
    // position endpoint for hierarchy, storage extension for groups/
    // attachments. No local Halo instance was available this round, so
    // these are source-verified, not live-verified; diag log records
    // every call (method/path/status) for on-device diagnosis.
    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** JSON Patch (application/json-patch+json), as the Halo console
     *  uses for approve/delete flags on extension resources. */
    private fun patchJson(url: String, cookie: String, ops: JSONArray): JSONObject {
        var lastError: Exception? = null
        var recovered = false
        repeat(3) { attempt ->
            try {
                val builder = reqBuilder(url, cookie)
                xsrf(cookie)?.let { builder.header("X-XSRF-TOKEN", it) }
                builder.method("PATCH", ops.toString()
                    .toRequestBody("application/json-patch+json".toMediaType()))
                val c = exec(builder.build())
                checkAuth(c, url)
                if (c.code !in 200..299) {
                    val detail = try { JSONObject(c.body).optString("detail") }
                        catch (e: Exception) { "" }
                    throw ApiException(
                        if (detail.isBlank()) "请求失败（${c.code}）"
                        else "服务器拒绝了这次操作：${translateServerDetail(detail)}", c.code)
                }
                return if (c.body.isBlank()) JSONObject() else JSONObject(c.body)
            } catch (e: AuthExpiredException) {
                if (!recovered && recoverSession(originOf(url))) recovered = true else throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < 2) Thread.sleep(600L * (attempt + 1))
            }
        }
        throw ApiException(friendlyError(lastError ?: IOException("network")))
    }

    private fun patchOp(path: String, value: Any): JSONObject =
        JSONObject().put("op", "add").put("path", path).put("value", value)

    private fun stripHtml(html: String): String = html
        .replace(Regex("(?is)<br\\s*/?>"), "\n")
        .replace(Regex("(?is)</p>"), "\n")
        .replace(Regex("(?s)<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .trim()

    // ---- Comments ----
    suspend fun comments(base: String, cookie: String, page: Int = 1, size: Int = 20,
                         approved: Boolean? = null): Pair<Int, List<CommentItem>> =
        withContext(Dispatchers.IO) {
            val q = StringBuilder("$base/apis/api.console.halo.run/v1alpha1/comments?page=$page&size=$size")
            if (approved != null) q.append("&approved=$approved")
            val json = getJson(q.toString(), cookie)
            val items = json.optJSONArray("items") ?: JSONArray()
            val list = (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val comment = o.optJSONObject("comment") ?: o
                val spec = comment.optJSONObject("spec") ?: JSONObject()
                val owner = o.optJSONObject("owner") ?: JSONObject()
                val subject = o.optJSONObject("subject")
                val subjectTitle = subject?.optJSONObject("spec")?.optString("title") ?: ""
                CommentItem(
                    name = comment.optJSONObject("metadata")?.optString("name") ?: "",
                    author = owner.optString("displayName")
                        .ifBlank { spec.optJSONObject("owner")?.optString("displayName") ?: "" }
                        .ifBlank { "访客" },
                    avatar = owner.optString("avatar"),
                    text = stripHtml(spec.optString("content")
                        .ifBlank { spec.optString("raw") }),
                    approved = spec.optBoolean("approved"),
                    creationTime = spec.optString("creationTime"),
                    subjectTitle = subjectTitle,
                    replyCount = comment.optJSONObject("status")?.optInt("replyCount") ?: 0,
                    pendingReplyCount = comment.optJSONObject("status")
                        ?.optInt("pendingReplyCount") ?: 0
                )
            }.filter { it.name.isNotBlank() }
            json.optInt("total") to list
        }

    suspend fun approveComment(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            val now = java.time.Instant.now().toString()
            patchJson("$base/apis/content.halo.run/v1alpha1/comments/$name", cookie,
                JSONArray().put(patchOp("/spec/approved", true))
                    .put(patchOp("/spec/approvedTime", now)))
            diag("comment approve $name")
        }
    }

    suspend fun deleteComment(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/content.halo.run/v1alpha1/comments/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("comment delete $name")
        }
    }

    /** Admin reply via console endpoint; server auto-approves the
     *  comment and the reply (halo ReplyServiceImpl). */
    suspend fun replyToComment(base: String, cookie: String, name: String, text: String) {
        withContext(Dispatchers.IO) {
            val html = "<p>" + text.trim()
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\n", "<br>") + "</p>"
            val body = JSONObject().put("raw", text.trim()).put("content", html)
                .put("allowNotification", true)
            requestJson("POST",
                "$base/apis/api.console.halo.run/v1alpha1/comments/$name/reply", cookie, body)
            diag("comment reply $name")
        }
    }

    suspend fun commentReplies(base: String, cookie: String,
                               commentName: String): List<ReplyItem> =
        withContext(Dispatchers.IO) {
            // Console UI lists replies with the commentName query param.
            val json = getJson("$base/apis/api.console.halo.run/v1alpha1/replies" +
                "?page=1&size=100&commentName=" + enc(commentName), cookie)
            val items = json.optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                val o = items.optJSONObject(i) ?: return@mapNotNull null
                val reply = o.optJSONObject("reply") ?: o
                val spec = reply.optJSONObject("spec") ?: JSONObject()
                val owner = o.optJSONObject("owner") ?: JSONObject()
                ReplyItem(
                    name = reply.optJSONObject("metadata")?.optString("name") ?: "",
                    author = owner.optString("displayName")
                        .ifBlank { spec.optJSONObject("owner")?.optString("displayName") ?: "" }
                        .ifBlank { "访客" },
                    avatar = owner.optString("avatar"),
                    text = stripHtml(spec.optString("content")
                        .ifBlank { spec.optString("raw") }),
                    approved = spec.optBoolean("approved"),
                    creationTime = spec.optString("creationTime")
                )
            }.filter { it.name.isNotBlank() }
        }

    suspend fun approveReply(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            val now = java.time.Instant.now().toString()
            patchJson("$base/apis/content.halo.run/v1alpha1/replies/$name", cookie,
                JSONArray().put(patchOp("/spec/approved", true))
                    .put(patchOp("/spec/approvedTime", now)))
            diag("reply approve $name")
        }
    }

    suspend fun deleteReply(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/content.halo.run/v1alpha1/replies/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("reply delete $name")
        }
    }

    // ---- Attachments (full management) ----
    private fun parseAttachment(base: String, o: JSONObject): AttachmentItem {
        val spec = o.optJSONObject("spec") ?: JSONObject()
        val permalink = o.optJSONObject("status")?.optString("permalink") ?: ""
        return AttachmentItem(
            o.optJSONObject("metadata")?.optString("name") ?: "",
            spec.optString("displayName"),
            if (permalink.startsWith("http") || permalink.isBlank()) permalink
            else base + permalink,
            spec.optString("mediaType"), spec.optLong("size"),
            spec.optString("groupName"))
    }

    suspend fun attachmentsPage(base: String, cookie: String, page: Int = 1,
                                size: Int = 30, groupName: String? = null):
            Pair<Int, List<AttachmentItem>> = withContext(Dispatchers.IO) {
        val q = StringBuilder("$base/apis/storage.halo.run/v1alpha1/attachments" +
            "?page=$page&size=$size&sort=metadata.creationTimestamp,desc")
        if (groupName != null)
            q.append("&fieldSelector=").append(enc("spec.groupName=$groupName"))
        val json = getJson(q.toString(), cookie)
        val items = json.optJSONArray("items") ?: JSONArray()
        json.optInt("total") to (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.let { parseAttachment(base, it) }
        }.filter { it.name.isNotBlank() }
    }

    suspend fun deleteAttachment(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/storage.halo.run/v1alpha1/attachments/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("attachment delete $name")
        }
    }

    /** Move an attachment to another folder (groupName "" = 未分组). */
    suspend fun moveAttachment(base: String, cookie: String, name: String,
                               groupName: String) {
        withContext(Dispatchers.IO) {
            val url = "$base/apis/storage.halo.run/v1alpha1/attachments/$name"
            val o = getJson(url, cookie)
            o.optJSONObject("spec")?.put("groupName", groupName)
            requestJson("PUT", url, cookie, o)
            diag("attachment move $name -> ${groupName.ifBlank { "未分组" }}")
        }
    }

    suspend fun renameAttachmentGroup(base: String, cookie: String, name: String,
                                      displayName: String) {
        withContext(Dispatchers.IO) {
            val url = "$base/apis/storage.halo.run/v1alpha1/groups/$name"
            val o = getJson(url, cookie)
            o.optJSONObject("spec")?.put("displayName", displayName)
            requestJson("PUT", url, cookie, o)
            diag("attachment group rename $name")
        }
    }

    suspend fun deleteAttachmentGroup(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/storage.halo.run/v1alpha1/groups/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("attachment group delete $name")
        }
    }

    // ---- Categories & tags (full management) ----
    /** Category tree with hierarchy depth + parent, for management UI. */
    suspend fun categoryTree(base: String, cookie: String): List<CategoryNode> =
        withContext(Dispatchers.IO) {
            val out = mutableListOf<CategoryNode>()
            fun walk(nodes: JSONArray, depth: Int, parent: String?) {
                for (i in 0 until nodes.length()) {
                    val node = nodes.optJSONObject(i) ?: continue
                    val cat = node.optJSONObject("category") ?: node
                    val name = cat.optJSONObject("metadata")?.optString("name") ?: ""
                    val spec = cat.optJSONObject("spec") ?: JSONObject()
                    if (name.isNotBlank()) out += CategoryNode(
                        name, spec.optString("displayName").ifBlank { name },
                        spec.optString("slug"), depth, parent)
                    node.optJSONArray("children")?.let { walk(it, depth + 1, name) }
                }
            }
            walk(getJsonArray(
                "$base/apis/api.console.halo.run/v1alpha1/categories/-/tree", cookie),
                0, null)
            out
        }

    suspend fun renameCategory(base: String, cookie: String, name: String,
                               displayName: String) {
        withContext(Dispatchers.IO) {
            val url = "$base/apis/content.halo.run/v1alpha1/categories/$name"
            val o = getJson(url, cookie)
            o.optJSONObject("spec")?.put("displayName", displayName)
            requestJson("PUT", url, cookie, o)
            diag("category rename $name")
        }
    }

    suspend fun deleteCategory(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/content.halo.run/v1alpha1/categories/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("category delete $name")
        }
    }

    /** Set a category's parent (null/blank = top level) via the console
     *  position endpoint the Halo UI uses for drag-and-drop hierarchy. */
    suspend fun setCategoryParent(base: String, cookie: String, name: String,
                                  parentName: String?) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
            if (!parentName.isNullOrBlank()) body.put("parentName", parentName)
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/categories/$name/position",
                cookie, body)
            diag("category parent $name -> ${parentName ?: "顶级"}")
        }
    }

    suspend fun renameTag(base: String, cookie: String, name: String,
                          displayName: String) {
        withContext(Dispatchers.IO) {
            val url = "$base/apis/content.halo.run/v1alpha1/tags/$name"
            val o = getJson(url, cookie)
            o.optJSONObject("spec")?.put("displayName", displayName)
            requestJson("PUT", url, cookie, o)
            diag("tag rename $name")
        }
    }

    suspend fun deleteTag(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                requestJson("DELETE",
                    "$base/apis/content.halo.run/v1alpha1/tags/$name", cookie, null)
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("tag delete $name")
        }
    }

    // ---- Single pages ----
    suspend fun singlePages(base: String, cookie: String, page: Int = 1,
                            size: Int = 30, keyword: String = ""):
            Pair<Int, List<PageItem>> = withContext(Dispatchers.IO) {
        val q = StringBuilder("$base/apis/api.console.halo.run/v1alpha1/singlepages" +
            "?page=$page&size=$size&labelSelector=" +
            enc("content.halo.run/deleted=false"))
        if (keyword.isNotBlank()) q.append("&keyword=").append(enc(keyword))
        val json = getJson(q.toString(), cookie)
        val items = json.optJSONArray("items") ?: JSONArray()
        val list = (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            val pg = o.optJSONObject("page") ?: o
            val spec = pg.optJSONObject("spec") ?: JSONObject()
            val status = pg.optJSONObject("status") ?: JSONObject()
            PageItem(
                name = pg.optJSONObject("metadata")?.optString("name") ?: "",
                title = spec.optString("title").ifBlank { "无标题" },
                slug = spec.optString("slug"),
                phase = status.optString("phase",
                    if (spec.optBoolean("publish")) "PUBLISHED" else "DRAFT"),
                publishTime = spec.optString("publishTime").take(10),
                excerpt = status.optString("excerpt"),
                visible = spec.optString("visible", "PUBLIC").ifBlank { "PUBLIC" },
                deleted = spec.optBoolean("deleted"),
                hasUnpublishedChanges = spec.optString("releaseSnapshot").isNotBlank() &&
                    spec.optString("headSnapshot") != spec.optString("releaseSnapshot")
            )
        }.filter { it.name.isNotBlank() && !it.deleted }
        json.optInt("total") to list
    }

    suspend fun singlePageDetail(base: String, cookie: String, item: PageItem): PageDetail =
        withContext(Dispatchers.IO) {
            val pageJson = getJson(
                "$base/apis/content.halo.run/v1alpha1/singlepages/${item.name}", cookie)
            val head = getJson("$base/apis/api.console.halo.run/v1alpha1/singlepages/" +
                "${item.name}/head-content", cookie)
            val contentObj = head.optJSONObject("content") ?: head
            val spec = pageJson.optJSONObject("spec")
            PageDetail(
                name = item.name,
                title = spec?.optString("title")?.ifBlank { null } ?: item.title,
                slug = spec?.optString("slug")?.ifBlank { null } ?: item.slug,
                phase = pageJson.optJSONObject("status")?.optString("phase")
                    ?.ifBlank { null } ?: item.phase,
                raw = contentObj.optString("raw"),
                content = contentObj.optString("content"),
                rawType = contentObj.optString("rawType", "html"),
                pageJson = pageJson,
                settings = PostSettings.fromPostJson(pageJson)
            )
        }

    private fun pagePayload(detail: PageDetail?, title: String, slug: String,
                            raw: String, content: String, rawType: String,
                            settings: PostSettings): JSONObject {
        val page = detail?.pageJson?.let { JSONObject(it.toString()) } ?: JSONObject()
            .put("apiVersion", "content.halo.run/v1alpha1")
            .put("kind", "SinglePage")
            .put("metadata", JSONObject().put("name", "").put("generateName", "page-"))
            .put("spec", JSONObject())
        val spec = page.optJSONObject("spec") ?: JSONObject().also { page.put("spec", it) }
        if (title.isNotBlank() || spec.optString("title").isBlank()) spec.put("title", title)
        if (slug.isNotBlank() || spec.optString("slug").isBlank()) spec.put("slug", slug)
        spec.put("deleted", false)
        if (!spec.has("template")) spec.put("template", "")
        if (!spec.has("publish")) spec.put("publish", false)
        if (!spec.has("pinned")) spec.put("pinned", false)
        if (!spec.has("priority")) spec.put("priority", 0)
        if (!spec.has("htmlMetas")) spec.put("htmlMetas", JSONArray())
        spec.put("cover", settings.cover)
        spec.put("pinned", settings.pinned)
        spec.put("allowComment", settings.allowComment)
        spec.put("visible", settings.visible)
        spec.put("excerpt", JSONObject()
            .put("autoGenerate", settings.excerptAuto)
            .put("raw", if (settings.excerptAuto) "" else settings.excerptRaw))
        return JSONObject().put("page", page)
            .put("content", JSONObject()
                .put("raw", raw).put("content", content).put("rawType", rawType))
    }

    /** Create (detail == null) or update a single page draft. Returns name. */
    suspend fun saveSinglePage(base: String, cookie: String, detail: PageDetail?,
                               title: String, slug: String,
                               raw: String, content: String, rawType: String,
                               settings: PostSettings = PostSettings()): String =
        withContext(Dispatchers.IO) {
            if (detail == null) {
                val resp = requestJson("POST",
                    "$base/apis/api.console.halo.run/v1alpha1/singlepages", cookie,
                    pagePayload(null, title, slug, raw, content, rawType, settings))
                return@withContext resp.optJSONObject("metadata")?.optString("name")
                    ?.ifBlank { null } ?: throw ApiException("保存成功但未返回页面标识")
            }
            var current: PageDetail = detail
            var lastError: ApiException? = null
            repeat(3) { attempt ->
                try {
                    val resp = requestJson("PUT",
                        "$base/apis/api.console.halo.run/v1alpha1/singlepages/${current.name}",
                        cookie, pagePayload(current, title.ifBlank { current.title },
                            slug.ifBlank { current.slug }, raw, content, rawType, settings))
                    return@withContext resp.optJSONObject("metadata")?.optString("name")
                        ?.ifBlank { current.name } ?: current.name
                } catch (e: ApiException) {
                    if (e.code != 409) throw e
                    lastError = e
                    if (attempt < 2) {
                        Thread.sleep(700L * (attempt + 1))
                        current = singlePageDetail(base, cookie,
                            PageItem(current.name, current.title, current.slug,
                                current.phase, "", ""))
                    }
                }
            }
            throw lastError ?: ApiException("保存失败，内容已保留，点重试")
        }

    suspend fun publishSinglePage(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/singlepages/$name/publish",
                cookie, null)
            // Confirm release caught up with head, like posts.
            repeat(10) {
                try {
                    val spec = getJson(
                        "$base/apis/content.halo.run/v1alpha1/singlepages/$name", cookie)
                        .optJSONObject("spec")
                    val head = spec?.optString("headSnapshot") ?: ""
                    val release = spec?.optString("releaseSnapshot") ?: ""
                    if (head.isNotBlank() && head == release) return@withContext
                } catch (e: AuthExpiredException) { throw e }
                catch (e: Exception) { /* keep polling */ }
                Thread.sleep(500)
            }
            diag("page publish $name: release 未确认跟上 head")
        }
    }

    /** Console has no unpublish endpoint for pages; the UI patches
     *  spec.publish=false on the extension resource. */
    suspend fun unpublishSinglePage(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            patchJson("$base/apis/content.halo.run/v1alpha1/singlepages/$name", cookie,
                JSONArray().put(patchOp("/spec/publish", false)))
            diag("page unpublish $name")
        }
    }

    /** Page delete = recycle bin via spec.deleted=true (console UI way). */
    suspend fun deleteSinglePage(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            try {
                patchJson("$base/apis/content.halo.run/v1alpha1/singlepages/$name", cookie,
                    JSONArray().put(patchOp("/spec/deleted", true)))
            } catch (e: ApiException) { if (e.code != 404) throw e }
            diag("page delete(recycle) $name")
        }
    }


    // ================= Milestone 4: themes / plugins / system / profile =================
    // Endpoints verified against halo-dev/halo v2.28.0 source:
    // ThemeEndpoint / PluginEndpoint / SystemConfigEndpoint / UserEndpoint
    // (console group api.console.halo.run/v1alpha1) and the console UI's
    // use-system-config composable (system Setting + per-group config).
    // All go through exec(), so the diagnostic log records method/path/
    // status/duration with redaction, never bodies or credentials.

    private fun parseTheme(o: JSONObject): ThemeItem {
        val spec = o.optJSONObject("spec") ?: JSONObject()
        val status = o.optJSONObject("status") ?: JSONObject()
        val name = o.optJSONObject("metadata")?.optString("name") ?: ""
        return ThemeItem(
            name = name,
            displayName = spec.optString("displayName").ifBlank { name },
            description = spec.optString("description"),
            version = spec.optString("version"),
            author = spec.optJSONObject("author")?.optString("name") ?: "",
            logo = spec.optString("logo"),
            screenshot = status.optString("screenshot"),
            phase = status.optString("phase"),
            settingName = spec.optString("settingName"),
            configMapName = spec.optString("configMapName"),
            homepage = spec.optString("homepage"), repo = spec.optString("repo")
        )
    }

    /** Installed themes + currently activated theme name (null if none). */
    suspend fun themes(base: String, cookie: String):
            Pair<String?, List<ThemeItem>> = withContext(Dispatchers.IO) {
        val json = getJson(
            "$base/apis/api.console.halo.run/v1alpha1/themes?page=1&size=100", cookie)
        val items = json.optJSONArray("items") ?: JSONArray()
        val list = (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.let { parseTheme(it) }
        }.filter { it.name.isNotBlank() }.distinctBy { it.name }
        val active = try {
            val a = getJson(
                "$base/apis/api.console.halo.run/v1alpha1/themes/-/activation", cookie)
            a.optJSONObject("metadata")?.optString("name")?.ifBlank { null }
        } catch (e: AuthExpiredException) { throw e }
        catch (e: Exception) { null }
        active to list
    }

    /** Switch the activated theme (PUT themes/{name}/activation). */
    suspend fun activateTheme(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/themes/${enc(name)}/activation",
                cookie, null)
            diag("theme activate $name")
        }
    }

    /** Setting form definition of a theme (spec.forms[].formSchema). */
    suspend fun themeSetting(base: String, cookie: String, name: String): JSONObject =
        withContext(Dispatchers.IO) {
            getJson("$base/apis/api.console.halo.run/v1alpha1/themes/${enc(name)}/setting",
                cookie)
        }

    /** Current theme setting values as JSON {group: {field: value}}. */
    suspend fun themeJsonConfig(base: String, cookie: String, name: String): JSONObject =
        withContext(Dispatchers.IO) {
            getJson("$base/apis/api.console.halo.run/v1alpha1/themes/${enc(name)}/json-config",
                cookie)
        }

    /** Save the whole theme JSON config (console UI does the same merge). */
    suspend fun saveThemeJsonConfig(base: String, cookie: String, name: String,
                                    config: JSONObject) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/themes/${enc(name)}/json-config",
                cookie, config)
            diag("theme json-config saved $name groups=${config.length()}")
        }
    }

    /** Reset theme settings to defaults (PUT themes/{name}/reset-config). */
    suspend fun resetThemeConfig(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/themes/${enc(name)}/reset-config",
                cookie, null)
            diag("theme config reset $name")
        }
    }

    private fun parsePlugin(o: JSONObject): PluginItem {
        val spec = o.optJSONObject("spec") ?: JSONObject()
        val status = o.optJSONObject("status") ?: JSONObject()
        val name = o.optJSONObject("metadata")?.optString("name") ?: ""
        return PluginItem(
            name = name,
            displayName = spec.optString("displayName").ifBlank { name },
            description = spec.optString("description"),
            version = spec.optString("version"),
            author = spec.optJSONObject("author")?.optString("name") ?: "",
            logo = status.optString("logo").ifBlank { spec.optString("logo") },
            enabled = spec.optBoolean("enabled"),
            phase = status.optString("phase"),
            settingName = spec.optString("settingName"),
            configMapName = spec.optString("configMapName"),
            homepage = spec.optString("homepage"), repo = spec.optString("repo")
        )
    }

    suspend fun plugins(base: String, cookie: String): List<PluginItem> =
        withContext(Dispatchers.IO) {
            val json = getJson(
                "$base/apis/api.console.halo.run/v1alpha1/plugins?page=1&size=100", cookie)
            val items = json.optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                items.optJSONObject(i)?.let { parsePlugin(it) }
            }.filter { it.name.isNotBlank() }.distinctBy { it.name }
        }

    /** Enable/disable a plugin (PUT plugins/{name}/plugin-state {enable}). */
    suspend fun setPluginEnabled(base: String, cookie: String, name: String,
                                 enable: Boolean) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/plugins/${enc(name)}/plugin-state",
                cookie, JSONObject().put("enable", enable).put("async", false))
            diag("plugin ${if (enable) "enable" else "disable"} $name")
        }
    }

    suspend fun pluginSetting(base: String, cookie: String, name: String): JSONObject =
        withContext(Dispatchers.IO) {
            getJson("$base/apis/api.console.halo.run/v1alpha1/plugins/${enc(name)}/setting",
                cookie)
        }

    suspend fun pluginJsonConfig(base: String, cookie: String, name: String): JSONObject =
        withContext(Dispatchers.IO) {
            getJson("$base/apis/api.console.halo.run/v1alpha1/plugins/${enc(name)}/json-config",
                cookie)
        }

    suspend fun savePluginJsonConfig(base: String, cookie: String, name: String,
                                     config: JSONObject) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/plugins/${enc(name)}/json-config",
                cookie, config)
            diag("plugin json-config saved $name groups=${config.length()}")
        }
    }

    suspend fun resetPluginConfig(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/plugins/${enc(name)}/reset-config",
                cookie, null)
            diag("plugin config reset $name")
        }
    }

    /** System Setting definition (groups basic/post/seo/user/...). */
    suspend fun systemSetting(base: String, cookie: String): JSONObject =
        withContext(Dispatchers.IO) {
            getJson("$base/api/v1alpha1/settings/system", cookie)
        }

    /** One system config group, e.g. basic = {title, subtitle, logo...}. */
    suspend fun systemConfigGroup(base: String, cookie: String,
                                  group: String): JSONObject =
        withContext(Dispatchers.IO) {
            try {
                getJson("$base/apis/api.console.halo.run/v1alpha1/systemconfigs/${enc(group)}",
                    cookie)
            } catch (e: ApiException) {
                if (e.code == 404) JSONObject() else throw e
            }
        }

    /** Save a whole system config group (merged client-side first,
     *  exactly like the console UI's useSystemConfigGroup). */
    suspend fun saveSystemConfigGroup(base: String, cookie: String, group: String,
                                      config: JSONObject) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/systemconfigs/${enc(group)}",
                cookie, config)
            diag("system config saved group=$group")
        }
    }

    /** Current user profile (GET console users/- -> DetailedUser). */
    suspend fun currentUser(base: String, cookie: String): UserProfile =
        withContext(Dispatchers.IO) {
            val json = getJson("$base/apis/api.console.halo.run/v1alpha1/users/-", cookie)
            val user = json.optJSONObject("user") ?: json
            val spec = user.optJSONObject("spec") ?: JSONObject()
            val meta = user.optJSONObject("metadata") ?: JSONObject()
            val rolesArr = json.optJSONArray("roles") ?: JSONArray()
            val roles = (0 until rolesArr.length()).mapNotNull { i ->
                val r = rolesArr.optJSONObject(i) ?: return@mapNotNull null
                r.optJSONObject("spec")?.optString("displayName")?.ifBlank { null }
                    ?: r.optJSONObject("metadata")?.optString("name")
            }.filter { it.isNotBlank() }
            UserProfile(
                name = meta.optString("name"),
                displayName = spec.optString("displayName"),
                email = spec.optString("email"),
                avatar = spec.optString("avatar"),
                phone = spec.optString("phone"),
                bio = spec.optString("bio"),
                roles = roles,
                annotations = meta.optJSONObject("annotations") ?: JSONObject()
            )
        }

    /** Update own profile incl. email/phone/avatar
     *  (PUT console users/{name}, UpdateUserProfileRequest; annotations
     *  are preserved so avatar/email-verify markers are not wiped). */
    suspend fun updateUserProfile(base: String, cookie: String,
                                  profile: UserProfile) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("displayName", profile.displayName)
                .put("email", profile.email)
                .put("avatar", profile.avatar)
                .put("phone", profile.phone)
                .put("bio", profile.bio)
                .put("annotations", profile.annotations)
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/users/${enc(profile.name)}",
                cookie, body)
            diag("user profile updated ${profile.name}")
        }
    }

    /** Change own password (PUT console users/-/password).
     *  Passwords are never logged. */
    suspend fun changeOwnPassword(base: String, cookie: String,
                                  oldPassword: String, newPassword: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/users/-/password",
                cookie, JSONObject()
                    .put("oldPassword", oldPassword)
                    .put("password", newPassword))
            diag("user password changed")
        }
    }

    /** Upload own avatar (POST console users/{name}/avatar, multipart
     *  field "file", png/jpg/jpeg/gif, max 2MB server-side). */
    suspend fun uploadAvatar(base: String, cookie: String, userName: String,
                             fileName: String, mime: String, bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            val boundary = "----HaloAdmin" + System.currentTimeMillis()
            val payload = java.io.ByteArrayOutputStream().apply {
                write(("--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n" +
                    "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8))
                write(bytes)
                write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
            }.toByteArray()
            val builder = reqBuilder(
                "$base/apis/api.console.halo.run/v1alpha1/users/${enc(userName)}/avatar",
                cookie)
            xsrf(cookie)?.let { builder.header("X-XSRF-TOKEN", it) }
            val c = exec(builder.post(payload.toRequestBody(
                "multipart/form-data; boundary=$boundary".toMediaType())).build())
            checkAuth(c, base)
            if (c.code !in 200..299) {
                val detail = try {
                    JSONObject(c.body).optString("detail")
                } catch (e: Exception) { "" }
                throw ApiException(
                    "头像上传失败（${c.code}）" +
                        if (detail.isBlank()) "，请换一张 png/jpg 图片再试（不超过 2MB）"
                        else "：$detail", c.code)
            }
            diag("user avatar uploaded $userName")
        }
    }

    /** Upload an image to Halo attachments; returns its permalink.
     *  真机 404 根因: endpoint group is console.api.storage.halo.run,
     *  not api.console.halo.run, and policyName is required. */
    suspend fun uploadImage(
        base: String, cookie: String, fileName: String, mime: String,
        bytes: ByteArray, groupName: String? = null
    ): String = withContext(Dispatchers.IO) {
        val policy = defaultPolicyName(base, cookie)
        val boundary = "----HaloAdmin" + System.currentTimeMillis()
        fun field(name: String, value: String) =
            ("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                .toByteArray(Charsets.UTF_8)
        val payload = java.io.ByteArrayOutputStream().apply {
            if (!policy.isNullOrBlank()) write(field("policyName", policy))
            if (!groupName.isNullOrBlank()) write(field("groupName", groupName))
            write(("--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n" +
                "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8))
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val builder = reqBuilder(
            "$base/apis/console.api.storage.halo.run/v1alpha1/attachments/-/upload", cookie)
        xsrf(cookie)?.let { builder.header("X-XSRF-TOKEN", it) }
        val c = exec(builder.post(payload.toRequestBody(
            "multipart/form-data; boundary=$boundary".toMediaType())).build())
        val text = c.body
        checkAuth(c, base)
        if (c.code !in 200..299) {
            val detail = try { JSONObject(text).optString("detail") } catch (e: Exception) { "" }
            throw ApiException("图片上传失败（${c.code}）" +
                if (detail.isBlank()) "" else "：$detail", c.code)
        }
        val o = JSONObject(text)
        val permalink = o.optJSONObject("status")?.optString("permalink") ?: ""
        if (permalink.isBlank()) throw ApiException("图片上传成功但未返回地址")
        if (permalink.startsWith("http")) permalink else base + permalink
    }
}
