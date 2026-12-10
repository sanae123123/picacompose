package com.picacompose.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

actual val imagePickerSupported: Boolean = true

@Composable
actual fun rememberImagePicker(onPicked: (ByteArray) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { readAvatarBytes(context, uri) }
            if (bytes != null) latest.value(bytes)
        }
    }
    return { launcher.launch("image/*") }
}

/** 官方客户端那一档：JPEG 85。 */
private const val AVATAR_JPEG_QUALITY = 85

/** 头像最长边；官方不缩，我们自己缩到这个尺寸。 */
private const val AVATAR_MAX_EDGE = 512

/**
 * 读相册里那张图，缩到最长边 512 再压成 JPEG 85。
 *
 * 编码参数跟官方客户端对齐（JPEG 85、总量 5 MB 以内、一律转成 JPEG），
 * 只有缩放这一条是我们自己加的：官方不缩放，手机原图 base64 之后能顶到六七 MB，
 * 传上去又慢又容易撞它自己的 5 MB 上限。缩到 512 对头像够用，上限也就永远碰不到了。
 */
private fun readAvatarBytes(
    context: android.content.Context,
    uri: android.net.Uri,
): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val source = BitmapFactory.decodeStream(input) ?: return@runCatching null
        val longest = maxOf(source.width, source.height)
        val bitmap = if (longest <= AVATAR_MAX_EDGE) {
            source
        } else {
            val ratio = AVATAR_MAX_EDGE.toFloat() / longest
            Bitmap.createScaledBitmap(
                source,
                (source.width * ratio).toInt().coerceAtLeast(1),
                (source.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
        }
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, AVATAR_JPEG_QUALITY, out)
            out.toByteArray()
        }
    }
}.getOrNull()
