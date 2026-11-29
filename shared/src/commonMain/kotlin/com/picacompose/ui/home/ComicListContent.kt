package com.picacompose.ui.home

import com.picacompose.ui.components.PicaDivider
import com.picacompose.ui.components.PicaSurface
import com.picacompose.ui.components.PicaIconButton
import com.picacompose.ui.components.rememberDialogPop
import com.picacompose.ui.components.PicaTextButton
import com.picacompose.ui.components.PicaFilterChip
import com.picacompose.ui.components.PicaSlidingChipRow
import com.picacompose.ui.components.PicaSwitch
import com.picacompose.ui.components.PicaAlertDialog
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import com.picacompose.ui.components.PicaDropdownMenu
import com.picacompose.ui.components.PicaDropdownMenuItem
import top.yukonga.miuix.kmp.basic.IconButton
import com.picacompose.ui.components.PicaInputChip
import com.picacompose.ui.theme.SkinTokens
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.picacompose.data.ContentFilter
import com.picacompose.data.pica
import com.picacompose.data.readingProgressStore
import com.picacompose.ui.components.PicaTextField
import com.picacompose.picaapi.model.ComicSummary
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import com.picacompose.ui.components.PicaImage
import com.picacompose.ui.components.url
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 分类的本子列表：竖排单列，滚到底自动续页。
 *
 * pager 和 listState 由 [HomeShell] 持有：换分类时才换 pager，退出再进来不重拉第一页。
 */
