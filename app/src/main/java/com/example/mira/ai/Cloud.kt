package com.example.mira.ai

import android.content.Context
import android.util.Base64
import com.example.mira.core.Prefs
import com.example.mira.security.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

object Metricool {
    /** Schedules a post. [localDateTime] is "yyyy-MM-ddTHH:mm:ss" in the device time zone. */
    suspend fun schedule(video: String, caption: String, localDateTime: String, zone: String, networks: List<String>, autoPublish: Boolean): String {
        val token = SecureStore.get(SecureStore.METRICOOL_TOKEN)
        val url = "https://app.metricool.com/api/v2/scheduler/posts".toHttpUrl().newBuilder()
            .addQueryParameter("blogId", SecureStore.get(SecureStore.METRICOOL_BLOG))
            .addQueryParameter("userId", SecureStore.get(SecureStore.METRICOOL_USER)).build()
        val body = JSONObject()
            .put("publicationDate", JSONObject().put("dateTime", localDateTime).put("timezone", zone))
            .put("text", caption)
            .put("providers", JSONArray().also { a -> networks.forEach { a.put(JSONObject().put("network", it)) } })
            .put("media", JSONArray().put(video))
            .put("saveExternalMediaFiles", true)
            .put("autoPublish", autoPublish)
        if ("instagram" in networks) body.put("instagramData", JSONObject().put("type", "REEL"))
        if ("facebook" in networks) body.put("facebookData", JSONObject().put("type", "REEL"))
        return Http.text(Request.Builder().url(url).header("X-Mc-Auth", token).post(Http.json(body.toString())).build())
    }
}

data class CloudFile(val id: String, val bucket: String, val path: String, val name: String, val mine: Boolean)

/** Minimal Supabase Auth, Storage and PostgREST client using only the publishable key. */
object Supabase {
    val BUCKETS = listOf("documents", "skills", "voice-models")

    fun url() = SecureStore.get(SecureStore.SUPABASE_URL).trimEnd('/')
    private fun anon() = SecureStore.get(SecureStore.SUPABASE_ANON)
    fun configured() = url().isNotEmpty() && anon().isNotEmpty()

    /** Rejects secret and service_role keys so they are never stored. */
    fun isForbiddenKey(key: String): Boolean {
        val k = key.trim()
        if (k.startsWith("sb_secret_")) return true
        val payload = k.split('.').getOrNull(1) ?: return false
        return runCatching {
            JSONObject(String(Base64.decode(payload, Base64.URL_SAFE))).optString("role") != "anon"
        }.getOrDefault(true)
    }

    fun configure(url: String, key: String) {
        require(url.startsWith("https://")) { "Project URL must start with https://" }
        require(!isForbiddenKey(key)) { "Only the publishable/anon key is allowed, never a secret or service_role key" }
        if (url.trimEnd('/') != url()) signOut()
        SecureStore.put(SecureStore.SUPABASE_URL, url.trim().trimEnd('/'))
        SecureStore.put(SecureStore.SUPABASE_ANON, key.trim())
        Prefs.changes.value++
    }

    private fun session() = runCatching { JSONObject(SecureStore.get(SecureStore.SUPABASE_SESSION)) }.getOrNull()
    fun email(): String? = session()?.optString("email")
    fun userId(): String? = session()?.optString("uid")
    fun signOut() { SecureStore.put(SecureStore.SUPABASE_SESSION, ""); Prefs.changes.value++ }

    private fun request(path: String, token: String? = null): Request.Builder {
        check(configured()) { "Set the Supabase URL and publishable key first" }
        val b = Request.Builder().url(url() + path).header("apikey", anon())
        if (token != null) b.header("Authorization", "Bearer $token")
        return b
    }

    private fun store(res: JSONObject, email: String) {
        SecureStore.put(SecureStore.SUPABASE_SESSION, JSONObject()
            .put("access", res.getString("access_token")).put("refresh", res.getString("refresh_token"))
            .put("expires", System.currentTimeMillis() + res.optLong("expires_in", 3600) * 1000)
            .put("uid", res.getJSONObject("user").getString("id")).put("email", email).toString())
        Prefs.changes.value++
    }

    /** Returns false when the account was created but needs email confirmation. */
    suspend fun auth(email: String, password: String, signUp: Boolean): Boolean {
        val path = if (signUp) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
        val body = JSONObject().put("email", email).put("password", password)
        val res = JSONObject(Http.text(request(path).post(Http.json(body.toString())).build()))
        if (!res.has("access_token")) return false
        store(res, email)
        return true
    }

    private suspend fun token(): String {
        val s = session() ?: error("Sign in first")
        if (System.currentTimeMillis() < s.getLong("expires") - 60_000) return s.getString("access")
        val body = JSONObject().put("refresh_token", s.getString("refresh"))
        val res = JSONObject(Http.text(request("/auth/v1/token?grant_type=refresh_token").post(Http.json(body.toString())).build()))
        store(res, s.optString("email"))
        return res.getString("access_token")
    }

