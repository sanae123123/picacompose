package com.picacompose.data

import coil3.intercept.Interceptor
import coil3.network.HttpException
import com.picacompose.picaapi.ImageIps
import com.picacompose.picaapi.picaLog
import com.picacompose.picaapi.NetworkLog
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.size.Dimension
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * 图片加载失败时再打一枪。
 *
 * Coil 默认失败就是失败，界面上直接留一块灰底。移动网络抖一下、图床刚好在换节点都会撞上，
 * 所以隔 350 ms 用同一个地址再请求一次；4xx 不重试 —— 那是「这张图本来就不在这个地址」，
 * 重试只会白费一次流量。真的还打不开就把原来的错误原样交回去。
 *
 * 重试只救得了偶发的失败；如果图床域名根本解析不出来（DNS 被污染），要靠设置里的
 * DoH 开关，换地址没用。
 *
 * 顺带做图床兜底：官方拼图地址有两套等价写法（`utils.g.b`），`/init` 下发的 imageServer
 * 一套、`fileServer + /static/` 一套。我们平时走后者，所以同一张图还能从 imageServer
 * 那台图床上取一次，主图床挂了不至于整页灰。
 *
 * 更麻烦的一种失败是「不报错也不返回」：连接建起来了、图床那头一直不回，界面就永远停在
 * Loading。网络栈自己的超时是几十秒起步，等它等于让用户干瞪眼，所以先给 9 秒的判断窗口，
 * 超了就当成这条路不通 —— 换图床地址（必要时连线路一起换）再拉一次。
 *
 * 阅读器另算一套：一页原图卡住时后面的页也跟着排队，等 9 秒太久。所以 5 秒没影就
 * 十路并发拉同一张，再 30 秒还没赢就换线路、并让后台重测 IP 池（见 [raceReader]）。
 */
