package com.picacompose.picaapi

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 服务端点名的坏边缘 IP。
 *
 * 官方客户端有个专门的拦截器盯这个响应头：边缘节点自己知道哪台地址坏了，会顺手在响应里
 * 点名 —— 客户端照着把地址拉黑、断开、换一台重发。自己测速再快，也快不过服务端直接告诉你
 * 「这台别用」。
 *
 * 这里只做「点名即降级」这一半：[ImageIps.demote] 把地址挪到池子最后，下次 [ImageIps.ordered]
 * 它就不再抢第一位。重发交给上层，不在这里做 —— Ktor 的超时和重试策略统一在 PicaClient 那边，
 * 两套重试混在一起，次数根本算不清。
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
