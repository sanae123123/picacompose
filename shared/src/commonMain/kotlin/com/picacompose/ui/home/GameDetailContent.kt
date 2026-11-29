package com.picacompose.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.picacompose.data.pica
import com.picacompose.picaapi.model.GameDetail
import com.picacompose.ui.components.PicaButton
import com.picacompose.ui.components.PicaCircularProgress
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import com.picacompose.ui.components.PicaIconButton
import com.picacompose.ui.components.PicaImage
import com.picacompose.ui.components.PicaImageViewer
import com.picacompose.ui.components.PicaSurface
import com.picacompose.ui.components.PicaTextButton
import com.picacompose.ui.components.rememberBrowserOpener
import com.picacompose.ui.components.url
import com.picacompose.ui.theme.SkinTokens
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 游戏详情状态：一次拉完整条详情，没有分页。
 *
 * `games/{id}` 一把把描述、截图、下载地址、点赞数全给了，所以不像漫画详情那样
 * 拆成章节 / 评论 / 推荐几个分页器；只有评论区是分页的，走 [commentFeed]。
 */
@Stable
class GameDetailState(val gameId: String) {

    var detail by mutableStateOf<GameDetail?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set

    /** 点赞先动本地再发请求，网络慢的时候按钮不会卡住不响应。 */
    var liked by mutableStateOf(false)
        private set
    var likesCount by mutableIntStateOf(0)
        private set
    private var liking = false

    /**
     * 评论区。游戏评论挂在 `games/{id}/comments`，结构跟漫画一样，
     * 所以整块复用 [CommentFeed]，只是换一个拉取函数。
     */
    val commentFeed: CommentFeed = CommentFeed(gameId) { page ->
        pica.games.comments(gameId, page)
    }

    suspend fun load() {
        loading = true
        error = null
        catchingLoad { pica.games.detail(gameId) }
            .onSuccess {
                detail = it
                liked = it.isLiked
                likesCount = it.likesCount
            }
            .onFailure { error = it.message ?: "详情没拉到" }
        loading = false
    }

    suspend fun toggleLike() {
        if (liking) return
        liking = true
        val want = !liked
        // 乐观更新：先让按钮跟着手走，失败再翻回去，不弹错。
        liked = want
        likesCount += if (want) 1 else -1
        catchingLoad { pica.games.like(gameId) }
            .onFailure {
                liked = !want
                likesCount += if (want) -1 else 1
            }
        liking = false
    }
}

@Composable
fun rememberGameDetailState(gameId: String): GameDetailState =
    remember(gameId) { GameDetailState(gameId) }

/**
 * 游戏详情页：上面是图标和资料，中间横滑看截图，下面是简介和评论。
 *
 * 截图、简介、更新说明都在一个 [LazyColumn] 里滚；评论区用 [commentItems] 接在
 * 后面，跟漫画详情页共用一套（置顶、楼中楼、跳页都在）；发评论是游戏自己的接口。
 */