internal class ImageRetryInterceptor : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        // 开一条「开始」的日志：请求卡住时后面不会再有收尾日志，一对日志就能看出卡在哪张图、
        // 卡在哪个域名上 —— 光看界面只有转圈，分不清是解析、连接还是图床不返回。
        val url = chain.request.data as? String
        url?.let { log("start ${chain.size} $it") }
        val start = TimeSource.Monotonic.markNow()

        // 网络图才谈得上「卡住」；离线包里取图是本机读 zip，慢了也不是线路的问题。
        if (url != null && url.startsWith("http")) {
            if (isReaderPage(chain)) {
                // 阅读器：一页一页往下翻，卡一页就卡住整个阅读节奏，等不起 9 秒。
                val first = withTimeoutOrNull(READER_STALL_MS) { chain.proceed() }
                if (first != null) return settle(chain, first, start)
                log("reader stall ${READER_STALL_MS}ms $url")
                NetworkLog.event("图片", "等 ${READER_STALL_MS / 1000} 秒没出图，开十路并拉")
                // 5 秒没影先把正在用的这台地址降级：不立刻切（会重建客户端、打断这一屏），
                // 下一批图自然从池子里的下一台开始。
                LineRouter.demote()
                raceReader(chain)?.let { return settle(chain, it, start) }
                // 5 秒 + 30 秒还没影：多半不是单张图的事，而是这条线路 / 池子里的地址不行了。
                // 换线路（会弹一句「连不上，已切到线路 X」），同时叫后台重测一轮；
                // 最后这趟不再限时，慢图该等它下完。
                log("reader stuck ${READER_STALL_MS + READER_RACE_WINDOW_MS}ms $url")
                NetworkLog.event(
                    "图片",
                    "卡满 ${(READER_STALL_MS + READER_RACE_WINDOW_MS) / 1000} 秒，换线路并重测",
                )
                StallSwitch.recover(force = true)
                requestImageIpsRefresh()
            } else {
                val first = withTimeoutOrNull(STALL_WINDOW_MS) { chain.proceed() }
                if (first != null) return settle(chain, first, start)
                log("stall ${STALL_WINDOW_MS}ms $url")
                NetworkLog.event("图片", "卡住 ${STALL_WINDOW_MS / 1000} 秒，换路重拉")
                StallSwitch.recover()
                // 换完路不再限时：真慢的图该等它下完，一直掐断就永远看不到。
                // 超时那一刻这条请求的 call 已经取消了，重拉会重新解析地址，新的顺序才真的生效。
                attempt(chain) { chain.request }?.let { return settle(chain, it, start) }
            }
        }
        return settle(chain, chain.proceed(), start)
    }

    /**
     * 这一条是不是阅读器的整页原图。
     *
     * 阅读器请求的是 `Size.ORIGINAL`（宽高都没指定，是 [Dimension.Undefined]），
     * 列表、封面那些都是明确的小尺寸，靠这个分得开；预抓也用同一套参数，所以预抓页同样走快的那条路。
     */
    private fun isReaderPage(chain: Interceptor.Chain): Boolean {
        val width = chain.size.width
        if (width is Dimension.Undefined) return true
        return width is Dimension.Pixels && width.px >= 2_000
    }

    /**
     * 十路并发拉同一张图，谁先到手用谁。
     *
     * 十路都走原地址：图床的 DNS 每开一条新连接就把池子往后挪一台（见 `ImageDns` 的
     * `turn`），所以十条连接自然铺到池子里最快的那十台机器上 —— 等于「从 IP 池里挑
     * 十台一起下」，谁先回来用谁，剩下九条立刻取消。
     *
     * 十路而不是五路：池子本来就有十来台实测过的地址，只开五路等于另一半白测；
     * 而单张原图的瓶颈常常是某一台的边缘节点在抽风，铺得越开越容易撞上不抽的那台。
     * 赢家用完其余立刻取消，多出来的连接只活到第一个响应头回来，流量代价可以忽略。
     *
     * 十路全挂的要比「十路都慢」早很多处理：全挂说明这几台地址已经不行了，干等满
     * [READER_RACE_WINDOW_MS] 只是让用户多盯 30 秒空屏，直接返回 null 让上层换线路，
     * 换过去重置池子往往一秒就出图。
     */
    private suspend fun raceReader(chain: Interceptor.Chain): ImageResult? = coroutineScope {
        val outcomes = Channel<ImageResult?>(Channel.UNLIMITED)
        // 路数按池子里「没被降级」的台数收：刚有一屏图卡过、前十台被推走八台的时候，
        // 还硬开十路就等于让八路去打必定超时的地址。
        val copies = minOf(READER_RACE_COPIES, ImageIps.liveCount().coerceAtLeast(1))
        // 全局只放几张图同时竞速：一屏十来张图各开十路，就是一百多条连接同时打同一个图床，
        // 结果往往是被边缘限流、十路全部快速失败 —— 越急越出不来。
        val jobs = List(copies) {
            launch {
                val outcome = runCatching {
                    raceSlots.withPermit { chain.withRequest(chain.request).proceed() }
                }
                outcome.exceptionOrNull()?.let { log("race fail ${chain.size} ${it.describe()}") }
                // null = 这一路没拿到图（连不上、超时、被取消都算），交给下面统一数。
                outcomes.trySend(outcome.getOrNull() as? SuccessResult)
            }
        }
        log("race start copies=$copies url=${chain.request.data}")
        var tried = 0
        var winner: ImageResult? = null
        val raced = withTimeoutOrNull(READER_RACE_WINDOW_MS) {
            while (winner == null) {
                val outcome = outcomes.receive()
                tried += 1
                if (outcome != null) {
                    winner = outcome
                } else if (tried >= copies) {
                    // 十路全没影，别把 30 秒窗口等满。
                    return@withTimeoutOrNull null
                }
            }
            winner
        }
        jobs.forEach { it.cancel() }
        when {
            raced != null -> log("race won by ${raced.request.data}")
            tried >= copies -> {
                log("race lost after $tried tries")
                NetworkLog.event("图片", "十路竞速都没出图，换线路")
            }
        }
        raced
    }

    /** 请求有结果之后的处理：成功的记慢图日志，失败了再打一枪、再兜底另一台图床。 */
    private suspend fun settle(
        chain: Interceptor.Chain,
        result: ImageResult,
        start: TimeMark,
    ): ImageResult {
        val elapsed = start.elapsedNow().inWholeMilliseconds
        if (result is SuccessResult) {
            // 慢图不报错，但慢到十几秒基本就等着用户看转圈了，留一行日志好对照。
            if (elapsed >= SLOW_MS) log("slow ${elapsed}ms ${chain.request.data}")
            return result
        }
        val error = result as? ErrorResult ?: return result
        val url = chain.request.data as? String ?: return error
        val code = (error.throwable as? HttpException)?.response?.code
        val missing = code != null && code in 400..499

        // 404 说明这个地址本来就没有这张图，原样重试没意义；网络类失败才值得再打一枪。
        if (!missing) {
            delay(RETRY_DELAY_MS)
            val again = attempt(chain) { chain.request }
            if (again is SuccessResult) return again
        }
        // 主图床不行就换另一台：同一张图在 imageServer 那套地址上往往还是好的。
        for (candidate in alternateImageUrls(url)) {
            val alt = attempt(chain) { chain.request.newBuilder().data(candidate).build() }
            if (alt is SuccessResult) return alt
        }
        log("failed ${elapsed}ms ${error.throwable?.describe() ?: "null"} $url")
        NetworkLog.event("图片", "加载失败 ${elapsed} ms（${code ?: "网络"}）")
        return error
    }

    private suspend inline fun attempt(
        chain: Interceptor.Chain,
        crossinline request: () -> coil3.request.ImageRequest,
    ): ImageResult? = runCatching {
        // 再兜一道时间闸：这一趟只是「换条路试试」，不该比 main 那条更久。
        withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) { chain.withRequest(request()).proceed() }
    }.getOrNull()

    private companion object {
        const val RETRY_DELAY_MS = 350L

        /** 超过这个耗时就算慢图，只记日志不重试。 */
        const val SLOW_MS = 5_000L

        /** 补刀那几趟各自的上限：它们只是「另找一条路」，不该比主路更久。 */
        const val ATTEMPT_TIMEOUT_MS = 20_000L

        /** 列表那些图挂多久算「卡住」：超了就换路重拉。 */
        const val STALL_WINDOW_MS = 9_000L

        /** 阅读器的图等多久就开始十路并发。 */
        const val READER_STALL_MS = 5_000L

        /** 十路并发再等这么久还没赢（加起来 35 秒），就当这条线路有问题，换线并让后台重测。 */
        const val READER_RACE_WINDOW_MS = 30_000L

        /** 并发几路：铺到地址池轮换的前几台机器上，和 `ImageDns` 的 `SPREAD_IPS` 对齐。 */
        const val READER_RACE_COPIES = 10
    }
}

