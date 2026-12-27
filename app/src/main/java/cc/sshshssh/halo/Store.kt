package cc.sshshssh.halo

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Site(val url: String, val name: String, val username: String)

/** Local autosaved draft (per site). postName set when editing an existing post.
 *  Only unpublished new-post drafts (postName == null) surface in the post
 *  list; drafts of existing posts become history versions (see below). */
data class LocalDraft(
    val id: String, val siteUrl: String, val postName: String?,
    val title: String, val slug: String, val markdown: String, val mode: String,
    val categories: List<String>, val tags: List<String>, val updatedAt: Long
)

/** One history snapshot of an article's local content. [key] identifies the
 *  article: "post:<metadata.name>" for a post that exists on the server,
 *  "draft:<localDraftId>" for a not-yet-published new post. */
data class PostVersion(
    val id: String, val siteUrl: String, val postName: String?, val key: String,
    val title: String, val slug: String, val markdown: String, val mode: String,
    val categories: List<String>, val tags: List<String>,
    val updatedAt: Long, val source: String
)

fun versionKey(postName: String?, draftId: String): String =
    postName?.let { "post:$it" } ?: "draft:$draftId"

val DEFAULT_TOOLBAR_TOOLS: Set<String> = setOf(
    "preview", "history", "settings", "visibility",
    "heading", "bold", "italic", "underline", "strike",
    "lists", "quote", "code", "link", "image", "undo")

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("halo_admin", Context.MODE_PRIVATE)

    var fingerprintEnabled: Boolean
        get() = prefs.getBoolean("fingerprint", false)
        set(v) = prefs.edit().putBoolean("fingerprint", v).apply()

    /** Liquid glass intensity for the floating tab bar: 0 none, 1 standard, 2 extreme. */
    /** Diagnostic log toggle (default off, user opt-in). */
    var diagEnabled: Boolean
        get() = prefs.getBoolean("diag_enabled", false)
        set(v) = prefs.edit().putBoolean("diag_enabled", v).apply()

    var glassLevel: Int
        get() = prefs.getInt("glass_level", 1)
        set(v) = prefs.edit().putInt("glass_level", v.coerceIn(0, 2)).apply()

    /** Editor toolbar customization (老大: 工具栏可设置展示哪些工具):
     *  ids of visible tools, persisted. Default = everything shown. */
    fun toolbarTools(): Set<String> =
        prefs.getString("toolbar_tools", null)
            ?.split(",")?.filter { it.isNotBlank() }?.toSet()
            ?: DEFAULT_TOOLBAR_TOOLS
    fun saveToolbarTools(tools: Set<String>) =
        prefs.edit().putString("toolbar_tools", tools.joinToString(",")).apply()

    /** Article preview mode: "native" (MD 原生预览) or "web" (网页后端同款). */
    var previewMode: String
        get() = prefs.getString("preview_mode", "native") ?: "native"
        set(v) = prefs.edit().putString("preview_mode", v).apply()

    /** Home dashboard lower section (老大: 仪表盘可以选快捷访问或者
     *  最近文章, 在设置里设置): "recent" or "quick", persisted. */
    var dashboardSection: String
        get() = prefs.getString("dashboard_section", "recent") ?: "recent"
        set(v) = prefs.edit().putString("dashboard_section",
            if (v == "quick") "quick" else "recent").apply()

    var currentSiteUrl: String?
        get() = prefs.getString("current_site", null)
        set(v) = prefs.edit().putString("current_site", v).apply()

    fun sites(): List<Site> {
        val raw = prefs.getString("sites", null) ?: return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Site(o.getString("url"), o.optString("name"), o.optString("username"))
        }
    }

    fun saveSite(site: Site) {
        val list = sites().filter { it.url != site.url } + site
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("url", it.url).put("name", it.name).put("username", it.username)) }
        prefs.edit().putString("sites", arr.toString()).apply()
    }

    fun removeSite(url: String) {
        val list = sites().filter { it.url != url }
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("url", it.url).put("name", it.name).put("username", it.username)) }
        prefs.edit().putString("sites", arr.toString()).remove("session_" + url.hashCode()).apply()
    }

    // Session cookie encrypted with Android Keystore AES-GCM. Password only
    // stored (same encryption) when user enables 自动重登, see below.
    fun saveSession(siteUrl: String, cookie: String) {
        prefs.edit().putString("session_" + siteUrl.hashCode(), encrypt(cookie)).apply()
    }

    fun session(siteUrl: String): String? =
        prefs.getString("session_" + siteUrl.hashCode(), null)?.let { decrypt(it) }

    fun hasSession(siteUrl: String): Boolean =
        prefs.getString("session_" + siteUrl.hashCode(), null) != null

    fun clearSession(siteUrl: String) =
        prefs.edit().remove("session_" + siteUrl.hashCode()).apply()

    /** Auto re-login on session expiry (老大定版): default OFF; only
     *  when the user turns it on and enters the password is the
     *  credential kept, Keystore AES-GCM encrypted like the session. */
    var autoReloginEnabled: Boolean
        get() = prefs.getBoolean("auto_relogin", false)
        set(v) = prefs.edit().putBoolean("auto_relogin", v).apply()

    fun saveCredential(siteUrl: String, username: String, password: String) {
        prefs.edit().putString("cred_" + siteUrl.hashCode(),
            encrypt(username + "\n" + password)).apply()
    }
    fun credential(siteUrl: String): Pair<String, String>? =
        prefs.getString("cred_" + siteUrl.hashCode(), null)?.let { decrypt(it) }
            ?.let { val i = it.indexOf('\n')
                if (i > 0) it.substring(0, i) to it.substring(i + 1) else null }
    fun clearCredential(siteUrl: String) =
        prefs.edit().remove("cred_" + siteUrl.hashCode()).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("halo_admin_key", null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder("halo_admin_key", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        return "$iv:$data"
    }

    private fun decrypt(payload: String): String? = try {
        val (iv, data) = payload.split(":", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)))
    } catch (e: Exception) { null }

    // ---- Local drafts (autosave) ----
    fun drafts(siteUrl: String): List<LocalDraft> {
        val raw = prefs.getString("drafts", null) ?: return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            fun list(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            LocalDraft(
                id = o.optString("id"), siteUrl = o.optString("siteUrl"),
                postName = o.optString("postName").ifBlank { null },
                title = o.optString("title"), slug = o.optString("slug"),
                markdown = o.optString("markdown"), mode = o.optString("mode", "markdown"),
                categories = list("categories"), tags = list("tags"),
                updatedAt = o.optLong("updatedAt")
            )
        }.filter { it.siteUrl == siteUrl }.sortedByDescending { it.updatedAt }
            .distinctBy { draftIdentity(it) }
    }

    /** One local draft per article: editing the same post (or reopening the
     *  same new-post draft) replaces the old copy instead of piling up. */
    private fun draftIdentity(d: LocalDraft): String =
        d.siteUrl + "|" + (d.postName?.let { "post:$it" } ?: "draft:${d.id}")

    fun saveDraft(draft: LocalDraft) {
        val identity = draftIdentity(draft)
        val all = draftsAll().filter { draftIdentity(it) != identity } + draft
        writeDrafts(all)
    }

    /** Collapse duplicates saved by older versions, newest wins. */
    fun dedupeDrafts() {
        val all = draftsAll().sortedByDescending { it.updatedAt }
            .distinctBy { draftIdentity(it) }
        writeDrafts(all)
    }

    fun deleteDraft(id: String) = writeDrafts(draftsAll().filter { it.id != id })

    /** Delete-sync: remove every local copy bound to a server post. */
    fun deleteDraftsForPost(siteUrl: String, postName: String) =
        writeDrafts(draftsAll().filterNot { it.siteUrl == siteUrl && it.postName == postName })

    fun hasLocalContent(siteUrl: String, postName: String): Boolean =
        draftsAll().any { it.siteUrl == siteUrl && it.postName == postName } ||
            versions(siteUrl, "post:$postName").isNotEmpty()

    // Offline delete queue: server post names deleted locally while
    // offline; processed on next list load when back online.
    fun pendingDeletes(siteUrl: String): List<String> {
        val raw = prefs.getString("pending_deletes", null) ?: return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("siteUrl") == siteUrl) o.optString("postName").ifBlank { null } else null
        }
    }
    fun queueDelete(siteUrl: String, postName: String) {
        val raw = prefs.getString("pending_deletes", null)
        val arr = if (raw == null) JSONArray() else JSONArray(raw)
        val exists = (0 until arr.length()).any { i ->
            val o = arr.optJSONObject(i)
            o?.optString("siteUrl") == siteUrl && o.optString("postName") == postName
        }
        if (!exists) arr.put(JSONObject().put("siteUrl", siteUrl).put("postName", postName))
        prefs.edit().putString("pending_deletes", arr.toString()).apply()
    }
    fun clearPendingDelete(siteUrl: String, postName: String) {
        val raw = prefs.getString("pending_deletes", null) ?: return
        val arr = JSONArray(raw); val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!(o.optString("siteUrl") == siteUrl && o.optString("postName") == postName)) out.put(o)
        }
        prefs.edit().putString("pending_deletes", out.toString()).apply()
    }

    private fun draftsAll(): List<LocalDraft> {
        val raw = prefs.getString("drafts", null) ?: return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            fun list(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            LocalDraft(o.optString("id"), o.optString("siteUrl"),
                o.optString("postName").ifBlank { null }, o.optString("title"),
                o.optString("slug"), o.optString("markdown"), o.optString("mode", "markdown"),
                list("categories"), list("tags"), o.optLong("updatedAt"))
        }
    }

    private fun writeDrafts(list: List<LocalDraft>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(JSONObject()
                .put("id", d.id).put("siteUrl", d.siteUrl)
                .put("postName", d.postName ?: "").put("title", d.title)
                .put("slug", d.slug).put("markdown", d.markdown).put("mode", d.mode)
                .put("categories", JSONArray(d.categories)).put("tags", JSONArray(d.tags))
                .put("updatedAt", d.updatedAt))
        }
        prefs.edit().putString("drafts", arr.toString()).apply()
    }

    // ---- Article history versions (local snapshots, newest first) ----
    fun versions(siteUrl: String, key: String): List<PostVersion> =
        versionsAll().filter { it.siteUrl == siteUrl && it.key == key }
            .sortedByDescending { it.updatedAt }

    /** Add a snapshot. Skips blank content and content identical to the
     *  newest snapshot of the same article; keeps the newest 20 per article.
     *  Returns true when a version was stored. */
    fun addVersion(v: PostVersion): Boolean {
        if (v.title.isBlank() && v.markdown.isBlank()) return false
        val existing = versions(v.siteUrl, v.key)
        val latest = existing.firstOrNull()
        if (latest != null && latest.title == v.title && latest.markdown == v.markdown &&
            latest.mode == v.mode) return false
        if (existing.any { it.id == v.id }) return false
        val kept = (listOf(v) + existing).sortedByDescending { it.updatedAt }.take(20)
        val others = versionsAll().filterNot { it.siteUrl == v.siteUrl && it.key == v.key }
        writeVersions(others + kept)
        return true
    }

    fun deleteVersion(id: String) = writeVersions(versionsAll().filter { it.id != id })

    /** After a new post is first saved/published, its history moves from the
     *  local draft key to the server post key so it stays with the article. */
    fun rekeyVersions(siteUrl: String, oldKey: String, postName: String) {
        if (postName.isBlank() || oldKey == "post:$postName") return
        val all = versionsAll()
        if (all.none { it.siteUrl == siteUrl && it.key == oldKey }) return
        val moved = all.map {
            if (it.siteUrl == siteUrl && it.key == oldKey)
                it.copy(key = "post:$postName", postName = postName) else it
        }
        // Re-apply the 20-per-article cap for the merged key.
        val merged = moved.filter { it.siteUrl == siteUrl && it.key == "post:$postName" }
            .sortedByDescending { it.updatedAt }.take(20)
        val others = moved.filterNot { it.siteUrl == siteUrl && it.key == "post:$postName" }
        writeVersions(others + merged)
    }

    /** Startup migration: local drafts of existing posts become history
     *  versions of that article and leave the draft list (the post list only
     *  shows server posts plus unpublished new-post drafts). Duplicate
     *  same-title unpublished drafts merge: the newest stays as the single
     *  未发布草稿 entry, older copies become its history versions.
     *  Nothing is dropped without landing in history first. */
    fun migrateDraftsToVersions() {
        // No dedupe first: every old copy must land in history, not be
        // collapsed away (e.g. two local drafts of the same article).
        val all = draftsAll()
        // Existing-post drafts -> history of that post.
        all.filter { it.postName != null }.forEach { d ->
            addVersion(PostVersion(
                id = "mig-${d.id}-${d.updatedAt}", siteUrl = d.siteUrl,
                postName = d.postName, key = versionKey(d.postName, d.id),
                title = d.title, slug = d.slug, markdown = d.markdown, mode = d.mode,
                categories = d.categories, tags = d.tags,
                updatedAt = d.updatedAt, source = "本地草稿迁移"))
        }
        // Unpublished drafts: merge same site + same non-blank title, the
        // newest stays as the single entry, older copies become its history.
        val keep = mutableListOf<LocalDraft>()
        val fresh = all.filter { it.postName == null }
        keep += fresh.filter { it.title.isBlank() }
            .distinctBy { it.siteUrl + "|" + it.id }
        fresh.filter { it.title.isNotBlank() }
            .groupBy { it.siteUrl + "|" + it.title.trim() }
            .values.forEach { group ->
                val sorted = group.sortedByDescending { it.updatedAt }
                val head = sorted.first()
                keep += head
                sorted.drop(1).forEach { d ->
                    addVersion(PostVersion(
                        id = "mig-${d.id}-${d.updatedAt}", siteUrl = d.siteUrl,
                        postName = null, key = versionKey(null, head.id),
                        title = d.title, slug = d.slug, markdown = d.markdown, mode = d.mode,
                        categories = d.categories, tags = d.tags,
                        updatedAt = d.updatedAt, source = "本地草稿迁移"))
                }
            }
        writeDrafts(keep)
    }

    /** A not-yet-published draft whose title exactly matches one server post
     *  belongs to that article (older builds could leave such copies): move
     *  it into that post's history instead of showing it in the list.
     *  Ambiguous titles (several server posts) are left untouched. */
    fun migrateTitleMatchedDrafts(siteUrl: String, serverPosts: List<Pair<String, String>>) {
        // One-time legacy cleanup per site, so a genuinely new same-title
        // draft written later is never swept into an old article's history.
        val flag = "title_mig_" + siteUrl.hashCode()
        if (prefs.getBoolean(flag, false)) return
        prefs.edit().putBoolean(flag, true).apply()
        val byTitle = serverPosts.filter { it.second.isNotBlank() }.groupBy { it.second.trim() }
        val matched = draftsAll().filter { d -> d.siteUrl == siteUrl &&
            d.postName == null && d.title.isNotBlank() &&
                byTitle[d.title.trim()]?.size == 1
        }
        if (matched.isEmpty()) return
        matched.forEach { d ->
            val postName = byTitle[d.title.trim()]!!.first().first
            addVersion(PostVersion(
                id = "mig-${d.id}-${d.updatedAt}", siteUrl = siteUrl,
                postName = postName, key = versionKey(postName, d.id),
                title = d.title, slug = d.slug, markdown = d.markdown, mode = d.mode,
                categories = d.categories, tags = d.tags,
                updatedAt = d.updatedAt, source = "本地草稿迁移"))
        }
        val ids = matched.map { it.id }.toSet()
        writeDrafts(draftsAll().filter { it.id !in ids })
    }

    private fun versionsAll(): List<PostVersion> {
        val raw = prefs.getString("post_versions", null) ?: return emptyList()
        val arr = try { JSONArray(raw) } catch (e: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            fun list(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            PostVersion(
                id = o.optString("id"), siteUrl = o.optString("siteUrl"),
                postName = o.optString("postName").ifBlank { null },
                key = o.optString("key"), title = o.optString("title"),
                slug = o.optString("slug"), markdown = o.optString("markdown"),
                mode = o.optString("mode", "markdown"),
                categories = list("categories"), tags = list("tags"),
                updatedAt = o.optLong("updatedAt"), source = o.optString("source"))
        }
    }

    private fun writeVersions(list: List<PostVersion>) {
        val arr = JSONArray()
        list.forEach { v ->
            arr.put(JSONObject()
                .put("id", v.id).put("siteUrl", v.siteUrl)
                .put("postName", v.postName ?: "").put("key", v.key)
                .put("title", v.title).put("slug", v.slug)
                .put("markdown", v.markdown).put("mode", v.mode)
                .put("categories", JSONArray(v.categories))
                .put("tags", JSONArray(v.tags))
                .put("updatedAt", v.updatedAt).put("source", v.source))
        }
        prefs.edit().putString("post_versions", arr.toString()).apply()
    }
}
