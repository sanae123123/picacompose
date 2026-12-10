package com.picacompose.data

import com.picacompose.maccmsapi.MacCmsClient

/**
 * 动漫板块的客户端。
 *
 * 跟 [pica] 不一样，这个不用跟着换线路重建。原因有两层：
 *
 * - 它没有签名也没有 token，换线路要带走的那点状态它一样都没有；
 * - 重建客户端的另一半理由是「DNS 在建引擎那一刻就定死了」，而这里也不成立 ——
 *   `macCmsEngine()` 的 `Dns` 是每次解析时现去 `ImageIps.ordered()` 取的，
 *   后台优选把池子刷新之后，下一个连接自动就用上新地址。
 *
 * 所以一个懒加载单例就够，生命期跟进程走。
 */
val mac: MacCmsClient by lazy { MacCmsClient() }
