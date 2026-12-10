package com.picacompose.maccmsapi.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 苹果CMS 的响应信封。
 *
 * 和主站那套 `{code, data, message}` 完全不是一回事：
 * - **成功标志是 `code == 1`**，不是 200；
 * - 分页是 `page / pagecount / limit / total`，不是 `page / pages / total`；
 * - 列表直接在 `list` 里，分类在 `class` 里（不是 `categories`）。
 */
@Serializable
data class MacCmsResponse(
    @Serializable(with = FlexibleInt::class) val code: Int = 0,
    val msg: String = "",
    @Serializable(with = FlexibleInt::class) val page: Int = 0,
    @Serializable(with = FlexibleInt::class) val pagecount: Int = 0,
    @Serializable(with = FlexibleInt::class) val limit: Int = 0,
    @Serializable(with = FlexibleInt::class) val total: Int = 0,
    val list: List<VideoDto> = emptyList(),
    @SerialName("class") val categories: List<TypeDto> = emptyList(),
) {
    val isOk: Boolean get() = code == 1
}

/** 分类。`type_pid` 是父分类 ID，0 表示顶层。 */
@Serializable
data class TypeDto(
    @SerialName("type_id") @Serializable(with = FlexibleInt::class) val id: Int = 0,
    @SerialName("type_pid") @Serializable(with = FlexibleInt::class) val parentId: Int = 0,
    @SerialName("type_name") val name: String = "",
) {
    val isTop: Boolean get() = parentId == 0
}

/**
 * 一部动漫。
 *
 * 服务端实际回了 **89 个字段**（`ignoreUnknownKeys` 收下用不到的那些），这里只留界面要用的。
 * 类型按实测来：`vod_id` / `type_id` / `vod_score` 都是字符串。数字字段各家采集站给的形态不一
 * （这一份 `vod_total` 是 0，`vod_serial` 却是字符串 `"0"`），所以一律走 [FlexibleInt]。
 */
@Serializable
data class VideoDto(
    @SerialName("vod_id") val id: String = "",
    @SerialName("type_id") val typeId: String = "",
    @SerialName("type_name") val typeName: String = "",
    @SerialName("vod_name") val name: String = "",
    @SerialName("vod_sub") val subName: String = "",
    @SerialName("vod_remarks") val remarks: String = "",
    @SerialName("vod_pic") val pic: String = "",
    @SerialName("vod_content") val content: String = "",
    @SerialName("vod_blurb") val blurb: String = "",
    @SerialName("vod_actor") val actor: String = "",
    @SerialName("vod_director") val director: String = "",
    @SerialName("vod_area") val area: String = "",
    @SerialName("vod_year") val year: String = "",
    @SerialName("vod_lang") val lang: String = "",
    @SerialName("vod_score") val score: String = "",
    @SerialName("vod_douban_score") val doubanScore: String = "",
    @SerialName("vod_total") @Serializable(with = FlexibleInt::class) val totalEpisodes: Int = 0,
    @SerialName("vod_serial") @Serializable(with = FlexibleInt::class) val serial: Int = 0,
    @SerialName("vod_hits") @Serializable(with = FlexibleInt::class) val hits: Int = 0,
    @SerialName("vod_time") val updatedAt: String = "",
    @SerialName("vod_play_from") val playFrom: String = "",
    @SerialName("vod_play_url") val playUrl: String = "",
) {
    /** 封面是裸 URL（不走主站那套 `qe3` 拼接），可能为空。 */
    val cover: String? get() = pic.takeIf { it.isNotBlank() && it.startsWith("http") }

    /** 解析出来的剧集；`vod_play_url` 为空时是空列表。 */
    val episodes: List<AnimeEpisode> get() = parsePlayUrl(playFrom, playUrl)
}

/** 一集。 */
data class AnimeEpisode(
    /** 集名，比如「第01集」；采集站偶尔给空。 */
    val name: String,
    /** 播放地址，实测是 m3u8 直链。 */
    val url: String,
    /** 播放源标识，如 `bfzym3u8`。 */
    val source: String = "",
)

/**
 * 拆 `vod_play_url`。
 *
 * 苹果CMS 的格式是这样：多个播放源用 `$$$` 隔开，每个源内部用 `#` 隔开若干集，
 * 每集是 `集名$地址`：
 *
 * ```
 * 第01集$https://.../index.m3u8#第02集$https://.../index.m3u8
 * ```
 *
 * 地址本身不含 `$` 和 `#`，所以直接切就够，不用做转义处理。
 */
fun parsePlayUrl(playFrom: String, playUrl: String): List<AnimeEpisode> {
    if (playUrl.isBlank()) return emptyList()
    val sources = playFrom.split("$$$").map { it.trim() }.filter { it.isNotEmpty() }
    val groups = playUrl.split("$$$")

    return groups.flatMapIndexed { index, group ->
        val source = sources.getOrNull(index).orEmpty()
        group.split('#').mapIndexedNotNull { position, item ->
            val piece = item.trim()
            if (piece.isEmpty()) return@mapIndexedNotNull null
            // 有的站不给集名，只给一个裸地址；按顺序兜底，省得界面层再判空。
            val fallback = "第${position + 1}集"
            val at = piece.indexOf('$')
            if (at < 0) {
                if (piece.startsWith("http")) AnimeEpisode(fallback, piece, source) else null
            } else {
                val name = piece.substring(0, at).trim().ifEmpty { fallback }
                val url = piece.substring(at + 1).trim()
                if (url.isEmpty()) null else AnimeEpisode(name, url, source)
            }
        }
    }
}
