package com.picacompose.ui.home

import com.picacompose.ui.components.PicaSurface
import com.picacompose.ui.components.PicaIconButton
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import top.yukonga.miuix.kmp.basic.IconButton
import com.picacompose.ui.theme.SkinTokens
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.picacompose.data.HiddenSections
import com.picacompose.data.CustomCategories
import com.picacompose.data.CustomCategory
import com.picacompose.data.CustomCategoryCovers
import com.picacompose.data.CustomQuery
import com.picacompose.data.SectionOrder
import com.picacompose.data.matches
import com.picacompose.data.pica
import com.picacompose.picaapi.model.Category
import com.picacompose.picaapi.model.Thumbnail
import com.picacompose.ui.components.PicaAlertDialog
import com.picacompose.ui.components.PicaCheckbox
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import com.picacompose.ui.components.PicaImage
import com.picacompose.ui.components.PicaTextButton
import com.picacompose.ui.components.PicaTextField
import com.picacompose.ui.components.rememberDialogPop
import kotlin.math.roundToInt
import com.picacompose.ui.components.url

/**
 * 分类页：照官方版式来 —— 上面一块「热门分类」写死磁贴，下面「全部分类」走接口。
 *
 * 磁贴图和顺序都对齐官方 App：顺序是 支持哔咔 / 排行榜 / 游戏推荐 / 点击救哔咔 /
 * 小程序 / 留言板 / 最新更新 / 随机本子；除「点击救哔咔」用广告图外，其余是官方资源包
 * 里那套 cat_*.jpg，直接打进 App（见 composeResources/drawable）。
 */
/**
 * 网页磁贴的变形 key。
 *
 * 注意别用「分类 id」硬拼：服务端下发的网页分区有的干脆没有 `_id`，
 * 拼出来全是同一个 key，几个磁贴会共用一份变形状态，动画就变成一起挤到一处。
 */
internal fun categoryTileKey(category: Category): String {
    val unique = category.id.ifBlank { category.title }
    return "categoryWeb-$unique"
}

/** 自定义分类在列表里的 id 前缀：靠它把「自己加的」和服务端下发的分开。 */
private fun isCustomCategoryId(id: String): Boolean = id.startsWith(CustomCategories.ID_PREFIX)

/**
 * 把一条自定义分类伪装成 [Category]，好跟服务端分区共用一个卡片和网格。
 *
 * 名字当标题、搜索词当描述；[cover] 是搜到的第一本封面，没有就交给调用方自己画字。
 */
private fun CustomCategory.asCategory(cover: Thumbnail? = null): Category = Category(
    id = CustomCategories.keyOf(name),
    title = name,
    description = queries.joinToString(" · ") { it.keyword }.ifBlank { null },
    thumb = cover,
    isWeb = false,
    link = null,
)

/**
 * 给一条自定义分类找张封面：搜一遍，取第一条有图的。
 *
 * 只拉第一页 —— 封面就是个脸面，为它翻页不值当；多条条件按顺序试，
 * 前一条筛不出东西就换下一条。拿到的图在本地再核一遍条件，免得拿错。
 */
