package com.picacompose.maccmsapi.api

import com.picacompose.maccmsapi.MacCmsClient
import com.picacompose.maccmsapi.model.AnimeEpisode
import com.picacompose.maccmsapi.model.MacCmsResponse
import com.picacompose.maccmsapi.model.TypeDto
import com.picacompose.maccmsapi.model.VideoDto

/**
 * 动漫板块的五个接口。
 *
 * 官方客户端里是同一个 `@GET(".")` 加上不同的 `ac`，这里按用途拆成五个函数。
 *
 * | 函数 | 官方方法 | 实际 query |
 * |---|---|---|
 * | [categories] | `b` | `ac=list` |
 * | [list] | `d` | `ac=list&t=&pg=` |
 * | [search] | `c` | `ac=videolist&pg=&wd=&...` |
 * | [detail] | `a` | `ac=videolist&ids=` |
 * | [episodes] | `e` | `ac=videolist&ids=`（同一次请求，取 `vod_play_url`） |
 *
 * 注意 [detail] 和 [episodes] 打的是同一个地址 —— 苹果CMS 的 `videolist` 按 `ids` 查时
 * 会把整条记录连播放地址一起返回，没必要发两次。
 */
class AnimeApi(private val client: MacCmsClient) {

    /**
     * 分类。
     *
     * 没有单独的「分类接口」：`ac=list` 返回视频列表的同时把它一起带上（字段名 `class`）。
     * 采集站不给就算了，界面退化成「全部」。
     */
    suspend fun categories(): List<TypeDto> = client.fetch(mapOf("ac" to "list")).categories

    /**
     * 分类下的分页列表。
     *
     * [typeId] 传 0 就是全站最新（按 `vod_time` 倒序，采集站默认行为）。
     */
    suspend fun list(
        typeId: Int = 0,
        page: Int = 1,
    ): MacCmsResponse = client.fetch(
        mapOf(
            "ac" to "list",
            "t" to typeId.takeIf { it > 0 }?.toString(),
            "pg" to page.toString(),
        ),
    )

    /**
     * 搜索 / 多维筛选。
     *
     * 参数全是苹果CMS 标准那套，不传就是不限。
     *
     * @param keyword `wd`，片名关键词
     * @param hours `h`，只要最近 N 小时更新的
     * @param area / [year] / [lang] / [letter] 地区 / 年份 / 语言 / 首字母
     * @param orderBy / [sort] 排序字段与方向（`time` / `desc`）
     */
    suspend fun search(
        keyword: String? = null,
        page: Int = 1,
        typeId: Int = 0,
        hours: Int? = null,
        area: String? = null,
        year: String? = null,
        lang: String? = null,
        letter: String? = null,
        orderBy: String? = null,
        sort: String? = null,
    ): MacCmsResponse = client.fetch(
        mapOf(
            "ac" to "videolist",
            "pg" to page.toString(),
            "wd" to keyword,
            "t" to typeId.takeIf { it > 0 }?.toString(),
            "h" to hours?.toString(),
            "area" to area,
            "year" to year,
            "lang" to lang,
            "letter" to letter,
            "by" to orderBy,
            "sort" to sort,
        ),
    )

    /** 按 ID 拿一部动漫的详情；服务端没这条时返回 null（`code=1` 但 `list` 为空）。 */
    suspend fun detail(id: String): VideoDto? =
        client.fetch(mapOf("ac" to "videolist", "ids" to id)).list.firstOrNull()

    /** 某部动漫的剧集表。 */
    suspend fun episodes(id: String): List<AnimeEpisode> = detail(id)?.episodes.orEmpty()
}
