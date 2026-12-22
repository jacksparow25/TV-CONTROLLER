package com.tvcontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.android.apksig.ApkSigner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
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

    private fun asset(c: Context, n: String) = c.assets.open(n).use { it.readBytes() }

    private fun banner(label: String, icon: Bitmap): ByteArray {
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(10, 15, 30))
        c.drawBitmap(icon, null, Rect(40, 100, 200, 260), Paint(Paint.FILTER_BITMAP_FLAG))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        p.textSize = 46f
        p.isFakeBoldText = true
        val lines = ArrayList<String>()
        var cur = ""
        for (w in label.split(" ")) {
            val t = (cur + " " + w).trim()
            if (p.measureText(t) > 380 && cur.isNotEmpty()) {
                lines.add(cur)
                cur = w
            } else cur = t
        }
        lines.add(cur)
        val show = lines.take(3)
        var y = 196f - 28 * show.size
        for (l in show) {
            c.drawText(l, 230f, y, p)
            y += 56
        }
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    fun build(c: Context, target: String, label: String, icon: Bitmap): File {
        val id = id(target)
        val png = banner(label, icon)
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
