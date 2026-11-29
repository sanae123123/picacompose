package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 一个自定义分类：名字自己起，里面存一批搜索条件。
 *
 * 点开的时候每个词各搜一遍，结果合到一个列表里。条件是几条就搜几遍，
 * 一条也没有就拿名字当词去搜。
 */
data class CustomCategory(
    val name: String,
    val queries: List<String>,
)

/**
 * 自定义分类：本机存一份，按添加顺序排着。
 *
 * 重名直接覆盖（同一个名字不堆两条），名字和关键词都去掉首尾空格。
 */
object CustomCategories {

    private val kv by lazy { platformKeyValueStore() }

    var items: List<CustomCategory> by mutableStateOf(load())
        private set

    /** 加一条；重名就替换掉原来那条。名字为空直接忽略，条件允许一条都没有。 */
    fun add(name: String, queries: List<String>) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        // 新加的顶到最前面：列表和排序记录都按这个来。
        items = listOf(CustomCategory(cleanName, cleanQueries(queries))) +
            items.filterNot { it.name == cleanName }
        SectionOrder.prepend(keyOf(cleanName))
        save()
    }

    /**
     * 自定义分类在隐藏/排序里用的 key，跟界面上那张卡的 id 是同一个。
     *
     * 前缀跟服务端的 `_id` 不撞，所以两边可以共用同一套记录。
     */
    fun keyOf(name: String): String = ID_PREFIX + name

    const val ID_PREFIX = "custom:"

    fun remove(name: String) {
        if (items.none { it.name == name }) return
        items = items.filterNot { it.name == name }
        save()
    }

    /**
     * 改名、改条件：改完顶到最前；新名字要是跟别的撞了，就把撞上的那条顶掉。
     *
     * 旧名字在排序记录里的 key 会留一条用不上的记录 —— 不影响显示，先不扫。
     */
    fun rename(oldName: String, newName: String, queries: List<String>) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val target = items.firstOrNull { it.name == oldName } ?: return
        if (clean == oldName && cleanQueries(queries) == target.queries) return
        items = listOf(target.copy(name = clean, queries = cleanQueries(queries))) +
            items.filterNot { it.name == oldName || it.name == clean }
        SectionOrder.prepend(keyOf(clean))
        save()
    }

    /** 去掉空的、重复的条件，顺带把首尾空格剪了。 */
    private fun cleanQueries(queries: List<String>): List<String> =
        queries.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun save() {
        // 一行一条：名字在最前，后面跟着它的条件，用一个制表符隔开。
        kv.put(KEY, items.joinToString("\n") { (listOf(it.name) + it.queries).joinToString("\t") })
    }

    private fun load(): List<CustomCategory> =
        kv.get(KEY)?.split('\n')?.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.isEmpty() || parts[0].isBlank()) null
            else CustomCategory(parts[0], parts.drop(1).filter { it.isNotBlank() })
        }.orEmpty()

    /** 名字里带制表符或换行会把存储格式弄乱，存之前挡掉。 */
    fun isNameUsable(name: String): Boolean =
        name.isNotBlank() && !name.contains('\t') && !name.contains('\n')

    private const val KEY = "categories.custom"
}
