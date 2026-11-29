package com.picacompose.data

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.picacompose.picaapi.imageEngine
import com.picacompose.picaapi.picaLog
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import okio.Path.Companion.toOkioPath

/**
 * 图片走自己的 Ktor 引擎，而不是 Coil 默认那个。
 *
 * 默认的 `KtorNetworkFetcherFactory` 是 `HttpClient()` 无参构造，DNS 用系统解析 —— 在被污染的
 * 网络里这张图会先解析出一串连不上的假地址，然后逐个等到超时。`imageEngine()` 把 picacomic 的
 * 域名钉到 [com.picacompose.picaapi.ImageIps.ordered]，那个顺序才是图片快慢的真正来源。
 *
 * 磁盘缓存也一并打开：Coil 3 默认只给内存缓存，进程一退全没了。官方客户端在同一台机器上实测，
 * 退出后重进同一个本子，图片请求从 103 条掉到 24 条（`Network-Protocol.md` §10.8.7）—— 就是这层。
 */
fun setupImageLoader(context: Context) {
    val engine = imageEngine()
    // 桩：注册失败会静默退回 Coil 自带的 fetcher（系统 DNS），界面上完全看不出来，
    // 事后只能靠这一行区分「钉了但慢」和「压根没钉」。
    picaLog("PicaImage", "imageLoader engine=${if (engine == null) "null（退回系统 DNS）" else "自建"}")
    if (engine == null) return
    val app = context.applicationContext
    SingletonImageLoader.setSafe {
        ImageLoader.Builder(app)
            .components {
                    // 连不上就别耗着：`withTimeoutOrNull` 那层在 Coil 里不一定能把阻塞的连接
                    // 掐断（实测 5 秒的判断窗口拖成了 18 秒），网络栈自己的超时才靠得住。
                    // socket 给 8 秒而不是更短：原图可能几兆，慢网下两块数据之间停顿是正常的。
                    add(
                        KtorNetworkFetcherFactory(
                            HttpClient(engine) {
                                install(HttpTimeout) {
                                    connectTimeoutMillis = 4_000
                                    socketTimeoutMillis = 8_000
                                    requestTimeoutMillis = 90_000
                                }
                            },
                        ),
                    )
                }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(app, 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(app.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(512L * 1024 * 1024)
                    .build()
            }
            .build()
    }
}
