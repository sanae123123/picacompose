package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 搜索历史：搜过的关键词按时间倒序记着，点一下就能重搜。
 *
 * 只留最近 [MAX_WORDS] 条；同一个词再搜一次就提到最前面，不会堆出两条一样的。
 * 只影响本机，不上报服务端。
 */
object SearchHistory {

    private val kv by lazy { platformKeyValueStore() }

    /** 历史词，越新越靠前。改它走 [add] / [remove] / [clear]。 */
    var words: List<String> by mutableStateOf(load())
        private set

    fun add(word: String) {
        val next = word.trim()
        if (next.isEmpty()) return
        words = (listOf(next) + words.filter { it != next }).take(MAX_WORDS)
        save()
    }

    fun remove(word: String) {
        if (word !in words) return
        words = words - word
        save()
    }

    fun clear() {
        if (words.isEmpty()) return
        words = emptyList()
        save()
    }

    private fun save() {
        kv.put(KEY, words.joinToString("\n"))
    }

    private fun load(): List<String> =
        kv.get(KEY)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private const val MAX_WORDS = 12
    private const val KEY = "search.history"
}
