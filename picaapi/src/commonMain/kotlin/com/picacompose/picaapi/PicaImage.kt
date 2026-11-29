package com.picacompose.picaapi

import com.picacompose.picaapi.model.ComicDetail
import com.picacompose.picaapi.model.ComicPage
import com.picacompose.picaapi.model.Thumbnail
import com.picacompose.picaapi.model.UserProfile

/**
 * 拼装图片绝对地址。
 *
 * 接口里的 `thumb` 是 `{ fileServer, path }` 两段，但 `fileServer` 有两种形态：
 * - 裸域名（`https://storage1.picacomic.com`、`https://storage-b.picacomic.com`），
 *   真实文件在 `/static/` 下，官方客户端的 `utils.g.b()` 就是补这一层；
 * - 已经带静态目录（`https://diwodiwo.xyz/static`、`https://file.bidobido.xyz/images`），
 *   再补一次 `/static/` 会变成 `/static/static/xxx.jpg`，必然 404。
 *
 * 所以按 `fileServer` 有没有路径来拼，两种都能出图。
 */
object PicaImage {

    fun url(thumbnail: Thumbnail?, imageServer: String? = null): String? {
        val path = thumbnail?.path?.takeIf { it.isNotBlank() } ?: return null
        val fileServer = thumbnail.fileServer?.takeIf { it.isNotBlank() }
        // lorempixel 时代的占位图是拼好的绝对地址，原样返回。
        if (path.startsWith("http")) return path
        if (fileServer != null && fileServer.equals("http://lorempixel.com", ignoreCase = true)) return path
        // 优先用接口给的 `fileServer`（`storage1.picacomic.com` 这类官方图床），
        // `/init` 下发的 `imageServer` 只当兜底。
        //
        // 这个顺序和以前反过来是有实测依据的：同一张 191 KB 的页图，
        // `storage1.picacomic.com` 三秒三、`s3.picacomic.com` 三秒二就能取完，
        // 而 `/init` 下发的那台第三方反代（`storage.xxx.xyz`）要二十秒 —— 慢一个数量级。
        // 以前反过来是当时那个网络环境下官方域名解析到了坏 IP，现在情况已经不同了。
        //
        // 两个来源的拼法完全一样，`path` 一个字符都不改：`tobs/`、`tobeimg/<token>/` 都是
        // 真实路径的一部分，后者还带签名，裁掉或改一个字符就是 404。
        // 真取不到时 [com.picacompose.data.ImageRetryInterceptor] 还会拿另一套地址再试。
        if (fileServer != null) return join(fileServer, path)
        if (!imageServer.isNullOrBlank()) return join(imageServer, path)
        return null
    }

    /** 把图床根地址和接口给的 `path` 接起来，规则见 [hasDirectory]。 */
    private fun join(baseUrl: String, path: String): String {
        val base = baseUrl.trimEnd('/')
        val rest = path.trimStart('/')
        val url = if (hasDirectory(base)) "$base/$rest" else "$base/static/$rest"
        return skipRedirect(url)
    }

    /**
     * 跳板域名换成它的终点，省掉一次 301。
     *
     * `/init` 下发的 `imageServer` 是 `https://s3.picacomic.com/static`，但这个域名自己不
     * 存图 —— 两条路径都会 301 出去（实测）：
     *
     * - `static/tobs/<file>` → `storage-b.picacomic.com/static/<file>`
     * - `static/tobeimg/<token>/rs:fit:...` → `img.picacomic.com/<token>/rs:fit:...`
     *
     * 这一跳的代价不是「一次往返」那么小：同一台边缘上，直连终点首字节一秒出头，先问
     * `s3` 再跟过去要两秒到五秒（`s3` 那几台边缘时快时慢，实测有 5 秒才回 301 的）。
     * 一屏二十几张图，光这一跳就多等几十秒。
     *
     * 规则是死的，直接拼终点。拼错也不会瞎：拿不到图时 [com.picacompose.data.ImageRetryInterceptor]
     * 的备用地址里还留着原始拼法。
     */
    private fun skipRedirect(url: String): String {
        val scheme = url.substringBefore("://", "")
        if (scheme.isEmpty()) return url
        // `tobeimg` 是转码入口，挂在哪个图床下都一样：301 的终点永远是
        // `img.picacomic.com/<token>/...`。所以这一条不判断主机。
        val transcode = "/static/$TRAIL_TOBEIMG"
        val at = url.indexOf(transcode)
        if (at > 0) return "$scheme://$IMG_HOST/" + url.substring(at + transcode.length)
        // `tobs` 只有跳板 `s3` 会跳，目标是 `storage-b`；别的图床是直出，别动。
        val host = url.substringAfter("://").substringBefore('/')
        if (!host.equals(S3_HOST, ignoreCase = true)) return url
        val after = url.substringAfter("://$host/", "")
        return if (after.startsWith("static/$TRAIL_TOBS")) {
            "$scheme://$STORAGE_HOST/static/" + after.removePrefix("static/$TRAIL_TOBS")
        } else {
            url
        }
    }

    /** 跳板域名：自己不给图，只回 301。 */
    private const val S3_HOST = "s3.picacomic.com"

    /** 转码后的图（阅读器那种带 `rs:fit:` 的）落在这里。 */
    private const val IMG_HOST = "img.picacomic.com"

    /** 原始静态文件落在这里。 */
    private const val STORAGE_HOST = "storage-b.picacomic.com"

    private const val TRAIL_TOBEIMG = "tobeimg/"

    private const val TRAIL_TOBS = "tobs/"

    /** `https://host/xxx` 这种带目录的 fileServer 视为已经指向静态根。 */
    private fun hasDirectory(baseUrl: String): Boolean =
        baseUrl.substringAfter("://", "").contains('/')

    fun pageUrl(page: ComicPage?, imageServer: String? = null): String? = url(page?.media, imageServer)

    fun coverUrl(detail: ComicDetail?, imageServer: String? = null): String? = url(detail?.thumb, imageServer)

    fun avatarUrl(profile: UserProfile?, imageServer: String? = null): String? = url(profile?.avatar, imageServer)
}
