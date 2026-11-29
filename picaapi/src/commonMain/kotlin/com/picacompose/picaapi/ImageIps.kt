package com.picacompose.picaapi

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * 图片请求用的 IP 池。
 *
 * 图床（`storage1` / `storage-b` / `s3` / `img.picacomic.com`）都在 Cloudflare 后面，
 * 而不少网络会把它们的系统解析污染成别的公司的地址，连过去只剩超时。官方客户端靠 `/init`
 * 下发的 IP 池绕过去（它的自定义 DNS 连 hostname 都不看，图片也吃这套），这里照着分成几层：
 *
 * 1. [preferred] —— 后台测速结果，按「TLS 握手 + 首个响应」耗时从低到高，测完之后它就是唯一的顺序；
 * 2. [httpDns] —— 官方 HttpDNS 接口给的，只是数据来源之一，快不快得实测说了算；
 * 3. [official] —— `/init` 下发的池子，也是数据来源之一；
 * 4. 内置种子（IPv4 + IPv6）—— 前几层都用不上时至少不至于一张图都没有。
 *
 * 冷启动顺序是「官方源先上，后台同时测速，测完把优选结果顶到最前面」（见 [activatePreferred]）：
 * 这样首屏不用等测速，测速结果也不会被上次那份可能已经过期的结果挡住。
 */
object ImageIps {

    /**
     * 内置种子：Cloudflare 的 anycast 地址（v4）。
     *
     * 前八台是官方客户端在同一网络下实测解出来的那一组（`Network-Protocol.md` §10.8.2），
     * 三个图床主机返回的都是这八台 —— 它们对这个域名确实通，比自己猜几台靠谱。
     * 后面三台是早期版本用的，留着兜底：`/init` 有时只下发其中一台。
     *
     * 顺序有意义：OkHttp 拿着 `Dns.lookup` 的列表是**串行**试的，排太后的等于没试到。
     * 所以只放实测过通的，不做「多放几台总有一台中」那种堆砌。
     */
    private val SEEDS_V4 = listOf(
        "162.159.160.242",
        "162.159.160.112",
        "162.159.160.173",
        "162.159.160.130",
        "162.159.160.243",
        "104.26.10.129",
        "104.26.10.126",
        "172.67.74.188",
        "104.19.53.76",
        "172.66.173.71",
        "104.20.42.9",
    )

    /** 内置种子（v6）：同一套 anycast，设备有 v6 出口时能用上，没有的话探测会直接失败。 */
    private val SEEDS_V6 = listOf(
        "2606:4700::1",
        "2606:4700:3033::ac43:1",
        "2606:4700:10::6816:1",
    )

    /** 后台优选出来的地址，按延迟从低到高。 */
    @Volatile
    var preferred: List<String> = emptyList()
        private set

    /** `/init` 下发的地址池（官方同款）。 */
    @Volatile
    var official: List<String> = emptyList()
        private set

    /**
     * 官方 HttpDNS 接口给的地址（见 [resolveViaHttpDns]）。
     *
     * 它只是个数据来源：地址会进测速候选，测出来快就留在优选池前面，慢就往后排。
     * 不能因为它「是官方按运营商挑的」就直接插到最前面 —— 插队只会把慢地址顶上去。
     */
    @Volatile
    var httpDns: List<String> = emptyList()
        private set

    /** 设置里的「图片 IP 优选」开关：关掉就只用官方源 + 内置种子，不测也不用优选结果。 */
    @Volatile
    var enabled: Boolean = true
        private set

    /** 优选是否已经测过一轮：false 时官方源优先（冷启动），true 时优选结果优先。 */
    @Volatile
    var preferredActive: Boolean = false
        private set

    fun updatePreferred(ips: List<String>) {
        preferred = ips.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.distinct()
    }

    fun updateOfficial(ips: List<String>) {
        official = ips.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.distinct()
    }

