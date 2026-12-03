package com.picacompose.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import com.picacompose.data.APP_VERSION
import com.picacompose.data.ContentFilter
import com.picacompose.data.DownloadPreferences
import com.picacompose.data.LinePreferences
import com.picacompose.data.ReaderPreferences
import com.picacompose.data.RouteStore
import com.picacompose.data.SavedAccount
import com.picacompose.data.SessionStore
import com.picacompose.data.formatBytes
import com.picacompose.data.imageCacheBytes
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import com.picacompose.ui.components.PicaOutlinedButton
import com.picacompose.ui.components.PicaSwitch
import com.picacompose.ui.theme.SkinState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设置：一页分类入口，每类点进去是独立整页。
 *
 * 以前这里是长长的一列卡片，网络那张塞了十几项（线路、DoH、图片优选、画质、缓存并发、
 * 清除缓存，再加上三个实时状态），翻起来找不到东西。现在按类型拆开：
 * 外观 / 内容过滤 / 账号 / 网络 / 图片与缓存 / 阅读 / 关于。
 *
 * 主页每行右边都写着当前值，不进去也知道现在是什么状态 —— 拆页的代价是多点一下，
 * 这一列摘要就是补偿。
 *
 * 子页不是弹层，而是外面那套 `AnimatedContent` 的另一个 state：点哪一行，就从那一行
 * 长成整屏，返回时缩回原处（[pageModifier] 是那一对的变形源，key 跟整页那边配过）。
 * 因为是整页切换，[SettingsContent] 回到组合时会重新初始化，摘要自然是新的。
 */
