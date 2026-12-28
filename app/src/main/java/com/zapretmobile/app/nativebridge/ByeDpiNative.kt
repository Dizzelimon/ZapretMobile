package com.zapretmobile.app.nativebridge

/**
 * JNI bridge for main VPN ciadpi instance (libbyedpi.so).
 * Runs event loop in caller thread; call nativeStop() from another thread to exit cleanly.
 */
object ByeDpiNative {
    init {
        System.loadLibrary("byedpi")
    }

    external fun nativeStart(args: Array<String>): Int
    external fun nativeStop(): Boolean
    external fun nativeIsRunning(): Boolean
    external fun nativeDrainLogs(): Array<String>
}
