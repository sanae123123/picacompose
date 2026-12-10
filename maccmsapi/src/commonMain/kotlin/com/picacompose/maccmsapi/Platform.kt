package com.picacompose.maccmsapi

import io.ktor.client.engine.HttpClientEngine

/**
 * 首选引擎：把接口域名钉到 Cloudflare 优选池里的地址上。
 *
 * 池子跟主站共用（`ImageIps`）—— 苹果CMS 那个域名同样挂在 Cloudflare 后面，
 * 而 CF 的前端地址是共享入口、按 SNI 路由到对应 zone，所以池里任意一台都能接它。
 * 实测：随机挑 7 台池内地址打 `macapi1.com`，9 台全部 200。
 *
 * 平台不支持时返回 null，客户端退化成系统解析。
 */
expect fun macCmsEngine(): HttpClientEngine?

/** 排障日志，统一打 [tag]。 */
internal fun macLog(tag: String, message: String) = com.picacompose.picaapi.picaLog(tag, message)
