package com.picacompose.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import com.picacompose.data.SavedAccount
import com.picacompose.ui.components.PicaScaffold
import com.picacompose.ui.skin.BottomBarTab
import com.picacompose.ui.skin.SkinRegistry
import com.picacompose.ui.skin.renderer
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.material3.Icon as Md3Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar as Md3NavigationBar
import androidx.compose.material3.NavigationBarItem as Md3NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Text
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.PredictiveBackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.picacompose.data.pica
import com.picacompose.picaapi.model.ComicSummary
import com.picacompose.picaapi.model.UserProfile
import com.picacompose.data.FilterPresets
import com.picacompose.data.ContentFilter
import com.picacompose.data.HelpPages
import com.picacompose.data.LocalHttpServer
import com.picacompose.data.NoticeUnread
import com.picacompose.data.keepImageIpsFresh
import com.picacompose.data.refreshImageHost
import com.picacompose.data.hitsKeyword
import com.picacompose.ui.components.PicaToast
import com.picacompose.ui.components.PicaBackdrop
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.vector
import com.picacompose.ui.components.overlayBounds
import com.picacompose.ui.components.PicaAlertDialog
import com.picacompose.ui.components.PicaTextButton
import com.picacompose.ui.components.WebPageContent
import com.picacompose.ui.components.rememberDialogPop
import com.picacompose.ui.components.WebViewController
import com.picacompose.ui.components.rememberWebViewController
import com.picacompose.ui.components.overlayPageFade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 从按钮长出来的整屏页面。 */
private enum class OverlayPage {
    None, Messages, Forum, Leaderboard, Web, Comics, TagComics, Detail, Random, Reader, Search,
    Favorites, MyComments, ReadHistory, Downloads, EditProfile, GameDetail,
    // 设置里的七个子页共用这一层，具体是哪一类看 settingsPageId。
    SettingsSub,
}

/** 详情页栈里的一层：从哪一本、以什么 key 点进来的、退出去要回哪儿。 */
private data class DetailEntry(
    val comicId: String,
    val title: String,
    val key: String,
    val returnOrdinal: Int,
)

/** 变形动画要配对用的 key：源（按钮/卡片）和目标（整页）必须一致。 */
private val OverlayPage.sharedKey: String
    get() = when (this) {
        OverlayPage.Messages -> "messagesCard"
        OverlayPage.SettingsSub -> "settingsSub"
        OverlayPage.Forum -> "forumTile"
        OverlayPage.Leaderboard -> "leaderboardTile"
        // 网页整页的 key 跟着具体磁贴走，这里只是兜底。
        OverlayPage.Web -> "webPage"
        OverlayPage.Comics -> "comicsPage"
        // 标签结果页的 key 跟着点的那块标签走，这里只是兜底。
        OverlayPage.TagComics -> "comicsPage"
        // 详情页的 key 跟着点的那一本走，这里只是兜底。
        OverlayPage.Detail -> "comicDetail"
        OverlayPage.Random -> "randomTile"
        // 阅读器的 key 跟着点的那一话走，这里只是兜底。
        OverlayPage.Reader -> "episode"
        // 搜索从分类页顶栏那颗按钮长出来，源和目标都用这个 key。
        OverlayPage.Search -> "searchPage"
        OverlayPage.Favorites -> "favoritesCard"
        OverlayPage.MyComments -> "myCommentsCard"
        OverlayPage.ReadHistory -> "readHistoryCard"
        OverlayPage.Downloads -> "downloadsCard"
        // 从「我的」右上角那颗按钮长成整页。
        OverlayPage.EditProfile -> "editProfileButton"
        // 游戏详情的 key 跟着点的那一张卡走，这里只是兜底。
        OverlayPage.GameDetail -> "gameDetail"
        OverlayPage.None -> "mainShell"
    }

/**
 * 登录之后的壳：底部五个入口 + 对应内容。
 *
 * 页面用一个横向 pager 装：点底部栏滑过去，左右拖动也能翻页，翻页动画由 pager 自己带。
 * 各页自己管滚动和内边距，这里只负责切换和底部栏。
 *
 * 消息页、留言板是「点按钮打开的整页」：用 SharedTransitionLayout 的容器变形，
 * 从卡片 / 磁贴那一块长成整屏（盖住底部栏），返回时缩回原处。
 */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalComposeUiApi::class)
