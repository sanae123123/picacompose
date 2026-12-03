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

/**
 * 单台多久算不通。
 *
 * 从 5 秒放到 6 秒：现在每台要真搬 16 K 才认，比只取 11 个字节多走一段传输；并发开大之后
 * 这些连接还要互相争带宽，5 秒会把一批其实能用、只是赶上排队的边缘错杀成不通。
 */
private const val PROBE_TIMEOUT_MS = 6_000L

/**
 * 每台取多少字节当样本。
 *
 * 不整张拉 —— 一轮要测两百多台，一次全下就是几十兆，纯测速没必要花这个流量。
 * 也不只取十来个字节：11 个字节连 TCP 慢启动都没走完，量出来的是 RTT，不是「这台能不能搬数据」。
 * 16 K 刚好够让慢启动进到稳定段，单台一次的流量又小到可以忽略（一轮两百多台加起
 * 来三兆多一点，半小时一轮）。
 */
private const val BLOCK_BYTES = 16 * 1024

/**
 * 少于这么多字节的响应一律不算数。
 *
 * 状态码对了不代表拿到的是图：边缘对不接这个域名的请求回 403 加十几字节错误页，有些位置回
 * 200 加几十字节的占位页，301 跟过去之后也可能落在一个短小的非图片响应上。这些拿到的东西
 * 都比一张真图小一个数量级，卡在这儿就能挡掉 —— 而且它们往往回得飞快，不挡的话会在优选里
 * 排到最前面。
 */
private const val MIN_BYTES = 8 * 1024

private val probeClient = OkHttpClient.Builder()
    // 并发由这里的 Semaphore 把着（同时 12 台），客户端自己再卡一道就是多此一举。
    .dispatcher(unlimitedDispatcher())
    .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .callTimeout(PROBE_TIMEOUT_MS * 2, TimeUnit.MILLISECONDS)
    .retryOnConnectionFailure(false)
    .build()

/**
 * 一台地址的一次实测结果。
 *
 * 存字节数是为了能算吞吐 —— 光有耗时排不出真快慢：首字节回得快、后面拖不动的地址耗时可能
 * 只有一秒出头，跟一台真能跑满的边缘看起来差不多，但搬的字节数会差出好几倍。
 */
private class Sample(val ip: String, val ms: Long, val bytes: Long) {
    /** 每秒搬多少字节。整数算，省得浮点尾数影响排序稳定性。 */
    val bytesPerSecond: Long
        get() = if (ms <= 0L) bytes * 1000 else bytes * 1000 / ms
}

/**
 * 拿单台地址去试一次：钉死 DNS 之后从真实图片 [url] 上取头 [BLOCK_BYTES] 个字节。
 *
 * 两个头是关键：
 *
 * - `Range: bytes=0-16383` —— 只要开头这一段。图片本身多大都无所谓，响应是 206 加这一段，
 *   但 TCP、TLS、回源、传数据这几个环节全都走了一遍，量到的就是「这台地址实际搬数据多快」。
 * - `Cache-Control: no-cache` —— 强制回源。不加的话边缘可能拿缓存直接应答，又变成没碰源站。
 *
 * 状态码必须看：`200..299` 才算通，且实际收到的字节数要到 [MIN_BYTES]。只看到响应头就收，
 * 会被那些「握手、TLS、传输全都成功，只有内容不对」的边缘骗过去 —— 这类机器因为回得飞快，
 * 在优选里反而排到最前面，接着整屏图钉在它上面挨着报 403。
 */
private fun probeOne(ip: String, url: String): Sample? = runCatching {
    val address = InetAddress.getByName(ip)
    // DNS 直接钉死成这一台：TLS 的 SNI / 证书仍按域名算，换的只是 TCP 目标。
    val client = probeClient.newBuilder().dns(Dns { listOf(address) }).build()
    val request = Request.Builder()
        .url(url)
        .header("Range", "bytes=0-${BLOCK_BYTES - 1}")
        .header("Cache-Control", "no-cache")
        .get()
        .build()
    val start = TimeSource.Monotonic.markNow()
    client.newCall(request).execute().use { response ->
        if (response.code !in 200..299) return@runCatching null
        // 读完这一段再扔：要的是「数据真的搬过来了」那一下，不是连上就算。
        val bytes = response.body?.bytes()?.size?.toLong() ?: 0L
        val ms = start.elapsedNow().inWholeMilliseconds
        if (bytes < MIN_BYTES) return@runCatching null
        Sample(ip, ms, bytes)
    }
}.getOrNull()

/**
 * 同时开多少台一起测。
 *
 * 12 台一轮要跑五十来秒，两百多台排到最后的那批等太久，中间线路一抖整轮还得重来。
 * 24 台能把一轮压到二三十秒，代价是这些连接会互相争一点带宽、量出来的耗时会比单发时略高，
 * 但排的是相对快慢，一起变慢不影响结论。再往上加就开始跟前台图片抢了，得不偿失。
 */
private const val PROBE_PARALLELISM = 24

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
                val sample = gate.withPermit { probeOne(ip, url) }
                val tested = done.incrementAndGet()
                if (sample != null) {
                    fastest.updateAndGet { old -> minOf(old, sample.ms) }
                    // 一测到够快的就先交给上面用着，剩下的继续测。
                    if (sample.ms <= thresholdMs) onHit?.invoke(ip, sample.ms)
                }
                onProgress?.invoke(
                    tested,
                    unique.size,
                    fastest.get().takeIf { it != Long.MAX_VALUE },
                )
                sample
            }
        }.awaitAll()
    }
    // 按吞吐排，不再按耗时排。同样搬 16 K，谁在同样时间里搬得多谁才是真快；只按耗时排会
    // 让「首字节快、后半段拖」的地址混到前排去。
    val usable = results.filterNotNull().sortedByDescending { it.bytesPerSecond }
    val fast = usable.filter { it.ms <= thresholdMs }
    // 阈以内的按顺序先上；凑不满就从剩下的里面按延迟补，池子不至于只剩一两台。
    val chosen = when {
        fast.size >= limit -> fast.take(limit)
        else -> (fast + usable.drop(fast.size)).take(limit)
    }
    chosen.map { it.ip }
}
