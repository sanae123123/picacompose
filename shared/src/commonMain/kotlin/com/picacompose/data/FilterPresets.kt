package com.picacompose.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 一条筛选预设：自己起个名字，里面就是筛选面板那六项条件。
 *
 * 字段直接借用 [CustomQuery]（关键词恒空）—— 筛选和搜索本来就是同一套服务端参数，
 * 没必要再立一套平行的类型。存法也照抄自定义分类：一行一条，字段用 tab 隔开，
 * 转义走 [storeEscape]，不碰控制字符。
 */
data class FilterPreset(
    val name: String,
    val query: CustomQuery,
    /** 出厂自带的。不给删，删了下次装回来又是一份，留着才说得清是同一批东西。 */
    val builtin: Boolean = false,
)

/**
 * 筛选预设：本机存一份，新的顶在最前面。
 *
 * 重名直接覆盖，跟自定义分类一个规矩 —— 同名并存只会让人点错。
 */
object FilterPresets {

    private val kv by lazy { platformKeyValueStore() }

    /**
     * 出厂带的一批预设。
     *
     * 词表照官方客户端「内容屏蔽 → 快速添加预设组」里那一组，共 11 个词。官方那套是
     * 屏蔽关键词，落到我们这儿要拆成三处才对得上：`耽美花園`「偽娘哲學」「扶他樂園」
     * 是分类名，`BL`「Cuntboy」这类是标签，剩下的是简介和标题里会出现的字样。所以
     * 分类、标签、关键词各填一份 —— 任一处命中都会被筛掉，不用管它到底登记在哪。
     */
    private val BUILTIN = listOf(
        // 基线：别的预设都排掉什么，它一条不管。跟其他内置不同的是它能改 ——
        // 有人想让「默认」就带上某几条排除，改这儿最省事，不用每次手动套一遍。
        FilterPreset(
            name = DEFAULT_NAME,
            builtin = true,
            query = CustomQuery(keyword = ""),
        ),
        FilterPreset(
            name = "屏蔽耽美",
            builtin = true,
            query = CustomQuery(
                keyword = "",
                excludedCategories = listOf("耽美花園", "偽娘哲學", "扶他樂園", "耽美"),
                excludedTags = listOf("BL", "Cuntboy", "偽娘", "僞娘", "男同", "腐向", "扶他"),
                excludedKeywords = listOf(
                    "BL", "Cuntboy", "偽娘", "僞娘", "偽娘哲學", "扶他",
                    "扶他樂園", "男同", "耽美", "耽美花園", "腐向",
                ),
            ),
        ),
        FilterPreset(
            name = "屏蔽 AI 作画",
            builtin = true,
            query = CustomQuery(
                keyword = "",
                excludedKeywords = listOf(
                    "(AI)", "AIGC", "AI上色", "AI作品", "AI作画", "AI作畫",
                    "AI创作", "AI塗色", "AI彩色", "AI插画", "AI漫画", "AI生成",
                    "AI画作", "AI繪", "AI绘画", "AI艺术",
                    "ComfyUI", "LoRA", "Midjourney", "NovelAI", "Stable Diffusion",
                ),
            ),
        ),
        FilterPreset(
            name = "屏蔽 NTR",
            builtin = true,
            query = CustomQuery(
                keyword = "",
                excludedTags = listOf(
                    "NTR", "Netorare", "出轨", "寝取", "寝取られ",
                    "牛头人", "绿化", "绿帽", "背叛",
                ),
                excludedKeywords = listOf(
                    "NTR", "Netorare", "出轨", "寝取", "寝取られ",
                    "牛头人", "绿化", "绿帽", "背叛",
                ),
            ),
        ),
        FilterPreset(
            name = "屏蔽重口味",
            builtin = true,
            query = CustomQuery(
                keyword = "",
                excludedCategories = listOf("重口地帶"),
                excludedTags = listOf("SM", "凌辱", "強暴", "輪姦"),
                excludedKeywords = listOf("SM", "凌辱", "强暴", "輪姦", "重口地帶"),
            ),
        ),
    )

    var items: List<FilterPreset> by mutableStateOf(load())
        private set

    /**
     * 「不使用」和列表页关掉时回到的那套条件。
     *
     * 读的时候现取，不缓存 —— 用户在面板里改过默认规则之后，下一次清筛选立刻就是新的。
     */
    val defaultQuery: CustomQuery
        get() = items.firstOrNull { it.name == DEFAULT_NAME }?.query ?: CustomQuery(keyword = "")

    init {
        seedBuiltins()
    }

