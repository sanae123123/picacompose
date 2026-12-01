package com.picacompose.ui.home

import com.picacompose.ui.components.PicaDivider
import com.picacompose.ui.components.PicaSurface
import com.picacompose.ui.components.PicaIconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.picacompose.ui.components.PicaDropdownMenu
import com.picacompose.ui.components.PicaDropdownMenuItem
import top.yukonga.miuix.kmp.basic.IconButton
import com.picacompose.ui.theme.SkinTokens
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text
import com.picacompose.ui.components.PicaTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.picacompose.data.ContentFilter
import com.picacompose.data.CustomQuery
import com.picacompose.data.SearchHistory
import com.picacompose.data.matches
import com.picacompose.data.pica
import com.picacompose.ui.components.PicaTextField
import com.picacompose.picaapi.model.ComicSummary
import com.picacompose.picaapi.model.Paged
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 搜索页的状态：输入框里的字、已提交的关键词、排序、结果分页、热搜词。
 *
 * 放在 [HomeShell] 里，退出搜索页去翻详情、再退回来时结果和滚动位置都还在。
 */
@Stable
class SearchState {
    /** 输入框里正在打的字。 */
    var query by mutableStateOf("")
        private set

    /**
     * 这次是从自定义分类点进来的。
     *
     * 词和筛选都是分类里定好的，搜索框摆出来只会诱人去改，干脆不显示。
     */
    var fromCustomCategory by mutableStateOf(false)
        private set

    /** 已经搜过的关键词，空表示还没搜过。多词合并时是拼起来给人看的那一条。 */
    var keyword by mutableStateOf("")
        private set

    /** 这次搜索真正用的条件：搜索框自己搜是一条，自定义分类进来会是好几条。 */
    var queries by mutableStateOf<List<CustomQuery>>(emptyList())
        private set

    /** 排序方式，null 就是服务端原来的顺序（和本子列表那套一样）。 */
    var sort by mutableStateOf<String?>(null)
        private set

    /** 完结筛选。搜索接口没有这个参数，只能拉到结果后在本地筛（见 [pagerFor]）。 */
    var finished by mutableStateOf(ComicFinished.All)
        private set

    /** 标签白名单：多个要同时包含，搜索接口同样不吃，拢在 [pagerFor] 里本地筛。 */
    var tags by mutableStateOf<List<String>>(emptyList())
        private set

    /** 标签黑名单：带这些标签的不要，同样本地筛。 */
    var excludedTags by mutableStateOf<List<String>>(emptyList())
        private set

    /** 分类白名单：只要这些分类，高级搜索直接支持，本地再核一遍。 */
    var categories by mutableStateOf<List<String>>(emptyList())
        private set

    /** 分类黑名单：这些分类不要，服务端没这参数，只能本地筛。 */
    var excludedCategories by mutableStateOf<List<String>>(emptyList())
        private set

    /** 关键词白名单：标题、作者或简介里要带这些词，本地筛。 */
    var keywords by mutableStateOf<List<String>>(emptyList())
        private set

    /** 关键词黑名单：带这些词的本子不要，本地筛。 */
    var excludedKeywords by mutableStateOf<List<String>>(emptyList())
        private set

    /** 当前关键词的结果分页；null 是还没搜。 */
    var pager by mutableStateOf<Pager<ComicSummary>?>(null)
        private set

    /** 服务端下发的热搜词，搜之前先摆一排。 */
    var hotKeywords by mutableStateOf<List<String>>(emptyList())
        private set

    private var hotStarted = false

    /** 进来时要不要自动弹键盘：只有从分类页那颗搜索按钮点开才算。 */
    private var focusPending = false

    fun onQueryChange(text: String) {
        query = text
    }

    /** 从分类页点搜索进来：下一次进搜索页时把光标放进输入框。 */
    fun requestFocus() {
        focusPending = true
    }

    /** 取走「要弹键盘」这个待办，取过一次就清掉。 */
    fun consumeFocusRequest(): Boolean {
        val pending = focusPending
        focusPending = false
        return pending
    }

    /** 提交搜索：同一个词再点一次就当没点，免得白拉一遍。 */
    fun submit(text: String = query) {
        val next = text.trim()
        if (next.isEmpty()) return
        // 搜索框自己搜就一条条件，带上当下选好的排序 / 完结 / 标签。
        submitQueries(
            listOf(
                CustomQuery(
                    next, sort, finished.value, tags, excludedTags, categories, excludedCategories,
                    keywords, excludedKeywords,
                ),
            ),
        )
    }

