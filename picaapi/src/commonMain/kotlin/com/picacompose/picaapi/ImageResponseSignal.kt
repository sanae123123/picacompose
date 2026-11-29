package com.picacompose.picaapi

/**
 * 「这条地址已经回过响应头」的记录。
 *
 * 用来把两种「慢」分开：
 *
 * - 连不上、或者连上了但图床一个字都不回 —— 这时候干等没意义，该立刻换路；
 * - 已经握手、也收到响应头了，只是图还没传完 —— 这时候掐断重开，等于把已经下了一半的
 *   进度扔掉、再从头排一次队，越急越慢。
 *
 * 记录的是单调时钟的毫秒数，跨平台各自实现。没标记过的地址返回 0。
 *
 * 标记点放在网络栈收到响应头的那一刻（OkHttp 的 `responseHeadersEnd`）：那是「这条路
 * 确实通了」最早能确定的时刻，比图下载完早得多，也还没有任何一张图的大小可参照。
 */
expect fun markImageResponseStarted(url: String)

/** 这条地址收到响应头的时刻；没收到过返回 0。 */
expect fun imageResponseStartedAt(url: String): Long

/** 图已经取到（或者确认取不到）之后清掉，免得表一直长。 */
expect fun forgetImageResponse(url: String)
