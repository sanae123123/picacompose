package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.picacompose.picaapi.model.Category

/**
 * 分类页的「隐藏分区」：勾上的分区不在「全部分类」里摆出来。
 *
 * 只影响分类页的展示，不碰接口 —— 服务端没有「别返回这个分区」的参数，分区统共就几十个，
 * 拿回来本地筛一遍最省事。勾选项存在本机，重开 App 还在。
 *
 * key 用「分区 id，没有就拿标题顶」：服务端下发的网页分区有的根本没有 `_id`，
 * 只按 id 存会撞成同一条，勾一个藏一片。
 */
object HiddenSections {

    private val kv by lazy { platformKeyValueStore() }

    /** 勾选集合。读它算「隐藏了哪些」；改它走 [toggle]。 */
    var keys: Set<String> by mutableStateOf(load())
        private set

    /** 分区在隐藏列表里的稳定标识。 */
    fun keyOf(category: Category): String = category.id.ifBlank { category.title }

    fun isHidden(key: String): Boolean = key in keys

    /** 勾上 / 取消勾上，顺手落盘。 */
    fun toggle(key: String) {
        val next = if (key in keys) keys - key else keys + key
        keys = next
        kv.put(KEY, next.joinToString("\n"))
    }

    private fun load(): Set<String> =
        kv.get(KEY)?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty()

    private const val KEY = "categories.hiddenSections"
}
