package com.picacompose.data

import com.picacompose.picaapi.nowEpochSeconds

/**
 * 记住上次选的线路和下发到的 IP 池。
 *
 * 只用来做「上次用线路 2」这类提示和离线兜底；每次冷启动仍会重测一遍，网络变了随时能换。
 */
class RouteStore(private val kv: KeyValueStore = platformKeyValueStore()) {

    val savedLine: PicaLine?
        get() = kv.get(KEY_LINE)?.toIntOrNull()?.let { channel ->
            PicaLine.entries.firstOrNull { it.channel == channel }
        }

    val savedIps: List<String>
        get() = kv.get(KEY_IPS)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    val savedLatencyMs: Long?
        get() = kv.get(KEY_LATENCY)?.toLongOrNull()

    /** 上次 `/init` 下发的图片服务器，图片加载失败时拿它当兜底地址。 */
    val savedImageServer: String?
        get() = kv.get(KEY_IMAGE_SERVER)?.takeIf { it.isNotBlank() }

    /** 上次后台优选出来的图片 IP，冷启动时先用它，等新一轮测完再换。 */
    val savedImageIps: List<String>
        get() = kv.get(KEY_IMAGE_IPS)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    /** 上次优选是什么时候测完的（epoch 秒），冷启动后「上次完成」那行靠它显示。 */
    val savedImageIpsAt: Long?
        get() = kv.get(KEY_IMAGE_IPS_AT)?.toLongOrNull()

    /** 上次拿去测速的那张图：冷启动先拿它开测，不用等首屏把图拼出来。 */
    val savedProbeUrl: String?
        get() = kv.get(KEY_PROBE_URL)?.takeIf { it.isNotBlank() }

    /** 已经证实超时/连不上的接口地址：重建客户端时剔掉，不再拿它们试。 */
    val savedBadIps: List<String>
        get() = kv.get(KEY_BAD_IPS)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    /** 坏地址只留最近几条：IP 池本来就会变，留太多了只会越攒越胖。 */
    fun saveBadIps(ips: Collection<String>) {
        kv.put(
            KEY_BAD_IPS,
            ips.toList().takeLast(BAD_IPS_LIMIT).takeIf { it.isNotEmpty() }?.joinToString(","),
        )
    }

    fun saveImageIps(ips: List<String>, atEpochSeconds: Long = nowEpochSeconds()) {
        kv.put(KEY_IMAGE_IPS, ips.takeIf { it.isNotEmpty() }?.joinToString(","))
        kv.put(KEY_IMAGE_IPS_AT, atEpochSeconds.toString())
    }

    fun saveImageServer(value: String?) {
        kv.put(KEY_IMAGE_SERVER, value?.takeIf { it.isNotBlank() })
    }

    fun saveProbeUrl(value: String?) {
        kv.put(KEY_PROBE_URL, value?.takeIf { it.startsWith("http") })
    }

    fun save(line: PicaLine?, ips: List<String>, latencyMs: Long?) {
        kv.put(KEY_LINE, line?.channel?.toString())
        kv.put(KEY_IPS, ips.takeIf { it.isNotEmpty() }?.joinToString(","))
        kv.put(KEY_LATENCY, latencyMs?.toString())
    }

    private companion object {
        const val KEY_LINE = "route.line"
        const val KEY_IPS = "route.dnsIps"
        const val KEY_LATENCY = "route.latencyMs"
        const val KEY_IMAGE_SERVER = "route.imageServer"
        const val KEY_PROBE_URL = "route.probeUrl"
        const val KEY_IMAGE_IPS = "route.imageIps"
        const val KEY_IMAGE_IPS_AT = "route.imageIpsAt"
        const val KEY_BAD_IPS = "route.badIps"

        /** 坏地址最多记这么多条。 */
        const val BAD_IPS_LIMIT = 32
    }
}
