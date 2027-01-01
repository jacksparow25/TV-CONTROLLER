package com.tvcontrol

import android.content.Context
import android.util.Base64
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Small ADB client over TCP (classic "adb tcpip" port, default 5555).
 * Does NOT support Android 11+ Wireless debugging pairing (TLS).
 * Every public call blocks: run it on a background thread.
 */
class Adb(private val ctx: Context) {

    companion object {
        const val A_CNXN = 0x4e584e43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257
        private const val VERSION = 0x01000001
        private const val MAX_PAYLOAD = 262144
        private val SHA1_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
    }

    private class Pkt(val cmd: Int, val a0: Int, val a1: Int, val data: ByteArray)

    private var socket: Socket? = null
    private var inp: DataInputStream? = null
    private var out: OutputStream? = null
    private var maxData = 4096
    private var nextId = 1
    private var priv: PrivateKey? = null
    private var pubStr = ""

    var host: String = ""
        private set
    var port: Int = 5555
        private set
    var deviceInfo: String = ""
        private set

    val isConnected: Boolean
        get() {
            val s = socket
            return s != null && s.isConnected && !s.isClosed
        }

    /** Remember the address without connecting. */
    @Synchronized
    fun setTarget(h: String, p: Int) {
        host = h
        port = p
    }

    // ---------- keys ----------

