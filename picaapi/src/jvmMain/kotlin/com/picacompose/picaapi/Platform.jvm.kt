package com.picacompose.picaapi

actual fun nowEpochSeconds(): Long = System.currentTimeMillis() / 1000L

actual fun picaLog(tag: String, message: String) {
    println("$tag: $message")
}
