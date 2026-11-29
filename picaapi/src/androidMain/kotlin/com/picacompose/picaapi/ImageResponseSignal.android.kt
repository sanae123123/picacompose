package com.picacompose.picaapi

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 表的上限。一屏图几十条，翻几本也就几百条；再涨说明有地址没被清掉，整个倒掉重来
 * 比按条淘汰简单 —— 这条记录只在「刚刚还在下」的几千毫秒内有意义。
 */
private const val MAX_ENTRIES = 512

private val responseStarted = ConcurrentHashMap<String, Long>()

actual fun markImageResponseStarted(url: String) {
    if (responseStarted.size > MAX_ENTRIES) responseStarted.clear()
    responseStarted[url] = SystemClock.elapsedRealtime()
}

actual fun imageResponseStartedAt(url: String): Long = responseStarted[url] ?: 0L

actual fun forgetImageResponse(url: String) {
    responseStarted.remove(url)
}
