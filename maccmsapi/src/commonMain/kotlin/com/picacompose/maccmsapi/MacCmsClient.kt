package com.picacompose.maccmsapi

import com.picacompose.maccmsapi.api.AnimeApi
import com.picacompose.maccmsapi.model.MacCmsResponse
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * 动漫板块（苹果CMS / MacCMS 兼容接口）客户端。
 *
 * 跟 `picaapi.PicaClient` 是两套东西，别混：
 *
 * | | PicaClient | MacCmsClient |
 * |---|---|---|
 * | 鉴权 | 签名 + token | **无** |
 * | 成功标志 | `code = 200` | **`code = 1`** |
 * | 分页 | `docs / pages / total` | `list / pagecount / total` |
 * | 封面 | `ImageInfo` + `qe3` 拼接 | 裸 URL |
 *
 * ```kotlin
 * val anime = MacCmsClient()
 * val page = anime.anime.list(typeId = 0, page = 1)
 * val episodes = anime.anime.episodes(page.list.first().id)
 * ```
 */
class MacCmsClient(
    val config: MacCmsConfig = MacCmsConfig(),
    engine: HttpClientEngine? = null,
) {
    private val http: HttpClient = run {
        // 没指定引擎就试优选那一套；拿到 null 说明平台不支持，交给 Ktor 默认引擎。
        val resolved = engine ?: macCmsEngine()
        if (resolved != null) {
            HttpClient(resolved) { configure() }
        } else {
            HttpClient { configure() }
        }
    }

    private fun HttpClientConfig<*>.configure() {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 20_000
        }
    }

    val anime: AnimeApi get() = animeApi

    private val animeApi = AnimeApi(this)

    /** 拼完整 URL；null 值的参数直接丢掉（苹果CMS 用空串和缺省是两种含义）。 */
    internal fun buildUrl(query: Map<String, String?>): String {
        val builder = URLBuilder()
        builder.takeFrom(config.normalizedBaseUrl())
        query.forEach { (key, value) ->
            if (!value.isNullOrBlank()) builder.parameters.append(key, value)
        }
        return builder.build().toString()
    }

    /**
     * 发一次 GET 并解信封。
     *
     * 这套接口没有「HTTP 200 就是成功」这回事 —— 采集站挂了会返回 `{"code":0,"msg":"..."}`，
     * 照样是 200。所以两层都要看：[httpCode] 非 2xx 抛链路错，`code != 1` 抛业务错。
     */
    internal suspend fun fetch(query: Map<String, String?>): MacCmsResponse {
        val url = buildUrl(query)
        val response = try {
            http.get(url) {
                header("User-Agent", config.userAgent)
                header("Accept", "application/json, text/plain, */*")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            macLog(TAG, "请求失败 $url → ${e.message}")
            throw MacCmsException(message = e.message ?: "请求没有发出去", cause = e)
        }

        val text = response.bodyAsText()
        val httpCode = response.status.value
        if (httpCode !in 200..299) {
            macLog(TAG, "HTTP $httpCode $url")
            throw MacCmsException(httpCode = httpCode, message = "HTTP $httpCode", rawBody = text)
        }

        val parsed = runCatching { macCmsJson.decodeFromString(MacCmsResponse.serializer(), text) }
            .getOrElse { error ->
                macLog(TAG, "解析失败 $url → ${error.message}")
                throw MacCmsException(message = "响应不是合法的苹果CMS JSON", rawBody = text, cause = error)
            }

        if (!parsed.isOk) {
            throw MacCmsException(
                httpCode = httpCode,
                code = parsed.code,
                message = parsed.msg.ifBlank { "接口返回 code=${parsed.code}" },
                rawBody = text,
            )
        }
        return parsed
    }

    /** 关掉底层 HttpClient。 */
    fun close() {
        http.close()
    }

    private companion object {
        const val TAG = "MacCms"
    }
}

/**
 * 解码配置。
 *
 * 客户端和测试共用同一份 —— 配置漂了（比如谁把 `ignoreUnknownKeys` 关了），解码测试就该跟着红。
 * 服务端现在回 93 个字段，我们只认二十来个，这一项是硬需求。
 */
internal val macCmsJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}
