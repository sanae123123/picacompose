package com.picacompose.ui.home

import com.picacompose.ui.components.PicaSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.picacompose.ui.theme.SkinTokens
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import com.picacompose.ui.components.PicaTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.picacompose.data.pica
import com.picacompose.picaapi.model.Announcement
import com.picacompose.ui.components.PicaImage
import com.picacompose.ui.components.PicaImageViewer
import com.picacompose.ui.components.rememberDialogPop
import com.picacompose.ui.components.url
import kotlinx.coroutines.launch

/** 正文里的链接，抓出来单独标成可点的。 */
private val urlPattern = Regex("""https?://[^\s"'<>，。、）】]+""")

/**
 * 公告弹窗：首图 + 标题 + 正文一起滚，底下「公告列表 / 确定」。
 *
 * 只有用户自己点「公告」才打开，不会自己冒出来。
 */
@Composable
fun AnnouncementsDialog(onDismiss: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)
    var announcements by remember { mutableStateOf<List<Announcement>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var index by remember { mutableStateOf(0) }
    // 打开公告列表面板。
    var showList by remember { mutableStateOf(false) }
    // 点公告首图放大看。
    var viewing by remember { mutableStateOf<String?>(null) }
    // 翻页用：已拉到的页码、服务端报的总页数、是否正在接下一页、上一页失败的提示。
    var loadedPage by remember { mutableStateOf(0) }
    var totalPages by remember { mutableStateOf(0) }
    var loadingMore by remember { mutableStateOf(false) }
    var moreError by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    // 换一条公告就回到最顶上。
    LaunchedEffect(index) { scrollState.scrollTo(0) }

    LaunchedEffect(Unit) {
        catchingLoad { pica.meta.announcements(page = 1) }
            .onSuccess {
                announcements = it.docs
                loadedPage = it.page
                totalPages = it.pages
            }
            .onFailure { error = it.message ?: "公告没拉到" }
    }

    // 接下一页：只有 page < pages 才还有。服务端分页偶尔把同一条再给一次，按 _id 去重。
    val loadMore: () -> Unit = {
        if (!loadingMore && loadedPage < totalPages) {
            loadingMore = true
            moreError = null
            scope.launch {
                catchingLoad { pica.meta.announcements(page = loadedPage + 1) }
                    .onSuccess { next ->
                        announcements = (announcements.orEmpty() + next.docs).distinctBy { it.id }
                        loadedPage = next.page
                        totalPages = next.pages
                    }
                    .onFailure { moreError = it.message ?: "这一页没拉到" }
                loadingMore = false
            }
        }
    }

    Dialog(onDismissRequest = pop::dismiss) {
        pop.BackGesture()
        PicaSurface(
            shape = RoundedCornerShape(SkinTokens.cardRadius),
            color = colors.surface,
            modifier = pop.modifier,
        ) {
            val list = announcements
            when {
                error != null -> Column(Modifier.padding(24.dp)) {
                    Text(
                        text = error.orEmpty(),
                        style = MiuixTheme.textStyles.body1,
                        color = colors.error,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "稍后再试试。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                }

                list == null -> Column(Modifier.padding(24.dp)) {
                    LoadingBlock("正在拉公告…")
                }

                list.isEmpty() -> Column(Modifier.padding(24.dp)) {
                    Text(
                        text = "暂时没有公告。",
                        style = MiuixTheme.textStyles.body1,
                        color = colors.onSurfaceSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PicaTextButton(onClick = pop::dismiss) { Text("确定") }
                    }
                }

                showList -> AnnouncementList(
                    items = list,
                    current = index,
                    hasMore = loadedPage < totalPages,
                    loadingMore = loadingMore,
                    moreError = moreError,
                    onPick = {
                        index = it
                        showList = false
                    },
                    onLoadMore = loadMore,
                    onRetryMore = loadMore,
                    onClose = { showList = false },
                )

                else -> {
                    val current = list.getOrNull(index.coerceIn(0, list.lastIndex))
                    Column {
                        // 首图和标题跟着正文一起滚，所以图不用裁成一条横幅。
                        Column(
                            modifier = Modifier
                                .heightIn(max = 520.dp)
                                .verticalScroll(scrollState),
                        ) {
                            val thumb = current?.thumb.url()
                            if (thumb != null) {
                                AnnouncementBanner(url = thumb, onClick = { viewing = thumb })
                            }
                            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp)) {
                                Text(
                                    text = current?.title.orEmpty(),
                                    style = MiuixTheme.textStyles.title4,
                                    color = colors.onSurface,
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = linkify(current?.content.orEmpty().trim(), colors.primary),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = colors.onSurfaceSecondary,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 12.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            PicaTextButton(onClick = { showList = true }) { Text("公告列表") }
                            PicaTextButton(onClick = pop::dismiss) { Text("确定") }
                        }
                    }
                }
            }
        }
    }

    viewing?.let { url ->
        PicaImageViewer(url = url, onDismiss = { viewing = null })
    }
}

/** 公告列表面板：缩略图 + 标题，点一条就看那条。 */
@Composable
private fun AnnouncementList(
    items: List<Announcement>,
    current: Int,
    hasMore: Boolean,
    loadingMore: Boolean,
    moreError: String?,
    onPick: (Int) -> Unit,
    onLoadMore: () -> Unit,
    onRetryMore: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val listState = rememberLazyListState()
    // 滚到倒数第二条就预取，等真到底再拉中间会空一段。
    // 上页失败后不再自动重试，交给下面的「重试」按钮，否则会一直循环打。
    //
    // remember 的 key 必须带上这几个值：不加的话 derivedStateOf 里捕获的是首次组合时的快照，
    // 而首屏数据回来之前 hasMore 一直是 false，之后永远不会重新算，滚到底也不会加载。
    val shouldLoad by remember(items.size, hasMore, loadingMore, moreError) {
        derivedStateOf {
            if (!hasMore || loadingMore || moreError != null) false
            else (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - 2
        }
    }
    LaunchedEffect(shouldLoad) { if (shouldLoad) onLoadMore() }
    Column {
        Text(
            text = "公告列表",
            style = MiuixTheme.textStyles.title4,
            color = colors.onSurface,
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 6.dp),
        )
        LazyColumn(state = listState, modifier = Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(items) { i, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(i) }
                        .padding(horizontal = 22.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PicaImage(
                        url = item.thumb.url(),
                        contentDescription = item.title,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = MiuixTheme.textStyles.subtitle,
                            color = if (i == current) colors.primary else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.content.trim().lineSequence().firstOrNull().orEmpty(),
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            item(key = "footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        moreError != null -> PicaTextButton(onClick = onRetryMore) {
                            Text("没拉到，点这里重试")
                        }

                        loadingMore -> Text(
                            text = "正在加载…",
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                        )

                        !hasMore && items.size > 1 -> Text(
                            text = "没有更多了",
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            PicaTextButton(onClick = onClose) { Text("关闭") }
        }
    }
}

/** 公告首图：按原图比例铺满宽度，不裁切，点了看大图。 */
@Composable
private fun AnnouncementBanner(url: String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    var aspect by remember(url) { mutableStateOf(0f) }
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.FillWidth,
        alignment = Alignment.TopCenter,
        onSuccess = { state ->
            val size = state.painter.intrinsicSize
            if (size.width > 0f && size.height > 0f) aspect = size.width / size.height
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.height(200.dp))
            .background(colors.surfaceVariant)
            .clickable(onClick = onClick),
    )
}

/** 把正文里的 URL 换成可点的链接，点了交给系统浏览器。 */
private fun linkify(text: String, linkColor: Color) = buildAnnotatedString {
    val styles = TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
    )
    var last = 0
    urlPattern.findAll(text).forEach { match ->
        append(text.substring(last, match.range.first))
        withLink(LinkAnnotation.Url(match.value, styles)) { append(match.value) }
        last = match.range.last + 1
    }
    append(text.substring(last))
}
