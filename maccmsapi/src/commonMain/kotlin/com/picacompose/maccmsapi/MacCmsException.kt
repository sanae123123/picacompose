package com.picacompose.maccmsapi

/**
 * 动漫接口的失败。
 *
 * 分成三种，调用方处理方式不一样：
 * - [httpCode] 非 2xx：链路问题（采集站挂了、被墙、CDN 挑错节点），值得换线重试；
 * - [code] 不是 1：服务端明说不行（`code=0` 多半是参数不对），重试没用；
 * - 两个都是 0：压根没发出去或解析不了，看 [cause]。
 */
class MacCmsException(
    val httpCode: Int = 0,
    val code: Int = 0,
    override val message: String? = null,
    /** 原始响应体，排障时能看见服务端到底回了什么。 */
    val rawBody: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** 传输层的失败（没拿到响应），可以换线路再试。 */
    val isTransport: Boolean get() = httpCode == 0 && code == 0
}
