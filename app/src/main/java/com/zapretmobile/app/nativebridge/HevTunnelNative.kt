package com.zapretmobile.app.nativebridge

/**
 * JNI bridge for heiher/hev-socks5-tunnel (libhev-socks5-tunnel.so).
 * Method names and signatures must match src/hev-jni.c RegisterNatives table.
 */
object HevTunnelNative {
    init {
        System.loadLibrary("hev-socks5-tunnel")
    }

    external fun TProxyStartService(configPath: String, fd: Int): Boolean
    external fun TProxyStopService(): Boolean
    external fun TProxyIsRunning(): Boolean
    external fun TProxyGetStats(): LongArray
}
