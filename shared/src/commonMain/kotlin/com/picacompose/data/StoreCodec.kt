package com.picacompose.data

/**
 * 存字符串用的分隔符和转义。
 *
 * SharedPreferences 落地是一份 XML，里面只认 `\t`、`\n`、`\r` 和 0x20 以上的字符。
 * 拿 `\u0001` 这类控制字符当分隔符会把整份 XML 写坏：重开应用时解析失败，
 * Android 直接把文件改名 `.bak` 再从空表开始 —— **所有键一起丢**，连登录态都不剩。
 *
 * 所以分隔符只用可见字符（或合法的 tab），内容里出现的分隔符本身用反斜杠转义。
 */

/** 段分隔：分类行内、账号记录之间。 */
internal const val STORE_RECORD_SEP = ";"

/** 字段分隔：一个条件的各个字段。tab 是 XML 合法字符，输入框里也基本打不出来。 */
internal const val STORE_FIELD_SEP = "\t"

/** 列表内分隔：一条条件里的多个标签 / 分类。 */
internal const val STORE_ITEM_SEP = ","

/** 把内容里会影响格式的字符转义掉，保证落到 XML 里的都是可见字符。 */
internal fun storeEscape(value: String): String {
    if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' || it == ';' || it == ',' }) {
        return value
    }
    return buildString(value.length + 4) {
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                ';' -> append("\\s")
                ',' -> append("\\c")
                else -> append(ch)
            }
        }
    }
}

internal fun storeUnescape(value: String): String {
    if (value.indexOf('\\') < 0) return value
    return buildString(value.length) {
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    's' -> append(';')
                    'c' -> append(',')
                    '\\' -> append('\\')
                    // 认不出来的转义原样留着，总比把字吃掉强。
                    else -> append(value[i + 1])
                }
                i += 2
            } else {
                append(ch)
                i++
            }
        }
    }
}
