package com.joif.lab.vpn

/**
 * JNI wrapper for upstream MIT hev-socks5-tunnel (https://github.com/heiher/hev-socks5-tunnel).
 * Built with APP_CFLAGS=-DPKGNAME=com/joif/lab/vpn -DCLSNAME=HevTun2Socks and 16 KB ELF alignment.
 */
object HevTun2Socks {
    init {
        System.loadLibrary("hev-socks5-tunnel")
    }

    @JvmStatic external fun TProxyStartService(configPath: String, fd: Int): Boolean
    @JvmStatic external fun TProxyStopService(): Boolean
    @JvmStatic external fun TProxyIsRunning(): Boolean
    @JvmStatic external fun TProxyGetStats(): LongArray
}
