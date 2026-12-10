package com.picacompose.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import com.picacompose.data.APP_VERSION
import com.picacompose.data.ContentFilter
import com.picacompose.data.CustomQuery
import com.picacompose.data.DownloadPreferences
import com.picacompose.data.FilterPresets
import com.picacompose.data.ImageIpsStatus
import com.picacompose.data.LinePreferences
import com.picacompose.data.LineRouter
import com.picacompose.data.REPO_URL
import com.picacompose.data.ReaderPreferences
import com.picacompose.data.RouteStore
import com.picacompose.data.SavedAccount
import com.picacompose.data.SessionStore
import com.picacompose.data.UpdateResult
import com.picacompose.data.clearImageCache
import com.picacompose.data.formatBytes
import com.picacompose.data.imageCacheBytes
import com.picacompose.data.pica
import com.picacompose.picaapi.ImageIps
import com.picacompose.picaapi.nowEpochSeconds
import com.picacompose.ui.components.PicaAlertDialog
import com.picacompose.ui.components.PicaCircularProgress
import com.picacompose.ui.components.PicaDropdownMenu
import com.picacompose.ui.components.PicaDropdownMenuItem
import com.picacompose.ui.components.PicaGlyph
import com.picacompose.ui.components.PicaIcon
import com.picacompose.ui.components.PicaIconButton
import com.picacompose.ui.components.PicaSlidingChipRow
import com.picacompose.ui.components.PicaTextButton
import com.picacompose.ui.components.rememberDialogPop
import com.picacompose.ui.components.PicaToast
import com.picacompose.ui.components.UpdatePrompt
import com.picacompose.ui.components.rememberBrowserOpener
import com.picacompose.ui.theme.SkinState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设置子页的总入口：外面那个整页 state 只需要说「开的是哪一类」，挑页在这儿做。
 *
 * 从这里进来的页面是整页（不是弹层），所以返回就是退回设置主页那一屏，
 * 变形会把这页缩回它被点开的那一行。
 */
@Composable
internal fun SettingsPageContent(
    page: SettingsPageId,
    onBack: () -> Unit,
    onOpenHelp: () -> Unit,
    onSwitchAccount: suspend (SavedAccount) -> Boolean,
) {
    when (page) {
        SettingsPageId.Appearance -> AppearanceSettingsPage(onBack = onBack)
        SettingsPageId.ContentFilter -> ContentFilterSettingsPage(onBack = onBack)
        SettingsPageId.Account -> AccountSettingsPage(
            onBack = onBack,
            onSwitchAccount = onSwitchAccount,
        )

        SettingsPageId.Network -> NetworkSettingsPage(onBack = onBack)
        SettingsPageId.Image -> ImageSettingsPage(onBack = onBack)
        SettingsPageId.Reader -> ReaderSettingsPage(onBack = onBack)
        SettingsPageId.About -> AboutSettingsPage(onBack = onBack, onOpenHelp = onOpenHelp)
    }
}

/**
 * 设置子页的共用手感：左上角返回 + 标题。
 *
 * 整页容器、底色和变形动画都不在这里 —— 外面那套 `AnimatedContent` 已经把这页
 * 从被点的那一行长出来、盖住底部栏了，这层只管标题栏和内容。
 */
@Composable
private fun SettingsPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    PageScaffold(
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
                PageHeader(title = title)
            }
        },
        content = content,
    )
}

