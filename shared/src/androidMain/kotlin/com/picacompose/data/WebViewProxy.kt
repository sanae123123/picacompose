package com.picacompose.data

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.picacompose.picaapi.ImageIps
import java.util.concurrent.Executors

/**
 * 把内嵌浏览器接到本机的代理口上（[LocalHttpServer.startProxy]）。
 *
 * 只对 WebView 生效，不碰系统全局代理：WebView 自己有代理覆盖能力（`ProxyController`，
 * 需要 Android 11+ 的 WebView）。系统版本或 WebView 版本不支持的设备上 [isSupported]
 * 就是 false，调用方直接跳过，走原来的系统解析。
 */
object WebViewProxy {

    private val kv = platformKeyValueStore()

    private val executor = Executors.newSingleThreadExecutor()

    private val controller: ProxyController? by lazy {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            null
        } else {
            runCatching { ProxyController.getInstance() }.getOrNull()
        }
    }

    /** 这台设备的 WebView 支持代理覆盖吗；不支持就别调后面那几个。 */
    fun isSupported(): Boolean = controller != null

    /**
     * 打开没有。默认是开的：内置浏览器的流量就该走这条口子，不然 Cloudflare 后面的站点
     * 只能吃系统解析的结果。
     *
     * 存的是一个「关掉」的标记而不是「打开」：没写过这个键的设备装完就是开的，
     * 出问题的人写个 `0` 就能退回直连，不用等新版本。
     */
    fun isEnabled(): Boolean = kv.get(ENABLED_KEY) != "0"

    private const val ENABLED_KEY = "webview.proxyEnabled"

    /** 把 WebView 的请求导到 `127.0.0.1:port`。本机地址走直连，别把自己也绕进去。 */
    fun install(port: Int) {
        val target = controller ?: return
        val config = ProxyConfig.Builder()
            .addProxyRule("127.0.0.1:$port")
            .addDirect()
            .addBypassRule("127.0.0.1")
            .addBypassRule("localhost")
            .build()
        runCatching { target.setProxyOverride(config, executor) {} }
    }

    /** 撤掉代理覆盖，恢复 WebView 默认行为。 */
    fun uninstall() {
        val target = controller ?: return
        runCatching { target.clearProxyOverride(executor) {} }
    }

    /**
     * 代理口问「这个主机该连哪儿」：先按系统解析，连不上再试 Cloudflare 的 anycast 地址。
     *
     * 顺序是这里最要紧的东西。正常站点第一轮就成功，一个多余的动作都没有；解析被污染到
     * 黑洞的站点会连不上，这才轮到优选 IP —— 它对同厂站点通用，对普通站点会在 TLS 握手
     * 阶段被主机名校验挡掉，不会把流量导错。
     *
     * 不在这里做探测：探测要等 TLS 握手，摆在连接路径上会把每个新域名的首个请求拖满超时。
     */
    fun resolve(host: String, port: Int): List<String> {
        if (port != 443) return listOf(host)
        return listOf(host) + ImageIps.ordered().take(2)
    }
}
