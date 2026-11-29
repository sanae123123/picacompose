package com.picacompose.picaapi

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.Response
import java.net.InetAddress
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 图片这条链路排障用的日志桩。
 *
 * 走 `println` 而不是 `NetworkLog`：`NetworkLog` 只活在应用内存里，出问题时人得先打开设置页
 * 才能看；而这条链路真正需要的是「事后从 logcat 里捞」，`logcat -s System.out` 就能拿到。
 * 打太密会淹掉别的日志，所以每次运行前 [DNS_LOG_FIRST] 条全打，之后按 [DNS_LOG_EVERY] 抽样。
 */
internal fun netLog(message: String) {
    picaLog("PicaNet", message)
}

private val dnsCalls = AtomicInteger()

/** 前多少条 DNS 日志无条件打。 */
private const val DNS_LOG_FIRST = 40

/** 超过之后每多少条打一条。 */
private const val DNS_LOG_EVERY = 20

/**
 * 图片请求专用的 DNS：picacomic 的域名按 [ImageIps] 的顺序钉地址，系统解析出来的排在后面兜底。
 *
 * 顺序很关键 —— 被污染的系统解析结果是「能解析、连不上」，放前面就是每张图先等一轮超时。
 * 池子会随后台优选结果变化，所以每次 lookup 都现取，不做整份缓存。
 */
private class ImageDns : Dns {

    /** 交给 OkHttp 的地址对象：同一台地址会连着请求，转一次存一次。 */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, InetAddress>()

    /** 轮流用几台地址用的计数器；每次 lookup 往后挪一位。 */
    private val turn = java.util.concurrent.atomic.AtomicInteger()

    private fun address(ip: String): InetAddress? = cache[ip]?.let { it }
        ?: runCatching { InetAddress.getByName(ip) }.getOrNull()?.also { cache[ip] = it }

    override fun lookup(hostname: String): List<InetAddress> {
        val nth = dnsCalls.incrementAndGet()
        val chatty = nth <= DNS_LOG_FIRST || nth % DNS_LOG_EVERY == 0
        // 该钉的主机有两类：picacomic.com 那一族，加上 `/init` 下发的第三方图床（见 [ImageIps.shouldPin]）。
        // 只认后缀的那版把后者全漏了，于是池子里测出来的地址一张图都没用上。
        if (!ImageIps.shouldPin(hostname)) {
            if (chatty) netLog("dns 未钉 $hostname（池子对它无效）")
            return Dns.SYSTEM.lookup(hostname)
        }
        val ordered = ImageIps.ordered()
        // `img.picacomic.com` 不是每台边缘都接：撞上不接的那台只回十七个字节的 403。
        // 池子按别的域名优选出来，里面必然混着几台，先剔掉。
        // 全剔空了也不能改用系统解析 —— 那个是被污染的（实测 `img` 解析到 157.240.18.18，
        // 是别人的地址），试它只会白等一轮超时；宁可回头把整份池子再打一遍。
        val clean = if (hostname == IMG_HOST) ordered.filterNot(ImageIps::isImgBad) else ordered
        val pooled = clean.ifEmpty { ordered }.mapNotNull(::address)
        if (pooled.isEmpty()) {
            if (chatty) netLog("dns 池子空 $hostname，退回系统解析")
            val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
            if (system.isEmpty()) throw UnknownHostException("Unable to resolve host \"$hostname\"")
            return system
        }
        // 一屏图几十个并发连接：池子里最快的那几台轮着上，别全挤在同一台上。
        // OkHttp 对同一个 host 会复用连接，所以只有新开连接时才真的换台，但那也正好是「同时下多张图」的时候。
        //
        // spread 再压一道 liveCount：刚有一屏图卡过、池子前十台被推走八台的时候，
        // 还硬按 SPREAD_IPS 铺开就等于让那八台各吃一次超时。
        val live = ImageIps.liveCount().coerceAtLeast(1)
        val spread = minOf(pooled.size, SPREAD_IPS, live)
        val start = (turn.getAndIncrement() % spread + spread) % spread
        val rotated = pooled.drop(start) + pooled.take(start)
        // OkHttp 按顺序试，第一台就是这次新连接的实际目标；连接复用时不会再走到这儿。
        val head = rotated.firstOrNull()?.hostAddress
        NetworkLog.record("图片", head)
        if (chatty) netLog("dns 钉 $hostname -> $head（共 ${pooled.size} 台，可用 $live，铺开 $spread，第 $nth 次）")
        // 系统解析出来的地址排在最后兜底：被污染时连过去只会超时，不能放前面。
        val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
        return (rotated + system).distinctBy { it.hostAddress }
    }
}

