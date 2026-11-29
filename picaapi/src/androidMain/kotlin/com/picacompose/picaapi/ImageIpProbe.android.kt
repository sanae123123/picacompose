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
 * 拿单台地址去试一次：钉死 DNS 之后对图床域名发 `HEAD`，能用就返回耗时（毫秒），不能用返回 null。
 *
 * 路径必须是 `/cdn-cgi/trace` —— 这是 Cloudflare 边缘自己生成的响应，不回源，几十字节。
 * 换成图床根路径的话每次都要回源，实测能差一个数量级（几百 ms 对几十 ms），测出来的
 * 就不是「这台边缘离你多近」，而是「源站今天忙不忙」。
 *
 * 不看状态码：只要 `execute()` 拿到响应头，就说明 TCP 通了、TLS 握手和证书都对；
 * 假地址会在握手阶段抛异常，自然记成不通。
 */
private fun probeOne(ip: String, host: String): Long? = runCatching {
    val address = InetAddress.getByName(ip)
    // DNS 直接钉死成这一台：TLS 的 SNI / 证书仍按域名算，换的只是 TCP 目标。
    val client = probeClient.newBuilder().dns(Dns { listOf(address) }).build()
    val request = Request.Builder().url("https://$host/cdn-cgi/trace").head().build()
    val start = TimeSource.Monotonic.markNow()
    client.newCall(request).execute().use {
        // body 一字节都不读：探针要的只是「这条地址通不通、往返多快」。
        start.elapsedNow().inWholeMilliseconds
    }
}.getOrNull()

/** 同时开多少台一起测：控制在 12 台，既快又不跟前台图片抢连接。 */
private const val PROBE_PARALLELISM = 12

actual suspend fun probeImageIps(
    candidates: List<String>,
    limit: Int,
    thresholdMs: Long,
    host: String,
    onProgress: ((tested: Int, total: Int, fastestMs: Long?) -> Unit)?,
    onHit: ((ip: String, latencyMs: Long) -> Unit)?,
): List<String> = withContext(Dispatchers.IO) {
    val gate = Semaphore(PROBE_PARALLELISM)
    val unique = candidates.distinct()
    val done = AtomicInteger(0)
    val fastest = AtomicLong(Long.MAX_VALUE)
    val results = coroutineScope {
        unique.map { ip ->
            async {
                val elapsed = gate.withPermit { probeOne(ip, host) }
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
