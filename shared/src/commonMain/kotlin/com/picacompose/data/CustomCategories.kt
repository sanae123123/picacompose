package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.picacompose.picaapi.model.ComicSummary

/**
 * 一条搜索条件：一个关键词，外加它自己那套筛选。
 *
 * 一个自定义分类能挂好几条，点开时每条各搜一遍再合到一起。筛选字段跟搜索页
 * 那套面板一一对应，只是不依赖 UI 层的类型，存的全是服务端参数。
 */
data class CustomQuery(
    val keyword: String,
    /** 排序：服务端的 `s` 参数，null 就是默认顺序。 */
    val sort: String? = null,
    /** 完结：null 不筛，true 只要已完结，false 只要连载中。 */
    val finished: Boolean? = null,
    val tags: List<String> = emptyList(),
    val excludedTags: List<String> = emptyList(),
    /** 只要这些分类（服务端 `categories` 参数，本地再核一遍）。 */
    val categories: List<String> = emptyList(),
    /** 不要这些分类。 */
    val excludedCategories: List<String> = emptyList(),
    /** 关键词白名单：标题、作者或简介里得带这些词（不分大小写）。 */
    val keywords: List<String> = emptyList(),
    /** 关键词黑名单：标题、作者或简介里带这些词的本子不要。 */
    val excludedKeywords: List<String> = emptyList(),
) {
    /** 有没有设过筛选：列表上要标一下，不然看不出这条带条件。 */
    val hasFilter: Boolean
        get() = sort != null || finished != null ||
            tags.isNotEmpty() || excludedTags.isNotEmpty() ||
            categories.isNotEmpty() || excludedCategories.isNotEmpty() ||
            keywords.isNotEmpty() || excludedKeywords.isNotEmpty()
}

/**
 * 一个自定义分类：名字自己起，里面存一批搜索条件。
 *
 * 条件是几条就搜几遍；一条也没有就拿名字当词去搜。
 */
