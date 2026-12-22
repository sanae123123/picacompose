package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.picacompose.picaapi.CloudflareIps
import com.picacompose.picaapi.ImageIps
import com.picacompose.picaapi.probeImageIps
import com.picacompose.picaapi.resolveViaHttpDns
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 图片服务器（`/init` 下发的那个）。
 *
 * 接口给的 `thumb.fileServer` 大多是官方图床 `storage1.picacomic.com`，而这个域名在很多网络上
 * 被解析到了错的地址（本机就解析成 Dropbox 的 108.160.172.200，连过去必然超时），图就永远出不来。
 * 官方客户端拼地址时优先用 `/init` 下发的 imageServer，那是能通的镜像图床，所以官方出图、我们不出。
 * 这里存同一份，图片拼地址时优先用它。
 *
 * 用快照状态存：`/init` 回来晚于第一批图时，晚到的地址会把已经拼好的图片地址换掉，重新拉一次。
 */
internal object ImageHosts {

    var server: String? by mutableStateOf(null)
        private set

    fun update(value: String?) {
        val next = value?.trim()?.takeIf { it.isNotEmpty() }
        if (next != server) server = next
        // 顺带把主机名交给 IP 池：图床可能是第三方反代（`storage.xxx.xyz`），
        // 不登记的话图片 DNS 会按「不认识的主机」走系统解析，池子等于白测。
        hostOf(next)?.let { ImageIps.updateImageHosts(listOf(it)) }
    }

    /** 从 URL 里抠主机名：`commonMain` 里没有 `java.net.URI`，这点活手写更省。 */
    private fun hostOf(url: String?): String? = url
        ?.substringAfter("//", url)
        ?.substringBefore('/')
        ?.substringBefore(':')
        ?.takeIf { it.isNotEmpty() }

    /**
     * 测速打哪张图：接口里拼出来的第一张真实图床图片地址。
     *
     * 必须是真的图片 —— 探针要穿过源站链路，拿根路径或者边缘生成的 trace 顶替都测不出
     * 拉图的真实耗时。这里只留第一张，后面来多少都不换：同一张反复测才好比。
     */
    var probeUrl: String? by mutableStateOf(null)
        private set

    /** 同一张图连着几轮一台都没测出来，就该怀疑是这张图自己没了。 */
    private var probeUrlMisses = 0

    /** 记一张真实图片地址当测速目标；已经有就不动。存盘，下次冷启动不用等首屏拼图。 */
    fun noteProbeUrl(url: String?) {
        if (probeUrl != null) return
        val next = url?.trim()?.takeIf { it.startsWith("http") && !isPlaceholderImage(it) } ?: return
        probeUrl = next
        probeUrlMisses = 0
        hostOf(next)?.let { ImageIps.updateImageHosts(listOf(it)) }
        runCatching { RouteStore().saveProbeUrl(next) }
    }

    /**
     * 默认头像这种占位小图不能当测速靶子。
     *
     * 优选要求每台读满 8 KiB 才算通（挡 403 和占位页），而默认头像只有三百多字节，
     * 拿它当靶子整轮地址都会判成不通；清空后最先渲染出来的又往往是它，于是每轮全灭、
     * 换了还是它，死循环。
     */
    private fun isPlaceholderImage(url: String): Boolean = "default-avatar" in url.substringBefore('?').lowercase()

    /**
     * 报一轮测速的结果：一台都没测出来时 [empty] 传 true。
     *
     * 单轮全灭多半只是网络瞬时不好，连着两轮全灭基本就是 [probeUrl] 这张图本身失效了 ——
     * 图床会删图，也会改路径（`/static/tobs/x.jpg` 301 到 `/static/x.jpg` 这种见过），
     * 而测速只认 `200..299`，图一消失就一轮都测不出来，池子从此冻在旧结果上。
     *
     * 清空之后下一次 [noteProbeUrl] 会记新的 —— `PicaImage` 每拼一张图都会叫它，所以只要
     * 界面还在出图，很快就会换上一张能用的。
     */
    fun reportProbeRound(empty: Boolean) {
        if (!empty) {
            probeUrlMisses = 0
            return
        }
        probeUrlMisses++
        if (probeUrlMisses < PROBE_URL_MISS_LIMIT || probeUrl == null) return
        probeUrlMisses = 0
        probeUrl = null
        runCatching { RouteStore().saveProbeUrl(null) }
    }
}

/**
 * 连着几轮全灭就换测速图。
 *
 * 定成 2 而不是 1：一轮全灭在弱网下很常见，一次就丢会把好好的测速图反复扔掉，
 * 每轮都从 null 重新等图，反而永远测不成。
 */
