package com.picacompose.picaapi

/**
 * 排障日志。Android 上走 `Log.i`，不用 `println`。
 *
 * `ro.debuggable=0` 的机器会把应用的 stdout 直接丢掉 —— `println` 一条都不会进 logcat，
 * 排障时看着「什么都没打」，其实打了。Log.i 是唯一稳的出口。
 */
expect fun picaLog(tag: String, message: String)

/** 当前 Unix 时间戳（秒）。各平台 actual 实现见 androidMain / jvmMain / iosMain。 */
expect fun nowEpochSeconds(): Long

/** 生成 32 位十六进制 nonce。 */
internal fun randomNonce(): String {
    val chars = "0123456789abcdef"
    val sb = StringBuilder(32)
    repeat(32) { sb.append(chars[kotlin.random.Random.nextInt(16)]) }
    return sb.toString()
}
