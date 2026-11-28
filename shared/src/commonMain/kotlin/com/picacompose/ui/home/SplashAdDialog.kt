package com.picacompose.ui.home

import com.picacompose.ui.components.PicaCircularProgress
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.picacompose.data.pica
import com.picacompose.picaapi.model.Banner
import com.picacompose.ui.components.PicaImage
import com.picacompose.ui.components.rememberDialogPop
import com.picacompose.ui.components.url

private const val AD_LINK_TITLE = "广告"

/**
 * 哔咔的开屏广告：拉 `GET banners` 里 `type=ads` 的那条，整屏铺开。
 *
 * 官方是启动时弹、看完自动关；这边不倒数也不强留，右上角「关闭」/返回键随时走，
 * 点图才去广告链接。
 */
@Composable
fun SplashAdDialog(
    onDismiss: () -> Unit,
    onOpenLink: (url: String, title: String) -> Unit,
) {
    var ad by remember { mutableStateOf<Banner?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        catchingLoad { pica.meta.banners() }
            .onSuccess { list ->
                // 先挑广告那几条；接口哪天混了别的类型，也有得显示。
                ad = list.firstOrNull { it.type == "ads" } ?: list.firstOrNull()
            }
        loading = false
    }

    val pop = rememberDialogPop(onDismiss = onDismiss)
    Dialog(
        onDismissRequest = pop::dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
        ),
    ) {
        pop.BackGesture()
        Box(Modifier.fillMaxSize().then(pop.modifier).background(Color.Black)) {
            val current = ad
            when {
                loading -> PicaCircularProgress(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )

                current == null -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "广告没拉到",
                        style = MiuixTheme.textStyles.title4,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "关闭",
                        style = MiuixTheme.textStyles.button,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 22.dp, vertical = 9.dp),
                    )
                }

                else -> {
                    val link = current.link
                    PicaImage(
                        url = current.thumb.url(),
                        contentDescription = current.title.ifBlank { AD_LINK_TITLE },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(enabled = !link.isNullOrBlank()) {
                                link?.let { onOpenLink(it, AD_LINK_TITLE) }
                            },
                    )
                    Text(
                        text = "广告",
                        style = MiuixTheme.textStyles.footnote2,
                        color = Color.Black,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.White.copy(alpha = 0.82f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }

            Text(
                text = "关闭",
                style = MiuixTheme.textStyles.footnote1,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}
