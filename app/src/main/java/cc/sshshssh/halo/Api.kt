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
    val categories: List<String> = emptyList(), val tags: List<String> = emptyList()
)

data class Taxon(val name: String, val displayName: String)

data class PostDetail(
    val name: String, val title: String, val slug: String, val phase: String,
    val categories: List<String>, val tags: List<String>,
    val raw: String, val content: String, val rawType: String,
    val postJson: JSONObject?
)

data class Overview(val posts: Int, val comments: Int, val attachments: Int, val visits: Int, val recent: List<PostItem>)

open class ApiException(message: String, val code: Int = 0) : Exception(message)

/** Session is gone (401 / redirect to login). UI must clear the saved
 *  session and return to the login screen instead of showing red text
 *  on the home page. Network errors never raise this. */
class AuthExpiredException : ApiException("登录已过期，请重新登录")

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

    private fun originOf(url: String): String = try {
        val u = URL(url)
        val port = if (u.port == -1) "" else ":${u.port}"
        "${u.protocol}://${u.host}$port"
    } catch (e: Exception) { url }

    fun seedCookie(base: String, cookie: String?) {
        if (!cookie.isNullOrBlank()) latestCookies.putIfAbsent(originOf(base), cookie)
    }

    fun forgetCookie(base: String) { latestCookies.remove(originOf(base)) }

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
            val finalReq = if (fresh != null && req.header("Cookie") != null)
                req.newBuilder().header("Cookie", fresh).build() else req
            val resp = client.newCall(finalReq).execute().use { r ->
                Resp(r.code, r.body?.string() ?: "", r.headers)
            }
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
    private fun checkAuth(c: Resp) {
        val location = c.headers["Location"] ?: ""
        if (c.code == 401 || (c.code in 300..399 && location.contains("/login")))
            throw AuthExpiredException()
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
    suspend fun login(base: String, username: String, password: String): String = withContext(Dispatchers.IO) {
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
        when {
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
        repeat(3) { attempt ->
            try {
                val c = exec(reqBuilder(url, cookie).build())
                checkAuth(c)
                if (c.code != 200) throw ApiException("请求失败（${c.code}）")
                return JSONObject(c.body)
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
                categories = strList("categories"), tags = strList("tags")
            )
        }
    }

    suspend fun posts(base: String, cookie: String, page: Int = 1, size: Int = 20): Pair<Int, List<PostItem>> =
        withContext(Dispatchers.IO) {
            val json = getJson("$base/apis/api.console.halo.run/v1alpha1/posts?page=$page&size=$size", cookie)
            json.optInt("total") to parsePosts(json)
        }

    private fun totalOf(url: String, cookie: String): Int =
        try { getJson(url, cookie).optInt("total") }
        catch (e: AuthExpiredException) { throw e }
        catch (e: Exception) { 0 }

    suspend fun overview(base: String, cookie: String): Overview = withContext(Dispatchers.IO) {
        val (postTotal, recent) = posts(base, cookie, 1, 5)
        val comments = totalOf("$base/apis/api.console.halo.run/v1alpha1/comments?page=1&size=1", cookie)
        val attachments = totalOf("$base/apis/api.console.halo.run/v1alpha1/attachments?page=1&size=1", cookie)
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
        is ApiException -> e.message ?: "操作失败"
        is SocketTimeoutException -> "网络超时，草稿已保留，点重试"
        is AuthExpiredException -> "登录已过期，正在回到登录页"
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
        repeat(3) { attempt ->
            try {
                return requestJsonOnce(method, url, cookie, body)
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
        checkAuth(c)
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
        checkAuth(c)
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
    suspend fun postDetail(base: String, cookie: String, item: PostItem): PostDetail =
        withContext(Dispatchers.IO) {
            val postJson = try {
                getJson("$base/apis/content.halo.run/v1alpha1/posts/${item.name}", cookie)
            } catch (e: Exception) { null }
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
                postJson = postJson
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
        if (!spec.has("deleted")) spec.put("deleted", false)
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
            if (postPhase(base, cookie, name) == "PUBLISHED") return@withContext
            try {
                requestJson("PUT",
                    "$base/apis/api.console.halo.run/v1alpha1/posts/$name/publish", cookie, null)
            } catch (e: AuthExpiredException) { throw e }
            catch (e: ApiException) {
                // Server-side publish can 500 on a stale/inconsistent draft
                // snapshot (observed repeatedly for one article while fresh
                // posts publish fine). Re-save the current head content with
                // a freshly fetched post object, then publish once more.
                if (postPhase(base, cookie, name) == "PUBLISHED") return@withContext
                val stub = PostItem(name, "", "", "DRAFT", "", "", 0, 0)
                val detail = postDetail(base, cookie, stub)
                savePost(base, cookie, detail, detail.title, detail.slug,
                    detail.categories, detail.tags, detail.raw, detail.content,
                    detail.rawType, PostSettings.fromPostJson(detail.postJson))
                requestJson("PUT",
                    "$base/apis/api.console.halo.run/v1alpha1/posts/$name/publish", cookie, null)
            }
            // Phase flips asynchronously (reconciler): poll briefly
            // instead of judging by the first read.
            var confirmed = false
            repeat(10) {
                if (postPhase(base, cookie, name) == "PUBLISHED") { confirmed = true; return@repeat }
                Thread.sleep(500)
            }
            if (!confirmed && postPhase(base, cookie, name) != "PUBLISHED")
                throw ApiException("服务器没有确认发布成功，草稿已保留，点重试")
        }
    }

    suspend fun unpublishPost(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("PUT",
                "$base/apis/api.console.halo.run/v1alpha1/posts/$name/unpublish", cookie, null)
        }
    }

    suspend fun deletePost(base: String, cookie: String, name: String) {
        withContext(Dispatchers.IO) {
            requestJson("DELETE",
                "$base/apis/content.halo.run/v1alpha1/posts/$name", cookie, null)
        }
    }

    /** Upload an image to Halo attachments; returns its permalink path/URL. */
    suspend fun uploadImage(
        base: String, cookie: String, fileName: String, mime: String, bytes: ByteArray
    ): String = withContext(Dispatchers.IO) {
        val boundary = "----HaloAdmin" + System.currentTimeMillis()
        val payload = java.io.ByteArrayOutputStream().apply {
            write(("--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n" +
                "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8))
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val builder = reqBuilder("$base/apis/api.console.halo.run/v1alpha1/attachments/-/upload", cookie)
        xsrf(cookie)?.let { builder.header("X-XSRF-TOKEN", it) }
        val c = exec(builder.post(payload.toRequestBody(
            "multipart/form-data; boundary=$boundary".toMediaType())).build())
        val text = c.body
        checkAuth(c)
        if (c.code !in 200..299) throw ApiException("图片上传失败（${c.code}）")
        val o = JSONObject(text)
        val permalink = o.optJSONObject("status")?.optString("permalink") ?: ""
        if (permalink.isBlank()) throw ApiException("图片上传成功但未返回地址")
        if (permalink.startsWith("http")) permalink else base + permalink
    }
}
