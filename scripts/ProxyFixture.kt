package com.zapretmobile.app.vpn

/** Local JVM harness for test-proxy.py. */
fun main(args: Array<String>) {
    val port = args.first().toInt()
    val proxy = LoopbackProxy(port, false, 0)
    proxy.use {
        proxy.start()
        println(proxy.localPort)
        System.out.flush()
        readln()
    }
    LoopbackProxy(port, false, proxy.localPort).use { it.start() }
    println("rebound")
}
