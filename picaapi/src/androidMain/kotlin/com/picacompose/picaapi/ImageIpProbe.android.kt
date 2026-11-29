package com.picacompose.picaapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeSource

/** 单台多久算不通。国内连 Cloudflare 有时要三四秒，2.5 秒会把能用的误刹掉。 */
private const val PROBE_TIMEOUT_MS = 5_000L

private val probeClient = OkHttpClient.Builder()
    // 并发由这里的 Semaphore 把着（同时 12 台），客户端自己再卡一道就是多此一举。
    .dispatcher(unlimitedDispatcher())
    .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .callTimeout(PROBE_TIMEOUT_MS * 2, TimeUnit.MILLISECONDS)
    .retryOnConnectionFailure(false)
    .build()

/**
 * 拿单台地址去试一次：钉死 DNS 之后去取真实图片 [url] 的第一个字节，能用就返回耗时（毫秒），不能用返回 null。
 *
 * 两个头是关键：
 *
 * - `Range: bytes=0-10` —— 只要开头 10 个字节。图片本身多大都无所谓，响应是 206 加十来个
 *   字节，流量忽略不计；但 TCP、TLS、回源、传数据这几个环节全都走了一遍，量到的就是
 *   「这台地址实际拉图多快」。取 1 个字节也能测，只是几个字节的响应太小，传输那一段的
 *   耗时被压得看不见，10 字节能把「数据开始流」这个环节也带进来。
 * - `Cache-Control: no-cache` —— 强制回源。不加的话边缘可能拿缓存直接应答，又变成没碰源站。
 *
 * 状态码必须看：`200..299` 才算通。
 *
 * 这一条以前写的是「只要拿到响应头就算通，假地址会在握手阶段抛异常」，被现实打回来了 ——
 * Cloudflare 上对不接这个域名的边缘回的是 403 加十七个字节的错误页，握手、TLS、传数据全都
 * 成功，只有内容不对。这类边缘因为回得飞快，在优选里反而排到最前面，接着整屏图钉在它上面
 * 挨着报 403：本子翻到后面全是「The host resolved to an IP address that the site owner
 * does not have access to」，接口也一起 403 —— 因为接口引擎吃的是同一份池子。
 */
private fun probeOne(ip: String, url: String): Long? = runCatching {
    val address = InetAddress.getByName(ip)
    // DNS 直接钉死成这一台：TLS 的 SNI / 证书仍按域名算，换的只是 TCP 目标。
    val client = probeClient.newBuilder().dns(Dns { listOf(address) }).build()
    val request = Request.Builder()
        .url(url)
        .header("Range", "bytes=0-10")
        .header("Cache-Control", "no-cache")
        .get()
        .build()
    val start = TimeSource.Monotonic.markNow()
    client.newCall(request).execute().use { response ->
        // 403 也是「有响应头、链路全通」，但内容根本不对 —— 这种机器排进池子就是灾难。
        // 301/302 同理：这条测的地址自己不该再跳。
        if (response.code !in 200..299) return@runCatching null
        // 读完这十来个字节再扔：要的是「数据真的到了」那一下，不是连上就算。
        response.body?.bytes()
        start.elapsedNow().inWholeMilliseconds
    }
}.getOrNull()

/** 同时开多少台一起测：控制在 12 台，既快又不跟前台图片抢连接。 */
private const val PROBE_PARALLELISM = 12

actual suspend fun probeImageIps(
    candidates: List<String>,
    limit: Int,
    thresholdMs: Long,
    url: String?,
    onProgress: ((tested: Int, total: Int, fastestMs: Long?) -> Unit)?,
    onHit: ((ip: String, latencyMs: Long) -> Unit)?,
): List<String> = withContext(Dispatchers.IO) {
    val gate = Semaphore(PROBE_PARALLELISM)
    val unique = candidates.distinct()
    val done = AtomicInteger(0)
    val fastest = AtomicLong(Long.MAX_VALUE)
    // 还没拿到任何一张真实图片的地址：这一轮不测，等有图了再说（拿 trace 或根路径顶替
    // 就等于又回到「不回源」那条老路，测出来的数没意义）。
    if (url.isNullOrBlank()) return@withContext emptyList()
    val results = coroutineScope {
        unique.map { ip ->
            async {
                val elapsed = gate.withPermit { probeOne(ip, url) }
                val tested = done.incrementAndGet()
                if (elapsed != null) {
                    fastest.updateAndGet { old -> minOf(old, elapsed) }
                    // 一测到够快的就先交给上面用着，剩下的继续测。
                    if (elapsed <= thresholdMs) onHit?.invoke(ip, elapsed)
                }
                onProgress?.invoke(
                    tested,
                    unique.size,
                    fastest.get().takeIf { it != Long.MAX_VALUE },
                )
                ip to elapsed
            }
        }.awaitAll()
    }
    val usable = results.mapNotNull { (ip, elapsed) -> elapsed?.let { ip to it } }
        .sortedBy { it.second }
    val fast = usable.filter { it.second <= thresholdMs }
    // 500ms 以内的按顺序先上；凑不满就从剩下的里面按延迟补，池子不至于只剩一两台。
    val chosen = when {
        fast.size >= limit -> fast.take(limit)
        else -> (fast + usable.drop(fast.size)).take(limit)
    }
    chosen.map { it.first }
}
