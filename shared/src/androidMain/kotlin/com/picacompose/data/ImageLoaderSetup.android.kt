package com.picacompose.data

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.picacompose.picaapi.imageEngine
import io.ktor.client.HttpClient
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
    val engine = imageEngine() ?: return
    val app = context.applicationContext
    SingletonImageLoader.setSafe {
        ImageLoader.Builder(app)
            .components { add(KtorNetworkFetcherFactory(HttpClient(engine))) }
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