@Composable
fun ComicListContent(
    title: String,
    pager: Pager<ComicSummary>,
    listState: LazyListState = rememberLazyListState(),
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sort: String? = null,
    onSortChange: (String?) -> Unit = {},
    /** 完结筛选，点了筛选弹窗里的「应用」才变。 */
    finished: ComicFinished = ComicFinished.All,
    onFinishedChange: (ComicFinished) -> Unit = {},
    /** 标签白名单：多个标签要同时包含。服务端只认一个标签，其余在本地过一遍。 */
    tags: List<String> = emptyList(),
    onTagsChange: (List<String>) -> Unit = {},
    /** 标签黑名单：带这些标签的本子不要。服务端不支持排除，全在本地筛。 */
    excludedTags: List<String> = emptyList(),
    onExcludedTagsChange: (List<String>) -> Unit = {},
    /** 分类白名单：多个分类要同时包含。接口只认单个分类，其余在本地过。 */
    categories: List<String> = emptyList(),
    onCategoriesChange: (List<String>) -> Unit = {},
    /** 分类黑名单：带这些分类的本子不要，全在本地筛。 */
    excludedCategories: List<String> = emptyList(),
    onExcludedCategoriesChange: (List<String>) -> Unit = {},
    /** 点一本就打开详情页；第二个参数是这一行的变形 key。 */
    onOpenComic: (ComicSummary, String) -> Unit = { _, _ -> },
    /** 给每一行挂变形源：详情页的 key 和它配对，点开从这一行长成整屏。 */
    comicRowModifier: @Composable (String) -> Modifier = { Modifier },
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var showJump by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }

    // 筛选弹窗里的候选标签：服务端没有标签字典接口，就拿当前列表里出现过的标签按频次凑。
    // 不用 remember 缓存：列表续页后 items 变了，缓存会让候选一直停在第几页的状态。
    val tagSuggestions = pager.items
        .flatMap { it.tags }
        .filter { it.isNotBlank() }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }
        .take(40)

    // 这里只管补拉第一页。回顶部挪到 [HomeShell] 了：从详情退回来时这个页面会重建，
    // 在这里滚会一路跳回顶部，得只在真的换了 pager（换排序/标签）时才滚。
    LaunchedEffect(pager) {
        if (pager.items.isEmpty()) pager.loadNext()
    }

    // 本地筛选（标签、内容过滤）可能把整整一页都筛掉：那时列表是空的、也滚不动，
    // 得自己接着翻下一页，不然会停在「这个分类还没有本子」上，其实后面还有。
    LaunchedEffect(listState, pager) {
        snapshotFlow { pager.items.isEmpty() to (pager.hasMore && !pager.loading && pager.error == null) }
            .distinctUntilChanged()
            .collect { (empty, canLoad) ->
                if (empty && canLoad) pager.loadNext()
            }
    }

    // 滚到离底部还剩四五条的时候续页；pager.loading 挡住重复请求。
    LaunchedEffect(listState, pager) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total > 0 && lastVisible >= total - 5 && pager.hasMore && pager.error == null) {
                    pager.loadNext()
                }
            }
    }

    // 内容过滤、多个标签叠起来时，一页 20 本筛完可能只剩一两本；一轮最多拉 10 页，
    // 筛出来的还不够一屏就停了。此时列表短得滞不动，上面那条「滚到底续页」永远等不到，
    // 底部既不转圈也不说「到底了」—— 看着就像卡死。这里自己接着补，补满一屏为止。
    LaunchedEffect(pager) {
        snapshotFlow { pager.starved && !pager.loading }
            .collect { ready ->
                if (ready) {
                    delay(250)
                    pager.loadNext()
                }
            }
    }

    PageScaffold(
        state = listState,
        modifier = modifier,
        onRefresh = { pager.reloadFirstPage() },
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
                Box(Modifier.weight(1f)) {
                    PageHeader(title = title)
                }
                // 官方列表右上角有个总数，这里也给一个；加了标签筛或内容过滤之后
                // 服务端总数就偏大了，改成显示这一页筛出来的条数。
                val countText = if (tags.isEmpty() && excludedTags.isEmpty() && !ContentFilter.enabled) {
                    if (pager.total > 0) "${compactCount(pager.total)} 本" else null
                } else {
                    "已筛 ${pager.items.size} 本"
                }
                if (countText != null) {
                    Text(
                        text = countText,
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                }
                // 筛选：排序方式 + 完结状态，点开弹窗配。开了筛选就把图标点亮。
                PicaIconButton(
                    onClick = { showFilter = true },
                    modifier = Modifier.size(40.dp),
                ) {
                    PicaGlyph(
                        icon = PicaIcon.Filter,
                        modifier = Modifier.size(22.dp),
                        tint = if (finished == ComicFinished.All && tags.isEmpty() && excludedTags.isEmpty()) {
                            colors.onBackground
                        } else {
                            colors.primary
                        },
                    )
                }
                // 汉堡菜单：跳页 + 排序方式。
                Box {
                    PicaIconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        PicaGlyph(
                            icon = PicaIcon.Menu,
                            modifier = Modifier.size(22.dp),
                            tint = colors.onBackground,
                        )
                    }
                    PicaDropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        PicaDropdownMenuItem(
                            text = { Text("跳页") },
                            leadingIcon = {
                                PicaGlyph(PicaIcon.ArrowRight, Modifier.size(18.dp), colors.onSurfaceSecondary)
                            },
                            onClick = {
                                menuOpen = false
                                showJump = true
                            },
                        )
                        PicaDivider()
                        Text(
                            text = "排序方式",
                            style = MiuixTheme.textStyles.footnote2,
                            color = colors.onSurfaceSecondary,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                        )
                        ComicSort.entries.forEach { option ->
                            PicaDropdownMenuItem(
                                text = { Text(option.label) },
                                trailingIcon = {
                                    if (option.value == sort) {
                                        PicaGlyph(PicaIcon.Check, Modifier.size(18.dp), colors.primary)
                                    }
                                },
                                onClick = {
                                    menuOpen = false
                                    onSortChange(option.value)
                                },
                            )
                        }
                    }
                }
            }
        },
    ) {
        if (pager.items.isEmpty()) {
            item {
                when {
                    pager.error != null -> FailedBlock(pager.error.orEmpty()) {
                        scope.launch { pager.retry() }
                    }

                    pager.loading -> LoadingBlock("正在拉本子…")
                    ContentFilter.enabled -> EmptyBlock("开着「只看无 H」，这一页里没有带标记的本子，往下翻翻看")
                    else -> EmptyBlock("这个分类还没有本子")
                }
            }
        }
        items(count = pager.items.size, key = { pager.items[it].id }) { index ->
            val comic = pager.items[index]
            val rowKey = "listComic-${comic.id}"
            ComicListRow(
                comic = comic,
                onClick = { onOpenComic(comic, rowKey) },
                modifier = comicRowModifier(rowKey),
            )
        }
        if (pager.items.isNotEmpty()) {
            item(key = "comic-list-footer") {
                ListFooter(
                    loading = pager.loading,
                    error = pager.error,
                    hasMore = pager.hasMore,
                    onRetry = { scope.launch { pager.retry() } },
                )
            }
        }
    }

    if (showJump) {
        PagerJumpDialog(
            pager = pager,
            onDismiss = { showJump = false },
            onJumped = { scope.launch { listState.scrollToItem(0) } },
        )
    }

    if (showFilter) {
        ComicFilterDialog(
            sort = sort,
            finished = finished,
            tags = tags,
            excludedTags = excludedTags,
            categories = categories,
            excludedCategories = excludedCategories,
            tagSuggestions = tagSuggestions,
            onApply = { newSort, newFinished, newTags, newExcluded, newCategories, newExcludedCategories ->
                showFilter = false
                onSortChange(newSort)
                onFinishedChange(newFinished)
                onTagsChange(newTags)
                onExcludedTagsChange(newExcluded)
                onCategoriesChange(newCategories)
                onExcludedCategoriesChange(newExcludedCategories)
            },
            onDismiss = { showFilter = false },
        )
    }
}