    /**
     * 多条条件一起搜：每条各拉一页，结果合起来。
     *
     * 自定义分类带好各自筛选进来走这里；搜索框自己搜就一条，少一条分支。
     */
    fun submitQueries(input: List<CustomQuery>, fromCustomCategory: Boolean = false) {
        val clean = input.map { it.copy(keyword = it.keyword.trim()) }
        // 一条条件都没有就当一条「留空」的：进搜索页就能看到全部本子，不用先输点什么。
        val effective = clean.ifEmpty { listOf(CustomQuery("")) }
        query = effective.joinToString(" ") { it.keyword }.trim()
        // 筛选面板只有一个：多条件混着不同筛选时显示第一条，改也是整批改。
        effective.firstOrNull()?.let { head ->
            sort = head.sort
            finished = when (head.finished) {
                true -> ComicFinished.Finished
                false -> ComicFinished.Ongoing
                null -> ComicFinished.All
            }
            tags = head.tags
            excludedTags = head.excludedTags
            categories = head.categories
            excludedCategories = head.excludedCategories
            keywords = head.keywords
            excludedKeywords = head.excludedKeywords
        }
        if (effective == queries && pager != null) {
            // 同一批条件再点一次不算重搜，但「从哪进来的」得跟着换。
            this.fromCustomCategory = fromCustomCategory
            return
        }
        queries = effective
        this.fromCustomCategory = fromCustomCategory
        keyword = query
        effective.firstOrNull { it.keyword.isNotEmpty() }?.let { SearchHistory.add(it.keyword) }
        pager = pagerFor(effective)
    }

    /** 换排序：所有条件跟着改，重搜一遍；没搜过就只记下来，下次提交带上。 */
    fun onSortChange(value: String?) {
        if (value == sort) return
        sort = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(sort = value) }
        pager = pagerFor(queries)
    }

    /**
     * 上次按哪一版内容过滤搜的。
     *
     * 每次重新进搜索页（比如从本子详情退回来）都会问一次，版本没变就不能重搜 ——
     * 一重搜就是个新 Pager，列表会先腾空再转圈，滚到第几页也白翻了。
     */
    private var filteredVersion = ContentFilter.version

    /** 设置里切了内容过滤：同一批条件按新条件重搜一遍，别把旧结果留在屏幕上。 */
    fun reloadForContentFilter() {
        val version = ContentFilter.version
        if (version == filteredVersion) return
        filteredVersion = version
        if (queries.isEmpty() || pager == null) return
        pager = pagerFor(queries)
    }

    /** 关掉搜索页时清空：词、排序、结果都回到刚进来的样子，热搜词留着不用重拉。 */
    fun reset() {
        query = ""
        keyword = ""
        queries = emptyList()
        fromCustomCategory = false
        sort = null
        finished = ComicFinished.All
        tags = emptyList()
        excludedTags = emptyList()
        categories = emptyList()
        excludedCategories = emptyList()
        keywords = emptyList()
        excludedKeywords = emptyList()
        pager = null
        focusPending = false
    }

    /** 换完结筛选，所有条件跟着改。 */
    fun onFinishedChange(value: ComicFinished) {
        if (value == finished) return
        finished = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(finished = value.value) }
        pager = pagerFor(queries)
    }

    /** 换标签筛选，所有条件跟着改。 */
    fun onTagsChange(value: List<String>) {
        if (value == tags) return
        tags = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(tags = value) }
        pager = pagerFor(queries)
    }

    /** 换标签黑名单，所有条件跟着改。 */
    fun onExcludedTagsChange(value: List<String>) {
        if (value == excludedTags) return
        excludedTags = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(excludedTags = value) }
        pager = pagerFor(queries)
    }

    /** 换分类白名单，所有条件跟着改。 */
    fun onCategoriesChange(value: List<String>) {
        if (value == categories) return
        categories = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(categories = value) }
        pager = pagerFor(queries)
    }

    /** 换分类黑名单，所有条件跟着改。 */
    fun onExcludedCategoriesChange(value: List<String>) {
        if (value == excludedCategories) return
        excludedCategories = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(excludedCategories = value) }
        pager = pagerFor(queries)
    }

    /** 换关键词白名单，所有条件跟着改。 */
    fun onKeywordsChange(value: List<String>) {
        if (value == keywords) return
        keywords = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(keywords = value) }
        pager = pagerFor(queries)
    }

    /** 换关键词黑名单，所有条件跟着改。 */
    fun onExcludedKeywordsChange(value: List<String>) {
        if (value == excludedKeywords) return
        excludedKeywords = value
        if (queries.isEmpty()) return
        queries = queries.map { it.copy(excludedKeywords = value) }
        pager = pagerFor(queries)
    }

    /**
     * 一次搜索的分页。
     *
     * 搜索接口不吃完结和标签，所以这两样交给 [Pager] 的 filter 在本地筛；页数、总数
     * 仍按服务端那套走，一页筛得只剩几条时会自己接着往下翻，不会一屏见底。
     */
    private fun pagerFor(conditions: List<CustomQuery>): Pager<ComicSummary> {
        // 条件自己的完结 / 标签在 load 里按条筛，内容过滤是全局开关，交给 Pager 的 filter，
        // 这样筛得太狠时它还会自己多翻几页。
        val filter: (ComicSummary) -> Boolean = { ContentFilter.allows(it) }
        return Pager(
            load = { page ->
                // 每条条件各要第 page 页，筛完再拼。某条喷了就拿空的顶上，
                // 不能让一条挂掉把整页都拖没。
                val groups = conditions.map { condition ->
                    val paged = catchingLoad {
                        if (condition.keyword.isEmpty()) {
                            // 不填词就是「全部本子」：走普通列表接口，排序和完结照样带上。
                            pica.comics.list(
                                page = page,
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
                                page = page,
                            )
                        }
                    }.getOrDefault(Paged())
                    Paged(
                        total = paged.total,
                        limit = paged.limit,
                        page = page,
                        pages = paged.pages,
                        docs = paged.docs.filter { condition.matches(it) },
                    )
                }
                Paged(
                    total = groups.sumOf { it.total },
                    limit = groups.firstOrNull()?.limit ?: 0,
                    page = page,
                    pages = groups.maxOfOrNull { it.pages } ?: 0,
                    docs = groups.flatMap { it.docs },
                )
            },
            itemKey = { it.id },
            filter = filter,
        )
    }

    /** 热搜词只问一次，没拿到就不摆那一块，不挡搜索。 */
    suspend fun ensureHotKeywords() {
        if (hotStarted) return
        hotStarted = true
        hotKeywords = catchingLoad { pica.meta.keywords() }.getOrDefault(emptyList())
    }
}

