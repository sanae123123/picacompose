package com.picacompose.picaapi

import java.util.concurrent.ConcurrentHashMap

private const val MAX_ENTRIES = 512

private val responseStarted = ConcurrentHashMap<String, Long>()

actual fun markImageResponseStarted(url: String) {
    if (responseStarted.size > MAX_ENTRIES) responseStarted.clear()
    responseStarted[url] = System.nanoTime() / 1_000_000
}

actual fun imageResponseStartedAt(url: String): Long = responseStarted[url] ?: 0L

actual fun forgetImageResponse(url: String) {
    responseStarted.remove(url)
}
