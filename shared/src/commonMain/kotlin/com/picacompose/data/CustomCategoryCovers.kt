package com.picacompose.data

import com.picacompose.picaapi.model.Thumbnail

/**
 * 自定义分类的封面：拿搜到的第一本做脸，存在本机。
 *
 * 一条分类不一定筛得到东西，也可能压根没网 —— 这时什么也不存，卡片那边退回首字。
 * 条件改了签名就对不上，下次进分类页重新搜一张。
 */
object CustomCategoryCovers {
    private const val KEY = "categories.custom.covers"
    private const val LINE_SEP = "\n"

    private val kv by lazy { platformKeyValueStore() }

    /** 内存里那份：名字 → (条件签名, 封面)。 */
    private var cache: MutableMap<String, Cover>? = null

    private data class Cover(val signature: String, val thumb: Thumbnail)

    fun signatureOf(queries: List<CustomQuery>): String = CustomCategories.signatureOf(queries)

    /** 条件对得上、而且真有个路径才给；改过条件就当没缓存。 */
    fun get(name: String, signature: String): Thumbnail? =
        loaded()[name]
            ?.takeIf { it.signature == signature }
            ?.thumb
            ?.takeIf { !it.path.isNullOrBlank() }

    fun put(name: String, signature: String, thumb: Thumbnail) {
        if (thumb.path.isNullOrBlank()) return
        loaded()[name] = Cover(signature, thumb)
        save()
    }

    /** 分类删了，它那张封面也一起丢掉。 */
    fun forget(name: String) {
        if (loaded().remove(name) != null) save()
    }

    private fun loaded(): MutableMap<String, Cover> {
        cache?.let { return it }
        val map = mutableMapOf<String, Cover>()
        kv.get(KEY)?.split(LINE_SEP)?.forEach { line ->
            val parts = line.split(STORE_FIELD_SEP)
            if (parts.size < 5) return@forEach
            val name = storeUnescape(parts[0])
            if (name.isBlank()) return@forEach
            map[name] = Cover(
                signature = parts[1],
                thumb = Thumbnail(
                    fileServer = storeUnescape(parts[2]).ifEmpty { null },
                    path = storeUnescape(parts[3]).ifEmpty { null },
                    originalName = storeUnescape(parts[4]).ifEmpty { null },
                ),
            )
        }
        cache = map
        return map
    }

    private fun save() {
        val map = cache ?: return
        kv.put(
            KEY,
            map.entries.joinToString(LINE_SEP) { (name, cover) ->
                listOf(
                    storeEscape(name),
                    cover.signature,
                    storeEscape(cover.thumb.fileServer.orEmpty()),
                    storeEscape(cover.thumb.path.orEmpty()),
                    storeEscape(cover.thumb.originalName.orEmpty()),
                ).joinToString(STORE_FIELD_SEP)
            },
        )
    }
}
