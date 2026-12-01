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
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.picacompose.data.CustomQuery
import com.picacompose.data.FilterPreset
import com.picacompose.data.FilterPresets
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
    /** 关键词白名单：标题、作者或简介里得带这些词，全在本地筛。 */
    keywords: List<String> = emptyList(),
    onKeywordsChange: (List<String>) -> Unit = {},
    /** 关键词黑名单：带这些词的本子不要。 */
    excludedKeywords: List<String> = emptyList(),
    onExcludedKeywordsChange: (List<String>) -> Unit = {},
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
                val countText = if (
                    tags.isEmpty() && excludedTags.isEmpty() &&
                    keywords.isEmpty() && excludedKeywords.isEmpty() &&
                    !ContentFilter.enabled
                ) {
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
            keywords = keywords,
            excludedKeywords = excludedKeywords,
            tagSuggestions = tagSuggestions,
            onApply = { newSort, newFinished, newTags, newExcluded, newCategories, newExcludedCategories,
                newKeywords, newExcludedKeywords ->
                showFilter = false
                onSortChange(newSort)
                onFinishedChange(newFinished)
                onTagsChange(newTags)
                onExcludedTagsChange(newExcluded)
                onCategoriesChange(newCategories)
                onExcludedCategoriesChange(newExcludedCategories)
                onKeywordsChange(newKeywords)
                onExcludedKeywordsChange(newExcludedKeywords)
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
    onApply: (
        String?, ComicFinished,
        List<String>, List<String>,
        List<String>, List<String>,
        List<String>, List<String>,
    ) -> Unit,
    onDismiss: () -> Unit,
    categories: List<String> = emptyList(),
    excludedCategories: List<String> = emptyList(),
    categorySuggestions: List<String> = emptyList(),
    keywords: List<String> = emptyList(),
    excludedKeywords: List<String> = emptyList(),
    keywordSuggestions: List<String> = emptyList(),
) {
    val colors = MiuixTheme.colorScheme
    val pop = rememberDialogPop(onDismiss)
    var draftSort by remember { mutableStateOf(sort) }
    var draftFinished by remember { mutableStateOf(finished) }
    var draftTags by remember { mutableStateOf(tags) }
    var draftExcluded by remember { mutableStateOf(excludedTags) }
    var draftCategories by remember { mutableStateOf(categories) }
    var draftExcludedCategories by remember { mutableStateOf(excludedCategories) }
    var draftKeywords by remember { mutableStateOf(keywords) }
    var draftExcludedKeywords by remember { mutableStateOf(excludedKeywords) }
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
            // 不排序：服务端给的顺序就是分类页那个顺序（热的排前面），按名字重排反而乱。
            // 之前这里 sorted() 过，中文按 Unicode 排完「百合花園」从第 12 掉到第 25，
            // 再被候选的 take(24) 一砍就整个没了 —— 分类根本没多少个，别动顺序。
    }
    val categoryOptions = categorySuggestions.ifEmpty { fetchedCategories }
    // 预设面板：跟筛选面板并存的一个小弹窗，点「预设」打开。
    var presetPanelOpen by remember { mutableStateOf(false) }
    // 长按预设进来编辑时记着改的是哪条；为空就是普通的「新建」流程。
    var editingPreset by remember { mutableStateOf<String?>(null) }
    // 当前草稿正好等于哪条预设。改过任意一项就不再算「套着预设」，
    // 按钮跟着变回去 —— 不然改了条件按钮还亮着，反而误导。
    val appliedPreset = FilterPresets.items.firstOrNull { preset ->
        // 默认规则不当「套用的预设」算：它就是个基线，按钮上老挂着「预设 · 默认规则」
        // 反而像一直在用一个特别的东西，其实什么都没多筛。
        preset.name != FilterPresets.DEFAULT_NAME &&
            preset.query.sort == draftSort &&
            preset.query.finished == draftFinished.value &&
            preset.query.tags == draftTags &&
            preset.query.excludedTags == draftExcluded &&
            preset.query.categories == draftCategories &&
            preset.query.excludedCategories == draftExcludedCategories &&
            preset.query.keywords == draftKeywords &&
            preset.query.excludedKeywords == draftExcludedKeywords
    }

    PicaAlertDialog(
        onDismissRequest = {
            // 点外面或者按返回键退出，编辑态也要清 —— 不清的话下次打开还在「编辑 XXX」，
            // 看着像这层没关干净。
            editingPreset = null
            pop.dismiss()
        },
        modifier = pop.modifier,
        title = {
            Column {
                Text(
                    text = if (editingPreset != null) "编辑「$editingPreset」" else "筛选",
                    style = MiuixTheme.textStyles.title4,
                )
                if (editingPreset != null) {
                    Text(
                        text = "改完点「保存修改」，这条预设置会被一起更新",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                }
            }
        },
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
                    // 分类一共三十几个，全给出来；标签那个默认 24 的上限不该套在这儿。
                    maxSuggestions = Int.MAX_VALUE,
                )
                Spacer(Modifier.height(16.dp))
                FilterTokenSection(
                    title = "关键词筛选",
                    hint = "看标题、作者和简介里的字，标签和分类管不到的词用这儿。多个词是「都要有」，不分大小写。",
                    placeholderInclude = "输入要包含的词",
                    placeholderExclude = "输入要排除的词",
                    suggestions = keywordSuggestions,
                    selected = draftKeywords,
                    excluded = draftExcludedKeywords,
                    onSelectedChange = { draftKeywords = it },
                    onExcludedChange = { draftExcludedKeywords = it },
                )


            }
        },
        confirmButton = {
            PicaTextButton(onClick = {
                editingPreset?.let { name ->
                    // 编辑态：改完的这套写回原来那条，位置不动。
                    FilterPresets.update(
                        name,
                        CustomQuery(
                            keyword = "",
                            sort = draftSort,
                            finished = draftFinished.value,
                            tags = draftTags,
                            excludedTags = draftExcluded,
                            categories = draftCategories,
                            excludedCategories = draftExcludedCategories,
                            keywords = draftKeywords,
                            excludedKeywords = draftExcludedKeywords,
                        ),
                    )
                    editingPreset = null
                }
                onApply(
                    draftSort,
                    draftFinished,
                    draftTags,
                    draftExcluded,
                    draftCategories,
                    draftExcludedCategories,
                    draftKeywords,
                    draftExcludedKeywords,
                )
            }) { Text(if (editingPreset != null) "保存修改" else "应用") }
        },
        dismissButton = {
            PicaTextButton(
                onClick = {
                    editingPreset = null
                    pop.dismiss()
                },
            ) { Text("取消") }
        },
        leadingButton = {
            PicaTextButton(onClick = { presetPanelOpen = true }) {
                // 套着哪条预设就把名字写在按钮上，只换文字，颜色字重都跟别的按钮一样。
                Text(
                    text = appliedPreset?.let { "预设 · " + it.name.take(6) } ?: "预设",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )

    if (!presetPanelOpen) return
    var presetName by remember { mutableStateOf("") }
    // 多选模式：勾几条一起套，条件是并集。默认还是「点一条就用一条」。
    var multiSelect by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }

    val haptic = LocalHapticFeedback.current

    fun finishedOf(value: Boolean?): ComicFinished =
        ComicFinished.entries.firstOrNull { it.value == value } ?: ComicFinished.All

    fun applyQuery(query: CustomQuery) {
        draftSort = query.sort
        draftFinished = finishedOf(query.finished)
        draftTags = query.tags
        draftExcluded = query.excludedTags
        draftCategories = query.categories
        draftExcludedCategories = query.excludedCategories
        draftKeywords = query.keywords
        draftExcludedKeywords = query.excludedKeywords
    }

    /**
     * 当前这套条件里是不是已经含着这条预设的全部要求。
     *
     * 用来进多选时预勾 —— 合并取的是并集，所以「含着」就是「勾上它也不会变」。
     * 排序和完结不比：合并时本来就不看它们，从这儿也算不出个确定的答案。
     */
    fun coversCurrent(preset: FilterPreset): Boolean {
        val want = preset.query
        val hasAny = want.tags.isNotEmpty() || want.excludedTags.isNotEmpty() ||
            want.categories.isNotEmpty() || want.excludedCategories.isNotEmpty() ||
            want.keywords.isNotEmpty() || want.excludedKeywords.isNotEmpty()
        // 一条空预设什么都满足，不能让它被预勾上，否则一进多选满屏都是勾。
        if (!hasAny) return false
        val current = CustomQuery(
            keyword = "",
            tags = draftTags,
            excludedTags = draftExcluded,
            categories = draftCategories,
            excludedCategories = draftExcludedCategories,
            keywords = draftKeywords,
            excludedKeywords = draftExcludedKeywords,
        )
        fun contains(select: (CustomQuery) -> List<String>): Boolean =
            select(want).all { item ->
                select(current).any { it.equals(item, ignoreCase = true) }
            }
        return contains { it.tags } &&
            contains { it.excludedTags } &&
            contains { it.categories } &&
            contains { it.excludedCategories } &&
            contains { it.keywords } &&
            contains { it.excludedKeywords }
    }

    /**
     * 把勾中的几条并成一套。
     *
     * 四组列表取并集 —— 两条预设各排各的标签，合起来就是都排。排序和完结没法并，
     * 取第一条有值的：它们本来就是「顺带存下来」的，拿来合并时不该互相打架。
     */
    fun mergePicked(): CustomQuery? {
        val chosen = FilterPresets.items.filter { it.name in picked }
        if (chosen.isEmpty()) return null
        fun allOf(select: (CustomQuery) -> List<String>): List<String> =
            chosen.flatMap { select(it.query) }.distinctBy { it.lowercase() }
        return CustomQuery(
            keyword = "",
            sort = chosen.firstNotNullOfOrNull { it.query.sort },
            finished = chosen.firstNotNullOfOrNull { it.query.finished },
            tags = allOf { it.tags },
            excludedTags = allOf { it.excludedTags },
            categories = allOf { it.categories },
            excludedCategories = allOf { it.excludedCategories },
            keywords = allOf { it.keywords },
            excludedKeywords = allOf { it.excludedKeywords },
        )
    }
    PicaAlertDialog(
        onDismissRequest = { presetPanelOpen = false },
        title = { Text("筛选预设") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                // 先把当前这套存下来：输入框和「保存」挨一行，省得再点开一层。
                Text(
                    text = "以当前过滤配置创建一个新预设",
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PicaTextField(
                        value = presetName,
                        onValueChange = { presetName = it },
                        placeholder = "给当前条件起个名",
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    PicaTextButton(
                        onClick = {
                            FilterPresets.add(
                                presetName,
                                CustomQuery(
                                    keyword = "",
                                    sort = draftSort,
                                    finished = draftFinished.value,
                                    tags = draftTags,
                                    excludedTags = draftExcluded,
                                    categories = draftCategories,
                                    excludedCategories = draftExcludedCategories,
                                    keywords = draftKeywords,
                                    excludedKeywords = draftExcludedKeywords,
                                ),
                            )
                            presetName = ""
                        },
                        enabled = presetName.isNotBlank(),
                    ) { Text("保存") }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "点一条直接用；长按可以改它的条件（「默认规则」能改，其余内置的不行）",
                    style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceSecondary,
                )
                Spacer(Modifier.height(6.dp))
                if (FilterPresets.items.isEmpty()) {
                    Text(
                        text = "还没有预设。起个名字点「保存」，当前这套条件就记下来了。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                }
                FilterPresets.items.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 长按改条件：把那条灌进筛选面板，改完直接写回原来那条。
                            // 内置的不给改，连震动都不响 —— 按下去没反应才是明确的「不行」。
                            .combinedClickable(
                                onLongClick = if (
                                    multiSelect ||
                                    (preset.builtin && preset.name != FilterPresets.DEFAULT_NAME)
                                ) {
                                    null
                                } else {
                                    {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        applyQuery(preset.query)
                                        editingPreset = preset.name
                                        presetPanelOpen = false
                                    }
                                },
                            ) {
                                if (multiSelect) {
                                    picked = if (preset.name in picked) {
                                        picked - preset.name
                                    } else {
                                        picked + preset.name
                                    }
                                } else {
                                    applyQuery(preset.query)
                                    presetPanelOpen = false
                                }
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(text = preset.name, style = MiuixTheme.textStyles.main)
                            Text(
                                text = presetSummary(preset.query),
                                style = MiuixTheme.textStyles.footnote1,
                                color = colors.onSurfaceSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // 多选时这里换成一个勾 —— 未选中的用同一个图标调淡，
                        // 比另找一个「空框」图标更像一套东西。
                        if (multiSelect) {
                            PicaGlyph(
                                icon = PicaIcon.Check,
                                modifier = Modifier.size(18.dp),
                                tint = if (preset.name in picked) {
                                    colors.primary
                                } else {
                                    colors.onSurfaceSecondary.copy(alpha = 0.25f)
                                },
                            )
                        } else if (preset.name == FilterPresets.DEFAULT_NAME) {
                            // 默认规则能改不能删，标记单独给 —— 写「内置」会让人以为跟下面几条一样锁着。
                            Text(
                                text = "默认",
                                style = MiuixTheme.textStyles.footnote2,
                                color = colors.onSurfaceSecondary,
                            )
                        } else if (preset.builtin) {
                            // 出厂自带的不给删：留着当参照，也是「官方那套屏蔽」的落地版本。
                            Text(
                                text = "内置",
                                style = MiuixTheme.textStyles.footnote2,
                                color = colors.onSurfaceSecondary,
                            )
                        } else {
                            PicaIconButton(onClick = { FilterPresets.remove(preset.name) }) {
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
            if (multiSelect) {
                // 勾了几条就并几条，并完直接生效 —— 跟点单条那条一样，选完就走。
                PicaTextButton(
                    onClick = {
                        val merged = mergePicked()
                        if (merged != null) {
                            presetPanelOpen = false
                            applyQuery(merged)
                            onApply(
                                merged.sort,
                                finishedOf(merged.finished),
                                merged.tags,
                                merged.excludedTags,
                                merged.categories,
                                merged.excludedCategories,
                                merged.keywords,
                                merged.excludedKeywords,
                            )
                        }
                    },
                    enabled = picked.isNotEmpty(),
                ) { Text(if (picked.isEmpty()) "合并套用" else "合并 ${picked.size} 条") }
            } else {
                PicaTextButton(onClick = { presetPanelOpen = false }) { Text("关闭") }
            }
        },
        leadingButton = {
            PicaTextButton(
                onClick = {
                    multiSelect = !multiSelect
                    picked = if (multiSelect) {
                        // 进来先照当前条件对一遍：已经整套在用的那几条先勾上，
                        // 一打开就知道现在这堆条件是哪几条并出来的。
                        FilterPresets.items.filter(::coversCurrent).map { it.name }.toSet()
                    } else {
                        emptySet()
                    }
                },
            ) { Text(if (multiSelect) "退出多选" else "多选") }
        },
        dismissButton = {
            // 不用这套了：条件一并清掉，跟手动把筛选面板里每一项都删干净是一回事。
            // 清完直接生效（onApply 里会把外层面板也收掉）—— 只清草稿的话旧结果还挂在
            // 屏幕上，看着像按钮没反应。
            PicaTextButton(onClick = {
                presetPanelOpen = false
                val base = FilterPresets.defaultQuery
                onApply(
                    base.sort,
                    finishedOf(base.finished),
                    base.tags,
                    base.excludedTags,
                    base.categories,
                    base.excludedCategories,
                    base.keywords,
                    base.excludedKeywords,
                )
            }) { Text("不使用") }
        },
    )
}

/** 预设那一行底下的摘要：把六项条件说成一句话，太长就截。 */
private fun presetSummary(query: CustomQuery): String {
    val parts = buildList {
        ComicSort.entries.firstOrNull { it.value == query.sort }?.let { add(it.label) }
        ComicFinished.entries.firstOrNull { it.value == query.finished }
            ?.takeIf { it != ComicFinished.All }
            ?.let { add(it.label) }
        if (query.tags.isNotEmpty()) add("含 ${query.tags.size} 个标签")
        if (query.excludedTags.isNotEmpty()) add("排 ${query.excludedTags.size} 个标签")
        if (query.categories.isNotEmpty()) add("含 ${query.categories.size} 个分类")
        if (query.excludedCategories.isNotEmpty()) add("排 ${query.excludedCategories.size} 个分类")
        if (query.keywords.isNotEmpty()) add("含 ${query.keywords.size} 个词")
        if (query.excludedKeywords.isNotEmpty()) add("排 ${query.excludedKeywords.size} 个词")
    }
    return if (parts.isEmpty()) "不筛，全部" else parts.joinToString(" · ")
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
/** 候选超过这个数才给「展开」按钮：再少的话两行装得下，按钮点了也没变化。 */
private const val FOLD_THRESHOLD = 6

@OptIn(ExperimentalLayoutApi::class)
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
    /** 候选最多列几个。标签动辄上千，得截；分类统共三十来个，全列。 */
    maxSuggestions: Int = 24,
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
        .take(maxSuggestions)
    // 候选可能几十个，默认只铺两行；展开状态跟着输入词走，重新打了字就收回去。
    var expanded by remember(typed) { mutableStateOf(false) }
    // 行数本身做动画：2 行一格格涨到装下全部，看着是一排排铺开。
    // 直接用 Int.MAX_VALUE 当目标是错的 —— 插值一步就窜到底，等于没有动画。
    // 拿候选个数当上界（每个至少占一行）就够，多了也到不了。
    val targetLines = if (expanded) remaining.size.coerceAtLeast(2) else 2
    val animatedLines by animateIntAsState(
        targetValue = targetLines,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "candidateFold",
    )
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
            // 只管裁到两行。展开按钮不放在 FlowRow 里 —— 塞进 overflow 指示器的话，
            // 第二行一满它就被挤到第三行单独待着，看着像个跑错位置的胶囊，很不显眼。
            maxLines = animatedLines,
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
        // 展开按钮单独占一行，右对齐，主色。候选只有几个的时候两行本来就装得下，
        // 这时不给按钮，免得点了一下什么都不变。
        if (remaining.size > FOLD_THRESHOLD) {
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                PicaTextButton(onClick = { expanded = !expanded }) {
                    Text(
                        text = if (expanded) "收起" else "展开全部（${remaining.size} 个）",
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.primary,
                    )
                }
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