    /**
     * 除 `picacomic.com` 之外、也该按本池钉地址的图床主机。
     *
     * `/init` 下发的 imageServer 常常是第三方反代（形如 `storage.xxx.xyz`），它同样在
     * Cloudflare 后面，也同样是这个池子里的地址能连通的 —— 但它不叫 picacomic.com，
     * 早先的钉子判断只认后缀，于是这些图片全走了系统解析，池子测出来的结果一张图都没用上。
     */
    @Volatile
    private var extraHosts: Set<String> = emptySet()

    /** 登记一个图床主机名（不带协议和路径），让图片 DNS 把它也钉到池子上。 */
    fun updateImageHosts(hosts: Collection<String>) {
        val next = hosts.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }.toSet()
        if (next.isEmpty()) return
        extraHosts = extraHosts + next
        picaLog("PicaImage", "登记图床主机 $next（当前白名单 $extraHosts）")
    }

    /** 这个主机名该不该按本池钉地址。 */
    fun shouldPin(hostname: String): Boolean {
        val host = hostname.lowercase()
        if (host.endsWith("picacomic.com")) return true
        return host in extraHosts
    }

    fun updateHttpDns(ips: List<String>) {
        httpDns = ips.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.distinct()
    }

    /** 从哪一位开始用（[rotate] 挪过的位数）；不是原子量，偶发丢一次也无所谓。 */
    @Volatile
    private var turn: Int = 0

    /**
     * 卡过图的地址 → 记上它的时刻。
     *
     * 降级落在 IP 上、不落在整条线路上 —— 同一条线路换一台地址往往就通了，把整条线路
     * 判死刑只会白地赶走一批本来能用的地址。这份成见带时效（[DEMOTE_TTL]），也带总量
     * 上限（[DEMOTE_BUDGET]），下一轮测速（[clearDemoted]）则直接清空。
     *
     * 为什么要上限：阅读器一屏十来张图是并发拉的，网络抖一下它们会**一起**卡住。以前每
     * 张卡图都会把「当时排第一的那台」推走，推走之后第一台就换人了，于是下一张再推——
     * 一屏图卡完，池子前十台全被推到队尾，紧接着打开的本子正好只能用这批刚被判定为「慢」
     * 的地址，整本卡死。卡一次推一台、一个窗口只推一次，这才是「这一下网络抖了」的正确反应。
     */
    private val demoted = LinkedHashMap<String, TimeMark>()

    /** 一次卡顿里最多推走几台。 */
    private const val DEMOTE_BUDGET = 3

    /** 降级的有效期：过了就当没这回事，让实测重新决定，别让一次抖动背一小时锅。 */
    private val DEMOTE_TTL = 3.minutes

    private val IMG_BAD_TTL = 30.minutes

    /** 同一个卡顿窗口里只推一台：一屏图同时卡住不是十台都坏。 */
    private val DEMOTE_WINDOW = 4.seconds

    private var lastDemote: TimeMark? = null

    /**
     * 把一台地址降级：下次排到最后，不再第一个拿去试。
     *
     * 返回 false 表示这次不降（同一个窗口里已经降过了、这台本来就在降级表里、
     * 或者降级的名额已经用完）。调用方不用区分是哪种，忽略返回值即可。
     */
    /**
     * `img.picacomic.com` 不接的边缘地址。
     *
     * 这个域名没有铺在 `picacomic.com` 用到的每一台 Cloudflare 边缘上：同一个文件、同一
     * 条线路，换一台边缘从 200 变成 403，响应体就十七个字节的 CF 错误页。而池子是按
     * `storage1` / `s3` 那些域名优选出来的，里面必然混着几台对 `img` 不接的 —— 不剔掉
     * 就是一屏图挨着挨着全报 403，正好是「第一个本子还行、后面全打不开」的样子。
     *
     * 和 [demote] 分两套：那是「慢，先让一让」，有预算、四秒窗口、三分钟过期；这是
     * 「这台对它就是错的」，只在真收到 403 时记，按半小时过期 —— 边缘归属偶尔会变，
     * 但也不能记死。
     */
    private val imgBad = mutableMapOf<String, TimeMark>()

    private const val IMG_BAD_BUDGET = 64

    /** 这台地址对 `img.picacomic.com` 回过 403。 */
    fun markImgBad(ip: String) {
        pruneImgBad()
        if (imgBad.size >= IMG_BAD_BUDGET) return
        if (imgBad.put(ip, TimeSource.Monotonic.markNow()) == null) {
            picaLog("PicaImage", "记下 $ip 对 img 不接（403），共 ${imgBad.size} 台")
        }
        // 顺手也排到池子最后：`imgBad` 只管 `img` 域名的解析，而这类边缘其实对整个
        // picacomic 都不接（接口 URL 钉到它上面同样是 403），所以两边都得让开。
        demote(ip)
    }

    /** 这台地址是不是已知对 `img.picacomic.com` 不接。 */
    fun isImgBad(ip: String): Boolean = imgBad.containsKey(ip)

    private fun pruneImgBad() {
        imgBad.entries.removeAll { it.value.elapsedNow() > IMG_BAD_TTL }
    }

    fun demote(ip: String): Boolean {
        val now = TimeSource.Monotonic.markNow()
        // 先清过期：不清的话名额永远被早先那几台占着。
        pruneDemoted()
        if (lastDemote?.let { it.elapsedNow() < DEMOTE_WINDOW } == true) return false
        if (demoted.containsKey(ip)) return false
        if (demoted.size >= DEMOTE_BUDGET) return false
        demoted[ip] = now
        lastDemote = now
        turn += 1
        return true
    }

    /** 把过期的降级记录清掉。 */
    private fun pruneDemoted() {
        if (demoted.isEmpty()) return
        val it = demoted.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.elapsedNow() > DEMOTE_TTL) it.remove()
        }
    }

    /**
     * 池子里还有几台没被降级。
     *
     * 并发拉同一张图的路数要照它来 —— 池子里有十一台但刚被推走八台，硬开十路等于让
     * 八路去打必定超时的地址，赢家还是原来那一台，白费流量还拖慢。
     */
    fun liveCount(): Int {
        pruneDemoted()
        return ordered().count { !demoted.containsKey(it) }
    }

    /** 新一轮测速回来了：旧的降级作废，这次实测的结果比上次的成见靠谱。 */
    fun clearDemoted() {
        demoted.clear()
        lastDemote = null
    }

    /** 优选测完，让它顶到官方源前面。 */
    fun activatePreferred() {
        preferredActive = true
    }

    /** 冷启动 / 线路切换后回到「官方源优先」，等新一轮优选。 */
    fun preferOfficialFirst() {
        preferredActive = false
        turn = 0
    }

    /** 开关拨一下立刻生效，不用重建客户端（DNS 每次 lookup 都现取）。 */
    fun updateEnabled(value: Boolean) {
        enabled = value
        if (!value) preferredActive = false
    }

    /** 池子里有没有可用的优选地址：开关打开、而且真的测出过东西。 */
    val hasUsablePool: Boolean get() = enabled && preferred.isNotEmpty()

    /** 故障时在池子里往后挪一位：下一次连接从另一台开始试，不换线路。 */
    fun rotate() {
        turn += 1
    }

    /**
     * 当前该用的顺序：测速结果优先且按速度排，其余来源只当兜底。
     *
     * 三种状态：
     *
     * - 还没测完（冷启动）：`/init` 下发的那份排第一 —— 服务端按当前运营商和地区挑的，
     *   开机那一刻最能指望的就是它；HttpDNS 排第二（可能还没拉到），上次的优选结果只当
     *   第三层，绝不让一份过期的实测结果挡住刚下发的新地址。
     * - 测完了（[activatePreferred]）：顺序完全由实测速度决定，官方那两份没进前几名的
     *   自然落到后面。
     * - 开关关着：只用官方源 + 内置种子。
     *
     * [turn] 是连接出问题后挪的位数 —— 只在 [rotate] 时变，正常请求每次都是同一个顺序，
     * 免得连接随机跳来跳去把缓存打散。
     */
    fun ordered(): List<String> {
        // 分成「该优先的那一段」和「兜底段」，轮换只在优先段里做。
        //
        // 原来是对整份列表取模轮换，于是 `turn` 一累加到优先段的长度（正好是池子大小十台），
        // 第一位就落到兜底段去了 —— 兜底段是 HttpDNS 和 `/init` 下发的那几台，恰恰是被
        // 污染、延迟两秒多的地址。阅读器十路竞速每路都建新连接、每建一次 `turn` 加一，
        // 十路下来正好把整段优先地址转完、直接转进兜底段，越竞速越慢，就是这么来的。
        val head: List<String>
        val tail: List<String>
        when {
            !enabled -> {
                head = emptyList()
                tail = (httpDns + official + SEEDS_V4 + SEEDS_V6).distinct()
            }
            preferredActive && preferred.isNotEmpty() -> {
                head = preferred
                // 兜底段里把已经在优先段的剔掉，免得同一台出现两次。
                tail = (httpDns + official + SEEDS_V4 + SEEDS_V6).filterNot { it in preferred }.distinct()
            }
            // 还没测完：下发的排第一，HttpDNS 第二，上次那份优选只当兜底。
            else -> {
                head = official
                tail = (httpDns + preferred + SEEDS_V4 + SEEDS_V6).filterNot { it in official }.distinct()
            }
        }
        val rotatedHead = if (head.size <= 1) {
            head
        } else {
            val offset = ((turn % head.size) + head.size) % head.size
            head.drop(offset) + head.take(offset)
        }
        val base = (rotatedHead + tail).distinct()
        // 降级过的那几台排到最后：还在池子里，只是不再抢第一位。
        pruneDemoted()
        return base.filterNot { demoted.containsKey(it) } + base.filter { demoted.containsKey(it) }
    }

    /** 内置种子全量，给调试页看池子构成用（不参与优选排序）。 */
    val seeds: List<String> get() = SEEDS_V4 + SEEDS_V6

    /**
     * 这台地址是从哪一层来的：连接日志标来源用。
     *
     * 原始层优先 —— 一台同时出现在 HttpDNS 和优选池里时，标它的出处，而不是「测过」。
     */
    fun sourceOf(ip: String): String = when {
        ip in httpDns -> "HttpDNS"
        ip in official -> "下发"
        ip in SEEDS_V4 || ip in SEEDS_V6 -> "种子"
        ip in preferred -> "优选"
        else -> "系统"
    }

}

