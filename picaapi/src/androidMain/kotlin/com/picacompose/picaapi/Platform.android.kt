package com.picacompose.picaapi

actual fun nowEpochSeconds(): Long = System.currentTimeMillis() / 1000L

actual fun picaLog(tag: String, message: String) {
    android.util.Log.i(tag, message)
}
