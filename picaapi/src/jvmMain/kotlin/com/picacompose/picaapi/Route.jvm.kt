package com.picacompose.picaapi

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Dns
import java.net.InetAddress

/**
 * 系统解析的接口引擎：只比默认引擎多一层 DNS 钩子，把每次新连接的目标地址记进 [NetworkLog]。
 *
 * 桌面端以前四条线路一起返回 null，接口连接在调试页上就是一片空白，出问题时看不出
 * 到底连到了哪台 —— 现在跟 Android 一样记下来。
 */
actual fun systemEngine(): HttpClientEngine? = OkHttp.create {
    config {
        dispatcher(unlimitedDispatcher())
        addInterceptor(BadEdgeInterceptor)
        dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val resolved = Dns.SYSTEM.lookup(hostname)
                NetworkLog.record("接口", resolved.firstOrNull()?.hostAddress)
                return resolved
            }
        })
    }
}

actual suspend fun pinnedEngine(ips: List<String>): HttpClientEngine? {
    // 优选池有货就能建：池子是本地实测出来的，不依赖 `/init` 下发地址。
    if (ips.isEmpty() && ImageIps.ordered().isEmpty()) return null
    return OkHttp.create {
        config {
            dispatcher(unlimitedDispatcher())
            addInterceptor(BadEdgeInterceptor)
            dns(object : Dns {
                private val cache = java.util.concurrent.ConcurrentHashMap<String, InetAddress>()

                private fun address(ip: String): InetAddress? = cache[ip]
                    ?: runCatching { InetAddress.getByName(ip) }.getOrNull()?.also { cache[ip] = it }

                override fun lookup(hostname: String): List<InetAddress> {
                    // 接口和图片吃同一份顺序：优选池在前、`/init` 下发的钉 IP 在后。
                    // 连接出问题时 [ImageIps.rotate] 把池子整体挪一位，下一台顶上，不用换线路。
                    val pool = ImageIps.ordered()
                    val resolved = (pool + ips).distinct()
                        .mapNotNull(::address)
                        .distinctBy { it.hostAddress }
                    NetworkLog.record("接口", resolved.firstOrNull()?.hostAddress)
                    // 池子解析全失败就退回系统 DNS，别让钉 IP 反而把能用的网络弄断。
                    return resolved.ifEmpty { Dns.SYSTEM.lookup(hostname) }
                }
            })
        }
    }
}
