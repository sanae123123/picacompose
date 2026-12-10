package com.picacompose.maccmsapi

import com.picacompose.picaapi.ImageIps
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Dns

/** 只有这一个域名走优选池，别的（图床、播放源）交给系统。 */
private const val API_HOST = "macapi1.com"

/** 一次解析给几台，让 OkHttp 自己挑；挑错的换下一台。 */
private const val SPREAD = 4

/**
 * 动漫接口的 DNS：`macapi1.com` 钉到 Cloudflare 优选池，其余走系统。
 *
 * 池子跟主站共用。CF 的前端地址是共享入口，按 SNI 路由到对应 zone，所以池里任意一台都能接
 * 苹果CMS 站 —— 实测 9 台全 200。至于图床 `p.bfp261112.com` 和播放源 `v.fengbao14.com`，
 * 它们在 abfedge 那套 CDN 上，跟 CF 没关系，硬钉只会连不上。
 */
private class PooledDns : Dns {

    private val cache = ConcurrentHashMap<String, InetAddress>()
    private val turn = AtomicInteger()

    private fun address(ip: String): InetAddress? = cache[ip]
        ?: runCatching { InetAddress.getByName(ip) }.getOrNull()?.also { cache[ip] = it }

    override fun lookup(hostname: String): List<InetAddress> {
        if (!hostname.equals(API_HOST, ignoreCase = true)) return Dns.SYSTEM.lookup(hostname)

        // 池子会随后台优选结果变化，每次现取，不做整份缓存。
        val pooled = ImageIps.ordered().mapNotNull(::address)
        if (pooled.isEmpty()) {
            macLog(TAG, "dns 池子还是空的，$hostname 退回系统解析")
            return Dns.SYSTEM.lookup(hostname)
        }

        val spread = minOf(pooled.size, SPREAD)
        val start = (turn.getAndIncrement() % spread + spread) % spread
        val rotated = pooled.drop(start) + pooled.take(start)
        macLog(TAG, "dns 钉住 $hostname → ${rotated.first().hostAddress}（池里 ${pooled.size} 台）")
        return rotated
    }

    private companion object {
        const val TAG = "MacCms"
    }
}

actual fun macCmsEngine(): HttpClientEngine? = runCatching {
    OkHttp.create {
        config {
            dns(PooledDns())
        }
    }
}.getOrNull()
