package com.picacompose.data

import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.picacompose.picaapi.ImageIps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 把内嵌浏览器接到本机的代理口上（[LocalHttpServer.startProxy]）。
 *
 * 只对 WebView 生效，不碰系统全局代理：WebView 自己有代理覆盖能力（`ProxyController`，
 * 需要 Android 11+ 的 WebView）。系统版本或 WebView 版本不支持的设备上 [isSupported]
 * 就是 false，调用方直接跳过，走原来的系统解析。
 *
 * 代理本身只是一条 CONNECT 隧道，真正的「连哪儿」由 [resolve] 决定：对确定在 Cloudflare
 * 后面的站点，把目标换成优选 IP；其余的返回空列表，让代理按系统解析直连。
 */
object WebViewProxy {

    /** 探测一次的最长等待。优选 IP 通常第一次就中，不会常踩满。 */
    private const val PROBE_TIMEOUT_SEC = 2L

    /** 探测结论缓存多久。网站换 IP 之类的事不常见，十分钟够了。 */
    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    private class Entry(val ips: List<String>, val expireAt: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val probing = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
     * 代理口问「这个主机该连哪儿」。
     *
     * 判断方式很直接：拿优选 IP 去访问这个站点的 `/cdn-cgi/trace` —— 那是 Cloudflare
     * 独有的端点，能通就说明站点在它后面，而且这个 IP 对它是有效的。探不通就当普通站点，
     * 返回空列表交给系统解析。
     */
    suspend fun resolve(host: String, port: Int): List<String> {
        if (port != 443) return emptyList()
        val now = System.currentTimeMillis()
        cache[host]?.let { if (it.expireAt > now) return it.ips }
        // 还没结论时不拦着页面：先按系统解析连，后台补一次探测，下次打开就用上了。
        // 探测要等 TLS 握手，快则几百毫秒、慢则等满超时——摆在连接路径上会把整页拖死。
        probeInBackground(host)
        return emptyList()
    }

    private fun probeInBackground(host: String) {
        if (!probing.add(host)) return
        scope.launch {
            try {
                val ips = probe(host)
                cache[host] = Entry(ips, System.currentTimeMillis() + CACHE_TTL_MS)
            } finally {
                probing.remove(host)
            }
        }
    }

    private suspend fun probe(host: String): List<String> = withContext(Dispatchers.IO) {
        // 只试前两台：优选池已经按测速排过序，第一台最可能命中。
        for (ip in ImageIps.ordered().take(2)) {
            val ok = runCatching { trace(host, ip) }.getOrDefault(false)
            if (ok) return@withContext listOf(ip, host)
        }
        emptyList()
    }

    /**
     * 拿优选 IP 跟目标主机握一次手，成不成就是结论。
     *
     * 不开 HTTP：TLS 握手本身就够说明了 —— 证书里的主机名跟 [host] 对不上，
     * 握手会直接煎（[SNIHostName] 带的 SNI + 开了主机名校验），正好把「不是这个站的 IP」挡掉。
     */
    private fun trace(host: String, ip: String): Boolean {
        val socket = runCatching {
            (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket() as SSLSocket
        }.getOrNull() ?: return false
        val timeout = (PROBE_TIMEOUT_SEC * 1000).toInt()
        return runCatching {
            socket.connect(InetSocketAddress(ip, 443), timeout)
            socket.soTimeout = timeout
            val params = socket.sslParameters
            params.serverNames = listOf(SNIHostName(host))
            params.endpointIdentificationAlgorithm = "HTTPS"
            socket.sslParameters = params
            socket.startHandshake()
        }.also {
            runCatching { socket.close() }
        }.isSuccess
    }
}
