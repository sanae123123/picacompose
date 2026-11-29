package com.picacompose.data

import com.picacompose.picaapi.ImageQuality
import com.picacompose.picaapi.ImageQualitySetting
import com.picacompose.picaapi.PicaClient
import com.picacompose.picaapi.ImageIps
import com.picacompose.picaapi.dohEngine
import com.picacompose.picaapi.pinnedEngine
import com.picacompose.picaapi.systemEngine
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 当前使用的客户端。分流选中线路后会整个换掉 —— DNS 是建引擎那一刻定下的，改不了热生效，
 * 官方客户端也是靠重建 OkHttpClient（`MyApplication.bw()`）来切换的。
 */
var pica: PicaClient = PicaClient()
    private set

/** 请求在传输层失败时的回调，由 App 装上；换线路的逻辑放在 [LineRouter] 里。 */
var picaNetworkFailureHandler: (() -> Unit)? = null

/** 退役客户端晚点再关的地方：立刻关会把还在飞的请求一起掐掉，用户就看到报错了。 */
private val retireScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * 按线路重建客户端，把登录态一起带过去。
 *
 * 线路 1 不钉 DNS；线路 2/3 用下发 IP 池，平台不支持时 `pinnedEngine` 返回 null，退化成系统解析。
 * 设置里打开 DoH 时优先用 DoH 引擎：钉住的线只钉接口域名，其它域名也一并走 DoH。
 */
suspend fun applyPicaRoute(line: PicaLine, ips: List<String>) {
    val old = pica
    // 已证实超时的地址不再钉进引擎：池子本身留着，换网络后重建还能用。
    val live = LineRouter.usable(ips)
    // 换线路等于换了官方下发的那几台：接口和图片都用 ImageIps 这一份顺序，
    // 所以这里同步一下，并回到「官方源优先，等后台优选覆盖」。
    ImageIps.updateOfficial(live)
    ImageIps.updatePreferred(RouteStore().savedImageIps)
    ImageIps.updateEnabled(LinePreferences().imageIps)
    // 这里是「该不该回到官方源优先」的唯一分寸所在。
    //
    // 原来无条件重置，于是优选刚测完刚把排名顶到第一位，只要有一次客户端重建（换线、改
    // 设置、`/init` 回来、App 切回来重连）就被打回官方那份下发地址 —— 而下发的
    // `route.dnsIps` 常常只有一台、延迟两秒多。结果就是后台那轮测速白测，图片一直挂在
    // 那一台上。有空档的兜底仍然需要（冷启动、优选整个失败时总得有地址可用），所以只在
    // 手上确实没有一份实测结果时才回官方优先。
    if (ImageIps.preferred.isEmpty()) ImageIps.preferOfficialFirst()
    // 画质也一样：接口头跟着新客户端走，图片拦截器读的是同一份全局值。
    val quality = ImageQuality.fromIndex(LinePreferences().imageQuality)
    ImageQualitySetting.current = quality
    val engine = routeEngine(line, live)
    pica = PicaClient(
        config = old.config.copy(
            appChannel = line.channel,
            authorization = old.token.value,
            timeOffsetSeconds = old.serverTimeOffsetSeconds,
            // /init 下发的图床换线时要带过去，不然新客户端会退回只用 fileServer。
            imageServer = old.currentImageServer ?: RouteStore().savedImageServer,
        ),
        engine = engine,
        onTransportFailure = { picaNetworkFailureHandler?.invoke() },
    )
    // 图床地址跟着新客户端走：老客户端上的那份（以及本机存的）都可能是上一次 /init 的。
    ImageHosts.update(pica.currentImageServer ?: RouteStore().savedImageServer)
    // 不立刻 close：刚换上来的线路一般几秒内就稳了，等旧客户端把手上的请求跑完。
    retireScope.launch {
        delay(8_000)
        old.close()
    }
}

/** DoH 开着就拿 DoH 引擎（能返回 null 的平台会退回原来那套）；关着还是按线路钉 IP。 */
private suspend fun routeEngine(line: PicaLine, ips: List<String>): HttpClientEngine? {
    if (LinePreferences().doh) {
        val doh = dohEngine(if (line.pinnedDns) ips else emptyList())
        if (doh != null) return doh
    }
    return when {
        line.pinnedDns -> pinnedEngine(ips)
        // 不钉 IP 的线路也走 OkHttp：只为了把连接目标记进网络日志，解析本身仍是系统的。
        else -> systemEngine()
    }
}