@Composable
fun rememberSearchState(): SearchState = remember { SearchState() }

/**
 * 搜索页：整页容器和本子列表一样（[PageScaffold]），顶栏也会跟着滚动自动收起 / 展开。
 *
 * 顶栏还是那套：返回 / 标题 / 共几本 / 汉堡（跳页 + 排序方式），下面多一行搜索框。
 * 没搜的时候摆一排热搜词，点一个直接搜；结果沿用分类列表那一行本子，滚到底接着续页。
 */
@Composable
fun SearchContent(
    state: SearchState = rememberSearchState(),
    listState: LazyListState = rememberLazyListState(),
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 点一本就打开详情页；第二个参数是这一行的变形 key。 */
    onOpenComic: (ComicSummary, String) -> Unit = { _, _ -> },
    comicRowModifier: @Composable (String) -> Modifier = { Modifier },
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var menuOpen by remember { mutableStateOf(false) }
    var showJump by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    val pager = state.pager

    LaunchedEffect(state) { state.ensureHotKeywords() }
    // 设置里切了「只看无 H」：现在这页结果按新条件重拉。
    LaunchedEffect(ContentFilter.version) { state.reloadForContentFilter() }
    // 等整页淡进来再弹键盘，不然跟变形动画挤在一起。
    // 从本子详情退回搜索页时不弹：那时候要接着看刚才的结果，不该再顶一层键盘上来。
    LaunchedEffect(Unit) {
        if (!state.consumeFocusRequest()) return@LaunchedEffect
        delay(240)
        runCatching { focus.requestFocus() }
    }

    // 这里只管补拉第一页；回顶挪到 [HomeShell] 了——从详情退回来时这个页面会重建，
    // 在这儿滚会把刚翻到的位置冲掉。
    LaunchedEffect(pager) {
        if (pager == null) return@LaunchedEffect
        if (pager.items.isEmpty()) pager.loadNext()
    }

    // 滚到离底部还剩几条就续页。
    LaunchedEffect(listState, pager) {
        if (pager == null) return@LaunchedEffect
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

    // 本地过滤可能把整整一页都筛掉：这时列表是空的、也滚不动，得自己接着翻下一页，
    // 不然会停在「没搜到」上，其实后面还有。
    LaunchedEffect(listState, pager) {
        if (pager == null) return@LaunchedEffect
        snapshotFlow { pager.items.isEmpty() to (pager.hasMore && !pager.loading && pager.error == null) }
            .distinctUntilChanged()
            .collect { (empty, canLoad) ->
                if (empty && canLoad) pager.loadNext()
            }
    }

    // 一轮拉满 10 页还凑不够一屏时（筛得太狠），列表滚不动、也没地方触发续页。
    // 这里接着补，不然底部就空在那里，既不转圈也不说「到底了」。
    LaunchedEffect(pager) {
        snapshotFlow { pager?.let { it.starved && !it.loading } == true }
            .collect { ready ->
                if (ready) {
                    delay(250)
                    pager?.loadNext()
                }
            }
    }

    val submit: (String?) -> Unit = { text ->
        state.submit(text ?: state.query)
        keyboard?.hide()
    }
    // 下拉刷新 = 拿同一个词重搜一遍（和本子列表的刷新一个意思）。
    val refresh: (suspend () -> Unit)? = if (pager == null) null else ({ pager.reloadFirstPage() })

    PageScaffold(
        state = listState,
        modifier = modifier.fillMaxSize().imePadding(),
        onRefresh = refresh,
        header = {
            Column(Modifier.fillMaxWidth()) {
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
                        PageHeader(title = "搜索")
                    }
                    if (pager != null && pager.total > 0) {
                        Text(
                            text = if (state.tags.isEmpty() && state.excludedTags.isEmpty()) {
                                "${compactCount(pager.total)} 本"
                            } else {
                                "已筛 ${pager.items.size} 本"
                            },
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceSecondary,
                        )
                    }
                    // 筛选：排序方式 + 完结状态。完结是拿回来后在本地筛的（搜索接口不吃这个参数）。
                    PicaIconButton(
                        onClick = { showFilter = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        PicaGlyph(
                            icon = PicaIcon.Filter,
                            modifier = Modifier.size(22.dp),
                            tint = if (state.finished == ComicFinished.All &&
                                state.tags.isEmpty() && state.excludedTags.isEmpty()
                            ) {
                                colors.onBackground
                            } else {
                                colors.primary
                            },
                        )
                    }
                    // 汉堡菜单：跳页 + 排序方式，和本子列表里那颗一样。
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
                                enabled = pager != null,
                                leadingIcon = {
                                    PicaGlyph(
                                        icon = PicaIcon.ArrowRight,
                                        modifier = Modifier.size(18.dp),
                                        tint = colors.onSurfaceSecondary,
                                    )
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
                                        if (option.value == state.sort) {
                                            PicaGlyph(PicaIcon.Check, Modifier.size(18.dp), colors.primary)
                                        }
                                    },
                                    onClick = {
                                        menuOpen = false
                                        state.onSortChange(option.value)
                                    },
                                )
                            }
                        }
                    }
                }
                // 搜索框：回车 / 键盘上的搜索键 / 右边那颗「搜索」都行。
                // 从自定义分类进来就整行不摆：词是分类定好的，改了就不是这个分类了。
                if (!state.fromCustomCategory) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PicaTextField(
                            value = state.query,
                            onValueChange = state::onQueryChange,
                            modifier = Modifier.weight(1f).focusRequester(focus),
                            placeholder = "搜本子：标题、作者",
                            singleLine = true,
                            cornerRadius = 999.dp,
                            textStyle = MiuixTheme.textStyles.body1,
                            leadingIcon = {
                                PicaGlyph(
                                    icon = PicaIcon.Search,
                                    modifier = Modifier.size(20.dp),
                                    tint = colors.onSurfaceSecondary,
                                )
                            },
                            trailingIcon = {
                                if (state.query.isNotEmpty()) {
                                    PicaIconButton(onClick = { state.onQueryChange("") }) {
                                        PicaGlyph(
                                            icon = PicaIcon.Close,
                                            modifier = Modifier.size(18.dp),
                                            tint = colors.onSurfaceSecondary,
                                        )
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submit(null) }),
                        )
                        Spacer(Modifier.width(4.dp))
                        PicaTextButton(onClick = { submit(null) }) {
                            Text("搜索", style = MiuixTheme.textStyles.button)
                        }
                    }
                }
            }
        },
    ) {
        if (pager == null) {
            item(key = "search-hot") {
                HotKeywordPanel(state = state, onSubmit = submit)
            }
        } else {
            if (pager.items.isEmpty()) {
                item(key = "search-state") {
                    when {
                        pager.error != null -> FailedBlock(pager.error.orEmpty()) {
                            scope.launch { pager.retry() }
                        }

                        pager.loading -> LoadingBlock("正在搜…")
                        // 本地筛掉了也是这个空态，说清楚是筛选的问题还是词的问题。
                        state.finished == ComicFinished.All && state.tags.isEmpty() -> EmptyBlock("没搜到，换个词试试")
                        else -> EmptyBlock("这个筛选下没搜到，换个条件试试")
                    }
                }
            }
            items(count = pager.items.size, key = { pager.items[it].id }) { index ->
                val comic = pager.items[index]
                val rowKey = "searchComic-${comic.id}"
                ComicListRow(
                    comic = comic,
                    onClick = { onOpenComic(comic, rowKey) },
                    modifier = comicRowModifier(rowKey),
                )
            }
            if (pager.items.isNotEmpty()) {
                item(key = "search-footer") {
                    ListFooter(
                        loading = pager.loading,
                        error = pager.error,
                        hasMore = pager.hasMore,
                        onRetry = { scope.launch { pager.retry() } },
                    )
                }
            }
        }
    }

    if (showFilter) {
        // 候选标签拿这次结果里出现过的凑，跟本子列表一个路子。
        val tagSuggestions = remember(showFilter, pager) {
            pager?.items.orEmpty()
                .flatMap { it.tags }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key }
                .take(40)
        }
        ComicFilterDialog(
            sort = state.sort,
            finished = state.finished,
            tags = state.tags,
            excludedTags = state.excludedTags,
            categories = state.categories,
            excludedCategories = state.excludedCategories,
            keywords = state.keywords,
            excludedKeywords = state.excludedKeywords,
            tagSuggestions = tagSuggestions,
            onApply = { newSort, newFinished, newTags, newExcluded, newCategories, newExcludedCategories,
                newKeywords, newExcludedKeywords ->
                showFilter = false
                state.onSortChange(newSort)
                state.onFinishedChange(newFinished)
                state.onTagsChange(newTags)
                state.onExcludedTagsChange(newExcluded)
                state.onCategoriesChange(newCategories)
                state.onExcludedCategoriesChange(newExcludedCategories)
                state.onKeywordsChange(newKeywords)
                state.onExcludedKeywordsChange(newExcludedKeywords)
            },
            onDismiss = { showFilter = false },
        )
    }

    if (showJump && pager != null) {
        PagerJumpDialog(
            pager = pager,
            onDismiss = { showJump = false },
            onJumped = { scope.launch { listState.scrollToItem(0) } },
        )
    }
}