private const val PROBE_URL_MISS_LIMIT = 2

/**
 * 拉一次 `/init`，把图床地址记下来（内存 + 本机）。
 *
 * 拿不到就什么都不做：图床地址只是「优先用它」，没有也能按 `fileServer` 拼。
 */
internal suspend fun refreshImageHost() {
    // `/init` 顺带把官方 IP 池记一下：优选测出来之前先用它顶着。
    ImageIps.updateOfficial(RouteStore().savedIps)
    val data = runCatching { pica.meta.init() }.getOrNull() ?: return
    val server = data.imageServer?.takeIf { it.isNotBlank() } ?: return
    RouteStore().saveImageServer(server)
    ImageHosts.update(server)
}

/** 「立刻重测一轮」的信号；合并式通道，连着来好几次也只算一次。 */
private val wakeUp = Channel<Unit>(Channel.CONFLATED)

/**
 * 请后台立刻重测一轮。
 *
 * 阅读器整整 11 秒拉不到一张图时，很可能不是单张图的问题，而是池子里的地址过期了 ——
 * 此时重测一轮比一直重试旧地址有用。重测本来就跑在后台循环里，这里只是把它提前叫醒。
 */
internal fun requestImageIpsRefresh() {
    wakeUp.trySend(Unit)
}

/**
 * 后台跑图片 IP 的优选：开机测一轮，之后每 [INTERVAL_MS] 重测。
 *
 * 只做一件事 —— 按握手耗时给池子排序，挑最快的那几台给图片 DNS 用。全都没测出来就保留
 * 原来的池子（上次的结果 / 内置种子），不会把能用的地址清掉。
 */
internal suspend fun keepImageIpsFresh() {
    val store = RouteStore()
    val preferences = LinePreferences()
    // 冷启动：先用 `/init` 下发的官方源顶上，上次的优选结果只当第二层。
    ImageIps.updatePreferred(store.savedImageIps)
    ImageIps.updateOfficial(store.savedIps)
    ImageIps.updateEnabled(preferences.imageIps)
    ImageIps.preferOfficialFirst()
    // 设置页先摆上一轮的结果：不然一进设置就显示「官方源 + 内置种子」、
    // 「还没有测过」，看着像把上次的记录丢了。
    ImageIpsStatus.restore(store.savedImageIps, store.savedImageIpsAt)
    // 上次那张测速图先顶上：首屏还没拼出图之前就能开测。
    ImageHosts.noteProbeUrl(store.savedProbeUrl)

    // 这一轮全量测完之前，先把上一轮的结果验一遡：能通的立刻顶上，不通的当场剔掉。
    // 只验上轮最快的那几台，不拖全量：全量验一遍跟整轮扫描没区别了。
    val lastRound = store.savedImageIps.take(CARRY_OVER)
    val carryProbeUrl = imageProbeUrl()
    if (preferences.imageIps && lastRound.isNotEmpty() && carryProbeUrl != null) {
        val verified = runCatching {
            probeImageIps(
                candidates = lastRound,
                limit = POOL_SIZE,
                thresholdMs = FAST_MS,
                url = carryProbeUrl,
            )
        }.getOrDefault(emptyList())
        if (verified.isNotEmpty()) {
            ImageIps.updatePreferred(verified)
            ImageIps.activatePreferred()
            ImageIpsStatus.restore(verified, store.savedImageIpsAt)
        }
    }

    // 官方 HttpDNS 给的地址最贴当前网络，先问一次垫在最前面；问不到不影响后面。
    refreshHttpDns()
    // 首屏先用官方源出图，扫描往后让一让：几百台一起握手会跟首屏的图抢连接。
    delay(START_DELAY_MS)
    while (true) {
        // 每轮重问一次：运营商线路会变，它比本地测速跟得紧。
        refreshHttpDns()
        if (!preferences.imageIps) {
            // 开关关着：不测、也不用优选结果，只用官方下发地址（设置页随时能开回来）。
            ImageIps.updateEnabled(false)
            ImageIps.preferOfficialFirst()
            ImageIpsStatus.off()
            delay(IDLE_MS)
            continue
        }
        val probeUrl = imageProbeUrl()
        if (probeUrl == null) {
            // 手上还没有任何一张真实图片的地址：这一轮不测。等列表把图拼出来就有了，
            // 中间不会太久（进主界面第一屏就在拉图）。
            ImageIpsStatus.off()
            delay(IDLE_MS)
            continue
        }
        ImageIps.updateEnabled(true)
        // HttpDNS 和 /init 下发的地址都排在前面先测：前者是服务端按运营商挑的，后者是官方池子，
        // 都很可能是最好用的那几台，早点测出结果就能早点顶上，不用等几百台随机地址扫完。
        // 上一轮的结果跟着一起测（验证过，多半还能用）。
        val lastFast = store.savedImageIps.ifEmpty { ImageIps.preferred }.take(CARRY_OVER)
        val candidates = (ImageIps.httpDns + ImageIps.official + lastFast + CloudflareIps.sample())
            .distinct()
        ImageIpsStatus.start(candidates.size)
        // 边测边用：每测出一台就按速度插到池子里的正确位置，不用等这一轮扫完。
        val best = coroutineScope {
            val hits = Channel<Pair<String, Long>>(Channel.UNLIMITED)
            val applier = launch {
                val usable = ArrayList<Pair<String, Long>>()
                for (hit in hits) {
                    usable.add(hit)
                    // 全量保留：测得慢的也在池子里排到后面，不当场丢掉。
                    val sorted = usable.sortedBy { it.second }.map { it.first }
                    ImageIps.updatePreferred(sorted)
                    ImageIps.activatePreferred()
                    ImageIpsStatus.progress(
                        tested = ImageIpsStatus.tested,
                        fastestMs = usable.minOf { it.second },
                        live = sorted.take(POOL_SIZE),
                    )
                }
            }
            val result = runCatching {
                probeImageIps(
                    candidates = candidates,
                    // 不截断：测出多少台可用就收多少台。
                    limit = candidates.size,
                    thresholdMs = FAST_MS,
                    url = probeUrl,
                    onProgress = { tested, _, fastest ->
                        ImageIpsStatus.progress(tested = tested, fastestMs = fastest)
                    },
                    onHit = { ip, ms -> hits.trySend(ip to ms) },
                )
            }.getOrDefault(emptyList())
            hits.close()
            applier.join()
            result
        }
        if (best.isNotEmpty()) {
            // 测完就把官方源让到后面：优选结果是现测的，比下发的那几台更贴近当前网络。
            ImageIps.updatePreferred(best)
            ImageIps.activatePreferred()
            store.saveImageIps(best)
        }
        // 整轮全灭时看看是不是测速那张图自己没了，连续两轮就换一张。
        ImageHosts.reportProbeRound(best.isEmpty())
        ImageIpsStatus.finish(best)
        // 等下一轮；期间收到「立刻重测」就提前开跑。
        withTimeoutOrNull(if (best.isEmpty()) RETRY_MS else INTERVAL_MS) { wakeUp.receive() }
    }
}

