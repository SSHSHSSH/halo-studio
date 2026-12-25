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

/** Local autosaved draft (per site). postName set when editing an existing post. */
data class LocalDraft(
    val id: String, val siteUrl: String, val postName: String?,
    val title: String, val slug: String, val markdown: String, val mode: String,
    val categories: List<String>, val tags: List<String>, val updatedAt: Long
)

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("halo_admin", Context.MODE_PRIVATE)

    var fingerprintEnabled: Boolean
        get() = prefs.getBoolean("fingerprint", false)
        set(v) = prefs.edit().putBoolean("fingerprint", v).apply()

    /** Liquid glass intensity for the floating tab bar: 0 none, 1 standard, 2 extreme. */
    var glassLevel: Int
        get() = prefs.getInt("glass_level", 1)
        set(v) = prefs.edit().putInt("glass_level", v.coerceIn(0, 2)).apply()

    var currentSiteUrl: String?
        get() = prefs.getString("current_site", null)
        set(v) = prefs.edit().putString("current_site", v).apply()

    fun sites(): List<Site> {
        val raw = prefs.getString("sites", null) ?: return emptyList()
        val arr = JSONArray(raw)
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

    // Session cookie encrypted with Android Keystore AES-GCM. Password is never stored.
    fun saveSession(siteUrl: String, cookie: String) {
        prefs.edit().putString("session_" + siteUrl.hashCode(), encrypt(cookie)).apply()
    }

    fun session(siteUrl: String): String? =
        prefs.getString("session_" + siteUrl.hashCode(), null)?.let { decrypt(it) }

    fun hasSession(siteUrl: String): Boolean =
        prefs.getString("session_" + siteUrl.hashCode(), null) != null

    fun clearSession(siteUrl: String) =
        prefs.edit().remove("session_" + siteUrl.hashCode()).apply()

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

    private fun draftsAll(): List<LocalDraft> {
        val raw = prefs.getString("drafts", null) ?: return emptyList()
        val arr = JSONArray(raw)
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
}