@Composable
fun GameDetailContent(
    state: GameDetailState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    seedTitle: String? = null,
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val openBrowser = rememberBrowserOpener()
    var viewer by remember { mutableStateOf<String?>(null) }
    var replyTarget by remember { mutableStateOf<CommentReplyTarget?>(null) }

    LaunchedEffect(state) { if (state.detail == null) state.load() }

    val game = state.detail

    // 评论等详情回来再动：不然骨架屏还在的时候，底下先跳出一片「还没有人聊这个游戏」。
    if (game != null) {
        CommentAutoRefresh(state.commentFeed.pager)
        CommentLoadMore(listState, state.commentFeed.pager)
    }

    Column(modifier.fillMaxSize().imePadding()) {
        PageScaffold(
            state = listState,
            modifier = Modifier.weight(1f),
            onRefresh = {
                state.load()
                state.commentFeed.pager.reloadFirstPage()
            },
            header = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PicaIconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                        PicaGlyph(
                            icon = PicaIcon.Back,
                            modifier = Modifier.size(22.dp),
                            tint = colors.onBackground,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    PageHeader(
                        title = game?.title ?: seedTitle.orEmpty().ifBlank { "游戏" },
                    )
                    // 已经有内容、又在重新拉的时候，右上角转个小圈；首次加载走骨架屏，不重复转。
                    if (state.loading && game != null) {
                        PicaCircularProgress(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                }
            },
        ) {
            when {
                game == null && state.error != null -> item {
                    FailedBlock(state.error.orEmpty()) {
                        scope.launch { state.load() }
                    }
                }

                game == null -> item { GameDetailSkeleton() }

                else -> {
                    item { GameHero(game, state, onOpenShot = { viewer = it }) }

                    if (game.screenshots.isNotEmpty()) {
                        item { ScreenshotRow(game.screenshots.map { it.url() }, onOpen = { viewer = it }) }
                    }

                    val description = game.description?.trim().orEmpty()
                    if (description.isNotEmpty()) {
                        item { ExpandableSection(title = "简介", text = description) }
                    }

                    val update = game.updateContent?.trim().orEmpty()
                    if (update.isNotEmpty()) {
                        item { ExpandableSection(title = "更新内容", text = update) }
                    }

                    item {
                        DownloadRow(
                            game = game,
                            onOpen = openBrowser,
                        )
                    }

                    // 评论接在资料后面。详情没回来之前整块不出，免得骨架屏底下先闪一句「还没有人聊」。
                    commentItems(
                        pager = state.commentFeed.pager,
                        onRetry = { scope.launch { state.commentFeed.pager.retry() } },
                        onReply = { replyTarget = it },
                        topComments = state.commentFeed.topComments,
                        emptyText = "还没有人聊这个游戏",
                        repliedRootId = state.commentFeed.repliedRootId,
                        repliedTick = state.commentFeed.repliedTick,
                    )
                }
            }
        }

        CommentComposer(
            placeholder = "说说这个游戏…",
            onSend = { content ->
                pica.games.postComment(state.gameId, content)
                state.commentFeed.pager.reloadFirstPage()
            },
        )
    }

    if (viewer != null) {
        PicaImageViewer(url = viewer.orEmpty(), onDismiss = { viewer = null })
    }

    replyTarget?.let { target ->
        CommentReplyDialog(
            target = target,
            onDismiss = { replyTarget = null },
            onReplied = { state.commentFeed.notifyReplied(target.root.id) },
        )
    }
}

/**
 * 骨架屏：形状照着 [GameHero] 和截图条摆，灰块来回呼吸。
 *
 * 详情接口就一次往返，慢的时候也就一两秒；有骨架至少能看出「在拉」，而不是
 * 「这个游戏没内容」。数据到位后整块换掉，不留过渡，免得内容往上跳一下。
 */
@Composable
private fun GameDetailSkeleton() {
    val colors = MiuixTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "game-detail-skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.66f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "game-detail-skeleton-alpha",
    )
    val tint = colors.surfaceVariant.copy(alpha = alpha)

    Column(Modifier.fillMaxWidth()) {
        PicaSurface(
            shape = RoundedCornerShape(SkinTokens.cardRadius),
            color = colors.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBar(84.dp, 84.dp, SkinTokens.rowRadius, tint)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonBar(180.dp, 18.dp, 8.dp, tint)
                        Spacer(Modifier.height(8.dp))
                        SkeletonBar(96.dp, 12.dp, 8.dp, tint)
                        Spacer(Modifier.height(6.dp))
                        SkeletonBar(56.dp, 12.dp, 8.dp, tint)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBar(48.dp, 22.dp, SkinTokens.chipRadius, tint)
                    SkeletonBar(48.dp, 22.dp, SkinTokens.chipRadius, tint)
                    SkeletonBar(40.dp, 22.dp, SkinTokens.chipRadius, tint)
                }
                Spacer(Modifier.height(16.dp))
                SkeletonBar(200.dp, 12.dp, 8.dp, tint)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SkeletonBar(88.dp, 36.dp, 999.dp, tint)
                    SkeletonBar(72.dp, 36.dp, 999.dp, tint)
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        SkeletonBar(40.dp, 16.dp, 8.dp, tint)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) { SkeletonBar(150.dp, 266.dp, SkinTokens.rowRadius, tint) }
        }
    }
}

/** 骨架屏里的一块灰底。 */
@Composable
private fun SkeletonBar(width: Dp, height: Dp, radius: Dp, tint: Color) {
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(radius))
            .background(tint),
    )
}

/** 顶部的资料卡：图标、标题、发行商、版本、平台，还有点赞和下载两个动作。 */
@Composable
private fun GameHero(
    game: GameDetail,
    state: GameDetailState,
    onOpenShot: (String) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val openBrowser = rememberBrowserOpener()
    val iconUrl = game.icon.url()

    PicaSurface(
        shape = RoundedCornerShape(SkinTokens.cardRadius),
        color = colors.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PicaImage(
                    url = iconUrl,
                    contentDescription = game.title,
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(SkinTokens.rowRadius))
                        .clickable(enabled = iconUrl != null) { onOpenShot(iconUrl.orEmpty()) },
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = game.title,
                        style = MiuixTheme.textStyles.subtitle,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val publisher = game.publisher?.takeIf { it.isNotBlank() }
                    if (publisher != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = publisher,
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val version = game.version?.takeIf { it.isNotBlank() }
                    if (version != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "v$version",
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (game.android) PlatformChip("安卓")
                if (game.ios) PlatformChip("iOS")
                if (game.picaLink) PlatformChip("站内")
                if (game.adult) PlatformChip("18+")
                if (game.suggest) PlatformChip("推荐")
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = statsText(game, state.likesCount),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceSecondary,
            )

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PicaButton(onClick = { scope.launch { state.toggleLike() } }) {
                    PicaGlyph(
                        icon = PicaIcon.Like,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (state.liked) "已赞" else "点赞",
                        style = MiuixTheme.textStyles.button,
                    )
                }
                val apk = game.androidLinks.firstOrNull { it.isNotBlank() }
                if (apk != null) {
                    PicaTextButton(onClick = { openBrowser(apk) }) {
                        PicaGlyph(
                            icon = PicaIcon.Download,
                            modifier = Modifier.size(18.dp),
                            tint = colors.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("下载", style = MiuixTheme.textStyles.button)
                    }
                }
            }
        }
    }
}

