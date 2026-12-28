package com.tvcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.android.apksig.ApkSigner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Builds a TV launcher shortcut APK on the phone (same method as TV Shortcuts 1.1.1). */
object Shortcuts {
    const val PREFIX = "com.tvshortcuts.s."

    fun id(target: String): String {
        val md = MessageDigest.getInstance("MD5").digest(target.toByteArray())
        return PREFIX + "a" + md.joinToString("") { "%02x".format(it) }.take(16)
    }

    fun isWeb(target: String): Boolean = target.startsWith("http://") || target.startsWith("https://")

    /** Full link, or null if it is not usable. The template has room for 100 characters. */
    fun webUrl(text: String): String? {
        var u = text.trim()
        if (u.isEmpty() || u.any { it.isWhitespace() }) return null
        if (!u.contains("://")) u = "https://$u"
        if (!isWeb(u) || u.toByteArray().size != u.length || u.length > StubPatcher.TARGET_PH.length) return null
        val host = try { URL(u).host } catch (e: Exception) { "" }
        return if (host.contains(".")) u else null
    }

    private fun iconFile(c: Context, url: String) = File(c.filesDir, "web-" + id(url) + ".png")

    fun savedIcon(c: Context, url: String): Bitmap? = BitmapFactory.decodeFile(iconFile(c, url).path)

    private fun download(url: String): Pair<URL, ByteArray>? = try {
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = 6000
        h.readTimeout = 6000
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) Chrome/120 Safari/537.36")
        try {
            if (h.responseCode != 200) null
            else h.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < 2_000_000) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                Pair(h.url, out.toByteArray())
            }
        } finally {
            h.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    /** Saves the site's icon on the phone. Does nothing if the site has no usable one. */
    fun fetchWebIcon(c: Context, url: String) {
        val page = download(url)
        val base = page?.first ?: URL(url)
        val links = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
            .findAll(page?.second?.let { String(it) } ?: "")
            .map { it.value }
            .filter { Regex("rel\\s*=\\s*[\"'][^\"']*icon", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            .sortedByDescending { it.contains("apple-touch", true) }
            .mapNotNull { Regex("href\\s*=\\s*[\"']([^\"']+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            .toList()
        for (link in (links + "/apple-touch-icon.png" + "/favicon.ico").take(6)) {
            val data = try { download(URL(base, link).toString())?.second } catch (e: Exception) { null } ?: continue
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: continue
            if (bmp.width < 48) continue
            val icon = Bitmap.createScaledBitmap(bmp, 360, 360, true)
            iconFile(c, url).outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        }
    }

    private fun asset(c: Context, n: String) = c.assets.open(n).use { it.readBytes() }

    private fun banner(icon: Bitmap): ByteArray {
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        // Google TV cuts the middle of the banner into a circle, so the icon sits there
        val edge = icon.getPixel(icon.width / 2, icon.height / 16)
        c.drawColor(if (Color.alpha(edge) == 255) edge else Color.rgb(10, 15, 30))
        c.drawBitmap(icon, null, Rect(140, 0, 500, 360), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    fun build(c: Context, target: String, label: String, icon: Bitmap): File {
        val id = id(target)
        val png = banner(icon)
        val dir = File(c.cacheDir, "stubs")
        dir.mkdirs()
        val unsigned = File(dir, "$id-u.apk")
        val signed = File(dir, "$id.apk")
        var hasBanner = false
        ZipInputStream(ByteArrayInputStream(asset(c, "stub-template.apk"))).use { zin ->
            ZipOutputStream(unsigned.outputStream()).use { zout ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val n = e.name
                    if (e.isDirectory || n.startsWith("META-INF/")) continue
                    var data = zin.readBytes()
                    if (n == "AndroidManifest.xml") data = StubPatcher.patchManifest(data, id, label, target)
                    else if (n == "resources.arsc") data = StubPatcher.patchArsc(data, id)
                    else if (n.matches(Regex("res/drawable[^/]*/banner\\.png"))) {
                        data = png
                        hasBanner = true
                    }
                    zout.putNextEntry(ZipEntry(n))
                    zout.write(data)
                    zout.closeEntry()
                }
            }
        }
        if (!hasBanner) throw Exception("Template has no banner image")
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(asset(c, "stub.key")))
        val crt = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(asset(c, "stub.crt"))) as X509Certificate
        signed.delete()
        ApkSigner.Builder(listOf(ApkSigner.SignerConfig.Builder("stub", key, listOf(crt)).build()))
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setMinSdkVersion(21)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .build()
            .sign()
        unsigned.delete()
        return signed
    }
}