/** 转码图的终点域名：只有部分边缘接它，撞错边就是 403。 */
internal const val IMG_HOST = "img.picacomic.com"

/** 并发下载时在几台地址之间轮换：跟优选池一样大，抽出来的 10 台都得用上。 */
private const val SPREAD_IPS = 10

actual fun imageEngine(): HttpClientEngine? = OkHttp.create {
    config {
        dns(ImageDns())
        dispatcher(unlimitedDispatcher())
        // 超时配在 OkHttp 这一层，不靠上层的协程取消。
        //
        // 实测 `withTimeoutOrNull(5_000)` 掐不断 Coil 手里的连接：一个五秒的判断窗口能拖成
        // 二十秒才打日志，界面上一直是转圈。协程取消要等下游走到调度点才生效，而阻塞在
        // socket 读上时那个点迟迟不来 —— 网络栈自己的超时反而是硬约束。
        //
        // 不给 callTimeout：整图几兆、慢网下要下几十秒，按总量掐会把能下完的图掐死。
        // connect 短一点（连不上就是连不上），read 给八秒（两块数据之间的正常停顿远小于它）。
        connectTimeout(4, TimeUnit.SECONDS)
        readTimeout(8, TimeUnit.SECONDS)
        // 记录每条地址「收到响应头」的时刻，上层靠它区分「连不上」和「连上了在图、只是慢」。
        // 用 `responseHeadersEnd` 而不是 `responseBodyStart`：前者在响应头读完就回调，
        // 是最早能确定这条路通了的时刻；后者要等第一块 body 落地，图片这种大响应会晚不少。
        // 这条连接最后落在哪台地址上。`Call` 上没有「当前连接」这种读法，只能在 `connectEnd`
        // 里接住 —— 那正是连接握完手、要发请求的那一刻。
        val callIps = java.util.concurrent.ConcurrentHashMap<Call, String>()

        eventListener(object : EventListener() {
            override fun connectEnd(
                call: Call,
                inetSocketAddress: InetSocketAddress,
                proxy: Proxy,
                protocol: Protocol?,
            ) {
                inetSocketAddress.address.hostAddress?.let { callIps[call] = it }
                // 握手完就算「这条路上有人」：界面上那句「连上了就再给五秒」，等的正是这一刻。
                // 响应头一般紧随其后，但也有边缘先握手、隔一两秒才吐头 —— 那也算连上了。
                markImageResponseStarted(call.request().url.toString())
            }

            override fun responseHeadersEnd(call: Call, response: Response) {
                val url = call.request().url
                // 403 说明这台边缘不接这个域名，记下来让 `ImageDns` 下次直接跳过它。
                // 这一笔必须落在这里：上层只拿到一个 `HTTP 403`，看不出是哪台机器回的。
                if (response.code == 403 && url.host == IMG_HOST) {
                    callIps[call]?.let { ImageIps.markImgBad(it) }
                }
                markImageResponseStarted(url.toString())
            }

            override fun callEnd(call: Call) {
                callIps.remove(call)
            }

            override fun callFailed(call: Call, e: IOException) {
                callIps.remove(call)
            }
        })
        // 图床按 image-quality 头决定返回的尺寸（官方就是这么做的）。
        // 图床域名和接口不同，这个头得由图片这条链路自己带上。
        addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("image-quality", ImageQualitySetting.current.header)
                .build()
            chain.proceed(request)
        }
    }
}
