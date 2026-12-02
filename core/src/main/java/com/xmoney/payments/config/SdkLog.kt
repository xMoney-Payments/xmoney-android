package com.xmoney.payments.config

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.annotation.RestrictTo

/**
 * The only logger in the SDK. It writes nothing unless the host app is debuggable, so release
 * builds never log hosts, URLs or configuration problems.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
object SdkLog {
    @Volatile
    private var debuggable = false

    val isDebuggable: Boolean
        get() = debuggable

    /** Reads `FLAG_DEBUGGABLE` once from the host app. Safe to call again with any context. */
    fun configure(context: Context) {
        debuggable = (context.applicationContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    fun d(tag: String, message: String) {
        if (debuggable) Log.d(tag, message)
    }

    fun i(tag: String, message: String) {
        if (debuggable) Log.i(tag, message)
    }

    fun w(tag: String, message: String) {
        if (debuggable) Log.w(tag, message)
    }

    fun e(tag: String, message: String) {
        if (debuggable) Log.e(tag, message)
    }
}