/**
 * 筛选弹窗：排序方式、完结状态和标签。
 *
 * 里面是草稿，点「应用」才真的换条件（每点一下就重拉一遍列表太浪费请求）。
 * 标签可以加好几个，语义是同时包含。
 */
@Composable
internal fun ComicFilterDialog(
    sort: String?,
    finished: ComicFinished,
    tags: List<String>,
    excludedTags: List<String>,
    tagSuggestions: List<String>,
    onApply: (String?, ComicFinished, List<String>, List<String>, List<String>, List<String>) -> Unit,
    onDismiss: () -> Unit,
    categories: List<String> = emptyList(),
    excludedCategories: List<String> = emptyList(),
    categorySuggestions: List<String> = emptyList(),
) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)
    var draftSort by remember { mutableStateOf(sort) }
    var draftFinished by remember { mutableStateOf(finished) }
    var draftTags by remember { mutableStateOf(tags) }
    var draftExcluded by remember { mutableStateOf(excludedTags) }
    var draftCategories by remember { mutableStateOf(categories) }
    var draftExcludedCategories by remember { mutableStateOf(excludedCategories) }
    // 分类候选：调用方没给就自己拉一次，拿不到也不挡手输。
    var fetchedCategories by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) {
        if (categorySuggestions.isNotEmpty()) return@LaunchedEffect
        fetchedCategories = catchingLoad { pica.meta.categories() }
            .getOrDefault(emptyList())
            // 网页分区（点开是外链的那种）不是真分类，搜索接口吃了也筛不出东西，别列出来。
            .filterNot { it.isWeb || !it.link.isNullOrBlank() }
            .map { it.title }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    val categoryOptions = categorySuggestions.ifEmpty { fetchedCategories }

    PicaAlertDialog(
        onDismissRequest = pop::dismiss,
        modifier = pop.modifier,
        title = { Text(text = "筛选", style = MiuixTheme.textStyles.title4) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                // 内容过滤是全局开关，和设置页读写同一份状态：这里一改，设置里立刻是新的，
                // 反过来也一样。所以它不走草稿、也不等「应用」——筛的是列表，改完就该重筛。
                val filterVersion = ContentFilter.version
                var noHOnly by remember(filterVersion) { mutableStateOf(ContentFilter.enabled) }
                var hideAi by remember(filterVersion) { mutableStateOf(ContentFilter.hideAi) }
                FilterToggleRow(
                    title = "只看无 H",
                    summary = "只保留标签或简介里带「无 H / 無 H」的作品",
                    checked = noHOnly,
                    onCheckedChange = {
                        noHOnly = it
                        ContentFilter.enabled = it
                    },
                )
                FilterToggleRow(
                    title = "不看 AI",
                    summary = "去掉标签带 AI、或标题里写着 AI 的作品",
                    checked = hideAi,
                    onCheckedChange = {
                        hideAi = it
                        ContentFilter.hideAi = it
                    },
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "排序方式",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(8.dp))
                PicaSlidingChipRow(
                    options = ComicSort.entries.map { it.label },
                    selectedIndex = ComicSort.entries.indexOfFirst { it.value == draftSort }
                        .coerceAtLeast(0),
                    onSelect = { index -> draftSort = ComicSort.entries[index].value },
                    textStyle = MiuixTheme.textStyles.footnote1,
                    spacing = 8.dp,
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "完结状态",
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(8.dp))
                PicaSlidingChipRow(
                    options = ComicFinished.entries.map { it.label },
                    selectedIndex = ComicFinished.entries.indexOf(draftFinished).coerceAtLeast(0),
                    onSelect = { index -> draftFinished = ComicFinished.entries[index] },
                    textStyle = MiuixTheme.textStyles.footnote1,
                    spacing = 8.dp,
                )
                Spacer(Modifier.height(16.dp))
                FilterTokenSection(
                    title = "标签筛选",
                    hint = "包含的都要有，排除的都不能有。标签不必是列表里出现过的。",
                    placeholderInclude = "输入要包含的标签",
                    placeholderExclude = "输入要排除的标签",
                    suggestions = tagSuggestions,
                    selected = draftTags,
                    excluded = draftExcluded,
                    onSelectedChange = { draftTags = it },
                    onExcludedChange = { draftExcluded = it },
                )
                Spacer(Modifier.height(16.dp))
                FilterTokenSection(
                    title = "分类筛选",
                    hint = "和标签一样：包含的都要有，排除的都不能有。分类就是分类页那些名字。",
                    placeholderInclude = "输入要包含的分类",
                    placeholderExclude = "输入要排除的分类",
                    suggestions = categoryOptions,
                    selected = draftCategories,
                    excluded = draftExcludedCategories,
                    onSelectedChange = { draftCategories = it },
                    onExcludedChange = { draftExcludedCategories = it },
                )


            }
        },
        confirmButton = {
            PicaTextButton(onClick = {
                onApply(
                    draftSort,
                    draftFinished,
                    draftTags,
                    draftExcluded,
                    draftCategories,
                    draftExcludedCategories,
                )
            }) { Text("应用") }
        },
        dismissButton = {
            PicaTextButton(onClick = pop::dismiss) { Text("取消") }
        },
    )
}

