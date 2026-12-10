package com.picacompose.maccmsapi.model

import com.picacompose.maccmsapi.macCmsJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 拿 macapi1.com 的真实响应当夹具，两份各有各的用处：
 *
 * - `video_sample.json` —— 89 个字段，`ids=164875`，带正常 m3u8，11 集；
 * - `list_sample.json` —— 93 个字段，`ac=list&pg=1` 的第一条，是**已下架**的那种，
 *   `vod_play_url` 全是「该内容已下架$」。
 *
 * 93 对 89 正好说明多出来的字段只能靠 `ignoreUnknownKeys` 收下；下架那条则是最好的
 * 「别把空地址当剧集」的样本。
 */
class JsonDecodeTest {

    private fun read(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/$name")) { "缺少夹具 $name" }
            .bufferedReader()
            .readText()

    private fun listSample() =
        macCmsJson.decodeFromString(MacCmsResponse.serializer(), read("list_sample.json"))

    @Test
    fun 信封与分类() {
        val res = listSample()
        assertTrue(res.isOk)
        assertEquals("数据列表", res.msg)
        assertEquals(8772, res.pagecount)
        assertEquals(20, res.limit)
        assertEquals(175422, res.total)
        assertEquals(1, res.list.size)
        // 顶层的 type_pid 都是 0；这份样本只截了前三条，它们都挂在父分类下。
        assertEquals(listOf(34, 40, 65), res.categories.map { it.id })
        assertEquals(listOf(30, 39, 58), res.categories.map { it.parentId })
        assertTrue(res.categories.none { it.isTop })
    }

    @Test
    fun 已下架条目的剧集全被过滤掉() {
        val v = listSample().list.first()
        assertEquals("164874", v.id)
        assertEquals("该内容已下架", v.name)
        // vod_pic 是空串，不是 URL —— 封面得给 null，别让界面去加载空地址。
        assertNull(v.cover)
        // 「该内容已下架$」拆出来地址是空的，一条都不该留。
        assertEquals(0, v.episodes.size)
    }

    @Test
    fun 正常条目连剧集一起解出来() {
        val v = macCmsJson.decodeFromString(MacCmsResponse.serializer(), read("video_sample.json"))
            .list.first()
        assertEquals("164875", v.id)
        assertEquals("41", v.typeId)
        assertEquals("2026", v.year)
        assertEquals("更新至第11集", v.remarks)
        assertEquals("bfzym3u8", v.playFrom)
        assertTrue(v.cover!!.startsWith("https://p."))

        assertEquals(11, v.episodes.size)
        assertEquals("第01集", v.episodes.first().name)
        assertEquals("第11集", v.episodes.last().name)
        assertTrue(v.episodes.all { it.url.endsWith(".m3u8") })
        assertTrue(v.episodes.all { it.source == "bfzym3u8" })
    }

    @Test
    fun 字符串形态的数字字段照样吃得下() {
        // 这两项服务端都回带引号的字符串：vod_serial="0"、type_id="41"。
        // 前者声明成 Int，纯靠 FlexibleInt 才能解；后者本来就声明成 String。
        val v = listSample().list.first()
        assertEquals(0, v.serial)
        assertEquals(0, v.totalEpisodes)
        assertEquals(0, v.hits)
        assertEquals("41", v.typeId)
    }
}
