package com.picacompose.maccmsapi

/**
 * 动漫板块的接口配置。
 *
 * 这一套是**第三方苹果CMS 采集站**，不是 PicACG 自有体系：不签名、不带 token、
 * 也没有 `app-channel` 那一堆头。域名写死是因为官方客户端也是写死在 `js1.get:case67` 里的
 * （不是 `/init` 下发），采集站换域名时这里跟着换。
 */
data class MacCmsConfig(
    /** 接口根地址，必须以 `/` 结尾。 */
    val baseUrl: String = DEFAULT_BASE_URL,
    /** 采集站会拦没有 UA 的请求，带一个 OkHttp 的样式最稳。 */
    val userAgent: String = DEFAULT_USER_AGENT,
) {
    fun normalizedBaseUrl(): String = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"

    companion object {
        const val DEFAULT_BASE_URL = "https://macapi1.com/maccms/json/baofeng/"
        const val DEFAULT_USER_AGENT = "okhttp/3.12.13"
    }
}
