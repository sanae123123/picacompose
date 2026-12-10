package com.picacompose.maccmsapi.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 播放地址的解析是纯字符串活，跟网络无关，正好拿来当这块的兜底测试。
 *
 * 真实样本取自 macapi1.com 的 `ids=164875`：
 * `bfzym3u8$$$第01集$https://v.fengbao14.com/.../index.m3u8#第02集$https://...`
 */
class PlayUrlTest {

    private val sampleFrom = "bfzym3u8\$\$\$lzm3u8"
    private val sampleUrl =
        "第01集\$https://v.fengbao14.com/a/index.m3u8#第02集\$https://v.fengbao14.com/b/index.m3u8" +
            "\$\$\$第01集\$https://lz.example.com/a.m3u8"

    @Test
    fun 多个播放源按顺序展开() {
        val episodes = parsePlayUrl(sampleFrom, sampleUrl)
        assertEquals(3, episodes.size)
        assertEquals(listOf("bfzym3u8", "bfzym3u8", "lzm3u8"), episodes.map { it.source })
        assertEquals(listOf("第01集", "第02集", "第01集"), episodes.map { it.name })
        assertEquals("https://v.fengbao14.com/b/index.m3u8", episodes[1].url)
    }

    @Test
    fun 集名里带美元符号也不会错位() {
        // $ 在集内只切第一刀：前面是集名，后面整段都当地址。
        val episodes = parsePlayUrl("bfzym3u8", "第01集\$https://v.example.com/a\$b.m3u8")
        assertEquals(1, episodes.size)
        assertEquals("第01集", episodes[0].name)
        assertEquals("https://v.example.com/a\$b.m3u8", episodes[0].url)
    }

    @Test
    fun 缺名字时用地址兜底() {
        // 有的采集站只给地址不给集名，直接裸 URL 进来，这种情况不能丢掉整集。
        val episodes = parsePlayUrl("bfzym3u8", "https://v.example.com/a.m3u8")
        assertEquals(1, episodes.size)
        assertEquals("https://v.example.com/a.m3u8", episodes[0].url)
        assertTrue(episodes[0].name.isNotBlank())
    }

    @Test
    fun 空输入不炸() {
        assertEquals(0, parsePlayUrl("", "").size)
        assertEquals(0, parsePlayUrl("bfzym3u8", "").size)
    }
}
