package com.polemarxos.spectrogram.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.polemarxos.spectrogram.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Self-update from GitHub Releases: the app downloads the APK itself and opens the system installer. */
object Updater {
    const val REPO = "polemarxos/Android-Spectrogram"
    val currentVersion: String get() = BuildConfig.VERSION_NAME

    data class Update(val version: String, val notes: String, val apkUrl: String, val size: Long, val sumsUrl: String? = null)

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "Spectrogram-Android/$currentVersion")
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    /** The newer release, or null. Throws on network errors. */
    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        val c = open("https://api.github.com/repos/$REPO/releases/latest")
        try {
            if (c.responseCode == 404) return@withContext null
            if (c.responseCode != 200) throw RuntimeException("GitHub answered ${c.responseCode}")
            parse(c.inputStream.bufferedReader().readText())?.takeIf { Versions.isNewer(it.version, currentVersion) }
        } finally {
            c.disconnect()
        }
    }

    fun parse(json: String): Update? {
        val o = JSONObject(json)
        val assets = o.optJSONArray("assets") ?: return null
        var best: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").equals("Spectrogram.apk", true)) best = a
            else if (best == null && a.optString("name").endsWith(".apk", true)) best = a
        }
        best ?: return null
        var sums: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").equals("SHA256SUMS.txt", true)) sums = a.optString("browser_download_url")
        }
        val notes = o.optString("body").substringBefore("### ").trim().ifEmpty { "Bug fixes and improvements." }
        return Update(o.optString("tag_name").removePrefix("v"), notes, best.optString("browser_download_url"), best.optLong("size"), sums)
    }

    suspend fun download(context: Context, u: Update, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val part = File(dir, "update.apk.part")
        var url = u.apkUrl
        var c = open(url)
        c.setRequestProperty("Accept", "application/octet-stream")
        var redirects = 0
        while (c.responseCode in 300..399 && redirects++ < 5) {
            url = c.getHeaderField("Location"); c.disconnect(); c = open(url)
        }
        try {
            if (c.responseCode != 200) throw RuntimeException("Download failed (${c.responseCode})")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: u.size
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (u.size > 0 && part.length() != u.size) { part.delete(); throw RuntimeException("The download was incomplete, please try again") }
        // Same check as the Windows app: the file must match the release's SHA-256 list.
        u.sumsUrl?.let { url ->
            val expected = expectedSha256(fetchText(url), u.apkUrl.substringAfterLast('/'))
            if (expected != null && !expected.equals(sha256(part), true)) {
                part.delete(); throw RuntimeException("The download is damaged (SHA-256 does not match), please try again")
            }
        }
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageArchiveInfo(part.absolutePath, 0)
        if (info?.packageName != context.packageName) { part.delete(); throw RuntimeException("The downloaded file is not a Spectrogram APK") }
        val apk = File(dir, "Spectrogram-${u.version}.apk")
        part.renameTo(apk)
        apk
    }

    private fun fetchText(url: String): String {
        var u = url
        var c = open(u)
        var redirects = 0
        while (c.responseCode in 300..399 && redirects++ < 5) { u = c.getHeaderField("Location"); c.disconnect(); c = open(u) }
        try {
            if (c.responseCode != 200) throw RuntimeException("Could not read the checksums (${c.responseCode})")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    /** The hash for [fileName] in a `sha256sum` list ("<hash>  <name>"). */
    fun expectedSha256(sums: String, fileName: String): String? = sums.lines().firstNotNullOfOrNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        if (parts.size == 2 && parts[1].trimStart('*').equals(fileName, true)) parts[0] else null
    }

    fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object Versions {
    fun parse(v: String) = v.trim().removePrefix("v").split('.', '-', '+').mapNotNull { it.toIntOrNull() }
    fun compare(a: String, b: String): Int {
        val x = parse(a); val y = parse(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
    fun isNewer(candidate: String, current: String) = compare(candidate, current) > 0
}