/**
 * 卡住之后换路，一次卡顿只换一次。
 *
 * 一屏图会同时卡住好几张，如果每张都去换线路，换线路要重建客户端、重测速，几趟下来
 * 反而把本来能用的线路折腾没了。所以这里加一道 6 秒的闸：窗口内只换一次，其余几张
 * 跟着一起重新拉 —— 地址池的顺序已经变了，它们重拉时自然就走新地址。
 */
private object StallSwitch {

    /** 两道卡顿之间至少隔这么久，才允许再换一次。 */
    private val COOLDOWN = 6.seconds

    /** 阅读器 35 秒都没影时是另一回事：允许早一点换，且直接换线路不再池内挪，
     *  但也不能让一屏图连着换。 */
    private val FORCE_COOLDOWN = 3.seconds

    private val lock = Mutex()

    /** 上一次换成功的时间；第一次卡住时是 null。 */
    private var lastSwitch: TimeMark? = null

    suspend fun recover(force: Boolean = false) {
        lock.withLock {
            val last = lastSwitch
            val gate = if (force) FORCE_COOLDOWN else COOLDOWN
            if (last != null && last.elapsedNow() < gate) return
            val switched = runCatching { LineRouter.recover(forceSwitch = force) }.getOrDefault(false)
            if (switched) {
                lastSwitch = TimeSource.Monotonic.markNow()
                log("routed away after stall")
            }
        }
    }
}

/**
 * 同一张图的备用地址。
 *
 * 官方拼图逻辑里 imageServer 那套地址自带静态目录（形如 `https://xxx/static`），
 * 而 `fileServer + "/static/" + path` 是另一套写法，两者指向的图床可以互换。
 * 拼不出来就不猜，返回空列表。
 */
internal fun alternateImageUrls(url: String): List<String> {
    val marker = "/static/"
    val at = url.indexOf(marker)
    if (at <= 0) return emptyList()
    val server = pica.currentImageServer?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return emptyList()
    if (url.startsWith(server)) return emptyList()
    val tail = url.substring(at + marker.length)
    if (tail.isEmpty()) return emptyList()
    val base = if (server.contains("/static")) server else "$server/static"
    return listOf("$base/$tail")
}

/** 只在 logcat 里留痕：图片这条链路出问题时，光看界面分不清是解析、连接还是解码卡住。 */
private fun log(message: String) {
    picaLog("PicaImage", message)
}

/**
 * 同时允许几张图在竞速。
 *
 * 一屏图是并发拉的，每张卡住的都会各开十路。十来张一起卡就是一百多条连接同时打同一个
 * 图床域名 —— 边缘多半直接限流，十路全部快速失败，然后判定「整条线路不行」去换线，
 * 换完还是同样的打法，越换越糟。限成三张，剩下的排队，总并发压在三十条以内。
 */
private val raceSlots = Semaphore(RACE_SLOTS)

private const val RACE_SLOTS = 3

/** 异常压成一行：类名 + 消息，够分辨「连不上 / 超时 / 被取消」就行。 */
private fun Throwable.describe(): String {
    val name = this::class.simpleName ?: "Throwable"
    val detail = message?.replace('\n', ' ')?.take(80)
    return if (detail.isNullOrEmpty()) name else "$name: $detail"
}