data class CustomCategory(
    val name: String,
    val queries: List<CustomQuery>,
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
    fun add(name: String, queries: List<CustomQuery>) {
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

    /** 条件签名：封面缓存靠它判断条件改没改过。 */
    fun signatureOf(queries: List<CustomQuery>): String =
        queries.joinToString(STORE_FIELD_SEP) { encodeQuery(it) }.hashCode().toString()

    const val ID_PREFIX = "custom:"

    fun remove(name: String) {
        if (items.none { it.name == name }) return
        items = items.filterNot { it.name == name }
        CustomCategoryCovers.forget(name)
        save()
    }

    /**
     * 改名、改条件：改完顶到最前；新名字要是跟别的撞了，就把撞上的那条顶掉。
     *
     * 旧名字在排序记录里的 key 会留一条用不上的记录 —— 不影响显示，先不扫。
     */
    fun rename(oldName: String, newName: String, queries: List<CustomQuery>) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val target = items.firstOrNull { it.name == oldName } ?: return
        if (clean == oldName && cleanQueries(queries) == target.queries) return
        items = listOf(target.copy(name = clean, queries = cleanQueries(queries))) +
            items.filterNot { it.name == oldName || it.name == clean }
        SectionOrder.prepend(keyOf(clean))
        // 旧名字那张封面留着也没用了，顺手清掉。
        if (clean != oldName) CustomCategoryCovers.forget(oldName)
        save()
    }

    /**
     * 去掉首尾空格、整条重复的；空词只在整组都空时留一条，表示「全部本子」。
     *
     * 混在真词里的空条件没意义，直接扔 —— 一条空的加一条有词的，搜的还是那个词。
     */
    private fun cleanQueries(queries: List<CustomQuery>): List<CustomQuery> {
        val cleaned = queries
            .map {
                it.copy(
                    keyword = it.keyword.trim(),
                    tags = it.tags.distinct(),
                    excludedTags = it.excludedTags.distinct(),
                    categories = it.categories.distinct(),
                    excludedCategories = it.excludedCategories.distinct(),
                )
            }
            .distinct()
        val named = cleaned.filter { it.keyword.isNotEmpty() }
        return if (named.isNotEmpty()) named else cleaned.take(1)
    }

    private fun save() {
        kv.put(KEY, items.joinToString(LINE_SEP) { encode(it) })
    }

    /**
     * 一行一个分类，行首带 `v2;` 前缀：
     * `v2;名字;条件1;条件2`，一条条件内部字段用 tab 分隔，字段里的列表用逗号分隔。
     *
     * 分隔符只用可见字符（或合法的 tab）—— 之前拿 \u0001 这类控制字符当分隔符，
     * 写进 SharedPreferences 的 XML 会把整份文件搞坏，见 [storeEscape]。
     */
    private fun encode(category: CustomCategory): String =
        V2_PREFIX + (
            listOf(storeEscape(category.name)) + category.queries.map(::encodeQuery)
            ).joinToString(STORE_RECORD_SEP)

    private fun encodeQuery(query: CustomQuery): String = listOf(
        storeEscape(query.keyword),
        storeEscape(query.sort.orEmpty()),
        when (query.finished) {
            null -> ""
            true -> "1"
            false -> "0"
        },
        query.tags.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        query.excludedTags.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        query.categories.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        query.excludedCategories.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        query.keywords.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        query.excludedKeywords.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
    ).joinToString(STORE_FIELD_SEP)

    private fun load(): List<CustomCategory> =
        kv.get(KEY)?.split(LINE_SEP)?.mapNotNull { line ->
            if (line.isBlank()) null else decode(line)
        }.orEmpty()

    private fun decode(line: String): CustomCategory? {
        // 老格式是「名字 \t 一个词」，没有前缀。读成一条不带筛选的条件，
        // 下次保存就自动换成新格式了。
        if (!line.startsWith(V2_PREFIX)) {
            val parts = line.split('\t')
            val name = parts.firstOrNull().orEmpty()
            if (name.isBlank()) return null
            return CustomCategory(name, parts.drop(1).filter { it.isNotBlank() }.map { CustomQuery(it) })
        }
        val parts = line.removePrefix(V2_PREFIX).split(STORE_RECORD_SEP)
        val name = storeUnescape(parts.firstOrNull().orEmpty())
        if (name.isBlank()) return null
        return CustomCategory(name, parts.drop(1).filter { it.isNotEmpty() }.map(::decodeQuery))
    }

    private fun decodeQuery(raw: String): CustomQuery {
        val parts = raw.split(STORE_FIELD_SEP)
        fun at(index: Int) = storeUnescape(parts.getOrNull(index).orEmpty())
        fun listAt(index: Int): List<String> =
            parts.getOrNull(index).orEmpty()
                .split(STORE_ITEM_SEP)
                .filter { it.isNotEmpty() }
                .map(::storeUnescape)
        return CustomQuery(
            keyword = at(0),
            sort = at(1).ifBlank { null },
            finished = when (at(2)) {
                "1" -> true
                "0" -> false
                else -> null
            },
            tags = listAt(3),
            excludedTags = listAt(4),
            // 老数据没有这两项，缺了就当空。
            categories = listAt(5),
            excludedCategories = listAt(6),
            // 关键词是后来加的，老数据没这两项，缺了当空。
            keywords = listAt(7),
            excludedKeywords = listAt(8),
        )
    }

    /** 名字里带分隔符会把存储格式弄乱，存之前挡掉。 */
    fun isNameUsable(name: String): Boolean = name.isNotBlank() && name.none { it in FORBIDDEN }

    private val FORBIDDEN = setOf('\t', '\n')

    private const val KEY = "categories.custom"
    private const val LINE_SEP = "\n"

    /** 新格式的行前缀。老格式是「名字 \t 词」，没有这个标记。 */
    private const val V2_PREFIX = "v2;"
}

/**
 * 一条条件的完结 / 标签 / 分类在本地怎么核。
 *
 * 服务端那套筛选不保证筛干净（搜索接口根本不吃完结和标签），所以每条条件都自己再过一遍。
 * 标签名和分类名一律忽略大小写比。
 */
fun CustomQuery.matches(comic: ComicSummary): Boolean {
    if (finished != null && comic.finished != finished) return false
    if (tags.any { tag -> comic.tags.none { it.equals(tag, ignoreCase = true) } }) return false
    if (excludedTags.any { tag -> comic.tags.any { it.equals(tag, ignoreCase = true) } }) return false
    if (categories.any { c -> comic.categories.none { it.equals(c, ignoreCase = true) } }) return false
    if (excludedCategories.any { c -> comic.categories.any { it.equals(c, ignoreCase = true) } }) return false
    if (keywords.any { word -> !comic.hitsKeyword(word) }) return false
    if (excludedKeywords.any { word -> comic.hitsKeyword(word) }) return false
    return true
}

/** 标题、作者或简介里带这个词（不分大小写）。三处都没命中才算没带。 */
fun ComicSummary.hitsKeyword(word: String): Boolean {
    val w = word.trim()
    if (w.isEmpty()) return false
    if (title.contains(w, ignoreCase = true)) return true
    if (author?.contains(w, ignoreCase = true) == true) return true
    return description?.contains(w, ignoreCase = true) == true
}