@Composable
fun SettingsContent(
    onSignOut: () -> Unit,
    onSwitchAccount: suspend (SavedAccount) -> Boolean = { false },
    /** 打开内置的使用帮助（本地页面，不联网）。 */
    onOpenHelp: () -> Unit = {},
    /** 点开某一类：交给外面把整页切过去。 */
    onOpenPage: (SettingsPageId) -> Unit = {},
    /**
     * 每一行的变形源，key 必须和整页那边用的一致。
     *
     * 是 `@Composable` 的：`sharedBounds` 本身只能在组合里求值，所以这里给的是
     * 「到用的时候再算」，不能在外面一次性算好传进来。
     */
    pageModifier: @Composable (SettingsPageId) -> Modifier = { Modifier },
) {
    // 缓存大小要异步算：主页这一行也要显示，不然「图片与缓存」只能写个档位。
    val platformContext = LocalPlatformContext.current
    var cacheBytes by remember { mutableStateOf(-1L) }
    LaunchedEffect(platformContext) { cacheBytes = imageCacheBytes(platformContext) }

    // 皮肤是全局 state，直接读就会跟着变。
    val skinLabel = SkinState.current.label
    val contentSummary = remember {
        val on = buildList {
            if (ContentFilter.enabled) add("只看无 H")
            if (ContentFilter.hideAi) add("不看 AI")
        }
        if (on.isEmpty()) "关" else on.joinToString(" · ")
    }
    val accountSummary = remember {
        val session = SessionStore()
        val saved = session.savedAccount
        when {
            saved == null -> "还没登录"
            session.remember -> saved
            else -> "$saved（不记住）"
        }
    }
    val networkSummary = remember {
        val line = RouteStore().savedLine
        val auto = if (LinePreferences().autoProbe) "自动" else "手动"
        line?.let { "${it.title} · $auto" } ?: "还没选线路"
    }
    val imageSummary = remember {
        val quality = imageQualityLabel(LinePreferences().imageQuality)
        val pages = DownloadPreferences().concurrency
        "$quality · 缓存 $pages 页/本"
    }
    val readerSummary = remember {
        if (ReaderPreferences().volumeKeysTurnPage) "音量键翻页 开" else "音量键翻页 关"
    }

    PageScaffold(
        header = { PageHeader(title = "设置") },
    ) {
        item {
            PicaCard {
                PickerRow(
                    icon = PicaIcon.Star,
                    title = "外观",
                    value = skinLabel,
                    onClick = { onOpenPage(SettingsPageId.Appearance) },
                    modifier = pageModifier(SettingsPageId.Appearance),
                )
                PickerRow(
                    icon = PicaIcon.Filter,
                    title = "内容过滤",
                    value = contentSummary,
                    onClick = { onOpenPage(SettingsPageId.ContentFilter) },
                    modifier = pageModifier(SettingsPageId.ContentFilter),
                )
                PickerRow(
                    icon = PicaIcon.Person,
                    title = "账号",
                    value = accountSummary,
                    onClick = { onOpenPage(SettingsPageId.Account) },
                    modifier = pageModifier(SettingsPageId.Account),
                )
                PickerRow(
                    icon = PicaIcon.Speed,
                    title = "网络",
                    value = networkSummary,
                    onClick = { onOpenPage(SettingsPageId.Network) },
                    modifier = pageModifier(SettingsPageId.Network),
                )
                PickerRow(
                    icon = PicaIcon.Download,
                    title = "图片与缓存",
                    value = if (cacheBytes < 0) {
                        imageSummary
                    } else {
                        "$imageSummary · ${formatBytes(cacheBytes)}"
                    },
                    onClick = { onOpenPage(SettingsPageId.Image) },
                    modifier = pageModifier(SettingsPageId.Image),
                )
                PickerRow(
                    icon = PicaIcon.Gamepad,
                    title = "阅读",
                    value = readerSummary,
                    onClick = { onOpenPage(SettingsPageId.Reader) },
                    modifier = pageModifier(SettingsPageId.Reader),
                )
                PickerRow(
                    icon = PicaIcon.Help,
                    title = "关于",
                    value = APP_VERSION,
                    onClick = { onOpenPage(SettingsPageId.About) },
                    modifier = pageModifier(SettingsPageId.About),
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            PicaOutlinedButton(
                onClick = onSignOut,
                modifier = Modifier.height(52.dp).fillMaxWidth(),
            ) {
                PicaGlyph(PicaIcon.Logout, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("退出登录", style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/** 主页那七个入口对应的子页。 */
enum class SettingsPageId {
    Appearance, ContentFilter, Account, Network, Image, Reader, About,
}

/** 设置页里可点开选项的一行：图标 + 标题 + 右侧当前值 + 箭头。 */
@Composable
internal fun PickerRow(
    icon: PicaIcon,
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PicaGlyph(icon, Modifier.size(18.dp), colors.onSurfaceSecondary)
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MiuixTheme.textStyles.body1,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceSecondary,
        )
        Spacer(Modifier.width(6.dp))
        PicaGlyph(PicaIcon.ArrowRight, Modifier.size(16.dp), colors.onSurfaceSecondary)
    }
}

/** 设置页的一行开关：左边图标 + 标题 + 说明，右边 Material 3 的 Switch。 */
@Composable
internal fun SwitchRow(
    icon: PicaIcon,
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    /** 子开关往右缩一点，视觉上挂在上面那个开关下面。 */
    indent: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    val alpha = if (enabled) 1f else 0.45f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 22.dp else 0.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PicaGlyph(
            icon = icon,
            modifier = Modifier.size(18.dp),
            tint = colors.onSurfaceSecondary.copy(alpha = alpha),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = colors.onSurface.copy(alpha = alpha),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = summary,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceSecondary.copy(alpha = alpha),
            )
        }
        Spacer(Modifier.width(10.dp))
        PicaSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

/** 设置页里带地址的一行：标题 + 完整地址，整行点开浏览器。 */
@Composable
internal fun LinkRow(
    icon: PicaIcon,
    title: String,
    url: String,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PicaGlyph(icon, Modifier.size(18.dp), colors.onSurfaceSecondary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = url,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        PicaGlyph(PicaIcon.ArrowRight, Modifier.size(16.dp), colors.onSurfaceSecondary)
    }
}