/** 真正出图的域：问它最有代表性，接口域和它不一定同一批地址。 */
private const val HTTP_DNS_DOMAIN = "img.picacomic.com"

/**
 * 问一次官方 HttpDNS，把结果垫到池子最前面。
 *
 * 失败就什么都不做 —— 池子里还有测速结果和 `/init` 下发的地址，不会因为这一层挂了就没图。
 */
private suspend fun refreshHttpDns() {
    val ips = resolveViaHttpDns(HTTP_DNS_DOMAIN)
    if (ips.isNotEmpty()) ImageIps.updateHttpDns(ips)
}

/** 上一轮只带前几台进下一轮：全量带进来候选池会越滚越大，重测一轮越拖越久。 */
private const val CARRY_OVER = 10

/** 界面上列几台：够看清楚速度了，后面那一长串不往界面上倒。 */
private const val POOL_SIZE = 10

/**
 * 多快算「快」：3 秒以内就算能用，一测到就先交给上面用着，不用等整轮扫完。
 *
 * 不再卡 500ms：国内直连 Cloudflare 边缘，完整跑一遍 trace 要 1~2 秒，
 * 500ms 这个门槛根本没人能过，「边测边用」等于形同虚设。
 */
private const val FAST_MS = 3_000L

/** 开关关着时每隔一会儿看一眼，拨开了就能接着测。 */
private const val IDLE_MS = 10 * 1000L

/** 进主界面之后才开扫，让首屏那几张图先跑完。 */
private const val START_DELAY_MS = 3_000L

/** 全段扫描比只测几台重，半小时一次足够跟上线路抖动。 */
private const val INTERVAL_MS = 30 * 60 * 1000L

/** 全都没测出来时别等 15 分钟，1 分钟后换个时间点再试。 */
private const val RETRY_MS = 60 * 1000L

/**
 * 测速打哪张图：`ImageHosts.probeUrl`，也就是接口拼出来的第一张真实图床图片。
 *
 * 没有就返回 null，调用方整轮跳过 —— 不拿别的地址凑数。
 */
private fun imageProbeUrl(): String? = ImageHosts.probeUrl