    /** Everyone (signed in or not) can list and read shared files. */
    suspend fun files(): List<CloudFile> {
        val bearer = if (session() != null) token() else null
        val res = JSONArray(Http.text(request("/rest/v1/shared_files?select=id,owner,bucket,path,name&order=created_at.desc&limit=200", bearer).build()))
        return (0 until res.length()).map { res.getJSONObject(it) }.map {
            CloudFile(it.getString("id"), it.getString("bucket"), it.getString("path"), it.getString("name"), it.getString("owner") == userId())
        }
    }

    private fun objectPath(bucket: String, path: String) = "$bucket/" + path.split('/').joinToString("/") { android.net.Uri.encode(it) }

    suspend fun upload(bucket: String, file: File, name: String, mime: String) {
        val t = token()
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80)
        // Owner folder + random-free hash keeps non Latin names unique while remaining storage safe.
        val path = "${userId()}/${Integer.toHexString(name.hashCode())}_$safe"
        Http.text(request("/storage/v1/object/${objectPath(bucket, path)}", t).header("x-upsert", "true")
            .post(file.asRequestBody(mime.toMediaTypeOrNull())).build())
        val row = JSONObject().put("owner", userId()).put("bucket", bucket).put("path", path).put("name", name)
        Http.text(request("/rest/v1/shared_files?on_conflict=bucket,path", t)
            .header("Prefer", "resolution=merge-duplicates").post(Http.json(row.toString())).build())
    }

    suspend fun download(context: Context, f: CloudFile): File {
        val dir = File(context.filesDir, "library").apply { mkdirs() }
        val target = File(dir, "${System.currentTimeMillis()}_${File(f.name).name}")
        Http.await(request("/storage/v1/object/public/${objectPath(f.bucket, f.path)}").build()).use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, "Download failed (HTTP ${r.code})")
            withContext(Dispatchers.IO) { target.outputStream().use { out -> r.body!!.byteStream().copyTo(out) } }
        }
        return target
    }

    suspend fun delete(f: CloudFile) {
        val t = token()
        Http.text(request("/storage/v1/object/${objectPath(f.bucket, f.path)}", t).delete().build())
        Http.text(request("/rest/v1/shared_files?id=eq.${f.id}", t).delete().build())
    }

    suspend fun privateNotes(): List<Pair<String, String>> {
        val res = JSONArray(Http.text(request("/rest/v1/private_notes?select=id,body&order=created_at.desc&limit=100", token()).build()))
        return (0 until res.length()).map { res.getJSONObject(it) }.map { it.getString("id") to it.getString("body") }
    }

    suspend fun addPrivateNote(body: String) {
        val t = token()
        val row = JSONObject().put("owner", userId()).put("body", body)
        Http.text(request("/rest/v1/private_notes", t).post(Http.json(row.toString())).build())
    }

    suspend fun deletePrivateNote(id: String) {
        Http.text(request("/rest/v1/private_notes?id=eq.$id", token()).delete().build())
    }
}

data class UpdateInfo(val versionCode: Int, val versionName: String, val apkUrl: String, val sha256: String, val notes: String)

object Updater {
    suspend fun check(): UpdateInfo {
        val repo = Prefs.updateRepo.ifBlank { com.example.mira.BuildConfig.UPDATE_REPO }
        require(repo.matches(Regex("[\\w.-]+/[\\w.-]+"))) { "Set the GitHub repository as owner/name" }
        val url = "https://raw.githubusercontent.com/$repo/${Prefs.updateBranch}/update/version.json"
        val o = JSONObject(Http.text(Request.Builder().url(url).header("Cache-Control", "no-cache").build()))
        val apk = o.getString("apkUrl")
        require(apk.startsWith("https://")) { "apkUrl must use https" }
        return UpdateInfo(o.getInt("versionCode"), o.optString("versionName"), apk, o.optString("sha256"), o.optString("notes"))
    }

    suspend fun download(context: Context, info: UpdateInfo, progress: (Int) -> Unit): File {
        val file = File(context.cacheDir, "updates").apply { mkdirs() }.resolve("mira-${info.versionCode}.apk")
        Http.await(Request.Builder().url(info.apkUrl).build()).use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, "Download failed (HTTP ${r.code})")
            withContext(Dispatchers.IO) {
                val body = r.body!!
                val total = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); digest.update(buf, 0, n); done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != lastPct) { lastPct = pct; progress(pct) }
                        }
                    }
                }
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (info.sha256.isNotBlank() && !hex.equals(info.sha256.trim(), true)) {
                    file.delete(); error("Checksum mismatch; download discarded")
                }
            }
        }
        val pkg = context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName
        if (pkg != context.packageName) { file.delete(); error("Downloaded file is not a Mira APK") }
        return file
    }
}
