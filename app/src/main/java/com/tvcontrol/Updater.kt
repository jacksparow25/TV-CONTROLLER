package com.tvcontrol

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * In-app update from the GitHub Releases of this app's own repository.
 * The repository name and build number are put into BuildConfig by the GitHub Actions build.
 * All callbacks run on the main thread.
 */
class Updater(private val ctx: Context) {

    class Info(
        val build: Int,
        val tag: String,
        val url: String,
        val size: Long,
        val page: String
    )

    companion object {
        fun mb(n: Long): String = String.format(Locale.US, "%.1f MB", n / 1048576.0)
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var cancelled = false

    @Volatile
    private var busy = false

    val repo: String get() = BuildConfig.UPDATE_REPO
    val installedBuild: Int get() = BuildConfig.BUILD_NUM

    fun releasesPage(): String = "https://github.com/$repo/releases"

    private fun apkFile(): File = File(File(ctx.cacheDir, "updates"), "update.apk")

    /** onDone(info, error): error set = failed; both null = already up to date. */
    fun check(onDone: (Info?, String?) -> Unit) {
        if (repo.isEmpty()) {
            onDone(null, "Update source unknown. Use the APK built by GitHub Actions.")
            return
        }
        Thread {
            var info: Info? = null
            var err: String? = null
            try {
                val c = URL("https://api.github.com/repos/$repo/releases/latest")
                    .openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 20000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "TVControl")
                val code = c.responseCode
                if (code == 404) {
                    err = "No release found yet."
                } else if (code != 200) {
                    err = "GitHub error $code"
                } else {
                    val body = c.inputStream.bufferedReader().use { it.readText() }
                    val j = JSONObject(body)
                    val tag = j.optString("tag_name")
                    val n = tag.substringAfterLast('-').toIntOrNull() ?: 0
                    val arr = j.optJSONArray("assets")
                    var url = ""
                    var size = 0L
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val a = arr.getJSONObject(i)
                            if (a.optString("name").endsWith(".apk")) {
                                url = a.optString("browser_download_url")
                                size = a.optLong("size")
                                break
                            }
                        }
                    }
                    if (n > installedBuild && url.isNotEmpty()) {
                        info = Info(n, tag, url, size, j.optString("html_url", releasesPage()))
                    }
                }
                c.disconnect()
            } catch (e: Exception) {
                err = "Could not check: " + (e.message ?: e.javaClass.simpleName)
            }
            val i2 = info
            val e2 = err
            main.post { onDone(i2, e2) }
        }.start()
    }

    /** onProgress(bytesDone, bytesTotal, bytesPerSecond); onDone(file, error). */
    fun download(
        info: Info,
        onProgress: (Long, Long, Double) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        if (busy) {
            onDone(null, "A download is already running.")
            return
        }
        busy = true
        cancelled = false
        Thread {
            var result: File? = null
            var err: String? = null
            val out = apkFile()
            try {
                out.parentFile?.mkdirs()
                val c = URL(info.url).openConnection() as HttpURLConnection
                c.connectTimeout = 20000
                c.readTimeout = 30000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "TVControl")
                if (c.responseCode != 200) throw IOException("GitHub error " + c.responseCode)
                val total = if (c.contentLengthLong > 0) c.contentLengthLong else info.size
                var got = 0L
                var last = System.currentTimeMillis()
                var lastGot = 0L
                c.inputStream.use { inp ->
                    FileOutputStream(out).use { os ->
                        val buf = ByteArray(32768)
                        while (true) {
                            if (cancelled) throw IOException("Cancelled")
                            val n = inp.read(buf)
                            if (n < 0) break
                            os.write(buf, 0, n)
                            got += n
                            val now = System.currentTimeMillis()
                            if (now - last >= 400) {
                                val sp = (got - lastGot) * 1000.0 / (now - last)
                                lastGot = got
                                last = now
                                val g = got
                                main.post { onProgress(g, total, sp) }
                            }
                        }
                    }
                }
                c.disconnect()
                if (total > 0 && got < total) throw IOException("Download incomplete")
                result = out
            } catch (e: Exception) {
                out.delete()
                err = if (cancelled) "Cancelled." else "Download failed: " + (e.message ?: e.javaClass.simpleName)
            }
            busy = false
            val r2 = result
            val e2 = err
            main.post { onDone(r2, e2) }
        }.start()
    }

    fun cancel() {
        cancelled = true
    }

    /** Opens the system installer. Returns a message to show, or null if the installer opened. */
    fun install(): String? {
        if (!apkFile().exists()) return "Update file missing. Download it again."
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            try {
                val s = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + ctx.packageName)
                )
                s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(s)
                return "Allow TV control to install apps, press Back, then tap Install now."
            } catch (e: Exception) {
                // no such settings screen on this box: try the installer anyway
            }
        }
        return try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(
                Uri.parse("content://" + ctx.packageName + ".apk/update.apk"),
                "application/vnd.android.package-archive"
            )
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            null
        } catch (e: Exception) {
            "Could not open the installer. Use Open in browser."
        }
    }

    fun openWeb(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
        }
    }
}
