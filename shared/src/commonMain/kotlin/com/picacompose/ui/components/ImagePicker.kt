package com.picacompose.ui.components

import androidx.compose.runtime.Composable
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 从系统相册挑一张图。
 *
 * 挑好、缩到头像够用的尺寸再回调 JPEG 字节；用户取消就不回调。
 * 不支持相册的平台 [imagePickerSupported] 是 false，界面那边据此决定要不要露出入口，
 * 免得点了没反应。
 */
@Composable
expect fun rememberImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit

/** 当前平台有没有实现相册选择。 */
expect val imagePickerSupported: Boolean

/** `PUT users/avatar` 的硬上限，压缩之后的 JPEG 字节数。 */
const val AVATAR_MAX_BYTES = 5 * 1024 * 1024

/**
 * 把挑好的 JPEG 字节拼成接口要的那个字符串。
 *
 * `avatar` 收的不是 URL，也不是裸 base64，是 **Data URL**：
 *
 * ```
 * data:image/jpeg;base64,/9j/4AAQSkZJRg...
 * ```
 *
 * 官方客户端在编码那一步就是拼成这个形状再塞进 JSON 的（`"data:image/jpeg;base64," +
 * Base64.encodeToString(bytes, NO_WRAP)`），前缀写死 jpeg，因为无论原图什么格式都会先转 JPEG。
 */
@OptIn(ExperimentalEncodingApi::class)
fun avatarDataUrl(bytes: ByteArray): String {
    require(bytes.size <= AVATAR_MAX_BYTES) { "头像压缩后仍然超过 5 MB" }
    return "data:image/jpeg;base64," + Base64.Default.encode(bytes)
}