/**
 * 测一遍 [candidates]，按「建连 + TLS 握手 + 响应头」的耗时从快到慢返回前 [limit] 个。
 *
 * 拿每台地址当 DNS 解析结果，去拉 [url] 那张图：能过 TLS、拿到响应头就算可用。
 *
 * [url] 必须是一张**真实存在的图床图片**。第一版打的是 `/cdn-cgi/trace`——那是 Cloudflare
 * 边缘自己生成的响应，压根不回源，测出来只是「边缘离你多近」；可实际拉图要走源站，边缘快
 * 不代表源站快，选出来的 IP 经常一拉图就卡。现在改成真的去取图，必须穿过源站链路。
 *
 * 「极小极小」靠 Range 兜：请求带 `Range: bytes=0-0`，只要第一个字节，响应是 206 加一字节，
 * 流量可以忽略不计，但握手、回源、首字节这几个环节一个不少。再叠一个 `Cache-Control:
 * no-cache`，免得边缘拿缓存直接糊回来、又变成没碰源站。
 *
 * IPv6 地址在没有 v6 出口的设备上会直接失败，不影响 v4。
 *
 * 打的是图床而不是接口域名：这套 IP 池最终是给图片用的，接口和图床虽然同属 Cloudflare，
 * 源站不一定是一套，测图片就该测图片那条路。
 *
 * 耗时在 [thresholdMs] 以内的算「快」，优先从里面取；不够 [limit] 个时用剩下的按延迟补满，
 * 免得某条网络整体偏慢时把池子清空。全部失败返回空列表，调用方保留原来的池子。
 * 平台没有能单独指定 IP 的 HTTP 栈时也返回空列表。
 */
expect suspend fun probeImageIps(
    candidates: List<String>,
    limit: Int = 10,
    thresholdMs: Long = 500,
    url: String?,
    onProgress: ((tested: Int, total: Int, fastestMs: Long?) -> Unit)? = null,
    onHit: ((ip: String, latencyMs: Long) -> Unit)? = null,
): List<String>

