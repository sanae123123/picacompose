package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「全部分类」里分区的先后顺序：长按拖过的那几个记在这里，没记过的落到末尾保持接口原序。
 *
 * 只存 key 的先后，不存分区本身。服务端新上线的分区没记录，自然就排在最后，
 * 不会因为多一个分区就把已有的顺序打乱。
 *
 * 另外记一份「上次见到的官方清单」当基线（[syncOfficial]）：官方增删分区或者换了顺序，
 * 手上这份顺序就是照旧清单排的，对着新清单继续用只会错位，所以整份作废、回到官方原序。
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

    /**
     * 丢掉自定义排序，回到 [full] 给的顺序。
     *
     * [full] 是「自定义分类在前 + 服务端分区按接口原序」那一列（[apply] 在 [keys] 为空时
     * 返回的就是它），所以这里直接照抄一份落盘，效果跟「从没拖过」一样。
     *
     * 不清成空列表是有意的：面板打开时 [ensure] 反正会把全部分区补进去，空着只多一次
     * 状态跳变，让列表闪一下。
     */
    fun reset(full: List<String>) {
        val next = full.filter { it.isNotBlank() }.distinct()
        if (next.isEmpty() || next == keys) return
        keys = next
        save()
    }

    /**
     * 拿刚拉到的服务端分区核对一遍，清单变了就把拖过的顺序作废。
     *
     * `清单`包含两件事，任一件变了都算：
     *
     * - **多了或少了一个分区** —— 旧顺序是照旧的那批排的，引用的 key 可能已经不在；
     * - **顺序换了** —— 这一条容易漏。`ensure` 会把全部分区补进 [keys]，所以哪怕一次都没拖过，
     *   只要打开过排序面板，[keys] 里就存着一份当时官方顺序的快照；不把顺序算进基线的话，
     *   官方以后调顺序，用户这边永远看到的是那份旧快照。
     *
     * 自定义分类（`custom:` 开头）不参与比对：那是本机数据，用户自己增删，不该牵连排序。
     *
     * @return 是否真的清掉了用户顺序（调用方要提示的话可以用）。
     */
    fun syncOfficial(server: List<String>): Boolean {
        val official = server.asSequence()
            .filter { it.isNotBlank() && !it.startsWith(CustomCategories.ID_PREFIX) }
            .distinct()
            .toList()
        // 一个分区都没拿到（接口给了空列表、或者解析出岔子）不足以说明官方把分区删光了，
        // 拿空清单当基线只会把所有人的排序白清一遍。
        if (official.isEmpty()) return false

        val next = official.joinToString("\n")
        val prev = kv.get(SOURCE_KEY)
        if (prev == next) return false
        kv.put(SOURCE_KEY, next)

        // 老版本升上来的用户没有基线：手上那份顺序就是最后一次看到的官方清单排的，
        // 没有可比对的东西，这一趟只补基线。
        if (prev == null || keys.isEmpty()) return false

        keys = emptyList()
        kv.put(KEY, null)
        return true
    }

    private fun save() {
        kv.put(KEY, keys.joinToString("\n"))
    }

    private fun load(): List<String> =
        kv.get(KEY)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private const val KEY = "categories.sectionOrder"

    /** 上次见到的官方清单（含顺序），用来判断官方是不是动过。 */
    private const val SOURCE_KEY = "categories.sectionOrderSource"
}