    private fun loadKeys() {
        if (priv != null) return
        val sp = ctx.getSharedPreferences("tvcontrol_adb", Context.MODE_PRIVATE)
        val ps = sp.getString("priv", null)
        val pu = sp.getString("pub", null)
        val kf = KeyFactory.getInstance("RSA")
        if (ps != null && pu != null) {
            priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(ps, Base64.NO_WRAP)))
            val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pu, Base64.NO_WRAP))) as RSAPublicKey
            pubStr = androidPubKey(pub)
            return
        }
        val g = KeyPairGenerator.getInstance("RSA")
        g.initialize(2048)
        val kp = g.generateKeyPair()
        sp.edit()
            .putString("priv", Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP))
            .putString("pub", Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP))
            .apply()
        priv = kp.private
        pubStr = androidPubKey(kp.public as RSAPublicKey)
    }

    /** The public key in the format adbd expects (RSAPublicKey struct, base64). */
    private fun androidPubKey(k: RSAPublicKey): String {
        val n = k.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        val mask = BigInteger.valueOf(0xffffffffL)
        val bb = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(64)
        bb.putInt(n0inv)
        for (i in 0 until 64) bb.putInt(n.shiftRight(32 * i).and(mask).toLong().toInt())
        for (i in 0 until 64) bb.putInt(rr.shiftRight(32 * i).and(mask).toLong().toInt())
        bb.putInt(k.publicExponent.toInt())
        return Base64.encodeToString(bb.array(), Base64.NO_WRAP) + " tvcontrol@phone"
    }

    private fun sign(token: ByteArray): ByteArray {
        val sg = Signature.getInstance("NONEwithRSA")
        sg.initSign(priv)
        sg.update(SHA1_PREFIX + token)
        return sg.sign()
    }

    // ---------- packets ----------

    private fun crc(d: ByteArray): Int {
        var s = 0
        for (x in d) s += x.toInt() and 0xff
        return s
    }

    private fun send(cmd: Int, a0: Int, a1: Int, data: ByteArray = ByteArray(0)) {
        val o = out ?: throw IOException("Not connected")
        val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(cmd)
        b.putInt(a0)
        b.putInt(a1)
        b.putInt(data.size)
        b.putInt(crc(data))
        b.putInt(cmd xor -1)
        o.write(b.array())
        if (data.isNotEmpty()) o.write(data)
        o.flush()
    }

    private fun recv(): Pkt {
        val i = inp ?: throw IOException("Not connected")
        val h = ByteArray(24)
        i.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int
        val a0 = b.int
        val a1 = b.int
        val len = b.int
        if (len < 0 || len > MAX_PAYLOAD * 4) throw IOException("Bad packet from TV")
        val d = ByteArray(len)
        if (len > 0) i.readFully(d)
        return Pkt(cmd, a0, a1, d)
    }

    // ---------- connection ----------

    @Synchronized
    fun connect(h: String, p: Int) {
        close()
        host = h
        port = p
        loadKeys()
        // Wi-Fi power saving or a sleeping TV can drop the first try, so try three times
        var sock: Socket? = null
        var last: IOException? = null
        for (attempt in 0..2) {
            val t = Socket()
            try {
                t.tcpNoDelay = true
                t.connect(InetSocketAddress(h, p), if (attempt == 0) 8000 else 5000)
                sock = t
                break
            } catch (e: IOException) {
                last = e
                try {
                    t.close()
                } catch (x: Exception) {
                }
                if (attempt < 2) Thread.sleep(800)
            }
        }
        val s = sock ?: throw last!!
        s.soTimeout = 60000
        socket = s
        inp = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
        out = BufferedOutputStream(s.getOutputStream(), 65536)
        try {
            send(A_CNXN, VERSION, MAX_PAYLOAD, "host::tvcontrol\u0000".toByteArray())
            var signed = false
            while (true) {
                val pk = recv()
                if (pk.cmd == A_CNXN) {
                    maxData = if (pk.a1 in 1..MAX_PAYLOAD) pk.a1 else if (pk.a1 > MAX_PAYLOAD) MAX_PAYLOAD else 4096
                    deviceInfo = String(pk.data)
                    break
                }
                if (pk.cmd == A_AUTH && pk.a0 == 1) {
                    if (!signed) {
                        signed = true
                        send(A_AUTH, 2, 0, sign(pk.data))
                    } else {
                        send(A_AUTH, 3, 0, (pubStr + "\u0000").toByteArray())
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            close()
            throw IOException("Timed out. Accept the debugging request on the TV, then connect again.")
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    @Synchronized
    fun close() {
        try {
            socket?.close()
        } catch (e: Exception) {
        }
        socket = null
        inp = null
        out = null
    }

    @Synchronized
    private fun ensure() {
        if (isConnected) return
        if (host.isEmpty()) throw IOException("No TV address. Open Tools, type the TV IP and press Connect.")
        connect(host, port)
    }

    // ---------- streams ----------

    inner class Stream(val local: Int, val remote: Int) {
        private val pending = java.util.ArrayDeque<ByteArray>()
        private var closed = false
        private var left = ByteArray(0)

        fun write(data: ByteArray) {
            var off = 0
            while (off < data.size) {
                val n = minOf(maxData, data.size - off)
                send(A_WRTE, local, remote, data.copyOfRange(off, off + n))
                off += n
                waitOkay()
            }
        }

        private fun waitOkay() {
            while (true) {
                val p = recv()
                if (p.a1 != local) continue
                if (p.cmd == A_OKAY) return
                if (p.cmd == A_WRTE) {
                    pending.add(p.data)
                    send(A_OKAY, local, remote)
                } else if (p.cmd == A_CLSE) {
                    closed = true
                    throw IOException("Connection closed by the TV")
                }
            }
        }

        /** Next chunk of output, or null when the TV closed the stream. */
        fun read(): ByteArray? {
            if (pending.isNotEmpty()) return pending.poll()
            while (!closed) {
                val p = recv()
                if (p.a1 != local) continue
                if (p.cmd == A_WRTE) {
                    send(A_OKAY, local, remote)
                    return p.data
                }
                if (p.cmd == A_CLSE) {
                    closed = true
                    return null
                }
            }
            return null
        }

        fun readN(n: Int): ByteArray {
            val res = ByteArray(n)
            var got = 0
            while (got < n) {
                if (left.isEmpty()) {
                    left = read() ?: throw IOException("TV closed the connection early")
                }
                val k = minOf(n - got, left.size)
                System.arraycopy(left, 0, res, got, k)
                got += k
                left = left.copyOfRange(k, left.size)
            }
            return res
        }

        fun close() {
            if (!closed) {
                closed = true
                try {
                    send(A_CLSE, local, remote)
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun open(dest: String): Stream {
        val local = nextId++
        send(A_OPEN, local, 0, (dest + "\u0000").toByteArray())
        while (true) {
            val p = recv()
            if (p.a1 != local) continue
            if (p.cmd == A_OKAY) return Stream(local, p.a0)
            if (p.cmd == A_CLSE) throw IOException("The TV refused: $dest")
        }
    }

    private fun run(dest: String, timeoutMs: Int): ByteArray {
        ensure()
        try {
            socket!!.soTimeout = timeoutMs
            val s = open(dest)
            val bo = ByteArrayOutputStream()
            while (true) {
                val d = s.read() ?: break
                bo.write(d)
            }
            return bo.toByteArray()
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    /** Runs a shell command and returns its text output. */
    @Synchronized
    fun shell(cmd: String, timeoutMs: Int = 60000): String {
        val b = run("shell:$cmd", timeoutMs)
        return String(b, Charsets.UTF_8).replace("\r\n", "\n")
    }

    /** Runs a command and returns raw bytes (for screencap). */
    @Synchronized
    fun exec(cmd: String, timeoutMs: Int = 60000): ByteArray = run("exec:$cmd", timeoutMs)

    private fun syncHdr(id: String, v: Int): ByteArray {
        val b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        b.put(id.toByteArray())
        b.putInt(v)
        return b.array()
    }

    /** Copies a stream to a file on the TV. onBytes gets the running total. */
    @Synchronized
    fun push(src: InputStream, remotePath: String, onBytes: (Long) -> Unit) {
        ensure()
        try {
            socket!!.soTimeout = 120000
            val s = open("sync:")
            val spec = (remotePath + ",33206").toByteArray()
            s.write(syncHdr("SEND", spec.size) + spec)
            val buf = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                if (n == 0) continue
                s.write(syncHdr("DATA", n) + buf.copyOf(n))
                total += n
                onBytes(total)
            }
            s.write(syncHdr("DONE", (System.currentTimeMillis() / 1000).toInt()))
            val h = s.readN(8)
            val id = String(h, 0, 4, Charsets.US_ASCII)
            val len = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id != "OKAY") {
                val msg = if (id == "FAIL" && len in 1..4096) String(s.readN(len)) else id
                s.close()
                throw IOException("Upload failed: $msg")
            }
            s.write(syncHdr("QUIT", 0))
            s.close()
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    /**
     * Copies a file from the TV to a phone file. Returns false (and copies nothing)
     * if the file is missing or bigger than maxBytes.
     */
    @Synchronized
    fun pull(remotePath: String, dest: java.io.File, maxBytes: Long, stop: () -> Boolean = { false }): Boolean {
        ensure()
        try {
            socket!!.soTimeout = 60000
            val s = open("sync:")
            val pb = remotePath.toByteArray()
            s.write(syncHdr("STAT", pb.size) + pb)
            val st = s.readN(16)
            val bb = ByteBuffer.wrap(st).order(ByteOrder.LITTLE_ENDIAN)
            val mode = bb.getInt(4)
            val size = bb.getInt(8).toLong() and 0xffffffffL
            if (mode == 0 || size > maxBytes) {
                s.write(syncHdr("QUIT", 0))
                s.close()
                return false
            }
            s.write(syncHdr("RECV", pb.size) + pb)
            val fo = java.io.FileOutputStream(dest)
            var ok = false
            try {
                while (true) {
                    val h = s.readN(8)
                    val id = String(h, 0, 4, Charsets.US_ASCII)
                    val len = ByteBuffer.wrap(h, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (stop()) throw IOException("Cancelled")
                    if (id == "DATA") {
                        fo.write(s.readN(len))
                    } else if (id == "DONE") {
                        ok = true
                        break
                    } else {
                        val msg = if (id == "FAIL" && len in 1..4096) String(s.readN(len)) else id
                        throw IOException("Download failed: $msg")
                    }
                }
            } finally {
                fo.close()
            }
            s.write(syncHdr("QUIT", 0))
            s.close()
            return ok
        } catch (e: IOException) {
            close()
            throw e
        }
    }
}