@Composable
fun HomeShell(
    profile: UserProfile,
    onSignOut: () -> Unit,
    onSwitchAccount: suspend (SavedAccount) -> Boolean = { false },
    onRefreshProfile: suspend () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val darkTheme = isSystemInDarkTheme()
    // 官方 App 启动时会拉一次 /init，里面带图片服务器地址；拼图片地址时优先用它，
    // 因为官方图床域名在很多网络上会解析到错的 IP。
    LaunchedEffect(Unit) { refreshImageHost() }
    LaunchedEffect(Unit) { keepImageIpsFresh() }
    val tabs = HomeTab.entries
    var savedIndex by rememberSaveable { mutableStateOf(0) }
    val pagerState = rememberPagerState(initialPage = savedIndex, pageCount = { tabs.size })
    // 选中哪一栏只在底部栏里读（见 [PicaNavigationBar]）：这里一旦读 pagerState.currentPage，
    // 每换一次页整个主界面连同两页内容都要重组一遍，横滑的时候就是这么卡的。
    // 进程被杀掉再回来还能停在原来那一栏。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { savedIndex = it }
    }
    // 登录时拉到的那份资料会一直用到下次登录，签到状态早就过期了；
    // 每次进「我的」都重拉一次，才不会出现「刚签到过、再进来又显示未签到」。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (tabs[page.coerceIn(tabs.indices)] == HomeTab.Mine) onRefreshProfile()
            }
    }
    // 叠在主页上的两级整页：消息（从首页卡片开）、留言板（从分类磁贴开）。
    var overlayOrdinal by rememberSaveable { mutableStateOf(OverlayPage.None.ordinal) }
    // 设置子页开的是哪一类：设置主页那七行各自一个变形 key，靠这个知道该画哪一页。
    var settingsPageId by rememberSaveable { mutableStateOf(SettingsPageId.Appearance.name) }
    // 分类里 isWeb 的条目：点开哪个就把它的标题 / 地址 / 变形 key 记下来。
    var webKey by rememberSaveable { mutableStateOf("webPage") }
    var webTitle by rememberSaveable { mutableStateOf("") }
    var webUrl by rememberSaveable { mutableStateOf("") }
    // 哔咔的开屏广告：分类页那几块磁贴点开弹一次。
    var splashAdOpen by rememberSaveable { mutableStateOf(false) }
    // 本子列表：查询用的分类名（「最新更新」是空的）、显示用的标题、变形 key，
    // 以及它自己的分页和滚动位置。
    var comicTitle by rememberSaveable { mutableStateOf("") }
    var comicLabel by rememberSaveable { mutableStateOf("") }
    var comicKey by rememberSaveable { mutableStateOf("comicsPage") }
    // 首次进来的这套条件来自「默认规则」那条预设 —— 它出厂是全空的，用户在面板里
    // 改过之后，下次冷启动就照着新的来，不用每次手动套一遍。
    val defaultRule = remember { FilterPresets.defaultQuery }
    // 默认按最新排；服务端的原顺序在筛选里还留着（「默认」那一项）。
    var comicSort by rememberSaveable { mutableStateOf<String?>(defaultRule.sort ?: "dd") }
    // 完结筛选是枚举，rememberSaveable 能直接存；换排序 / 换筛选都会换一个 pager，从头拉。
    var comicFinished by rememberSaveable {
        mutableStateOf(
            ComicFinished.entries.firstOrNull { it.value == defaultRule.finished } ?: ComicFinished.All,
        )
    }
    // 标签筛选：多个标签要求同时包含。服务端只认一个 `t`，所以第一个丢给接口，其余在本地筛。
    // rememberSaveable 存 List 不稳，用换行拼成一个字符串。
    var comicTagsRaw by rememberSaveable { mutableStateOf(defaultRule.tags.joinToString("\n")) }
    val comicTags = remember(comicTagsRaw) {
        comicTagsRaw.split('\n').filter { it.isNotBlank() }
    }
    // 标签黑名单：带这些标签的本子不要。服务端不支持排除，本地筛。
    var comicExcludedTagsRaw by rememberSaveable {
        mutableStateOf(defaultRule.excludedTags.joinToString("\n"))
    }
    val comicExcludedTags = remember(comicExcludedTagsRaw) {
        comicExcludedTagsRaw.split('\n').filter { it.isNotBlank() }
    }
    // 分类筛选：多个分类要求同时包含。接口的 c 只认一个分类（页面本身就是那么来的），
    // 所以这里筛的全在本地过一遍。
    var comicCategoriesRaw by rememberSaveable {
        mutableStateOf(defaultRule.categories.joinToString("\n"))
    }
    val comicCategories = remember(comicCategoriesRaw) {
        comicCategoriesRaw.split('\n').filter { it.isNotBlank() }
    }
    var comicExcludedCategoriesRaw by rememberSaveable {
        mutableStateOf(defaultRule.excludedCategories.joinToString("\n"))
    }
    val comicExcludedCategories = remember(comicExcludedCategoriesRaw) {
        comicExcludedCategoriesRaw.split('\n').filter { it.isNotBlank() }
    }
    // 关键词筛选：看标题、作者和简介里的字。标签和分类管不到的词走这条。
    var comicKeywordsRaw by rememberSaveable {
        mutableStateOf(defaultRule.keywords.joinToString("\n"))
    }
    val comicKeywords = remember(comicKeywordsRaw) {
        comicKeywordsRaw.split('\n').filter { it.isNotBlank() }
    }
    var comicExcludedKeywordsRaw by rememberSaveable {
        mutableStateOf(defaultRule.excludedKeywords.joinToString("\n"))
    }
    val comicExcludedKeywords = remember(comicExcludedKeywordsRaw) {
        comicExcludedKeywordsRaw.split('\n').filter { it.isNotBlank() }
    }

    /**
     * 把本子列表的筛选器清回初始状态。
     *
     * 这些条件只对「这一次翻列表」有效，不是设置：页面一关就该忘掉，下次进来
     * 不该还挂着上次筛剩的标签和词。打开入口和返回箭头都要调 —— 只清一边不够，
     * 从底栏切走、点别的磁贴进来都不会经过返回箭头。
     */
    fun resetComicFilter() {
        // 回「默认规则」而不是回到全空 —— 那条预设就是干这个用的，改过它之后
        // 清筛选也应该回到改过的样子。
        val base = FilterPresets.defaultQuery
        comicSort = base.sort ?: "dd"
        comicFinished = ComicFinished.entries.firstOrNull { it.value == base.finished }
            ?: ComicFinished.All
        comicTagsRaw = base.tags.joinToString("\n")
        comicExcludedTagsRaw = base.excludedTags.joinToString("\n")
        comicCategoriesRaw = base.categories.joinToString("\n")
        comicExcludedCategoriesRaw = base.excludedCategories.joinToString("\n")
        comicKeywordsRaw = base.keywords.joinToString("\n")
        comicExcludedKeywordsRaw = base.excludedKeywords.joinToString("\n")
    }

    // 内容过滤开关的版本号：切完开关把列表重拉一遍，别把旧结果留在屏幕上。
    val contentFilterVersion = ContentFilter.version
    val comicPager = remember(
        comicTitle,
        comicSort,
        comicFinished,
        comicTagsRaw,
        comicExcludedTagsRaw,
        comicCategoriesRaw,
        comicExcludedCategoriesRaw,
        comicKeywordsRaw,
        comicExcludedKeywordsRaw,
        contentFilterVersion,
    ) {
        val extraTags = comicTags.drop(1)
        val excluded = comicExcludedTags
        val includeCategories = comicCategories
        val excludeCategories = comicExcludedCategories
        val includeWords = comicKeywords
        val excludeWords = comicExcludedKeywords
        Pager(
            load = { page ->
                pica.comics.list(
                    page = page,
                    category = comicTitle.ifBlank { null },
                    tag = comicTags.firstOrNull(),
                    sort = comicSort,
                    finished = comicFinished.value,
                )
            },
            itemKey = { it.id },
            // 标签条件和内容过滤一起筛：内容过滤能筛掉不少，Pager 会自己多往下拉几页。
            filter = { comic: ComicSummary ->
                extraTags.all { tag -> comic.tags.any { it.equals(tag, ignoreCase = true) } } &&
                    excluded.none { tag -> comic.tags.any { it.equals(tag, ignoreCase = true) } } &&
                    includeCategories.all { name ->
                        comic.categories.any { it.equals(name, ignoreCase = true) }
                    } &&
                    excludeCategories.none { name ->
                        comic.categories.any { it.equals(name, ignoreCase = true) }
                    } &&
                    includeWords.all { comic.hitsKeyword(it) } &&
                        excludeWords.none { comic.hitsKeyword(it) } &&
                    ContentFilter.allows(comic)
            },
        )
    }
    val comicListState = rememberLazyListState()
    // 详情页里点标签打开的「同类本子」页：自己一套筛选条件，不和分类列表互相覆盖。
    var tagPageTagsRaw by rememberSaveable { mutableStateOf("") }
    // 从详情点作者名进来时只按作者筛；点标签进来时这里清空，两种入口共用这一页。
    var tagPageAuthor by rememberSaveable { mutableStateOf("") }
    // 点汉化组那行进来时按汉化组（接口 ct 参数）筛。
    var tagPageTeam by rememberSaveable { mutableStateOf("") }
    var tagPageSort by rememberSaveable { mutableStateOf<String?>("dd") }
    var tagPageFinished by rememberSaveable { mutableStateOf(ComicFinished.All) }
    var tagPageExcludedTagsRaw by rememberSaveable { mutableStateOf("") }
    val tagPageTags = remember(tagPageTagsRaw) {
        tagPageTagsRaw.split('\n').filter { it.isNotBlank() }
    }
    val tagPageExcludedTags = remember(tagPageExcludedTagsRaw) {
        tagPageExcludedTagsRaw.split('\n').filter { it.isNotBlank() }
    }
    var tagPageCategoriesRaw by rememberSaveable { mutableStateOf("") }
    val tagPageCategories = remember(tagPageCategoriesRaw) {
        tagPageCategoriesRaw.split('\n').filter { it.isNotBlank() }
    }
    var tagPageExcludedCategoriesRaw by rememberSaveable { mutableStateOf("") }
    val tagPageExcludedCategories = remember(tagPageExcludedCategoriesRaw) {
        tagPageExcludedCategoriesRaw.split('\n').filter { it.isNotBlank() }
    }
    var tagPageKeywordsRaw by rememberSaveable { mutableStateOf("") }
    val tagPageKeywords = remember(tagPageKeywordsRaw) {
        tagPageKeywordsRaw.split('\n').filter { it.isNotBlank() }
    }
    var tagPageExcludedKeywordsRaw by rememberSaveable { mutableStateOf("") }
    val tagPageExcludedKeywords = remember(tagPageExcludedKeywordsRaw) {
        tagPageExcludedKeywordsRaw.split('\n').filter { it.isNotBlank() }
    }

    /** 标签结果页的筛选器复位。它每次进来都带着新的标签 / 作者 / 汉化组，
     *  但排序、分类和关键词是上一次剩下的，一样得清。 */
    fun resetTagPageFilter() {
        val base = FilterPresets.defaultQuery
        tagPageSort = base.sort ?: "dd"
        tagPageFinished = ComicFinished.entries.firstOrNull { it.value == base.finished }
            ?: ComicFinished.All
        tagPageTagsRaw = base.tags.joinToString("\n")
        tagPageExcludedTagsRaw = base.excludedTags.joinToString("\n")
        tagPageCategoriesRaw = base.categories.joinToString("\n")
        tagPageExcludedCategoriesRaw = base.excludedCategories.joinToString("\n")
        tagPageKeywordsRaw = base.keywords.joinToString("\n")
        tagPageExcludedKeywordsRaw = base.excludedKeywords.joinToString("\n")
    }
    val tagPagePager = remember(
        tagPageTagsRaw,
        tagPageAuthor,
        tagPageTeam,
        tagPageSort,
        tagPageFinished,
        tagPageExcludedTagsRaw,
        tagPageCategoriesRaw,
        tagPageExcludedCategoriesRaw,
        tagPageKeywordsRaw,
        tagPageExcludedKeywordsRaw,
        contentFilterVersion,
    ) {
        val extraTags = tagPageTags.drop(1)
        val excluded = tagPageExcludedTags
        val includeCategories = tagPageCategories
        val excludeCategories = tagPageExcludedCategories
        val includeWords = tagPageKeywords
        val excludeWords = tagPageExcludedKeywords
        Pager(
            load = { page ->
                pica.comics.list(
                    page = page,
                    tag = tagPageTags.firstOrNull(),
                    author = tagPageAuthor.takeIf { it.isNotBlank() },
                    // ct 就是汉化组，接口里叫 categoryType。
                    categoryType = tagPageTeam.takeIf { it.isNotBlank() },
                    sort = tagPageSort,
                    finished = tagPageFinished.value,
                )
            },
            itemKey = { it.id },
            // 标签条件和内容过滤一起筛：内容过滤能筛掉不少，Pager 会自己多往下拉几页。
            filter = { comic: ComicSummary ->
                extraTags.all { tag -> comic.tags.any { it.equals(tag, ignoreCase = true) } } &&
                    excluded.none { tag -> comic.tags.any { it.equals(tag, ignoreCase = true) } } &&
                    includeCategories.all { name ->
                        comic.categories.any { it.equals(name, ignoreCase = true) }
                    } &&
                    excludeCategories.none { name ->
                        comic.categories.any { it.equals(name, ignoreCase = true) }
                    } &&
                    includeWords.all { comic.hitsKeyword(it) } &&
                        excludeWords.none { comic.hitsKeyword(it) } &&
                    ContentFilter.allows(comic)
            },
        )
    }
    // 标签结果页从哪来：退出时要分清「还在看原来那本」和「点了别的本子」，不然返回会打转。
    var tagPageOriginComicId by rememberSaveable { mutableStateOf("") }
    var tagPageReturnOrdinal by rememberSaveable { mutableStateOf(OverlayPage.None.ordinal) }
    val tagPageListState = rememberLazyListState()
    // 本子详情：点哪本记它 id / 标题，变形 key 按 id 生成，和列表里那一行对得上。
    var detailComicId by rememberSaveable { mutableStateOf("") }
    var detailTitle by rememberSaveable { mutableStateOf("") }
    // 从哪儿点进详情，退出去就回哪儿（列表页 / 首页 / 排行榜）。
    var detailReturnOrdinal by rememberSaveable { mutableStateOf(OverlayPage.None.ordinal) }
    // 详情页的 key 由开它的那个入口决定（列表行 / 首页封面 / 排行榜行各不相同），
    // 所以这里存下来，不按 id 硬拼。
    var detailKey by rememberSaveable { mutableStateOf("comicDetail") }

    // 游戏详情：现在只从游戏页的卡片点进来，所以要记 id、标题和那张卡的变形 key。
    var gameDetailId by rememberSaveable { mutableStateOf("") }
    var gameTitle by rememberSaveable { mutableStateOf("") }
    var gameKey by rememberSaveable { mutableStateOf("gameDetail") }
    // 详情页的状态提到这里，而且按本子缓存：从推荐进下一本、再返回上一本时，
    // 上一本的详情、章节、评论和滚动位置都还在，不用整页重来一遍。
    val detailStates = remember { mutableMapOf<String, ComicDetailState>() }
    val detailState = remember(detailComicId) {
        if (detailComicId.isBlank()) {
            null
        } else {
            detailStates.getOrPut(detailComicId) {
                // 最多留八本，再多就把最早那本丢掉。
                if (detailStates.size >= 8) {
                    detailStates.keys.firstOrNull()?.let(detailStates::remove)
                }
                ComicDetailState(detailComicId)
            }
        }
    }
    // 详情之间换本子的方向：1 = 往下一本走，-1 = 退回上一本，决定滑入滑出往哪边。
    var detailNavDirection by remember { mutableIntStateOf(1) }
    // 详情页里点「相关推荐」会再开一本：把上一本压栈，返回时退回那一本。
    // 从列表 / 首页进详情时清空，所以栈里最多几层，不会串到别的来路。
    val detailStack = remember { mutableStateListOf<DetailEntry>() }

    /** 详情页返回：有上一本就退回去，没有就回它被点开的那个页面。 */
    val backFromDetail: () -> Unit = {
        val previous = detailStack.removeLastOrNull()
        if (previous != null) {
            // 返回到上一本：从左边滑回来。
            detailNavDirection = -1
            detailComicId = previous.comicId
            detailTitle = previous.title
            detailKey = previous.key
            detailReturnOrdinal = previous.returnOrdinal
            overlayOrdinal = OverlayPage.Detail.ordinal
        } else {
            overlayOrdinal = detailReturnOrdinal
        }
    }
    // 阅读器：从章节那一行撑开成整屏，读的是哪一话也记下来。
    var readerOrder by rememberSaveable { mutableIntStateOf(0) }
    var readerKey by rememberSaveable { mutableStateOf("episode") }
    // 阅读器从第几页开始（上次读到哪儿）。
    var readerPage by rememberSaveable { mutableIntStateOf(0) }
    val overlay = OverlayPage.entries.getOrElse(overlayOrdinal) { OverlayPage.None }
    // 网页视图等整页变形放完再挂（平台视图不参与容器变形）。挂上之后由页面自己淡进来。
    var webMounted by remember { mutableStateOf(false) }
    // 网页的控制器放在这一层：返回键要能先退网页，而不是一按就把整页关掉。
    val webController = rememberWebViewController()
    LaunchedEffect(overlay) {
        if (overlay == OverlayPage.Web) {
            // 每次进来先清一遍上一页留下的「能后退」，否则第一下返回会白按一次。
            webController.reset()
            delay(360)
            webMounted = true
        } else {
            // 返回时先卸掉，缩回磁贴的那段也交给页面本身。
            webMounted = false
        }
    }
    // 帮助页走「本机小服务 + 内置浏览器」：第一次点开时把服务拉起来，端口由系统分，
    // 之后一直复用（start 幂等）。页面内容全在应用里，不联网也能看。
    val openHelp: () -> Unit = {
        scope.launch {
            try {
                val port = LocalHttpServer.start(HelpPages.handler)
                webKey = "webPage"
                webTitle = "使用帮助"
                webUrl = "http://127.0.0.1:$port/"
                overlayOrdinal = OverlayPage.Web.ordinal
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                PicaToast.show("帮助页没打开：${t.message ?: "本机服务没起来"}")
            }
        }
    }
    // 第一次登录的问候：先问要不要看帮助，等帮助页关掉（或者用户直接跳过）再问只看无 H。
    // 两个弹窗不叠着出 —— 上面那个还开着的时候弹下一个，没人看得清先后。
    var askHelpFirst by remember { mutableStateOf(false) }
    var askNoHFilter by remember { mutableStateOf(false) }
    var promptNoHAfterHelp by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // 「问过一次无 H」就说明这轮问候已经走完了，不再问帮助。
        if (!ContentFilter.prompted) askHelpFirst = true
    }
    LaunchedEffect(overlay) {
        if (promptNoHAfterHelp && overlay != OverlayPage.Web) {
            promptNoHAfterHelp = false
            askNoHFilter = true
        }
    }
    // 点了「看看」却没进得去（本机服务起不来之类）：别把下一个问题卡死在这儿。
    LaunchedEffect(promptNoHAfterHelp) {
        if (!promptNoHAfterHelp) return@LaunchedEffect
        delay(1500)
        if (overlay != OverlayPage.Web) {
            promptNoHAfterHelp = false
            askNoHFilter = true
        }
    }
    // 这个壳拆掉（退出登录、换账号）时把服务一起收掉，别留个端口在那儿。
    DisposableEffect(Unit) {
        onDispose { LocalHttpServer.stopAsync() }
    }
    // 消息是主页里的一层，没有独立的底部入口；退出去回到首页。
    val messagePager = remember {
        Pager(
            load = { page -> pica.users.notifications(page = page) },
            itemKey = { it.id },
        )
    }
    val messageListState = rememberLazyListState()
    // 我的页那三张入口卡打开的整页：分页和滚动位置都提上来，退出去再进来不用重拉。
    val favouritePager = remember(contentFilterVersion) {
        Pager(
            load = { page -> pica.comics.favourites(page = page) },
            itemKey = { it.id },
            filter = { comic -> ContentFilter.allows(comic) },
        )
    }
    val favouriteListState = rememberLazyListState()
    val myCommentPager = remember {
        Pager(
            load = { page -> pica.comments.myComments(page = page) },
            itemKey = { it.id },
        )
    }
    val myCommentListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    // 留言板挂在分类页里，同样提上来：退出去再进来不重拉第一页。
    val forumFeed = rememberCommentFeed(FORUM_COMIC_ID)
    val forumListState = rememberLazyListState()
    // 首页那条流也提上来：打开消息页再退回来时，不重拉推荐、不跳回顶部。
    val homeListState = rememberLazyListState()
    val homeFeed = rememberHomeFeedState()
    // 首页「消息」卡的小红点：接口没有已读字段，靠最新一条通知的 id 比对。
    val noticeUnread = remember { NoticeUnread() }
    LaunchedEffect(overlay) {
        // 从消息页退回来时再看一眼，有新消息照样亮。
        if (overlay == OverlayPage.None) noticeUnread.refresh()
    }
    // 放这里让页面切走再回来时保留已加载的分页和滚动位置。
    // 开关切了要重建：游戏没有标签，无 H 模式开着时按 adult 标筛掉 18+ 的那批。
    val gamePager = remember(ContentFilter.version) {
        Pager(
            load = { page -> pica.games.list(page = page) },
            itemKey = { it.id },
            filter = { ContentFilter.allowsGame(it) },
        )
    }
    val gameListState = rememberLazyStaggeredGridState()
    // 分类页的列表位置也提上来，换页时好把它拨回顶部。
    val categoryListState = rememberLazyListState()
    // 分类数据同样提上来：开关整页时页面会被重建，退回来不该重新拉一遍。
    val categoriesState = rememberCategoriesState()
    // 搜索：输入框、搜过的词和结果都留在这里，翻完详情退回来还是那一批。
    val searchState = rememberSearchState()
    val searchListState = rememberLazyListState()

    // 换了一页就从头看：底部栏切到哪一栏，那一栏的列表滚回顶部。
    // 等这一栏停稳再拨，不然横滑动画正播着往列表里插一堆组合，一帧就爆了。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                when (tabs[page.coerceIn(tabs.indices)]) {
                    HomeTab.Home -> homeListState.scrollToItem(0)
                    HomeTab.Category -> categoryListState.scrollToItem(0)
                    HomeTab.Game -> gameListState.scrollToItem(0)
                    HomeTab.Mine, HomeTab.Settings -> Unit
                }
            }
    }

    // 打开整页也从头看，别接着上次读到的地方。
    // 但从详情页退回列表页不算「打开整页」：刚翻到第几十本，退回来当然还在那一页。
    var lastOverlay by remember { mutableStateOf(OverlayPage.None) }
    LaunchedEffect(overlay) {
        val fromDetail = lastOverlay == OverlayPage.Detail
        lastOverlay = overlay
        when (overlay) {
            OverlayPage.Messages -> messageListState.scrollToItem(0)
            OverlayPage.Forum -> forumListState.scrollToItem(0)
            OverlayPage.Comics -> if (!fromDetail) comicListState.scrollToItem(0)
            OverlayPage.TagComics -> if (!fromDetail) tagPageListState.scrollToItem(0)
            OverlayPage.Search -> if (!fromDetail) searchListState.scrollToItem(0)
            // 收藏和历史评论是会被别处改动的内容（收藏了新的、发了新评论），每次打开重拉第一页；
            // 从详情页退回来不算打开，保持刚才滚到的地方。
            OverlayPage.Favorites -> if (!fromDetail) {
                favouriteListState.scrollToItem(0)
                favouritePager.reloadFirstPage()
            }

            OverlayPage.MyComments -> if (!fromDetail) {
                myCommentListState.scrollToItem(0)
                myCommentPager.reloadFirstPage()
            }

            OverlayPage.ReadHistory -> if (!fromDetail) historyListState.scrollToItem(0)
            OverlayPage.None, OverlayPage.Leaderboard, OverlayPage.Web,
            OverlayPage.Detail, OverlayPage.Random, OverlayPage.Reader,
            OverlayPage.EditProfile, OverlayPage.Downloads, OverlayPage.GameDetail,
            OverlayPage.SettingsSub -> Unit
        }
    }

    // 只有真的换了分页器（换分类 / 换排序 / 换标签 / 重新搜）才回顶部：
    // 从详情页退回来时这个页面会重建，但 pager 还是原来那个，位置得留着。
    LaunchedEffect(comicPager) { comicListState.scrollToItem(0) }
    LaunchedEffect(tagPagePager) { tagPageListState.scrollToItem(0) }
    LaunchedEffect(searchState.pager) { searchListState.scrollToItem(0) }

    // 各栏的滚动位置在滑走再回来时也能接上（懒列表的状态本身是可保存的）。
    val tabStates = rememberSaveableStateHolder()

    // 退出搜索就把搜索页清干净：下次从分类点进来是空的，不再挂着上次的词和结果。
    val exitSearch: () -> Unit = {
        searchState.reset()
        overlayOrdinal = OverlayPage.None.ordinal
    }

    // 整页开着的时候，系统返回先退回上一屏，而不是直接退出 App。
    val handleBack: () -> Unit = {
        // 阅读器退回详情页；详情页退回它被点开的地方（列表页 / 排行榜）；
        // 搜索退回分类页（顺手清空搜索页）；别的整页直接回主界面。
        when (overlay) {
            OverlayPage.Detail -> backFromDetail()
            OverlayPage.TagComics -> overlayOrdinal = if (detailComicId == tagPageOriginComicId) {
                OverlayPage.Detail.ordinal
            } else {
                tagPageReturnOrdinal
            }
            OverlayPage.Reader -> overlayOrdinal = OverlayPage.Detail.ordinal
            OverlayPage.Search -> exitSearch()
            // 网页里还能往回退就先退网页，退到头了才关掉整页。
            OverlayPage.Web -> if (webController.canGoBack) {
                webController.goBack()
            } else {
                overlayOrdinal = OverlayPage.None.ordinal
            }
            else -> overlayOrdinal = OverlayPage.None.ordinal
        }
    }

    // 预测性返回：三键导航下长按返回键、手势导航下从边缘侧滑，系统都会先把手势进度推过来。
    // 跟着进度把整页缩一点，松手才真的退；半途撒手就滑回原样。
    val backShrink = remember { Animatable(0f) }
    PredictiveBackHandler(enabled = overlay != OverlayPage.None) { progress ->
        try {
            progress.collect { backShrink.snapTo(it.progress.coerceIn(0f, 1f)) }
            handleBack()
            backShrink.animateTo(0f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        } catch (cancelled: CancellationException) {
            backShrink.animateTo(0f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
            throw cancelled
        }
    }
    // 退场把进度留在原处会一直缩着，页面换完就松回去。
    LaunchedEffect(overlay) {
        if (overlay == OverlayPage.None && backShrink.value > 0f) {
            backShrink.animateTo(0f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        }
    }

    Box(Modifier.fillMaxSize()) {
        PicaBackdrop()
        SharedTransitionLayout {
            val shared = this
            AnimatedContent(
                targetState = overlay,
                transitionSpec = { overlayPageFade() },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 预测性返回时整页跟着手势进度缩，最多 4%，够看出「退了一层」。
                        val shrink = backShrink.value
                        scaleX = 1f - BACK_SHRINK_AMOUNT * shrink
                        scaleY = 1f - BACK_SHRINK_AMOUNT * shrink
                    },
                label = "overlayPage",
            ) { page ->
                val contentScope = this
                if (page == OverlayPage.None) {
                    // 主界面：消息卡和留言板磁贴各自挂上变形源，等被点的时候长成整页。
                    val messagesSource = with(shared) {
                        overlayBounds(OverlayPage.Messages.sharedKey, contentScope)
                    }
                    val forumSource = with(shared) {
                        overlayBounds(OverlayPage.Forum.sharedKey, contentScope)
                    }
                    val leaderboardSource = with(shared) {
                        overlayBounds(OverlayPage.Leaderboard.sharedKey, contentScope)
                    }
                    PicaScaffold(
                        containerColor = Color.Transparent,
                        bottomBar = {
                            PicaNavigationBar(
                                pagerState = pagerState,
                                onSelect = { target ->
                                    overlayOrdinal = OverlayPage.None.ordinal
                                    scope.launch {
                                        // 隔好几栏照样滑过去，只是把时长压短：中途那几栏还是会被组合一遍，
                                        // 动画越短越少卡；相邻两栏用默认的那条。
                                        if (abs(target.ordinal - pagerState.currentPage) > 1) {
                                            pagerState.animateScrollToPage(
                                                page = target.ordinal,
                                                animationSpec = tween(
                                                    durationMillis = 260,
                                                    easing = FastOutSlowInEasing,
                                                ),
                                            )
                                        } else {
                                            pagerState.animateScrollToPage(target.ordinal)
                                        }
                                    }
                                },
                            )
                        },
                    ) { inner ->
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize().padding(inner),
                            // 整页盖上来的时候别让横滑把底下的栏翻走。
                            userScrollEnabled = true,
                            key = { tabs[it].name },
                        ) { index ->
                            tabStates.SaveableStateProvider(tabs[index].name) {
                                when (tabs[index]) {
                                    HomeTab.Home -> HomeContent(
                                        profile = profile,
                                        listState = homeListState,
                                        feed = homeFeed,
                                        messagesUnread = noticeUnread.hasUnread,
                                        messagesCardModifier = messagesSource,
                                        onOpenMessages = {
                                            overlayOrdinal = OverlayPage.Messages.ordinal
                                        },
                                        // 每张封面挂一个变形源，点开时从它长成整屏。
                                        comicCoverModifier = { key ->
                                            with(shared) { overlayBounds(key, contentScope) }
                                        },
                                        onOpenComic = { comic, key ->
                                            // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                            detailStack.clear()
                                            detailComicId = comic.id
                                            detailTitle = comic.title
                                            detailKey = key
                                            detailReturnOrdinal = OverlayPage.None.ordinal
                                            overlayOrdinal = OverlayPage.Detail.ordinal
                                        },
                                    )

                                    HomeTab.Category -> CategoriesContent(
                                        listState = categoryListState,
                                        state = categoriesState,
                                        forumTileModifier = forumSource,
                                        leaderboardTileModifier = leaderboardSource,
                                        supportTileModifier = with(shared) {
                                            overlayBounds("supportTile", contentScope)
                                        },
                                        latestTileModifier = with(shared) {
                                            overlayBounds("latestTile", contentScope)
                                        },
                                        randomTileModifier = with(shared) {
                                            overlayBounds(OverlayPage.Random.sharedKey, contentScope)
                                        },
                                        // isWeb 的分类磁贴各自挂一个变形源，点开时从它身上长成整屏。
                                        categoryTileModifier = { category ->
                                            with(shared) {
                                                overlayBounds(categoryTileKey(category), contentScope)
                                            }
                                        },
                                        onOpenWeb = { category ->
                                            webKey = categoryTileKey(category)
                                            webTitle = category.title
                                            webUrl = category.link.orEmpty()
                                            overlayOrdinal = OverlayPage.Web.ordinal
                                        },
                                        onOpenCategory = { category ->
                                            comicTitle = category.title
                                            comicLabel = category.title
                                            comicKey = categoryTileKey(category)
                                            resetComicFilter()
                                            overlayOrdinal = OverlayPage.Comics.ordinal
                                        },
                                        onOpenLatest = {
                                            comicTitle = ""
                                            comicLabel = "最新更新"
                                            comicKey = "latestTile"
                                            resetComicFilter()
                                            overlayOrdinal = OverlayPage.Comics.ordinal
                                        },
                                        onOpenRandom = {
                                            overlayOrdinal = OverlayPage.Random.ordinal
                                        },
                                        onOpenLeaderboard = {
                                            overlayOrdinal = OverlayPage.Leaderboard.ordinal
                                        },
                                        onOpenForum = {
                                            overlayOrdinal = OverlayPage.Forum.ordinal
                                        },
                                        // 「支持哔咔」也走统一的内置浏览器，key 用它自己那块磁贴，
                                        // 点下去从磁贴长成整屏，不再另开一层弹窗。
                                        onOpenSupport = {
                                            webKey = "supportTile"
                                            webTitle = "支持哔咔"
                                            webUrl = supportPicaUrl(
                                                adsBase = categoriesState.adsBase,
                                                dark = darkTheme,
                                            )
                                            overlayOrdinal = OverlayPage.Web.ordinal
                                        },
                                        onOpenSplashAd = { splashAdOpen = true },
                                        // 搜索按钮自己也挂一个变形源：点下去从这颗按钮长成整页搜索。
                                        searchButtonModifier = with(shared) {
                                            overlayBounds(OverlayPage.Search.sharedKey, contentScope)
                                        },
                                        onOpenSearch = {
                                            searchState.requestFocus()
                                            overlayOrdinal = OverlayPage.Search.ordinal
                                        },
                                        // 自定义分类：把存的条件连筛选一起送去搜，结果合并。
                                        // 从这儿进来的搜索页不摆搜索框，词是分类定好的。
                                        onOpenSearchWith = { conditions ->
                                            searchState.submitQueries(conditions, fromCustomCategory = true)
                                            overlayOrdinal = OverlayPage.Search.ordinal
                                        },
                                        onOpenGames = {
                                            overlayOrdinal = OverlayPage.None.ordinal
                                            scope.launch {
                                                pagerState.animateScrollToPage(HomeTab.Game.ordinal)
                                            }
                                        },
                                    )

                                    HomeTab.Game -> GamesContent(
                                        pager = gamePager,
                                        listState = gameListState,
                                        cardModifier = { key ->
                                            with(shared) { overlayBounds(key, contentScope) }
                                        },
                                        onOpenGame = { game ->
                                            gameDetailId = game.id
                                            gameTitle = game.title
                                            gameKey = game.id
                                            overlayOrdinal = OverlayPage.GameDetail.ordinal
                                        },
                                    )
                                    HomeTab.Mine -> MineContent(
                                        profile = profile,
                                        onSignOut = onSignOut,
                                        onRefreshProfile = onRefreshProfile,
                                        onOpenFavourites = {
                                            overlayOrdinal = OverlayPage.Favorites.ordinal
                                        },
                                        onOpenComments = {
                                            overlayOrdinal = OverlayPage.MyComments.ordinal
                                        },
                                        onOpenHistory = {
                                            overlayOrdinal = OverlayPage.ReadHistory.ordinal
                                        },
                                        onOpenDownloads = {
                                            overlayOrdinal = OverlayPage.Downloads.ordinal
                                        },
                                        onOpenEditProfile = {
                                            overlayOrdinal = OverlayPage.EditProfile.ordinal
                                        },
                                        // 三张卡各挂一个变形源，点开就从那一块长成整屏。
                                        favouritesModifier = with(shared) {
                                            overlayBounds(OverlayPage.Favorites.sharedKey, contentScope)
                                        },
                                        commentsModifier = with(shared) {
                                            overlayBounds(OverlayPage.MyComments.sharedKey, contentScope)
                                        },
                                        historyModifier = with(shared) {
                                            overlayBounds(OverlayPage.ReadHistory.sharedKey, contentScope)
                                        },
                                        downloadsModifier = with(shared) {
                                            overlayBounds(OverlayPage.Downloads.sharedKey, contentScope)
                                        },
                                        editProfileModifier = with(shared) {
                                            overlayBounds(OverlayPage.EditProfile.sharedKey, contentScope)
                                        },
                                    )
                                    HomeTab.Settings -> SettingsContent(
                                        onSignOut = onSignOut,
                                        onSwitchAccount = onSwitchAccount,
                                        onOpenHelp = openHelp,
                                        onOpenPage = { id ->
                                            settingsPageId = id.name
                                            overlayOrdinal = OverlayPage.SettingsSub.ordinal
                                        },
                                        // 七行各挂一个变形源：点哪一行就从那一行长成整页。
                                        pageModifier = { id ->
                                            with(shared) {
                                                overlayBounds("settings_${id.name}", contentScope)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // 整页本体：从按钮那一块变形到整屏，所以它自带底色、盖住底部栏。
                    val pageKey = when (page) {
                        OverlayPage.Web -> webKey
                        // 设置子页的 key 跟着具体那一行走，跟主页那边的变形源对上。
                        OverlayPage.SettingsSub -> "settings_$settingsPageId"
                        // 分类列表、标签列表、作者列表都是整列表页，各自带一个 key 好接变形。
                        OverlayPage.Comics, OverlayPage.TagComics -> comicKey
                        OverlayPage.Detail -> detailKey
                        OverlayPage.GameDetail -> gameKey
                        OverlayPage.Reader -> readerKey
                        else -> page.sharedKey
                    }
                    val pageBounds = with(shared) {
                        overlayBounds(pageKey, contentScope)
                    }
                    // 阅读器是整屏黑底、铺到系统栏下面的，别的整页才是常规底色。
                    val fullBleed = page == OverlayPage.Reader
                    Box(modifier = pageBounds) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    if (fullBleed) Color.Black else MiuixTheme.colorScheme.background,
                                ),
                        )
                        if (!fullBleed) PicaBackdrop()
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(
                                    if (fullBleed) {
                                        Modifier
                                    } else {
                                        Modifier.windowInsetsPadding(WindowInsets.systemBars)
                                    },
                                ),
                        ) {
                            when (page) {
                                OverlayPage.Messages -> MessagesContent(
                                    pager = messagePager,
                                    listState = messageListState,
                                    onBack = {
                                        overlayOrdinal = OverlayPage.None.ordinal
                                    },
                                    onNewestLoaded = noticeUnread::markSeen,
                                )

                                OverlayPage.Forum -> ForumContent(
                                    pager = forumFeed.pager,
                                    listState = forumListState,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    topComments = forumFeed.topComments,
                                    repliedRootId = forumFeed.repliedRootId,
                                    repliedTick = forumFeed.repliedTick,
                                    onReplied = forumFeed::notifyReplied,
                                    frames = forumFeed.frames,
                                )

                                OverlayPage.Leaderboard -> LeaderboardContent(
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Leaderboard.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.SettingsSub -> SettingsPageContent(
                                    page = SettingsPageId.entries.firstOrNull {
                                        it.name == settingsPageId
                                    } ?: SettingsPageId.Appearance,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    onOpenHelp = openHelp,
                                    onSwitchAccount = onSwitchAccount,
                                )

                                OverlayPage.Web -> WebPageContent(
                                    title = webTitle,
                                    url = webUrl,
                                    showWebView = webMounted,
                                    controller = webController,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                )

                                OverlayPage.Comics -> ComicListContent(
                                    title = comicLabel,
                                    pager = comicPager,
                                    listState = comicListState,
                                    sort = comicSort,
                                    onSortChange = { comicSort = it },
                                    finished = comicFinished,
                                    onFinishedChange = { comicFinished = it },
                                    tags = comicTags,
                                    onTagsChange = { comicTagsRaw = it.joinToString("\n") },
                                    excludedTags = comicExcludedTags,
                                    onExcludedTagsChange = { comicExcludedTagsRaw = it.joinToString("\n") },
                                    categories = comicCategories,
                                    onCategoriesChange = { comicCategoriesRaw = it.joinToString("\n") },
                                    excludedCategories = comicExcludedCategories,
                                    keywords = comicKeywords,
                                    onKeywordsChange = { comicKeywordsRaw = it.joinToString("\n") },
                                    excludedKeywords = comicExcludedKeywords,
                                    onExcludedKeywordsChange = {
                                        comicExcludedKeywordsRaw = it.joinToString("\n")
                                    },
                                    onExcludedCategoriesChange = {
                                        comicExcludedCategoriesRaw = it.joinToString("\n")
                                    },
                                    // 每一行各自挂一个变形源，点开就从那一行长成整屏。
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Comics.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                    onBack = {
                                        // 关掉就别把筛选留着，下次进来是从头开始的一页。
                                        resetComicFilter()
                                        overlayOrdinal = OverlayPage.None.ordinal
                                    },
                                )

                                OverlayPage.TagComics -> ComicListContent(
                                    title = when {
                                        tagPageAuthor.isNotBlank() -> "作者：$tagPageAuthor"
                                        tagPageTeam.isNotBlank() -> "汉化：$tagPageTeam"
                                        else -> "标签：${tagPageTags.firstOrNull().orEmpty()}"
                                    },
                                    pager = tagPagePager,
                                    listState = tagPageListState,
                                    sort = tagPageSort,
                                    onSortChange = { tagPageSort = it },
                                    finished = tagPageFinished,
                                    onFinishedChange = { tagPageFinished = it },
                                    tags = tagPageTags,
                                    onTagsChange = { tagPageTagsRaw = it.joinToString("\n") },
                                    excludedTags = tagPageExcludedTags,
                                    onExcludedTagsChange = { tagPageExcludedTagsRaw = it.joinToString("\n") },
                                    categories = tagPageCategories,
                                    onCategoriesChange = { tagPageCategoriesRaw = it.joinToString("\n") },
                                    excludedCategories = tagPageExcludedCategories,
                                    keywords = tagPageKeywords,
                                    onKeywordsChange = { tagPageKeywordsRaw = it.joinToString("\n") },
                                    excludedKeywords = tagPageExcludedKeywords,
                                    onExcludedKeywordsChange = {
                                        tagPageExcludedKeywordsRaw = it.joinToString("\n")
                                    },
                                    onExcludedCategoriesChange = {
                                        tagPageExcludedCategoriesRaw = it.joinToString("\n")
                                    },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.TagComics.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                    // 还在看原来那本就回详情；在标签页里点过别的本子，就回进详情前的页面。
                                    onBack = {
                                        resetTagPageFilter()
                                        overlayOrdinal = if (detailComicId == tagPageOriginComicId) {
                                            OverlayPage.Detail.ordinal
                                        } else {
                                            tagPageReturnOrdinal
                                        }
                                    },
                                )

                                OverlayPage.Search -> SearchContent(
                                    state = searchState,
                                    listState = searchListState,
                                    onBack = exitSearch,
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Search.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.Favorites -> FavouritesContent(
                                    pager = favouritePager,
                                    listState = favouriteListState,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Favorites.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.EditProfile -> EditProfileContent(
                                    profile = profile,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    onSaved = {
                                        onRefreshProfile()
                                        overlayOrdinal = OverlayPage.None.ordinal
                                    },
                                )

                                OverlayPage.MyComments -> MyCommentsContent(
                                    pager = myCommentPager,
                                    listState = myCommentListState,
                                    selfName = profile.name,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    commentRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comicId, title, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comicId
                                        detailTitle = title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.MyComments.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.Downloads -> DownloadManagerContent(
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comicId, title, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comicId
                                        detailTitle = title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Downloads.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.ReadHistory -> ReadHistoryContent(
                                    listState = historyListState,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comicId, title, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comicId
                                        detailTitle = title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.ReadHistory.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.GameDetail -> GameDetailContent(
                                    state = rememberGameDetailState(gameDetailId),
                                    seedTitle = gameTitle,
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                )

                                OverlayPage.Random -> RandomComicsContent(
                                    onBack = { overlayOrdinal = OverlayPage.None.ordinal },
                                    comicRowModifier = { key ->
                                        with(shared) { overlayBounds(key, contentScope) }
                                    },
                                    onOpenComic = { comic, key ->
                                        // 从外面点进新的一本：详情栈清掉，返回时回它被点开的页面。
                                        detailStack.clear()
                                        detailComicId = comic.id
                                        detailTitle = comic.title
                                        detailKey = key
                                        detailReturnOrdinal = OverlayPage.Random.ordinal
                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                    },
                                )

                                OverlayPage.Detail -> detailState?.let { current ->
                                    // 详情里点推荐再进另一本时 overlay 还是 Detail，外层那层不会变形；
                                    // 所以这一层自己再套一个共享布局：点哪一行，就从那一行撑成新的一本详情。
                                    SharedTransitionLayout(Modifier.fillMaxSize()) {
                                        val detailShared = this
                                        AnimatedContent(
                                            targetState = detailComicId,
                                            modifier = Modifier.fillMaxSize(),
                                            // 两个方向都只压一层淡入淡出：前进是「那一行长大」，
                                            // 返回是「缩回那一行」，位移全交给共享变形，别再加横滑去抢。
                                            transitionSpec = { overlayPageFade() },
                                            label = "detailSwap",
                                        ) { id ->
                                            val pageScope = this
                                            val state = detailStates[id] ?: current
                                            // 这一本当初是从哪一行点进来的：源和目标用同一个 key 才连得上。
                                            val sourceKey = if (id == detailComicId) {
                                                detailKey
                                            } else {
                                                detailStack.lastOrNull { it.comicId == id }?.key
                                                    ?: "detail-$id"
                                            }
                                            Box(
                                                modifier = with(detailShared) {
                                                    overlayBounds(sourceKey, pageScope)
                                                }.fillMaxSize(),
                                            ) {
                                                ComicDetailContent(
                                                    state = state,
                                                    seedTitle = detailTitle,
                                                    // 推荐里点开的另一本会压栈，返回先退回上一本。
                                                    onBack = backFromDetail,
                                                    // 章节行、标签、「继续阅读」去的是外层整页，变形源仍挂在外层共享布局上。
                                                    episodeRowModifier = { key ->
                                                        with(shared) { overlayBounds(key, contentScope) }
                                                    },
                                                    tagModifier = { tag ->
                                                        with(shared) {
                                                            overlayBounds("tag-${tag.trim()}", contentScope)
                                                        }
                                                    },
                                                    authorModifier = { name ->
                                                        with(shared) {
                                                            overlayBounds("author-${name.trim()}", contentScope)
                                                        }
                                                    },
                                                    teamModifier = { name ->
                                                        with(shared) {
                                                            overlayBounds("team-${name.trim()}", contentScope)
                                                        }
                                                    },
                                                    resumeCardModifier = with(shared) {
                                                        overlayBounds("resumeCard", contentScope)
                                                    },
                                                    // 推荐行去的是这一层里的另一本详情，变形源挂内层。
                                                    comicCardModifier = { key ->
                                                        with(detailShared) { overlayBounds(key, pageScope) }
                                                    },
                                                    onOpenComic = { comic, key ->
                                                        detailStack.add(
                                                            DetailEntry(
                                                                comicId = detailComicId,
                                                                title = detailTitle,
                                                                key = detailKey,
                                                                returnOrdinal = detailReturnOrdinal,
                                                            ),
                                                        )
                                                        detailNavDirection = 1
                                                        detailComicId = comic.id
                                                        detailTitle = comic.title
                                                        detailKey = key
                                                        overlayOrdinal = OverlayPage.Detail.ordinal
                                                    },
                                                    onOpenEpisode = { episode, key ->
                                                        readerOrder = episode.order
                                                        // 点的正是上次读的那一话就接着看，别从头再来。
                                                        val saved = state.progress
                                                        readerPage = if (saved != null && saved.order == episode.order) {
                                                            saved.page
                                                        } else {
                                                            0
                                                        }
                                                        readerKey = key
                                                        overlayOrdinal = OverlayPage.Reader.ordinal
                                                    },
                                                    // 点作者名：开一个只看这个作者的本子列表，返回回详情。
                                                    onSearchAuthor = { name ->
                                                        val clean = name.trim()
                                                        if (clean.isNotBlank()) {
                                                            tagPageAuthor = clean
                                                            tagPageTeam = ""
                                                            resetTagPageFilter()
                                                            tagPageOriginComicId = detailComicId
                                                            tagPageReturnOrdinal = detailReturnOrdinal
                                                            // 整页的变形 key 跟详情里点的那行作者对上。
                                                            comicKey = "author-$clean"
                                                            overlayOrdinal = OverlayPage.TagComics.ordinal
                                                        }
                                                    },
                                                    // 点汉化组那行：开一个只看这个汉化组接的本子列表，返回回详情。
                                                    onSearchTeam = { name ->
                                                        val clean = name.trim()
                                                        if (clean.isNotBlank()) {
                                                            tagPageTeam = clean
                                                            tagPageAuthor = ""
                                                            resetTagPageFilter()
                                                            tagPageOriginComicId = detailComicId
                                                            tagPageReturnOrdinal = detailReturnOrdinal
                                                            // 整页的变形 key 跟详情里点的那行汉化组对上。
                                                            comicKey = "team-$clean"
                                                            overlayOrdinal = OverlayPage.TagComics.ordinal
                                                        }
                                                    },
                                                    // 点本子标签：开一个只筛这个标签的本子列表，返回回详情。
                                                    onSearchTag = { tag ->
                                                        val clean = tag.trim()
                                                        if (clean.isNotBlank()) {
                                                            resetTagPageFilter()
                                                            tagPageTagsRaw = clean
                                                            tagPageOriginComicId = detailComicId
                                                            tagPageReturnOrdinal = detailReturnOrdinal
                                                            // 整页的变形 key 跟详情里点的那块标签对上。
                                                            comicKey = "tag-$clean"
                                                            overlayOrdinal = OverlayPage.TagComics.ordinal
                                                        }
                                                    },
                                                    // 「继续阅读」：从那张卡长成阅读器，key 跟卡上的变形源对上。
                                                    onResume = { order, page ->
                                                        // order 0 是「打开过还没读」的占位，不是真章节；
                                                        // 真传进来也当没读过处理，0 拿去拉图会全失败。
                                                        if (order > 0) {
                                                            readerOrder = order
                                                            readerPage = page
                                                            readerKey = "resumeCard"
                                                            overlayOrdinal = OverlayPage.Reader.ordinal
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }

                                OverlayPage.Reader -> detailState?.let { state ->
                                    ReaderContent(
                                        comicId = state.comicId,
                                        comicTitle = state.detail?.title
                                            ?: detailTitle,
                                        episodes = state.episodePager.items,
                                        startOrder = readerOrder,
                                        startPage = readerPage,
                                        onDismiss = {
                                            overlayOrdinal = OverlayPage.Detail.ordinal
                                        },
                                        // 读到哪一页就记到本子上，详情页那张「继续阅读」跟着变。
                                        onProgress = { order, page, pages ->
                                            state.recordProgress(order, page, pages)
                                        },
                                    )
                                }

                                OverlayPage.None -> Unit
                            }
                        }
                    }
                }
            }
        }
        if (askHelpFirst) {
            val helpPop = rememberDialogPop(onDismiss = {
                // 点外面/按返回等于「直接开始」：接着问无 H，别把流程卡住。
                askHelpFirst = false
                askNoHFilter = true
            })
            PicaAlertDialog(
                onDismissRequest = helpPop::dismiss,
                modifier = helpPop.modifier,
                title = { Text("第一次用，先看看帮助？", style = MiuixTheme.textStyles.title4) },
                text = {
                    Text(
                        text = "里面有线路怎么选、标签怎么筛、下载和导出怎么用，设置里每一项也都写了。" +
                            "看完或者跳过都行，之后在 设置 → 使用帮助 里还能再打开。",
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                },
                confirmButton = {
                    PicaTextButton(onClick = {
                        askHelpFirst = false
                        promptNoHAfterHelp = true
                        helpPop.dismiss()
                        openHelp()
                    }) { Text("看看") }
                },
                dismissButton = {
                    PicaTextButton(onClick = {
                        askHelpFirst = false
                        askNoHFilter = true
                        helpPop.dismiss()
                    }) { Text("直接开始") }
                },
            )
        }
        if (askNoHFilter) {
            // 这个询问只算「问过一次」不算「开过」：选先不用，开关保持关。
            val noHPop = rememberDialogPop(onDismiss = {
                ContentFilter.prompted = true
                askNoHFilter = false
            })
            PicaAlertDialog(
                onDismissRequest = noHPop::dismiss,
                modifier = noHPop.modifier,
                title = { Text("要不要只看无 H 的作品？", style = MiuixTheme.textStyles.title4) },
                text = {
                    Text(
                        text = "打开后列表里只留下带「無H內容」这类标签、或简介里写了无 H 的作品，" +
                            "适合在公共场合翻。随时能在设置里改。",
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                },
                confirmButton = {
                    PicaTextButton(onClick = {
                        ContentFilter.enabled = true
                        noHPop.dismiss()
                    }) { Text("只看无 H") }
                },
                dismissButton = {
                    PicaTextButton(onClick = noHPop::dismiss) { Text("先不用") }
                },
            )
        }
        if (splashAdOpen) {
            SplashAdDialog(
                onDismiss = { splashAdOpen = false },
                onOpenLink = { url, title ->
                    splashAdOpen = false
                    webKey = "webPage"
                    webTitle = title
                    webUrl = url
                    overlayOrdinal = OverlayPage.Web.ordinal
                },
            )
        }
    }
}

@Composable
private fun PicaNavigationBar(pagerState: PagerState, onSelect: (HomeTab) -> Unit) {
    val tabs = HomeTab.entries
    // 选中态只在这一层读：换页时整页不重组，只有底部栏这颗会跟着更新。
    val selected by remember(pagerState) {
        derivedStateOf { tabs[pagerState.currentPage.coerceIn(tabs.indices)] }
    }
    SkinRegistry.current.renderer.BottomBar(
        tabs = remember(tabs) { tabs.map { BottomBarTab(it.label, it.icon) } },
        selectedIndex = tabs.indexOf(selected),
        onSelect = { index -> onSelect(tabs[index]) },
    )
}

/** 预测性返回时整页最多缩掉的比例。 */
private const val BACK_SHRINK_AMOUNT = 0.04f