/** 外观：皮肤。皮肤是全局 state，选完当场换，不用退出去。 */
@Composable
internal fun AppearanceSettingsPage(onBack: () -> Unit) {
    SettingsPageScaffold(title = "外观", onBack = onBack) {
        item {
            PicaCard {
                DetailRow(icon = PicaIcon.Star, title = "皮肤", value = SkinState.current.label)
                PicaSlidingChipRow(
                    options = SkinState.skins.map { it.label },
                    selectedIndex = SkinState.skins.indexOfFirst { it == SkinState.current }
                        .coerceAtLeast(0),
                    onSelect = { index -> SkinState.select(SkinState.skins[index]) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    textStyle = MiuixTheme.textStyles.footnote1,
                    spacing = 8.dp,
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            PicaCard {
                DetailRow(PicaIcon.Grid, "主题", "Material You 基线配色")
            }
        }
    }
}

/**
 * 内容过滤：两个全局开关，外加「默认筛选规则」的入口。
 *
 * 打开和关闭都默认关，第一次登录时会问一次；改完立刻落盘，下次冷启动按新的来。
 *
 * 默认规则那条预设是列表和搜索「清掉筛选」之后回到的基线，所以它值得在设置里给个正经入口 ——
 * 以前只能进列表、开筛选面板、点「预设」、长按「默认规则」才够得着，四层深。
 */
@Composable
internal fun ContentFilterSettingsPage(onBack: () -> Unit) {
    var noHOnly by remember { mutableStateOf(ContentFilter.enabled) }
    var hideAi by remember { mutableStateOf(ContentFilter.hideAi) }
    var ruleEditorOpen by remember { mutableStateOf(false) }
    // `defaultQuery` 是现取的（读 FilterPresets.items 这个快照状态），改完这里会跟着重组。
    val defaultRule = FilterPresets.defaultQuery
    SettingsPageScaffold(title = "内容过滤", onBack = onBack) {
        item {
            PicaCard {
                SwitchRow(
                    icon = PicaIcon.Filter,
                    title = "只看无 H",
                    summary = "打开后列表只保留标签或简介里带「无 H / 無 H」的作品，平台上一般打成" +
                        "「無H內容」标签。搜索结果带简介，别的列表接口不带，所以主要看标签。" +
                        "默认关；第一次登录时会问一次。",
                    checked = noHOnly,
                    onCheckedChange = { on ->
                        noHOnly = on
                        ContentFilter.enabled = on
                    },
                )
                SwitchRow(
                    icon = PicaIcon.EyeOff,
                    title = "不看 AI",
                    summary = "打开后列表里去掉标签带 AI（像「AI作畫」）或标题里写着 AI 的作品。" +
                        "只按标题和标签判断，简介里提到 AI 的不算。默认关。",
                    checked = hideAi,
                    onCheckedChange = { on ->
                        hideAi = on
                        ContentFilter.hideAi = on
                    },
                )
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            PicaCard {
                PickerRow(
                    icon = PicaIcon.Filter,
                    title = "默认筛选规则",
                    value = defaultRuleSummary(defaultRule),
                    onClick = { ruleEditorOpen = true },
                )
            }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "列表和搜索里点「不使用」之后回到的就是这套条件。这里改的其实就是预设里" +
                    "「${FilterPresets.DEFAULT_NAME}」那一条，两处改的是同一份。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    if (ruleEditorOpen) {
        // 直接复用列表页那个筛选面板：同一套条件、同一套手感，写完落回默认规则那条预设。
        // 长按预设、新建预设这些能力跟着一起带过来，在设置里也能用，不算多出来的东西。
        ComicFilterDialog(
            sort = defaultRule.sort,
            finished = ComicFinished.entries.firstOrNull { it.value == defaultRule.finished }
                ?: ComicFinished.All,
            tags = defaultRule.tags,
            excludedTags = defaultRule.excludedTags,
            tagSuggestions = emptyList(),
            onApply = { newSort, newFinished, newTags, newExcluded, newCategories,
                newExcludedCategories, newKeywords, newExcludedKeywords ->
                FilterPresets.update(
                    FilterPresets.DEFAULT_NAME,
                    CustomQuery(
                        keyword = "",
                        sort = newSort,
                        finished = newFinished.value,
                        tags = newTags,
                        excludedTags = newExcluded,
                        categories = newCategories,
                        excludedCategories = newExcludedCategories,
                        keywords = newKeywords,
                        excludedKeywords = newExcludedKeywords,
                    ),
                )
                ruleEditorOpen = false
            },
            onDismiss = { ruleEditorOpen = false },
            categories = defaultRule.categories,
            excludedCategories = defaultRule.excludedCategories,
            keywords = defaultRule.keywords,
            excludedKeywords = defaultRule.excludedKeywords,
        )
    }
}

/** 把默认规则那六组条件说成一行，给设置项当值显示。 */
private fun defaultRuleSummary(query: CustomQuery): String = buildList {
    if (query.categories.isNotEmpty()) add("只要 ${query.categories.size} 个分类")
    if (query.excludedCategories.isNotEmpty()) add("排除 ${query.excludedCategories.size} 个分类")
    if (query.tags.isNotEmpty()) add("只要 ${query.tags.size} 个标签")
    if (query.excludedTags.isNotEmpty()) add("排除 ${query.excludedTags.size} 个标签")
    if (query.keywords.isNotEmpty()) add("包含 ${query.keywords.size} 个词")
    if (query.excludedKeywords.isNotEmpty()) add("屏蔽 ${query.excludedKeywords.size} 个词")
    when (query.finished) {
        true -> add("只看完结")
        false -> add("只看连载")
        null -> Unit
    }
    if (!query.sort.isNullOrBlank()) add("排序 ${query.sort}")
}.joinToString(" · ").ifEmpty { "什么都不筛" }

/**
 * 账号：记住账号、当前账号、多账号切换。
 *
 * - 记住账号只保存 token 和账号名，不存密码；关掉会把已经存的 token 一起清掉，
 *   下次得重新登录。退出登录只清 token、账号名留着。
 * - 切换是用存下的 token 重新握手一次，令牌失效就地提示，不会静默失败。
 */
@Composable
internal fun AccountSettingsPage(
    onBack: () -> Unit,
    onSwitchAccount: suspend (SavedAccount) -> Boolean,
) {
    val colors = MiuixTheme.colorScheme
    val session = remember { SessionStore() }
    var savedAccount by remember { mutableStateOf(session.savedAccount) }
    var accounts by remember { mutableStateOf(session.accounts) }
    var rememberOn by remember { mutableStateOf(session.remember) }
    var switchOpen by remember { mutableStateOf(false) }
    var switchingTo by remember { mutableStateOf<String?>(null) }
    var switchError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    SettingsPageScaffold(title = "账号", onBack = onBack) {
        item {
            PicaCard {
                SwitchRow(
                    icon = PicaIcon.Person,
                    title = "记住账号",
                    summary = "只存令牌和账号名，不存密码。关掉会清掉已存的令牌，下次打开要重新登录。",
                    checked = rememberOn,
                    onCheckedChange = { on ->
                        rememberOn = on
                        session.remember = on
                        // 刚关掉的话，本机已经没令牌了，账号名也一起忘掉。
                        savedAccount = session.savedAccount
                        // 开着的时候要是这次登录还没落盘（比如登录时没勾），现在就补上。
                        if (on) {
                            val token = pica.token.value
                            if (!token.isNullOrBlank()) {
                                session.save(token, savedAccount.orEmpty())
                                savedAccount = session.savedAccount
                            }
                        }
                    },
                )
                DetailRow(
                    icon = PicaIcon.Lock,
                    title = "保存的账号",
                    value = savedAccount ?: "还没有",
                )
                PickerRow(
                    icon = PicaIcon.Person,
                    title = "切换账号",
                    value = if (accounts.size <= 1) "还没有别的账号" else "${accounts.size} 个账号",
                    onClick = { switchOpen = true },
                )
            }
        }
    }

    if (!switchOpen) return
    val pop = rememberDialogPop(onDismiss = { switchOpen = false })
    PicaAlertDialog(
        onDismissRequest = pop::dismiss,
        pop = pop,
        title = { Text("切换账号") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (accounts.isEmpty()) {
                    Text(
                        text = "还没有记住任何账号。登录时把「记住账号」开着，" +
                            "登过的号都会记在这里。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceSecondary,
                    )
                }
                accounts.forEach { item ->
                    val current = item.account == savedAccount
                    val busy = switchingTo == item.account
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !current && switchingTo == null) {
                                scope.launch {
                                    switchingTo = item.account
                                    switchError = null
                                    val ok = onSwitchAccount(item)
                                    switchingTo = null
                                    if (ok) {
                                        accounts = session.accounts
                                        savedAccount = session.savedAccount
                                        switchOpen = false
                                    } else {
                                        switchError = "「${item.account}」的登录状态失效了，重新输一次密码"
                                    }
                                }
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PicaGlyph(PicaIcon.Person, Modifier.size(18.dp), colors.onSurfaceSecondary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = item.account,
                            style = MiuixTheme.textStyles.body1,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(8.dp))
                        when {
                            busy -> PicaCircularProgress(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.primary,
                            )

                            current -> Text(
                                text = "当前",
                                style = MiuixTheme.textStyles.footnote2,
                                color = colors.primary,
                            )

                            else -> PicaGlyph(
                                PicaIcon.ArrowRight,
                                Modifier.size(16.dp),
                                colors.onSurfaceSecondary,
                            )
                        }
                    }
                }
                if (accounts.size == 1 && switchError == null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "再登录一个号，这里就能一键切过去。",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceSecondary,
                    )
                }
                switchError?.let { message ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = message,
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.error,
                    )
                }
            }
        },
        confirmButton = {
            PicaTextButton(onClick = pop::dismiss) { Text("取消") }
        },
    )
}

/**
 * 网络：线路怎么选、域名怎么解析、图片优先用哪些地址。
 *
 * 这一页原来挤在设置主页里，十几项连成一片；拆成两张卡之后是「线路」和「解析与图片源」。
 *
 * 说明（改代码时就近看）：
 *
 * - 线路的开关改完立即生效：关掉自动测速会当场停掉正在跑的测速，之后不会再自己换线路，
 *   网络变了要手动去线路页重选。快速进入关掉后每次启动会多等一次测速。
 * - DoH 打开后接口走 DoH 解析，图片不走（图片直接钉 Cloudflare 地址，更省事）。
 *   一个可信地址都拿不到时会自动关掉开关并退回系统 DNS，这里的开关也会跟着变回关；
 *   单个端点挂掉会在几路端点之间自动换到还能用的那一路。
 * - 图片 IP 优选：地址优先用 /init 下发的图床，但图床域名在很多网络上会被系统解析成
 *   别的公司的 IP，所以图片请求单独钉一组 Cloudflare 地址，系统解析排后面兜底。
 *   启动后后台把候选地址挨个测一遍，按握手耗时挑最快的几台（500ms 以内的取最好的 10 台），
 *   之后每 30 分钟重测；冷启动先用 /init 下发的官方源，优选测完再顶到前面。
 *   接口域名也在 Cloudflare 后面，同一份顺序也管接口。
 *   关掉就不再后台测速，只用 /init 下发的地址加内置种子。
 *   只要手上有优选池，就不会再自动测线路；请求连不上时先在池子里换一台地址，
 *   连着换三台都不行才重新测一遍线路。
 */
@Composable
internal fun NetworkSettingsPage(onBack: () -> Unit) {
    val route = remember { RouteStore() }
    val preferences = remember { LinePreferences() }
    val line = route.savedLine
    val latency = route.savedLatencyMs
    val ipCount = route.savedIps.size
    var autoProbe by remember { mutableStateOf(preferences.autoProbe) }
    var fastEntry by remember { mutableStateOf(preferences.fastEntry) }
    var doh by remember { mutableStateOf(preferences.doh) }
    var useImageIps by remember { mutableStateOf(preferences.imageIps) }
    // 「几分钟前」要自己走：本次会话用单调时间，冷启动后拿存盘的绝对时间算。
    val imageIpsAgo by produceState(-1L) {
        while (true) {
            val mark = ImageIpsStatus.finishedAt
            value = if (mark != null) {
                mark.elapsedNow().inWholeSeconds
            } else {
                ImageIpsStatus.lastFinishedAtEpochSeconds
                    ?.let { (nowEpochSeconds() - it).coerceAtLeast(0) }
                    ?: -1L
            }
            delay(10_000)
        }
    }

    SettingsPageScaffold(title = "网络", onBack = onBack) {
        item {
            PicaCard {
                SwitchRow(
                    icon = PicaIcon.Speed,
                    title = "自动测速",
                    summary = "启动时测一遍线路，挑最快的用；关掉就用上次的线路，不测也不自动换" +
                        "（当场就会停掉正在跑的测速，不用重启）。",
                    checked = autoProbe,
                    onCheckedChange = { on ->
                        autoProbe = on
                        preferences.autoProbe = on
                        // 关掉之后别再让后台测速跑完顺手把线路切了。
                        if (!on) LineRouter.stop()
                    },
                )
                // 子开关：父开关关掉时置灰，但值留着，父开关开回来还是原来的选择。
                SwitchRow(
                    icon = PicaIcon.Bolt,
                    title = "快速进入并后台测速",
                    summary = "先按上次的线路进主界面，测速在后台跑；关掉就停在线路选择页，等测完再进。",
                    checked = fastEntry,
                    enabled = autoProbe,
                    indent = true,
                    onCheckedChange = { on ->
                        fastEntry = on
                        preferences.fastEntry = on
                    },
                )
                Spacer(Modifier.height(6.dp))
                DetailRow(
                    icon = PicaIcon.ArrowRight,
                    title = "线路",
                    value = line?.let { "${it.title} · 通道 ${it.channel}" } ?: "还没选",
                )
                DetailRow(
                    icon = PicaIcon.Gear,
                    title = "测速",
                    value = when {
                        !autoProbe -> "自动测速已关"
                        latency != null -> "$latency ms"
                        ipCount > 0 -> "$ipCount 个下发 IP"
                        else -> "系统解析"
                    },
                )
                // 后台测速列表：换完线路会重测一遍，这里就是最近一次的结果，不通的明确标出来。
                LineRouter.statuses.forEach { status ->
                    DetailRow(
                        icon = PicaIcon.Bolt,
                        title = status.line.title,
                        value = status.latencyMs?.let { "$it ms" } ?: "不通",
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            PicaCard {
                SwitchRow(
                    icon = PicaIcon.Shield,
                    title = "DoH 解析",
                    summary = "用 DNS over HTTPS 解析所有域名（接口、图片），绕开被污染的 DNS。" +
                        "默认关；打了之后每次启动多问一次 DoH（和 /init 并行，不会多等一个来回）。" +
                        "解析不通会自动关掉这个开关，不会让应用变成连不上。",
                    checked = doh,
                    onCheckedChange = { on ->
                        doh = on
                        preferences.doh = on
                    },
                )
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    icon = PicaIcon.Speed,
                    title = "图片 IP 优选",
                    summary = "后台把 Cloudflare 官方地址段取样测一遍，500ms 以内的按延迟取最好的 10 台，" +
                        "图片和接口轮着用；关掉只用 /init 下发的地址。开关立即生效，不用重启。",
                    checked = useImageIps,
                    onCheckedChange = { on ->
                        useImageIps = on
                        preferences.imageIps = on
                        ImageIps.updateEnabled(on)
                        if (!on) {
                            ImageIps.preferOfficialFirst()
                            ImageIpsStatus.off()
                        }
                    },
                )
                Spacer(Modifier.height(6.dp))
                DetailRow(
                    icon = PicaIcon.Gear,
                    title = "优选状态",
                    value = imageIpsPhaseText(),
                )
                DetailRow(
                    icon = PicaIcon.Bolt,
                    title = "地址池",
                    value = imageIpsPoolText(),
                )
                DetailRow(
                    icon = PicaIcon.Speed,
                    title = "上次完成",
                    value = imageIpsAgoText(imageIpsAgo),
                )
            }
        }
    }
}

/**
 * 图片与缓存：图床返回多大、一次并发下几页、本地缓存占了多少。
 *
 * - 图片质量对应官方那套 `image-quality` 请求头（original / low / medium / high），
 *   图床按它决定返回的尺寸；原图最清楚也最费流量，默认「中」和官方一致。
 * - 缓存并发是每本同时下几页，也当全局网络上限用；改完立刻生效。
 * - 清除缓存只清 Coil 的图片缓存（内存 + 磁盘），不动登录态、线路和阅读进度。
 */
@Composable
internal fun ImageSettingsPage(onBack: () -> Unit) {
    val preferences = remember { LinePreferences() }
    val downloadPrefs = remember { DownloadPreferences() }
    val platformContext = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    var qualityIndex by remember { mutableStateOf(preferences.imageQuality) }
    var qualityMenuOpen by remember { mutableStateOf(false) }
    var concurrencyIndex by remember {
        mutableStateOf(
            DownloadPreferences.CHOICES.indexOf(downloadPrefs.concurrency).coerceAtLeast(0),
        )
    }
    var concurrencyMenuOpen by remember { mutableStateOf(false) }
    var cacheBytes by remember { mutableStateOf(-1L) }
    LaunchedEffect(platformContext) { cacheBytes = imageCacheBytes(platformContext) }
    var clearing by remember { mutableStateOf(false) }

    SettingsPageScaffold(title = "图片与缓存", onBack = onBack) {
        item {
            PicaCard {
                // 画质：官方也是每张图带 image-quality 头，图床按档位返回不同尺寸。
                Box {
                    PickerRow(
                        icon = PicaIcon.Star,
                        title = "图片质量",
                        value = imageQualityLabel(qualityIndex),
                        onClick = { qualityMenuOpen = true },
                    )
                    PicaDropdownMenu(
                        expanded = qualityMenuOpen,
                        onDismissRequest = { qualityMenuOpen = false },
                    ) {
                        IMAGE_QUALITY_CHOICES.forEach { (index, label) ->
                            PicaDropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    qualityMenuOpen = false
                                    qualityIndex = index
                                    preferences.imageQuality = index
                                    // 偏好 setter 会同步 ImageQualitySetting，下一张图就按新档位来。
                                },
                            )
                        }
                    }
                }
                Box {
                    PickerRow(
                        icon = PicaIcon.Download,
                        title = "缓存并发",
                        value = "${DownloadPreferences.CHOICES[concurrencyIndex]} 页",
                        onClick = { concurrencyMenuOpen = true },
                    )
                    PicaDropdownMenu(
                        expanded = concurrencyMenuOpen,
                        onDismissRequest = { concurrencyMenuOpen = false },
                    ) {
                        DownloadPreferences.CHOICES.forEachIndexed { index, value ->
                            PicaDropdownMenuItem(
                                text = {
                                    Text(
                                        if (value == DownloadPreferences.DEFAULT_CONCURRENCY) {
                                            "$value 页（默认）"
                                        } else {
                                            "$value 页"
                                        },
                                    )
                                },
                                onClick = {
                                    concurrencyMenuOpen = false
                                    concurrencyIndex = index
                                    downloadPrefs.concurrency = value
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            PicaCard {
                PickerRow(
                    icon = PicaIcon.Close,
                    title = "清除图片缓存",
                    value = if (clearing) "清理中…" else formatBytes(cacheBytes),
                    onClick = {
                        if (!clearing) {
                            scope.launch {
                                clearing = true
                                cacheBytes = clearImageCache(platformContext)
                                clearing = false
                            }
                        }
                    },
                )
            }
        }
    }
}

/** 阅读：目前只有音量键翻页，以后阅读器相关的开关都放这儿。 */
@Composable
internal fun ReaderSettingsPage(onBack: () -> Unit) {
    val readerPrefs = remember { ReaderPreferences() }
    // 音量键翻页：默认开，改完立刻落盘，阅读器里按键时现读。
    var volumeKeysTurnPage by remember { mutableStateOf(readerPrefs.volumeKeysTurnPage) }

    SettingsPageScaffold(title = "阅读", onBack = onBack) {
        item {
            PicaCard {
                SwitchRow(
                    icon = PicaIcon.Bolt,
                    title = "音量键翻页",
                    summary = "阅读器里音量加翻上一页、音量减翻下一页，不调音量，单手看的时候省得去够屏幕。" +
                        "关掉就恢复成调音量。默认开，改完立即生效。",
                    checked = volumeKeysTurnPage,
                    onCheckedChange = { on ->
                        volumeKeysTurnPage = on
                        readerPrefs.volumeKeysTurnPage = on
                    },
                )
            }
        }
    }
}

/** 关于：版本、更新、帮助、调试入口，以及那个能戳出星星的彩蛋页。 */
@Composable
internal fun AboutSettingsPage(
    onBack: () -> Unit,
    onOpenHelp: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val openBrowser = rememberBrowserOpener()
    var checkingUpdate by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showNetwork by remember { mutableStateOf(false) }

    SettingsPageScaffold(title = "关于", onBack = onBack) {
        item {
            PicaCard {
                PickerRow(
                    icon = PicaIcon.Download,
                    title = "检查更新",
                    value = if (checkingUpdate) "检查中…" else APP_VERSION,
                    onClick = {
                        if (checkingUpdate) return@PickerRow
                        checkingUpdate = true
                        scope.launch {
                            when (val result = UpdatePrompt.checkNow()) {
                                is UpdateResult.Ok ->
                                    if (result.info == null) {
                                        PicaToast.show("已经是最新版本 $APP_VERSION")
                                    }

                                is UpdateResult.Failed ->
                                    PicaToast.show("连不上 GitHub：${result.reason}")
                            }
                            checkingUpdate = false
                        }
                    },
                )
                PickerRow(
                    icon = PicaIcon.Help,
                    title = "使用帮助",
                    value = "离线",
                    onClick = onOpenHelp,
                )
                PickerRow(
                    icon = PicaIcon.Speed,
                    title = "网络链路",
                    value = "调试",
                    onClick = { showNetwork = true },
                )
                PickerRow(
                    icon = PicaIcon.Notice,
                    title = "关于本应用",
                    value = "PicaCompose",
                    onClick = { showAbout = true },
                )
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            PicaCard {
                LinkRow(
                    icon = PicaIcon.Star,
                    title = "GitHub",
                    url = REPO_URL,
                    onClick = { openBrowser(REPO_URL) },
                )
                // 两套接口来源完全不同，别并成一行：漫画走官方那套带签名和 token 的接口，
                // 动漫是第三方苹果CMS 采集站 —— 无鉴权、`code == 1` 才算成功、分页是
                // `page / pagecount`。看见 `code` 不是 200 就慌的时候，翻回这两行能对上。
                DetailRow(PicaIcon.ArrowRight, "漫画接口", "picaapi · 签名鉴权")
                DetailRow(PicaIcon.ArrowRight, "动漫接口", "maccmsapi · 苹果CMS")
            }
        }
    }

    if (showAbout) AboutScreen(onDismiss = { showAbout = false })
    if (showNetwork) NetworkDebugScreen(onDismiss = { showNetwork = false })
}

/** 画质菜单项：索引对应 [com.picacompose.picaapi.ImageQuality]，从最清楚到最省流量排。 */
private val IMAGE_QUALITY_CHOICES = listOf(
    0 to "原图",
    3 to "高",
    2 to "中",
    1 to "低",
)

/** 画质索引 → 界面文案。 */
internal fun imageQualityLabel(index: Int): String =
    IMAGE_QUALITY_CHOICES.firstOrNull { it.first == index }?.second ?: "中"

/** 后台优选现在的状态。 */
private fun imageIpsPhaseText(): String = when (ImageIpsStatus.phase) {
    ImageIpsStatus.Phase.Off -> "已关闭"
    ImageIpsStatus.Phase.Idle -> "准备中"
    ImageIpsStatus.Phase.Scanning -> "测速中 ${ImageIpsStatus.tested}/${ImageIpsStatus.total}"
    ImageIpsStatus.Phase.Done -> "已完成"
    ImageIpsStatus.Phase.Failed -> "这轮没测出可用地址"
}

/** 池子里现在有什么：优选结果、候选数量，或者退回官方源时的说明。 */
private fun imageIpsPoolText(): String = when {
    ImageIpsStatus.phase == ImageIpsStatus.Phase.Off -> "只用 /init 下发的地址"
    ImageIpsStatus.phase == ImageIpsStatus.Phase.Scanning && ImageIpsStatus.pool.isNotEmpty() ->
        "先用着 ${ImageIpsStatus.pool.size} 台 · ${ImageIpsStatus.fastestMs ?: 0}ms"

    ImageIpsStatus.phase == ImageIpsStatus.Phase.Idle && ImageIpsStatus.pool.isNotEmpty() ->
        "上次测的 ${ImageIpsStatus.pool.size} 台，等这轮重测"

    ImageIpsStatus.pool.isEmpty() -> "官方源 + 内置种子"
    else -> ImageIpsStatus.fastestMs
        ?.let { "${it}ms 最快 · ${ImageIpsStatus.pool.size} 台" }
        ?: "${ImageIpsStatus.pool.size} 台"
}

/** 上一轮是什么时候测完的。 */
private fun imageIpsAgoText(seconds: Long): String = when {
    seconds < 0 -> "还没有测过"
    seconds < 60 -> "刚刚"
    seconds < 3600 -> "${seconds / 60} 分钟前"
    else -> "${seconds / 3600} 小时前"
}
