package com.zapretmobile.app.nativebridge

/**
 * Isolated JNI bridge for StrategyTester ciadpi instance (libbyedpi_tester.so).
 * Compiled with -fvisibility=hidden -Wl,-Bsymbolic so its global state never collides
 * with the active VPN libbyedpi.so instance.
 */
object ByeDpiTesterNative {
    init {
        System.loadLibrary("byedpi_tester")
    }

    external fun nativeStart(args: Array<String>): Int
    external fun nativeStop(): Boolean
    external fun nativeIsRunning(): Boolean
    external fun nativeDrainLogs(): Array<String>
}
