@file:Suppress("FunctionName")

package com.findupto.bongavpn

/**
 * Binding JNI verso hev-socks5-tunnel (vendored in src/main/jni/hev-socks5-tunnel).
 * I simboli nativi vengono generati con -DPKGNAME=com/findupto/bongavpn
 * (vedi Application.mk), quindi i nomi devono restare identici.
 *
 * Stessa architettura di Orbot (TProxyService):
 * il TUN fd viene consegnato alla libreria insieme a un file di config YAML;
 * la libreria gira in thread nativi e fa da traduttore TUN -> SOCKS5.
 */
object TProxyService {
    @JvmStatic
    external fun TProxyStartService(config_path: String?, fd: Int): Boolean

    @JvmStatic
    external fun TProxyStopService(): Boolean

    @JvmStatic
    external fun TProxyIsRunning(): Boolean

    @JvmStatic
    external fun TProxyGetStats(): LongArray?

    init {
        System.loadLibrary("hev-socks5-tunnel")
    }

    // Rete finta della VPN: tutto il traffico instradato qui entra nel tunnel
    const val VIRTUAL_GATEWAY_IPV4: String = "198.18.0.1"
    const val IPV6_GATEWAY: String = "fc00::1"
    const val FAKE_DNS: String = "198.18.0.2"

    const val TASK_SIZE: Int = 81920
    const val TUNNEL_MTU: Int = 8500
}