    /**
     * 把内置那几条补齐。
     *
     * 每次进这里都对一遍，缺了就补 —— 内置的不许删，本来就不会缺，所以这不会「删了又
     * 长回来」；只有两种情况会真的补：数据被清空，或者从没有内置项的旧版本升上来。
     * 排在后面，不打乱用户自己的顺序；手动建过同名的留他的那份，不覆盖。
     */
    private fun seedBuiltins() {
        val missing = BUILTIN.filter { builtin -> items.none { it.name == builtin.name } }
        when {
            missing.isNotEmpty() -> store(items + missing)
            // 老数据里默认规则可能排在后面（早期是追加到末尾的），顺手挪回顶上。
            items.isNotEmpty() && items.first().name != DEFAULT_NAME -> store(items)
        }
    }

    /** 存一条。名字去掉首尾空格后为空就忽略，条件允许是空的（等于「不筛」）。 */
    fun add(name: String, query: CustomQuery) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        store(listOf(FilterPreset(clean, query)) + items.filterNot { it.name == clean })
    }

    /**
     * 改一条已有的条件，名字和位置都不动。
     *
     * 走 [add] 的话会把它顶到最前面 —— 编辑跟新建是两回事，位置不该跟着跳。
     * 内置的同样不给改。
     */
    fun update(name: String, query: CustomQuery) {
        // 默认规则是可以改的，别的内置不行。
        if (isBuiltin(name) && name != DEFAULT_NAME) return
        if (items.none { it.name == name }) return
        store(items.map { if (it.name == name) it.copy(query = query) else it })
    }

    fun remove(name: String) {
        // 界面上本来就没给内置那条留删除按钮，这里再拦一道，免得从别处调进来删掉。
        if (isBuiltin(name)) return
        if (items.none { it.name == name }) return
        store(items.filterNot { it.name == name })
    }

    /**
     * 写回列表：默认规则永远钉在最前。
     *
     * 它是基线，位置固定才找得到；种子、新建、编辑都会改动顺序，全从这儿过一道
     * 就不用每个入口各记得挪一次。
     */
    private fun store(list: List<FilterPreset>) {
        val head = list.filter { it.name == DEFAULT_NAME }
        val rest = list.filterNot { it.name == DEFAULT_NAME }
        items = head + rest
        save()
    }

    private fun save() {
        kv.put(KEY, items.joinToString(LINE_SEP) { encode(it) })
    }

    private fun encode(preset: FilterPreset): String = listOf(
        storeEscape(preset.name),
        storeEscape(preset.query.sort.orEmpty()),
        when (preset.query.finished) {
            null -> ""
            true -> "1"
            false -> "0"
        },
        preset.query.tags.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        preset.query.excludedTags.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        preset.query.categories.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        preset.query.excludedCategories.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        preset.query.keywords.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
        preset.query.excludedKeywords.joinToString(STORE_ITEM_SEP, transform = ::storeEscape),
    ).joinToString(STORE_FIELD_SEP)

    /** 名字撞上出厂那几条就算内置 —— 标记不落盘，省得改一次词表就要迁移一遍老数据。 */
    fun isBuiltin(name: String): Boolean = BUILTIN.any { it.name == name }

    private fun load(): List<FilterPreset> = kv.get(KEY)
        ?.split(LINE_SEP)
        ?.mapNotNull(::decode)
        ?.map { it.copy(builtin = isBuiltin(it.name)) }
        .orEmpty()

    private fun decode(line: String): FilterPreset? {
        if (line.isBlank()) return null
        val f = line.split(STORE_FIELD_SEP)
        // 字段数对不上就是格式变了或者写坏了，跳过这一条，别拿半截数据去筛。
        if (f.size < 7) return null
        val name = storeUnescape(f[0])
        if (name.isEmpty()) return null
        return FilterPreset(
            name = name,
            query = CustomQuery(
                keyword = "",
                sort = storeUnescape(f[1]).ifEmpty { null },
                finished = when (f[2]) {
                    "1" -> true
                    "0" -> false
                    else -> null
                },
                tags = splitItems(f[3]),
                excludedTags = splitItems(f[4]),
                categories = splitItems(f[5]),
                excludedCategories = splitItems(f[6]),
                // 关键词是后加的，老记录只有 7 个字段，缺了当空。
                keywords = splitItems(f.getOrNull(7).orEmpty()),
                excludedKeywords = splitItems(f.getOrNull(8).orEmpty()),
            ),
        )
    }

    private fun splitItems(field: String): List<String> =
        if (field.isEmpty()) {
            emptyList()
        } else {
            field.split(STORE_ITEM_SEP).map(::storeUnescape).filter { it.isNotEmpty() }
        }

    /** 出厂基线那条的名字，界面上要按它认人和放行编辑。 */
    const val DEFAULT_NAME = "默认规则"

    private const val KEY = "comic_filter_presets"
    private const val LINE_SEP = "\n"
}