private suspend fun firstComicThumb(queries: List<CustomQuery>): Thumbnail? {
    val conditions = queries.ifEmpty { listOf(CustomQuery("")) }
    conditions.forEach { condition ->
        val paged = try {
            if (condition.keyword.isEmpty()) {
                pica.comics.list(
                    page = 1,
                    category = condition.categories.firstOrNull(),
                    tag = condition.tags.firstOrNull(),
                    finished = condition.finished,
                    sort = condition.sort,
                )
            } else {
                pica.comics.advancedSearch(
                    keyword = condition.keyword,
                    categories = condition.categories,
                    sort = condition.sort,
                    page = 1,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@forEach
        }
        paged.docs
            .firstOrNull { condition.matches(it) && !it.thumb?.path.isNullOrBlank() }
            ?.thumb
            ?.let { return it }
    }
    return null
}

/**
 * 自定义分类 + 服务端下发的分区，拼成一整列。
 *
 * 隐藏面板、排序面板、网格都拿这一列干活，key 还是 [HiddenSections.keyOf]，
 * 所以「自己加的」和「服务端给的」在里面一视同仁。
 */
private fun mergedCategories(
    server: List<Category>,
    covers: Map<String, Thumbnail> = emptyMap(),
): List<Category> = CustomCategories.items.map { it.asCategory(covers[it.name]) } + server

/**
 * 广告页域名的兜底值。
 *
 * 原版客户端里写死的是 `http://pica-juicy.picacomic.com`（`KEY_AD_URL_BASE` 的默认值），
 * 但开屏时会用 waka init 下发的值覆盖掉 —— 那个写死的域名现在 404 了，实际在用的是这个。
 */
internal const val FALLBACK_ADS_BASE = "https://pica-ad-api.diwodiwo.xyz"

/** 「支持哔咔」打开的地址：`KEY_AD_URL_BASE + /android/font`，深色主题带 `?color=black`。 */
internal fun supportPicaUrl(adsBase: String?, dark: Boolean): String {
    val base = adsBase?.trimEnd('/')?.takeIf { it.startsWith("http") } ?: FALLBACK_ADS_BASE
    return "$base/android/font" + if (dark) "?color=black" else ""
}

@Stable
class CategoriesState {
    var categories by mutableStateOf<List<Category>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** 「点击救哔咔」磁贴的广告封面。 */
    var adCover by mutableStateOf<String?>(null)
        private set
    /** 「支持哔咔」内嵌页的域名：官方开屏时从 waka init 拿到，这里跟着广告封面一起问一次。 */
    var adsBase by mutableStateOf<String?>(null)
        private set
    private var started = false

    /** 首屏和下拉刷新走同一段拉取逻辑。 */
    suspend fun load() {
        categories = null
        error = null
        catchingLoad { pica.meta.categories() }
            .onSuccess { list ->
                // 官方增删分区或换了顺序，用户拖过的那份顺序就作废（回到官方原序）。
                // 只传服务端分区：自定义分类是本机数据，不该牵连排序。
                SectionOrder.syncOfficial(list.map { HiddenSections.keyOf(it) })
                categories = list
            }
            .onFailure { error = it.message ?: "分类没拉到" }
    }

    /** 只在第一次进来时拉，来回切页面 / 开关整页都不重拉，免得退回来时先空一下。 */
    suspend fun ensureLoaded() {
        if (started) return
        started = true
        try {
            load()
        } catch (e: CancellationException) {
            // 页面被销毁中途取消：不算拉过，下次进来还能再拉。
            started = false
            throw e
        }
    }

    private var adStarted = false

    suspend fun ensureAdCover() {
        if (adStarted) return
        adStarted = true
        try {
            loadAdCover()
        } catch (e: CancellationException) {
            adStarted = false
            throw e
        }
    }

    private suspend fun loadAdCover() {
        adCover = catchingLoad { pica.meta.banners().firstOrNull()?.thumb.url() }.getOrNull()
        // 广告域名跟封面一起问：开「支持哔咔」时就不用现等。
        adsBase = catchingLoad { pica.meta.adsBaseUrl() }.getOrNull()
    }
}

@Composable
fun rememberCategoriesState(): CategoriesState = remember { CategoriesState() }

@Composable
fun CategoriesContent(
    listState: LazyListState = rememberLazyListState(),
    state: CategoriesState = rememberCategoriesState(),
    onOpenForum: () -> Unit = {},
    onOpenGames: () -> Unit = {},
    onOpenLeaderboard: () -> Unit = {},
    forumTileModifier: Modifier = Modifier,
    leaderboardTileModifier: Modifier = Modifier,
    supportTileModifier: Modifier = Modifier,
    latestTileModifier: Modifier = Modifier,
    randomTileModifier: Modifier = Modifier,
    // 分类磁贴：外层给每块挂变形源（不管是开浏览器还是开本子列表），
    // 源和目标都用 [categoryTileKey] 算出来的 key。
    categoryTileModifier: @Composable (Category) -> Modifier = { Modifier },
    onOpenWeb: (Category) -> Unit = {},
    onOpenCategory: (Category) -> Unit = {},
    /** 最新更新：官方是同一个列表 Fragment，只是不带分类、固定 s=dd。 */
    onOpenLatest: () -> Unit = {},
    /** 随机本子：走 `GET comics/random`，一次一批，无分页。 */
    onOpenRandom: () -> Unit = {},
    /** 支持哔咔：原版是整屏内嵌网页（`/android/font`），这里走同一个内置浏览器。 */
    onOpenSupport: () -> Unit = {},
    /** 点击救哔咔 / 哔咔小程序：弹哔咔的开屏广告。 */
    onOpenSplashAd: () -> Unit = {},
    /** 顶栏右上角的搜索：打开搜索页搜本子。 */
    onOpenSearch: () -> Unit = {},
    /** 顶栏搜索按钮的变形源：点下去从这颗按钮长成整页搜索。 */
    searchButtonModifier: Modifier = Modifier,
    /** 自定义分类卡点开：把它存的几条条件一起送去搜，结果合并。 */
    onOpenSearchWith: (List<CustomQuery>) -> Unit = {},
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    // 「隐藏分区」面板开着没有。
    var showHiddenPanel by remember { mutableStateOf(false) }
    // 「分区排序」面板开着没有。
    var showSortPanel by remember { mutableStateOf(false) }
    // 「自定义分类」面板开着没有。
    var showCustomPanel by remember { mutableStateOf(false) }
    // 数据放在外层（[CategoriesState]），整页开开关关、栏与栏之间来回切都不重拉。
    LaunchedEffect(state) { state.ensureLoaded() }

    // 官方的「点击救哔咔」磁贴是轮播的广告图，这里取第一批广告的封面。
    LaunchedEffect(state) { state.ensureAdCover() }

    // 自定义分类的封面：第一次见（或者条件改过）就搜一页，拿第一本的缩略图当脸。
    // 存本机，下次进来直接用；一张都搜不到就不存，卡片退回名字首字。
    val customCovers = remember { mutableStateMapOf<String, Thumbnail>() }
    LaunchedEffect(CustomCategories.items) {
        CustomCategories.items.forEach { item ->
            val signature = CustomCategoryCovers.signatureOf(item.queries)
            val cached = CustomCategoryCovers.get(item.name, signature)
            if (cached != null) {
                customCovers[item.name] = cached
                return@forEach
            }
            val fetched = firstComicThumb(item.queries) ?: return@forEach
            CustomCategoryCovers.put(item.name, signature, fetched)
            customCovers[item.name] = fetched
        }
    }

    PageScaffold(
        state = listState,
        header = {
            PageHeader(title = "分类") {
                PicaIconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.size(40.dp).then(searchButtonModifier),
                ) {
                    PicaGlyph(
                        icon = PicaIcon.Search,
                        modifier = Modifier.size(22.dp),
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                }
            }
        },
        onRefresh = { state.load() },
    ) {
        item {
            SectionTitle("热门分类")
            Spacer(Modifier.height(12.dp))
            val hotTiles = listOf(
                HotTile(
                    label = "支持哔咔",
                    art = "support",
                    modifier = supportTileModifier,
                    onClick = onOpenSupport,
                ),
                HotTile(
                    label = "哔咔排行榜",
                    art = "leaderboard",
                    modifier = leaderboardTileModifier,
                    onClick = onOpenLeaderboard,
                ),
                HotTile("游戏推荐", art = "game", onClick = onOpenGames),
                HotTile("点击救哔咔", url = state.adCover, onClick = onOpenSplashAd),
                HotTile("哔咔小程序", art = "love_pica", onClick = onOpenSplashAd),
                HotTile("哔咔留言板", art = "forum", modifier = forumTileModifier, onClick = onOpenForum),
                HotTile(
                    label = "最新更新",
                    art = "latest",
                    modifier = latestTileModifier,
                    onClick = onOpenLatest,
                ),
                HotTile(
                    label = "随机本子",
                    art = "random",
                    modifier = randomTileModifier,
                    onClick = onOpenRandom,
                ),
            )
            hotTiles.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { tile ->
                        HotTileCard(tile = tile, modifier = Modifier.weight(1f))
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        item {
            SectionTitle(
                text = "全部分类",
                trailing = {
                    PicaIconButton(onClick = { showHiddenPanel = true }) {
                        PicaGlyph(
                            icon = PicaIcon.EyeOff,
                            modifier = Modifier.size(18.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                    }
                    PicaIconButton(onClick = { showSortPanel = true }) {
                        PicaGlyph(
                            icon = PicaIcon.Edit,
                            modifier = Modifier.size(18.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                    }
                    PicaIconButton(onClick = { showCustomPanel = true }) {
                        PicaGlyph(
                            icon = PicaIcon.Plus,
                            modifier = Modifier.size(18.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceSecondary,
                        )
                    }
                },
            )
            Spacer(Modifier.height(12.dp))
        }
        // 自定义分类跟服务端分区拼成一整列：隐藏、排序、网格都按这一列算。
        val allList = state.categories?.let { server ->
            mergedCategories(server, customCovers)
                .filterNot { HiddenSections.isHidden(HiddenSections.keyOf(it)) }
                .let { shown -> SectionOrder.apply(shown) { category -> HiddenSections.keyOf(category) } }
        }
        when {
            state.error != null -> item { FailedBlock(state.error.orEmpty()) { scope.launch { state.load() } } }
            allList == null -> item { LoadingBlock("正在拉分类…") }
            else -> {
                if (allList.isEmpty()) {
                    item { EmptyBlock("接口没返回分类") }
                } else {
                    val rows = allList.chunked(2)
                    items(rows.size) { index ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rows[index].forEach { category ->
                                val isCustom = isCustomCategoryId(category.id)
                                CategoryCard(
                                    category = category,
                                    onClick = {
                                        if (isCustom) {
                                            // 自定义分类的笔画页只是自己画的，真正要点的是它存的关键词。
                                            CustomCategories.items
                                                .firstOrNull { it.name == category.title }
                                                ?.let { onOpenSearchWith(it.queries) }
                                        } else {
                                            val link = category.link
                                            if (category.isWeb && !link.isNullOrBlank()) {
                                                onOpenWeb(category)
                                            } else {
                                                onOpenCategory(category)
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (isCustom) Modifier else categoryTileModifier(category)),
                                    artContent = if (isCustom && category.thumb == null) {
                                        {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(4f / 3f)
                                                    .background(colors.surfaceVariant),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = category.title.take(1),
                                                    style = MiuixTheme.textStyles.title4,
                                                    color = colors.onSurfaceSecondary,
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                            if (rows[index].size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (showHiddenPanel) {
        HiddenSectionsDialog(
            categories = mergedCategories(state.categories.orEmpty()),
            onDismiss = { showHiddenPanel = false },
        )
    }

    if (showSortPanel) {
        SortSectionsDialog(
            categories = mergedCategories(state.categories.orEmpty()),
            onDismiss = { showSortPanel = false },
        )
    }

    if (showCustomPanel) {
        CustomCategoriesDialog(onDismiss = { showCustomPanel = false })
    }
}

/**
 * 「隐藏分区」面板：跟设置里切换账号一个样子，竖着排一列，勾上的分区不在「全部分类」里显示。
 *
 * 分区不少（几十个），给个高度上限自己滚，免得弹窗顶出屏幕。
 */
@Composable
private fun HiddenSectionsDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)

    PicaAlertDialog(
        onDismissRequest = pop::dismiss,
        // 缩放和返回手势都由引擎里那个弹窗统一接，modifier 不再重复挂。
        pop = pop,
        title = { Text("隐藏分区") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                categories.forEach { category ->
                    val key = HiddenSections.keyOf(category)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { HiddenSections.toggle(key) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PicaCheckbox(
                            checked = HiddenSections.isHidden(key),
                            onCheckedChange = { HiddenSections.toggle(key) },
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = category.title,
                            style = MiuixTheme.textStyles.body1,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { PicaTextButton(onClick = pop::dismiss) { Text("完成") } },
    )
}

/**
 * 「分区排序」面板：跟隐藏分区同一套列表，但长按能拖。
 *
 * 拖的过程中只改本地偏移，松手才把最终位置落盘；只记 key 的先后，分区本身不进存储。
 */
@Composable
private fun SortSectionsDialog(
    categories: List<Category>,
    onDismiss: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)
    val scroll = rememberScrollState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val itemHeight = 48.dp
    val itemHeightPx = with(density) { itemHeight.toPx() }
    val viewportPx = with(density) { 420.dp.toPx() }

    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    // 一打开就把当前全部分区补进顺序里，好让这里拖到的位置跟外面看到的序号对得上。
    LaunchedEffect(categories) {
        SectionOrder.ensure(categories.map { HiddenSections.keyOf(it) })
    }

    val ordered = remember(categories, SectionOrder.keys) {
        val rank = SectionOrder.keys.withIndex().associate { (index, key) -> key to index }
        categories.sortedBy { rank[HiddenSections.keyOf(it)] ?: Int.MAX_VALUE }
    }

    val targetIndex = dragging?.let { from ->
        (from + (dragOffset / itemHeightPx).roundToInt()).coerceIn(0, ordered.size - 1)
    }

    // 拖到列表上下边缘时自己滚一点，不然分区多的时候拖不到头。
    LaunchedEffect(dragging, dragOffset) {
        val from = dragging ?: return@LaunchedEffect
        val top = from * itemHeightPx + dragOffset
        val bottom = top + itemHeightPx
        val delta = when {
            top < scroll.value -> -10f
            bottom > scroll.value + viewportPx -> 10f
            else -> 0f
        }
        if (delta != 0f) {
            val consumed = scroll.dispatchRawDelta(delta)
            // 列表往上滚了，手指下的那一项要跟着补回来，不然会越拖越偏。
            if (consumed != 0f) dragOffset += consumed
        }
    }

    PicaAlertDialog(
        onDismissRequest = pop::dismiss,
        pop = pop,
        title = { Text("分区排序") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(scroll),
            ) {
                ordered.forEachIndexed { index, category ->
                    val isDragging = dragging == index
                    // 长按拖起来的时候稍微放大一点，跟系统拖图标的手感一致。
                    val dragScale by animateFloatAsState(
                        targetValue = if (isDragging) 1.04f else 1f,
                        animationSpec = tween(durationMillis = 120),
                        label = "sectionDragScale",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(itemHeight)
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                // 被拖的那一项跟着手指走，中间那几项让出位置。
                                translationY = if (isDragging) {
                                    dragOffset
                                } else {
                                    dragShift(dragging, targetIndex, index, itemHeightPx)
                                }
                                scaleX = dragScale
                                scaleY = dragScale
                                alpha = if (isDragging) 0.92f else 1f
                            }
                            .pointerInput(index, ordered.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragging = index
                                        dragOffset = 0f
                                        // 长按达成的这一下给个轻震，提示已经能拖了。
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                    },
                                    onDragEnd = {
                                        val from = dragging
                                        if (from != null) {
                                            val to = (from + (dragOffset / itemHeightPx).roundToInt())
                                                .coerceIn(0, ordered.size - 1)
                                            if (to != from) SectionOrder.move(from, to)
                                        }
                                        dragging = null
                                        dragOffset = 0f
                                    },
                                    onDragCancel = {
                                        dragging = null
                                        dragOffset = 0f
                                    },
                                )
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PicaGlyph(
                            icon = PicaIcon.Menu,
                            modifier = Modifier.size(16.dp),
                            tint = colors.onSurfaceSecondary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = category.title,
                            style = MiuixTheme.textStyles.body1,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { PicaTextButton(onClick = pop::dismiss) { Text("完成") } },
        dismissButton = {
            PicaTextButton(
                onClick = {
                    // 回到「自定义分类在前、官方分区按接口原序」：categories 这一列本身就是
                    // 那么拼的（mergedCategories），照它重排一遍就跟从没拖过一样。
                    dragging = null
                    dragOffset = 0f
                    SectionOrder.reset(categories.map { HiddenSections.keyOf(it) })
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
            ) { Text("重置") }
        },
    )
}

/**
 * 拖动时非拖拽项要让出多少：被拖的项越过谁，谁就往反方向挪一行。
 *
 * 只算绘制偏移不改布局，松手之后再真正改顺序，中途不会打断手势。
 */
private fun dragShift(dragging: Int?, target: Int?, index: Int, itemHeightPx: Float): Float {
    if (dragging == null || target == null || index == dragging) return 0f
    return when {
        dragging < target && index in (dragging + 1)..target -> -itemHeightPx
        dragging > target && index in target until dragging -> itemHeightPx
        else -> 0f
    }
}

@Composable
private fun SectionTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.title4,
            color = MiuixTheme.colorScheme.onBackground,
        )
        if (trailing != null) {
            Spacer(Modifier.width(2.dp))
            trailing()
        }
    }
}

/** 「热门分类」里的一块磁贴，图是官方的方形图，标题在下面。 */
private data class HotTile(
    val label: String,
    val art: String? = null,
    val url: String? = null,
    val modifier: Modifier = Modifier,
    val onClick: () -> Unit,
)

@Composable
private fun HotTileCard(
    tile: HotTile,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    PicaSurface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        modifier = modifier.then(tile.modifier),
    ) {
        Column(modifier = Modifier.clickable(onClick = tile.onClick)) {
            val art = tile.art?.let { hotTileArt(it) }
            if (art != null) {
                Image(
                    painter = art,
                    contentDescription = tile.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                )
            } else {
                PicaImage(
                    url = tile.url,
                    contentDescription = tile.label,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                )
            }
            Text(
                text = tile.label,
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

/** 全部分类里的一张卡：接口封面 + 标题 + 描述。 */
@Composable
private fun CategoryCard(
    category: Category,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 自己画的封面：没有服务端下发图片的自定义分类用它，不传就还走原来的缩略图。 */
    artContent: (@Composable () -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    PicaSurface(
        shape = RoundedCornerShape(SkinTokens.rowRadius),
        color = colors.surface,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.clickable(onClick = onClick)) {
            if (artContent != null) {
                artContent()
            } else {
                PicaImage(
                    url = category.thumb.url(),
                    contentDescription = category.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f),
                )
            }
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(
                    text = category.title,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val description = category.description?.takeIf { it.isNotBlank() && it != "未知" }
                if (!description.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = description,
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 「自定义分类」面板：列着已经加的那些，每条能改名字、能删。
 *
 * 输入框不摆在这一层 —— 底部那颗加号点开是单独的编辑面板，免得一进来满屏都是框。
 * 名字是唯一键，重名就覆盖原来那条；存本机，不上报。
 */
@Composable
private fun CustomCategoriesDialog(
    onDismiss: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)
    // 编辑面板开着没有；[editingName] 为 null 就是新建，否则是改哪一条。
    var editorOpen by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf<String?>(null) }

    PicaAlertDialog(
        onDismissRequest = pop::dismiss,
        pop = pop,
        title = { Text("自定义分类") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (CustomCategories.items.isEmpty()) {
                    Text(
                        text = "还没有自定义分类。点底下的加号加一条。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                } else {
                    CustomCategories.items.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MiuixTheme.textStyles.body1,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.queries.isNotEmpty()) {
                                    Text(
                                        text = item.queries.joinToString(" · "),
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = colors.onSurfaceSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            PicaIconButton(onClick = {
                                editingName = item.name
                                editorOpen = true
                            }) {
                                PicaGlyph(
                                    icon = PicaIcon.Edit,
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.onSurfaceSecondary,
                                )
                            }
                            PicaIconButton(onClick = { CustomCategories.remove(item.name) }) {
                                PicaGlyph(
                                    icon = PicaIcon.Close,
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.onSurfaceSecondary,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PicaIconButton(onClick = {
                    editingName = null
                    editorOpen = true
                }) {
                    PicaGlyph(
                        icon = PicaIcon.Plus,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceSecondary,
                    )
                }
                PicaTextButton(onClick = pop::dismiss) { Text("完成") }
            }
        },
    )

    if (editorOpen) {
        CustomCategoryEditor(
            initial = editingName?.let { name ->
                CustomCategories.items.firstOrNull { it.name == name }
            },
            onDismiss = { editorOpen = false },
        )
    }
}

/**
 * 新建 / 改名字和条件：名称一个框，下面一排条件，每条带自己的筛选。
 *
 * 筛选面板直接复用搜索页那个，字段和存法都对得上。条件一条都没有也行 ——
 * 点开分类时直接拿名字去搜。
 */
@Composable
private fun CustomCategoryEditor(
    initial: CustomCategory?,
    onDismiss: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var queries by remember { mutableStateOf(initial?.queries.orEmpty()) }
    // 点筛选按钮时记下是第几条，面板关掉再清。
    var filterIndex by remember { mutableStateOf<Int?>(null) }
    val canSave = CustomCategories.isNameUsable(name)

    PicaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建分类" else "编辑分类") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                PicaTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "分类名称",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "搜索条件",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(8.dp))
                queries.forEachIndexed { index, query ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PicaTextField(
                            value = query.keyword,
                            onValueChange = { text ->
                                queries = queries.toMutableList()
                                    .also { it[index] = it[index].copy(keyword = text) }
                            },
                            placeholder = "关键词",
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        // 设过筛选的用主题色标出来。
                        PicaIconButton(onClick = { filterIndex = index }) {
                            PicaGlyph(
                                icon = PicaIcon.Filter,
                                modifier = Modifier.size(16.dp),
                                tint = if (query.hasFilter) colors.primary else colors.onSurfaceSecondary,
                            )
                        }
                        PicaIconButton(onClick = {
                            queries = queries.filterIndexed { i, _ -> i != index }
                        }) {
                            PicaGlyph(
                                icon = PicaIcon.Close,
                                modifier = Modifier.size(16.dp),
                                tint = colors.onSurfaceSecondary,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                PicaTextButton(onClick = { queries = queries + CustomQuery("") }) {
                    Text("添加条件")
                }
            }
        },
        confirmButton = {
            PicaTextButton(
                onClick = {
                    if (!canSave) return@PicaTextButton
                    if (initial == null) {
                        CustomCategories.add(name, queries)
                    } else {
                        CustomCategories.rename(initial.name, name, queries)
                    }
                    onDismiss()
                },
                enabled = canSave,
            ) {
                Text("保存")
            }
        },
    )

    // 筛选面板：跟搜索页的同一个，只是目标换成草稿里的第几条。
    val editingIndex = filterIndex
    val editingQuery = editingIndex?.let { queries.getOrNull(it) }
    if (editingIndex != null && editingQuery != null) {
        ComicFilterDialog(
            sort = editingQuery.sort,
            finished = when (editingQuery.finished) {
                true -> ComicFinished.Finished
                false -> ComicFinished.Ongoing
                null -> ComicFinished.All
            },
            tags = editingQuery.tags,
            excludedTags = editingQuery.excludedTags,
            categories = editingQuery.categories,
            excludedCategories = editingQuery.excludedCategories,
            keywords = editingQuery.keywords,
            excludedKeywords = editingQuery.excludedKeywords,
            // 自定义分类还没有结果集，候选标签先空着，手输照样能用。
            tagSuggestions = emptyList(),
            onApply = { newSort, newFinished, newTags, newExcluded, newCategories, newExcludedCategories,
                newKeywords, newExcludedKeywords ->
                queries = queries.toMutableList().also {
                    it[editingIndex] = it[editingIndex].copy(
                        sort = newSort,
                        finished = newFinished.value,
                        tags = newTags,
                        excludedTags = newExcluded,
                        categories = newCategories,
                        excludedCategories = newExcludedCategories,
                        keywords = newKeywords,
                        excludedKeywords = newExcludedKeywords,
                    )
                }
                filterIndex = null
            },
            onDismiss = { filterIndex = null },
        )
    }
}
