package com.tvcontrol

import android.content.Context
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** One shared ADB connection and one worker thread for the whole app (main screen and Share screen). */
object Hub {
    val bg: ExecutorService = Executors.newSingleThreadExecutor()
    private var a: Adb? = null

    @Synchronized
    fun adb(ctx: Context): Adb {
        val x = a ?: Adb(ctx.applicationContext).also { a = it }
        if (x.host.isEmpty()) x.setTarget(Prefs.host(ctx, ""), Prefs.port(ctx))
        return x
    }
}
