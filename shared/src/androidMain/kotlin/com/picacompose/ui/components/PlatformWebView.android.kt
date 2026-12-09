package com.picacompose.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.picacompose.data.LocalHttpServer
import com.picacompose.data.WebViewProxy
import kotlinx.coroutines.awaitCancellation

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun PlatformWebView(
    url: String,
    controller: WebViewController,
    modifier: Modifier,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }

    // 内嵌浏览器的流量走本机代理口：挂在 Cloudflare 后面的站点会被换成优选 IP。
    // 设备不支持代理覆盖（老 WebView / 老系统）就什么都不做，行为跟以前一样。
    LaunchedEffect(Unit) {
        // 默认走代理口；设备不支持代理覆盖（老 WebView / 老系统）就退回直连。
        if (!WebViewProxy.isEnabled() || !WebViewProxy.isSupported()) return@LaunchedEffect
        val port = runCatching {
            LocalHttpServer.startProxy { host, targetPort -> WebViewProxy.resolve(host, targetPort) }
        }.getOrNull() ?: return@LaunchedEffect
        WebViewProxy.install(port)
        try {
            awaitCancellation()
        } finally {
            WebViewProxy.uninstall()
            LocalHttpServer.stopProxy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                // 背景透明：WebView 用的是独立 Surface 的异步绘制，加载初期那片空白可能
                // 以比自身大的尺寸合成，整片盖住（连顶栏一起白），但触摸仍按布局走 ——
                // 表现就是「能点、看不见」。透明之后空白就露出底下的 Compose 内容。
                // 页面自己有背景色，加载完的样子不受影响。
                setBackgroundColor(Color.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // 让 target=_blank / window.open 走到 onCreateWindow，好在外面接下。
                settings.setSupportMultipleWindows(true)
                // http/https 留在容器里；别的 scheme（intent://、market://、tg:// 之类）
                // 交给本机上装了对应 App 的去处理，没人接就安静地吞掉，别让网页跳错误页。
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = view.openExternalIfNeeded(request.url.toString())

                    override fun onPageStarted(view: WebView, pageUrl: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, pageUrl, favicon)
                        controller.progress = 0f
                    }

                    override fun onPageFinished(view: WebView, pageUrl: String?) {
                        super.onPageFinished(view, pageUrl)
                        controller.progress = 1f
                        controller.canGoBack = view.canGoBack()
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView, newProgress: Int) {
                        super.onProgressChanged(view, newProgress)
                        controller.progress = newProgress / 100f
                    }

                    // 新标签打开：拿个空壳 WebView 接住地址，交给系统默认浏览器；
                    // 不是用户点出来的（自动弹窗）就别管，免得广告页乱开浏览器。
                    override fun onCreateWindow(
                        view: WebView,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message,
                    ): Boolean {
                        if (!isUserGesture) return false
                        val probe = WebView(view.context).apply {
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    probeView: WebView,
                                    request: WebResourceRequest,
                                ): Boolean {
                                    val scheme = request.url.scheme?.lowercase()
                                    if (scheme == "http" || scheme == "https") {
                                        probeView.context.openInBrowser(request.url.toString())
                                    }
                                    probeView.post { probeView.destroy() }
                                    return true
                                }
                            }
                        }
                        (resultMsg.obj as? WebView.WebViewTransport)?.webView = probe
                        resultMsg.sendToTarget()
                        return true
                    }
                }
            }.also { webView = it }
        },
        update = { view ->
            // update 每次重组都会跑，同一个地址不重载。
            if (view.url != url) view.loadUrl(url)
        },
    )

    LaunchedEffect(controller.reloadTick) {
        if (controller.reloadTick > 0) webView?.reload()
    }
    LaunchedEffect(controller.backTick) {
        val view = webView ?: return@LaunchedEffect
        if (controller.backTick > 0 && view.canGoBack()) view.goBack()
    }
}

@Composable
actual fun rememberBrowserOpener(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) { { url -> context.openInBrowser(url) } }
}

private fun Context.openInBrowser(url: String) {
    runCatching {
        startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}

/**
 * 网页里点到非 http(s) 的链接时，看看本机有没有 App 能接。
 *
 * 返回值就是 `shouldOverrideUrlLoading` 的返回值：true 表示这次跳转我们处理掉了，
 * 网页不用自己去加载（否则 WebView 会显示个「网页无法打开」）。
 *
 * - http / https：false，留在内置浏览器里。
 * - `intent://`：按 Intent URI 解析，有对应的就打开；没有则退回它自带的
 *   `browser_fallback_url`（如果有），再不行就什么都不做。
 * - 其它 scheme：试着用系统 VIEW 打开，没有 App 接就安静地忽略 —— 不弹错误、不崩。
 */
private fun WebView.openExternalIfNeeded(url: String): Boolean {
    val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
    if (scheme == null || scheme == "http" || scheme == "https") return false

    val context = context
    if (scheme == "intent") {
        val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }
            .getOrNull() ?: return true
        val fallback = intent.getStringExtra("browser_fallback_url")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened && !fallback.isNullOrBlank()) loadUrl(fallback)
        return true
    }

    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.packageManager.resolveActivity(intent, 0)?.let {
        runCatching { context.startActivity(intent) }
    }
    return true
}