/** 完结筛选：`f` 参数，null 是不筛。 */
enum class ComicFinished(val label: String, val value: Boolean?) {
    All("全部", null),
    Finished("已完结", true),
    Ongoing("连载中", false),
}

/** 排序方式：`s` 参数跟官方一致，默认就是服务端原来的顺序。搜索页也用这一套。 */
internal enum class ComicSort(val label: String, val value: String?) {
    Default("默认", null),
    Newest("最新", "dd"),
    Oldest("最早", "da"),
    MostLiked("最多爱心", "ld"),
    MostViewed("最多浏览", "vd"),
}

/** 单列里的一条：左边封面，右边标题 / 作者 / 数据，够一屏塞五六条。随机页也用它。 */
@Composable
internal fun ComicListRow(
    comic: ComicSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    PicaSurface(
        shape = RoundedCornerShape(SkinTokens.rowRadius),
        color = SkinTokens.cardColor(),
        modifier = modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            val progress = remember(comic.id) { readingProgressStore.load(comic.id) }
            Box(
                modifier = Modifier.width(96.dp).aspectRatio(3f / 4f),
            ) {
                PicaImage(
                    url = comic.thumb.url(),
                    contentDescription = comic.title,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                )
                // 读过就标一下读到第几话，一眼知道这本翻到哪儿了。
                if (progress != null && progress.order > 0) {
                    Text(
                        text = "看到第 ${progress.order} 话",
                        style = MiuixTheme.textStyles.footnote2,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(3.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = comic.title,
                    style = MiuixTheme.textStyles.subtitle,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val author = comic.author?.takeIf { it.isNotBlank() }
                if (author != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = author,
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${compactCount(comic.totalLikes)} 赞",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                    Text(
                        text = "${compactCount(comic.totalViews)} 浏览",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                    Text(
                        text = "${comic.pagesCount} 页",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                }
                val categories = comic.categories.take(3)
                if (categories.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { category ->
                            Text(
                                text = category,
                                style = MiuixTheme.textStyles.footnote2,
                                color = colors.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (comic.finished) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "已完结",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                }
            }
        }
    }
}

/**
 * 筛选弹窗最上面那两行开关：标题 + 一句说明 + 右边一个开关。
 *
 * 和设置页里的开关是同一份状态（[ContentFilter]），所以文案只留一句，
 * 详细解释放设置页那份，免得弹窗挤得看不清排序和标签。
 */
@Composable
private fun FilterToggleRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceSecondary,
            )
        }
        Spacer(Modifier.width(10.dp))
        PicaSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 筛选面板里的一块「包含 / 排除」：输入框、快捷候选、已选列表都在里面。
 *
 * 标签和分类只是候选来源不同，交互一模一样，所以合成一个，免得写两遍还容易改漏。
 */
@Composable
private fun FilterTokenSection(
    title: String,
    hint: String,
    placeholderInclude: String,
    placeholderExclude: String,
    suggestions: List<String>,
    selected: List<String>,
    excluded: List<String>,
    onSelectedChange: (List<String>) -> Unit,
    onExcludedChange: (List<String>) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var input by remember { mutableStateOf("") }
    // 新加的算「包含」还是「排除」：同一个输入框，靠这个小开关切换。
    var excludeMode by remember { mutableStateOf(false) }

    fun add(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        if (excludeMode) {
            if (excluded.none { it.equals(value, ignoreCase = true) }) onExcludedChange(excluded + value)
            onSelectedChange(selected.filterNot { it.equals(value, ignoreCase = true) })
        } else {
            if (selected.none { it.equals(value, ignoreCase = true) }) onSelectedChange(selected + value)
            onExcludedChange(excluded.filterNot { it.equals(value, ignoreCase = true) })
        }
        input = ""
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceSecondary,
            modifier = Modifier.weight(1f),
        )
        if (selected.isNotEmpty() || excluded.isNotEmpty()) {
            PicaTextButton(onClick = {
                onSelectedChange(emptyList())
                onExcludedChange(emptyList())
            }) {
                Text(text = "清空", style = MiuixTheme.textStyles.footnote2)
            }
        }
    }
    Spacer(Modifier.height(2.dp))
    Text(text = hint, style = MiuixTheme.textStyles.footnote2, color = colors.onSurfaceSecondary)
    Spacer(Modifier.height(8.dp))
    // 先选好这一条要加进哪一边，再输入 / 点候选，位置就在输入框上面，不用往下翻。
    PicaSlidingChipRow(
        options = listOf("包含", "排除"),
        selectedIndex = if (excludeMode) 1 else 0,
        onSelect = { index -> excludeMode = index == 1 },
        textStyle = MiuixTheme.textStyles.footnote1,
        spacing = 8.dp,
    )
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        PicaTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            textStyle = MiuixTheme.textStyles.footnote1,
            placeholder = if (excludeMode) placeholderExclude else placeholderInclude,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add(input) }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        PicaTextButton(onClick = { add(input) }, enabled = input.isNotBlank()) {
            Text(if (excludeMode) "排除" else "包含")
        }
    }
    if (selected.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Text(text = "已包含", style = MiuixTheme.textStyles.footnote2, color = colors.primary)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            selected.forEach { value ->
                PicaInputChip(
                    selected = true,
                    onClick = { onSelectedChange(selected - value) },
                    label = { Text(text = value, style = MiuixTheme.textStyles.footnote1) },
                    trailingIcon = {
                        PicaGlyph(
                            icon = PicaIcon.Close,
                            modifier = Modifier.size(14.dp),
                            tint = colors.onSurfaceSecondary,
                        )
                    },
                )
            }
        }
    }
    if (excluded.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Text(text = "已排除", style = MiuixTheme.textStyles.footnote2, color = colors.error)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            excluded.forEach { value ->
                PicaInputChip(
                    selected = true,
                    onClick = { onExcludedChange(excluded - value) },
                    label = {
                        Text(
                            text = value,
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.error,
                        )
                    },
                    trailingIcon = {
                        PicaGlyph(
                            icon = PicaIcon.Close,
                            modifier = Modifier.size(14.dp),
                            tint = colors.error,
                        )
                    },
                )
            }
        }
    }
    // 快速添加：候选直接点就进当前这一边，输入了字就只留对得上的。
    val typed = input.trim()
    val remaining = suggestions
        .filter { candidate -> (selected + excluded).none { it.equals(candidate, ignoreCase = true) } }
        .filter { candidate -> typed.isEmpty() || candidate.contains(typed, ignoreCase = true) }
        .take(24)
    if (remaining.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (typed.isEmpty()) {
                "点一下加到${if (excludeMode) "排除" else "包含"}："
            } else {
                "匹配「$typed」，点一下加到${if (excludeMode) "排除" else "包含"}："
            },
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceSecondary,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            remaining.forEach { candidate ->
                PicaFilterChip(
                    selected = false,
                    onClick = { add(candidate) },
                    label = { Text(text = candidate, style = MiuixTheme.textStyles.footnote1) },
                )
            }
        }
    } else if (typed.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "列表里没有对得上的，点上面的「${if (excludeMode) "排除" else "包含"}」直接用「$typed」。",
            style = MiuixTheme.textStyles.footnote2,
            color = colors.onSurfaceSecondary,
        )
    }
}
