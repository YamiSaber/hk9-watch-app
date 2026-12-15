package com.hk9.watch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the app's GitHub releases. Each cloud build publishes a release
 * tagged like "v2.2-b115" (115 = versionCode) with the APK attached. The app compares
 * versionCodes, downloads the APK and hands it to Android's installer (the user taps Install).
 */
object Updater {
    private const val REPO = "YamiSaber/hk9-watch-app"
    private val main = Handler(Looper.getMainLooper())

    data class Release(val code: Long, val name: String, val notes: String, val apkUrl: String, val size: Long)

    data class State(
        val checking: Boolean = false,
        val available: Release? = null,
        val progress: Float? = null,      // 0..1 while downloading
        val message: String? = null,
        val lastCheck: Long = 0L,
    )

    val state = MutableStateFlow(State())

    fun currentCode(ctx: Context): Long = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (_: Exception) { 0L }

    /** Checks at most every 6 hours unless [manual]. Runs in the background. */
    fun check(ctx: Context, manual: Boolean = false) {
        val st = state.value
        if (st.checking || st.progress != null) return
        if (!manual && System.currentTimeMillis() - st.lastCheck < 6 * 3600_000L) return
        val app = ctx.applicationContext
        state.update { it.copy(checking = true, message = null) }
        Thread {
            try {
                val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "HK9Watch")
                if (c.responseCode == 404) {
                    done { it.copy(checking = false, available = null, message = "No updates published yet.", lastCheck = System.currentTimeMillis()) }
                    return@Thread
                }
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val tag = json.optString("tag_name")
                val code = Regex("b(\\d+)$").find(tag)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val assets = json.optJSONArray("assets")
                var url = ""; var size = 0L
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); size = a.optLong("size") }
                }
                val rel = Release(code, json.optString("name", tag), json.optString("body"), url, size)
                val newer = code > currentCode(app) && url.isNotEmpty() && trustedHost(URL(url))
                done {
                    it.copy(checking = false, available = if (newer) rel else null,
                        message = if (newer) null else "You have the latest version.", lastCheck = System.currentTimeMillis())
                }
            } catch (e: Exception) {
                done { it.copy(checking = false, message = "Couldn't check for updates. Check your internet.") }
            }
        }.start()
    }

    /** Downloads the update and opens Android's installer. */
    fun downloadAndInstall(ctx: Context) {
        val rel = state.value.available ?: return
        if (state.value.progress != null) return
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            // One-time Android permission: "Allow from this source".
            state.update { it.copy(message = "Allow HK9 Watch to install updates, then tap Install again.") }
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
            return
        }
        state.update { it.copy(progress = 0f, message = null) }
        Thread {
            try {
                val dir = File(app.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "HK9-Watch.apk")
                var url = URL(rel.apkUrl)
                var c: HttpURLConnection
                var hops = 0
                while (true) {   // follow GitHub's redirect to its download server
                    c = url.openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 15_000; c.readTimeout = 30_000
                    c.setRequestProperty("User-Agent", "HK9Watch")
                    val code = c.responseCode
                    if (code in 300..399 && hops < 5) {
                        val next = URL(url, c.getHeaderField("Location")); c.disconnect()
                        if (!trustedHost(next)) throw IllegalStateException("unexpected download address")
                        url = next; hops++; continue
                    }
                    if (code != 200) throw IllegalStateException("server answered $code")
                    break
                }
                val total = if (c.contentLengthLong > 0) c.contentLengthLong else rel.size
                var read = 0L; var lastPost = 0L
                c.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            o.write(buf, 0, n); read += n
                            val now = System.currentTimeMillis()
                            if (total > 0 && now - lastPost > 200) { lastPost = now; val p = read.toFloat() / total; done { it.copy(progress = p) } }
                        }
                    }
                }
                c.disconnect()
                // Safety checks before Android's installer opens it.
                if (rel.size > 0 && out.length() != rel.size) { out.delete(); throw IllegalStateException("incomplete download, try again") }
                verifyApk(app, out)
                done { it.copy(progress = null) }
                main.post {
                    val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", out)
                    app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch (e: Exception) {
                done { it.copy(progress = null, message = "Download failed: ${e.message ?: "unknown error"}") }
            }
        }.start()
    }

    private fun done(block: (State) -> State) { main.post { state.update(block) } }

    /** Downloads only come from GitHub, over HTTPS. */
    private fun trustedHost(u: URL): Boolean = u.protocol == "https" && (u.host == "github.com" ||
        u.host.endsWith(".githubusercontent.com") || u.host == "api.github.com")

    /**
     * The file must be this app (same package name), newer than what's installed, and signed with
     * the same key. Android also checks the key, but this gives a clear message instead of a failed install.
     */
    private fun verifyApk(ctx: Context, apk: File) {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            else @Suppress("DEPRECATION") android.content.pm.PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(apk.path, flags)
        fun bad(why: String): Nothing { apk.delete(); throw IllegalStateException(why) }
        if (info == null) bad("the file isn't a valid app")
        if (info.packageName != ctx.packageName) bad("the file is a different app")
        val newCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (newCode <= currentCode(ctx)) bad("the file isn't newer than this version")
        val installed = pm.getPackageInfo(ctx.packageName, flags)
        fun certs(p: android.content.pm.PackageInfo): Set<String> = if (Build.VERSION.SDK_INT >= 28) {
            val si = p.signingInfo ?: return emptySet()
            (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory)
                ?.map { it.toCharsString() }?.toSet() ?: emptySet()
        } else @Suppress("DEPRECATION") (p.signatures?.map { it.toCharsString() }?.toSet() ?: emptySet())
        val mine = certs(installed); val theirs = certs(info)
        // Archive info may not include signatures on some phones; then Android's installer checks it.
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine.intersect(theirs).isEmpty())
            bad("the update is signed with a different key – install it manually from GitHub")
    }
}
