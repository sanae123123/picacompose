package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 一个自定义分类：名字自己起，内容是搜索词。
 *
 * 先按「名称 + 搜索关键词」存：点开就是搜这个词的结果。别的来源（标签组合、
 * 固定链接）等真要做的时候再加字段，别提前把结构定死。
 */
data class CustomCategory(
    val name: String,
    val query: String,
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

    /** 加一条；重名就替换掉原来那条。名字为空直接忽略，关键词允许为空。 */
    fun add(name: String, query: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val cleanQuery = query.trim()
        // 新加的顶到最前面：列表和排序记录都按这个来。
        items = listOf(CustomCategory(cleanName, cleanQuery)) + items.filterNot { it.name == cleanName }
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
     * 改名：改完顶到最前；新名字要是跟别的撞了，就把撞上的那条顶掉。
     *
     * 旧名字在排序记录里的 key 会留一条用不上的记录 —— 不影响显示，先不扫。
     */
    fun rename(oldName: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean == oldName) return
        val target = items.firstOrNull { it.name == oldName } ?: return
        items = listOf(target.copy(name = clean)) +
            items.filterNot { it.name == oldName || it.name == clean }
        SectionOrder.prepend(keyOf(clean))
        save()
    }

    private fun save() {
        kv.put(KEY, items.joinToString("\n") { "${it.name}\t${it.query}" })
    }

    private fun load(): List<CustomCategory> =
        kv.get(KEY)?.split('\n')?.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2 || parts[0].isBlank()) null else CustomCategory(parts[0], parts[1])
        }.orEmpty()

    /** 名字里带制表符或换行会把存储格式弄乱，存之前挡掉。 */
    fun isNameUsable(name: String): Boolean =
        name.isNotBlank() && !name.contains('\t') && !name.contains('\n')

    private const val KEY = "categories.custom"
}
