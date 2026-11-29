package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「全部分类」里分区的先后顺序：长按拖过的那几个记在这里，没记过的落到末尾保持接口原序。
 *
 * 只存 key 的先后，不存分区本身。服务端新上线的分区没记录，自然就排在最后，
 * 不会因为多一个分区就把已有的顺序打乱。
 */
object SectionOrder {

    private val kv by lazy { platformKeyValueStore() }

    /** 记下来的顺序。改它走 [move] / [ensure]。 */
    var keys: List<String> by mutableStateOf(load())
        private set

    /** 按 `keyOf` 算出来的顺序重排；没记录过的排后面，彼此保持原序。 */
    fun <T> apply(items: List<T>, keyOf: (T) -> String): List<T> {
        if (keys.isEmpty()) return items
        val rank = keys.withIndex().associate { (index, key) -> key to index }
        return items.sortedBy { rank[keyOf(it)] ?: Int.MAX_VALUE }
    }

    /**
     * 面板打开时用当前的全部分区补一遍：没拖过的分区也进列表，这样面板里拖到的位置
     * 跟外面看到的位置是同一个序号，挪一下不会跳。
     */
    fun ensure(full: List<String>) {
        if (full.isEmpty()) return
        val known = keys.filter { it in full }
        val extra = full.filter { it !in known }
        val next = known + extra
        if (next != keys) {
            keys = next
            save()
        }
    }

    /** 把 [key] 挪到最前面；不在记录里就插到 [keys] 头上，顺手落盘。 */
    fun prepend(key: String) {
        if (key.isBlank() || keys.firstOrNull() == key) return
        keys = listOf(key) + keys.filterNot { it == key }
        save()
    }

    /** 把第 [from] 项挪到第 [to] 项，顺手落盘。 */
    fun move(from: Int, to: Int) {
        if (from == to || from !in keys.indices || to !in keys.indices) return
        val next = keys.toMutableList()
        next.add(to, next.removeAt(from))
        keys = next
        save()
    }

    private fun save() {
        kv.put(KEY, keys.joinToString("\n"))
    }

    private fun load(): List<String> =
        kv.get(KEY)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private const val KEY = "categories.sectionOrder"
}