/** 还没搜时的那一块：热搜词 + 搜索历史 + 一句提示。放在列表当第一项，滚动交给外面的容器。 */
@Composable
private fun HotKeywordPanel(
    state: SearchState,
    onSubmit: (String?) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (state.hotKeywords.isNotEmpty()) {
            Text(
                text = "大家都在搜",
                style = MiuixTheme.textStyles.title4,
                color = colors.onBackground,
            )
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.hotKeywords.forEach { word ->
                    HotKeywordChip(text = word, onClick = { onSubmit(word) })
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        if (SearchHistory.words.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "搜索历史",
                    style = MiuixTheme.textStyles.title4,
                    color = colors.onBackground,
                    modifier = Modifier.weight(1f),
                )
                PicaTextButton(onClick = { SearchHistory.clear() }) {
                    Text("清空", style = MiuixTheme.textStyles.footnote1)
                }
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchHistory.words.forEach { word ->
                    HotKeywordChip(text = word, onClick = { onSubmit(word) })
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        Text(
            text = "输入关键词，按键盘上的搜索键就能找本子；标题和作者都能搜。",
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceSecondary,
        )
    }
}

/** 一颗热搜词：圆角小胶囊，点一下就拿它去搜。 */
@Composable
private fun HotKeywordChip(text: String, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    PicaSurface(
        shape = RoundedCornerShape(SkinTokens.chipRadius),
        color = colors.tertiaryContainer,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