/** 平台 / 标签用的小胶囊。 */
@Composable
private fun PlatformChip(text: String) {
    val colors = MiuixTheme.colorScheme
    PicaSurface(
        shape = RoundedCornerShape(SkinTokens.chipRadius),
        color = colors.secondaryContainer,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** 下载量 / 点赞 / 评论数。0 的那项不显示，免得一行全是 0。 */
private fun statsText(game: GameDetail, likes: Int): String {
    val parts = mutableListOf<String>()
    if (game.downloadsCount > 0) parts += "下载 ${game.downloadsCount}"
    if (likes > 0) parts += "点赞 $likes"
    if (game.commentsCount > 0) parts += "评论 ${game.commentsCount}"
    return if (parts.isEmpty()) "还没有人下载或评论" else parts.joinToString(" · ")
}

/** 截图横排：点一张开全屏看图。 */
@Composable
private fun ScreenshotRow(shots: List<String?>, onOpen: (String) -> Unit) {
    val urls = shots.filterNotNull().filter { it.isNotBlank() }
    if (urls.isEmpty()) return
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(
            text = "截图",
            style = MiuixTheme.textStyles.subtitle,
            color = colors.onSurface,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(urls) { _, url ->
                PicaImage(
                    url = url,
                    contentDescription = "截图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(150.dp)
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(SkinTokens.rowRadius))
                        .clickable { onOpen(url) },
                )
            }
        }
    }
}

/** 可展开的长文本块：超过六行才给「展开」，展开后可以收回去。 */
@Composable
private fun ExpandableSection(title: String, text: String) {
    val colors = MiuixTheme.colorScheme
    var expanded by remember(text) { mutableStateOf(false) }
    var overflowed by remember(text) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.subtitle,
            color = colors.onSurface,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Text(
            text = text,
            style = MiuixTheme.textStyles.body1,
            color = colors.onSurfaceSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflowed = it.hasVisualOverflow },
        )
        if (overflowed || expanded) {
            PicaTextButton(onClick = { expanded = !expanded }) {
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MiuixTheme.textStyles.button,
                )
            }
        }
    }
}

/** 底部的下载区：列出所有安卓包，iOS 和演示视频单独给一行。 */
@Composable
private fun DownloadRow(game: GameDetail, onOpen: (String) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val apks = game.androidLinks.filter { it.isNotBlank() }
    val ios = game.iosLinks.filter { it.isNotBlank() }
    val video = game.videoLink?.takeIf { it.isNotBlank() }
    val size = sizeText(game.androidSize)
    if (apks.isEmpty() && ios.isEmpty() && video == null) return

    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(
            text = "下载",
            style = MiuixTheme.textStyles.subtitle,
            color = colors.onSurface,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        apks.forEachIndexed { i, link ->
            PicaSurface(
                shape = RoundedCornerShape(SkinTokens.rowRadius),
                color = colors.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clickable { onOpen(link) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PicaGlyph(
                        icon = PicaIcon.Download,
                        modifier = Modifier.size(18.dp),
                        tint = colors.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (apks.size > 1) "安卓包 ${i + 1}" else "安卓包",
                            style = MiuixTheme.textStyles.body1,
                            color = colors.onSurface,
                        )
                        if (size != null && i == 0) {
                            Text(
                                text = size,
                                style = MiuixTheme.textStyles.footnote1,
                                color = colors.onSurfaceSecondary,
                            )
                        }
                    }
                    PicaGlyph(
                        icon = PicaIcon.ArrowRight,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceSecondary,
                    )
                }
            }
        }
        ios.forEach { link ->
            PicaSurface(
                shape = RoundedCornerShape(SkinTokens.rowRadius),
                color = colors.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clickable { onOpen(link) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PicaGlyph(
                        icon = PicaIcon.ArrowRight,
                        modifier = Modifier.size(18.dp),
                        tint = colors.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "iOS 地址",
                        style = MiuixTheme.textStyles.body1,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (video != null) {
            PicaSurface(
                shape = RoundedCornerShape(SkinTokens.rowRadius),
                color = colors.surface,
                modifier = Modifier.fillMaxWidth().clickable { onOpen(video) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PicaGlyph(
                        icon = PicaIcon.Eye,
                        modifier = Modifier.size(18.dp),
                        tint = colors.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "看演示视频",
                        style = MiuixTheme.textStyles.body1,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (apks.isEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "没有安卓安装包",
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceSecondary,
            )
        }
    }
}

/** 字节数转「12.3 MB」；没有就返回 null，让调用方不显示这一行。 */
private fun sizeText(bytes: Long): String? {
    if (bytes <= 0) return null
    val mb = bytes / 1_048_576.0
    if (mb >= 1024) {
        val gb = (mb / 1024.0 * 10).toLong() / 10.0
        return "$gb GB"
    }
    val v = (mb * 10).toLong() / 10.0
    return "$v MB"
}
