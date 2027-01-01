package com.tvcontrol

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** The phone as a Bluetooth keyboard, media remote and mouse (HID device, Android 9+). */
@SuppressLint("MissingPermission", "NewApi")
object BtRemote {
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var registered = false
    private var asking = false
    private val io = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger()
    private val main = Handler(Looper.getMainLooper())
    var onChange: (() -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences("bt", Context.MODE_PRIVATE)
    fun on(c: Context) = Build.VERSION.SDK_INT >= 28 && prefs(c).getBoolean("on", false)
    fun setOn(c: Context, v: Boolean) = prefs(c).edit().putBoolean("on", v).apply()
    private fun adapter(c: Context) = (c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private fun changed() { main.post { onChange?.invoke() } }

    fun allowed(a: Activity): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val need = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        return need.all { a.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    /** Safe to call again: asks for permission, opens the HID service and registers as needed. */
    fun start(a: Activity) {
        if (Build.VERSION.SDK_INT < 28) return
        if (!allowed(a)) {
            if (!asking) {
                asking = true
                a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 77)
            }
            return
        }
        val ad = adapter(a) ?: return
        if (!ad.isEnabled) {
            a.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        if (hid != null) {
            if (!registered) register(a.applicationContext)
            return
        }
        val app = a.applicationContext
        ad.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                register(app)
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                host = null
                registered = false
                changed()
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun register(c: Context) {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "TV Controller", "Remote, keyboard and mouse", "TV Controller",
            BluetoothHidDevice.SUBCLASS1_COMBO, DESC
        )
        hid?.registerApp(sdp, null, null, io, object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
                registered = reg
                if (!reg) host = null
                val saved = prefs(c).getString("mac", null)
                if (reg && saved != null) adapter(c)?.getRemoteDevice(saved)?.let { hid?.connect(it) }
                changed()
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                if (state == BluetoothProfile.STATE_CONNECTED && device != null) {
                    host = device
                    prefs(c).edit().putString("mac", device.address).apply()
                } else if (device?.address == host?.address) {
                    host = null
                }
                changed()
            }
        })
    }

    fun status(c: Context): String = when {
        host != null -> "Connected: " + (host?.name ?: host?.address)
        adapter(c)?.isEnabled != true -> "Bluetooth is off. Tap to set up"
        registered -> "Not connected. Tap to choose the TV"
        else -> "Tap to set up Bluetooth"
    }

    fun paired(c: Context): List<BluetoothDevice> = adapter(c)?.bondedDevices?.toList() ?: emptyList()

    fun connect(d: BluetoothDevice) {
        host?.let { if (it.address != d.address) hid?.disconnect(it) }
        hid?.connect(d)
    }

    // Android key code to consumer usage, or to keyboard usage
    private val media = mapOf(4 to 0x224, 3 to 0x223, 82 to 0x40, 84 to 0x221, 85 to 0xCD, 87 to 0xB5, 88 to 0xB6,
        24 to 0xE9, 25 to 0xEA, 164 to 0xE2, 26 to 0x30)
    private val board = mapOf(19 to 0x52, 20 to 0x51, 21 to 0x50, 22 to 0x4F, 23 to 0x28, 66 to 0x28, 67 to 0x2A)

    private fun report(id: Int, vararg b: Int) {
        val h = host ?: return
        hid?.sendReport(h, id, ByteArray(b.size) { b[it].toByte() })
    }

    private fun tap(id: Int, down: IntArray) {
        report(id, *down)
        Thread.sleep(12)
        report(id, *IntArray(down.size))
        Thread.sleep(12)
    }

    private fun run(c: Context, job: () -> Unit): Boolean {
        if (host == null) {
            android.widget.Toast.makeText(c, "Bluetooth TV not connected", android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        pending.incrementAndGet()
        io.execute { try { job() } finally { pending.decrementAndGet() } }
        return true
    }

    fun keys(c: Context, codes: List<Int>, droppable: Boolean) {
        if (droppable && pending.get() > 0) return
        run(c) {
            for (k in codes) {
                val m = media[k]
                val b = board[k]
                if (m != null) tap(2, intArrayOf(m and 255, m shr 8))
                else if (b != null) tap(1, intArrayOf(0, 0, b, 0, 0, 0, 0, 0))
            }
        }
    }

    /** US keyboard layout. Characters outside it are skipped. */
    fun type(c: Context, s: String, enter: Boolean) {
        val plain = "-=[]\\;'`,./"
        val shifted = "_+{}|:\"~<>?"
        val codes = intArrayOf(0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
        run(c) {
            for (ch in if (enter) s + "\n" else s) {
                var mod = 0
                val u = when {
                    ch in 'a'..'z' -> 4 + (ch - 'a')
                    ch in 'A'..'Z' -> { mod = 2; 4 + (ch - 'A') }
                    ch in '1'..'9' -> 0x1E + (ch - '1')
                    ch == '0' -> 0x27
                    ch == ' ' -> 0x2C
                    ch == '\n' -> 0x28
                    ch in plain -> codes[plain.indexOf(ch)]
                    ch in shifted -> { mod = 2; codes[shifted.indexOf(ch)] }
                    ch in "!@#$%^&*()" -> { mod = 2; 0x1E + "!@#$%^&*()".indexOf(ch) }
                    else -> 0
                }
                if (u != 0) tap(1, intArrayOf(mod, 0, u, 0, 0, 0, 0, 0))
            }
        }
    }

    fun mouse(dx: Int, dy: Int, wheel: Int) {
        if (host != null) io.execute { report(3, 0, dx.coerceIn(-127, 127), dy.coerceIn(-127, 127), wheel) }
    }

    fun click(c: Context) {
        run(c) { tap(3, intArrayOf(1, 0, 0, 0)) }
    }

    private val DESC = ("05010906a101850105071 9e029e71500250175019508810295017508810195067508150025 65050719002965810 0c0" +
        "050c0901a10185021500 26ff031900 2aff03751095018100c0" +
        "05010902a10185030901a100050919012903150025019503750181029501750581010501093009310938158 1257f750895038106c0c0")
        .replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

/** Touchpad for the Bluetooth mouse: drag moves, tap clicks, two fingers scroll. */
class MousePad(c: Context) : View(c) {
    private var lx = 0f
    private var ly = 0f
    private var moved = 0f
    private var wheel = 0f

    init {
        background = Ui.shape(c, Ui.ITEM, 18, 0, 0)
        contentDescription = "Mouse pad: drag to move, tap to click, two fingers to scroll"
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                lx = e.x; ly = e.y; moved = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> moved = 999f
            MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lx = e.getX(i); ly = e.getY(i) }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lx
                val dy = e.y - ly
                moved += Math.abs(dx) + Math.abs(dy)
                if (e.pointerCount > 1) {
                    wheel += dy / 40f
                    val w = wheel.toInt()
                    if (w != 0) { BtRemote.mouse(0, 0, w); wheel -= w }
                    lx = e.x; ly = e.y
                } else if (Math.abs(dx) >= 1f || Math.abs(dy) >= 1f) {
                    BtRemote.mouse((dx * 0.8f).toInt(), (dy * 0.8f).toInt(), 0)
                    lx = e.x; ly = e.y
                }
            }
            MotionEvent.ACTION_UP -> if (moved < 20f) BtRemote.click(context)
        }
        return true
    }
}
