package com.picacompose.picaapi

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 不限并发的 Dispatcher：开多少由调用方自己决定（图片一屏多少张、测速 12 路、
 * 阅读器竞速 5 路都有自己的上限）。OkHttp 默认的「同域名 5 路 / 全局 64 路」不知道
 * 调用方在干什么，只会在真需要的时候把请求白白排住。
 */
internal fun unlimitedDispatcher() = okhttp3.Dispatcher().apply {
    maxRequests = Int.MAX_VALUE
    maxRequestsPerHost = Int.MAX_VALUE
}

/**
 * 网络这条链路排障用的日志桩。
 *
 * 桌面端 [picaLog] 就是 `println`，所以这里没有 Android 那份「走 logcat」的考虑，
 * 直接转过去即可。
 */
internal fun netLog(message: String) {
    picaLog("PicaNet", message)
}

/**
 * 服务端点名的坏边缘 IP。
 *
 * 边缘节点自己知道哪台地址坏了，会顺手在响应头里点名 —— 照着把地址挪到池子最后，
 * 下次它就不抢第一位。重发交给上层，不在这里做：两套重试混在一起次数算不清。
 */
internal object BadEdgeInterceptor : Interceptor {

    private const val HEADER = "X-Pica-Bad-Edge-Ip"

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val bad = response.header(HEADER)?.trim().orEmpty()
        // demote 返回 false 说明这台已经降过了：一屏图同时撞上同一台时别反复记日志。
        if (bad.isNotEmpty() && ImageIps.demote(bad)) {
            NetworkLog.event("接口", "服务端点名坏边缘 $bad，已排到池子最后")
        }
        return response
    }
}

/** 转码图的终点域名：只有部分边缘接它，撞错边就是 403。 */
internal const val IMG_HOST = "img.picacomic.com"

/** 并发下载时在几台地址之间轮换：跟优选池一样大，抽出来的 10 台都得用上。 */
internal const val SPREAD_IPS = 10

/** 接口请求在几台地址之间轮换。 */
internal const val API_SPREAD_IPS = 4
