package com.madus.mobile.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.madus.mobile.domain.MusicSourceType
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import com.madus.mobile.ui.components.BiliRecognizeFab
import com.madus.mobile.ui.components.BiliRecognizeResultSheet
import com.madus.mobile.ui.components.CollectSheet
import com.madus.mobile.ui.components.CommentsSheet
import com.madus.mobile.ui.components.ImportPlaylistSheet
import com.madus.mobile.ui.components.MiniPlayerBar
import com.madus.mobile.ui.components.PlaySourceSheet
import com.madus.mobile.ui.components.ShortVideoGuideOverlay

import com.madus.mobile.ui.navigation.RootTab
import com.madus.mobile.ui.navigation.Routes
import com.madus.mobile.ui.screens.BiliFavListScreen
import com.madus.mobile.ui.screens.FullscreenVideoScreen
import com.madus.mobile.ui.screens.HomeScreen
import com.madus.mobile.MadusApp
import com.madus.mobile.data.ThemeSettings
import com.madus.mobile.data.VisualTheme
import com.madus.mobile.ui.liquid.LiquidBackground
import com.madus.mobile.ui.liquid.LiquidFloatingChrome
import com.madus.mobile.ui.liquid.LocalHazeState
import com.madus.mobile.ui.liquid.LocalLiquidChromeBottom
import com.madus.mobile.ui.theme.LiquidChromeMetrics
import com.madus.mobile.ui.theme.MadusMotion
import com.madus.mobile.ui.theme.iosClickable
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.madus.mobile.ui.screens.LibraryScreen
import com.madus.mobile.ui.screens.MeScreen
import com.madus.mobile.ui.screens.NotInterestedScreen
import com.madus.mobile.ui.screens.NowPlayingScreen
import com.madus.mobile.ui.screens.PlaylistDetailScreen
import com.madus.mobile.ui.screens.QueueScreen
import com.madus.mobile.ui.screens.RecommendScreen
import com.madus.mobile.ui.screens.SearchScreen
import com.madus.mobile.ui.components.QualityPickerSheet
import com.madus.mobile.ui.components.SleepTimerSheet
import com.madus.mobile.ui.screens.AiChatScreen
import com.madus.mobile.ui.screens.AiConfigScreen
import com.madus.mobile.ui.screens.CacheManagerScreen
import com.madus.mobile.ui.screens.AboutEasterEggScreen
import com.madus.mobile.ui.screens.ChangelogScreen
import com.madus.mobile.ui.screens.UpdateScreen
import com.madus.mobile.ui.screens.PlaybackPrefsScreen
import com.madus.mobile.ui.screens.SettingsScreen
import com.madus.mobile.ui.screens.TogetherScreen
import com.madus.mobile.ui.screens.UpSpaceScreen
import com.madus.mobile.ai.AiChatViewModel
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState

private data class TabItem(
    val tab: RootTab,
    val icon: ImageVector,
)

/** 5 栏均衡导航：首页 · 搜索 · 推荐 · 曲库 · 我的（一起听入口在推荐页上拉菜单） */
private val classicTabs = listOf(
    TabItem(RootTab.Home, Icons.Outlined.Home),
    TabItem(RootTab.Search, Icons.Outlined.Search),
    TabItem(RootTab.Recommend, Icons.Outlined.Album),
    TabItem(RootTab.Library, Icons.Outlined.LibraryMusic),
    TabItem(RootTab.Me, Icons.Outlined.Person),
)

@Composable
fun MadusRoot(
    modifier: Modifier = Modifier,
    vm: AppViewModel = viewModel(factory = AppViewModel.factory()),
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val togetherState by MadusApp.instance.togetherManager.ui.collectAsStateWithLifecycle()
    val onRecommend = route == RootTab.Recommend.route
    val onTogetherJoined = route == RootTab.Together.route && togetherState.isJoined
    val onPlaylist = route == Routes.PLAYLIST
    // 根 Tab 显示底栏；一起听页面（大厅/房间）都隐藏底栏，给聊天与键盘留全高空间
    val showTabChrome = route != null &&
        route in RootTab.routes &&
        route != Routes.FULLSCREEN_VIDEO &&
        route != RootTab.Together.route

    val home by vm.home.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val recommend by vm.recommend.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val playback by vm.playback.collectAsStateWithLifecycle()
    val showPlaylistMini = onPlaylist && playback.current != null
    val playlistDetail by vm.playlistDetail.collectAsStateWithLifecycle()
    val queueTracks by vm.queueTracks.collectAsStateWithLifecycle()
    val queueSearch by vm.queueSearch.collectAsStateWithLifecycle()
    val playMode by vm.playMode.collectAsStateWithLifecycle()
    val collect by vm.collect.collectAsStateWithLifecycle()
    val llmCfg by MadusApp.instance.llmConfigStore.state.collectAsStateWithLifecycle()
    val playSource by vm.playSource.collectAsStateWithLifecycle()
    val comments by vm.comments.collectAsStateWithLifecycle()
    val upSpace by vm.upSpace.collectAsStateWithLifecycle()
    val importPlaylist by vm.importPlaylist.collectAsStateWithLifecycle()
    val trackReplace by vm.trackReplace.collectAsStateWithLifecycle()
    val biliRecognize by vm.biliRecognize.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val actionToast by vm.actionToast.collectAsStateWithLifecycle()
    val notInterestedTracks by vm.notInterestedTracks.collectAsStateWithLifecycle()
    val longPlayHint by vm.longPlayHint.collectAsStateWithLifecycle()
    val playerSettings by vm.playerSettings.collectAsStateWithLifecycle()
    val sleepRemainingMs by vm.sleepRemainingMs.collectAsStateWithLifecycle()
    val sleepSelectedMinutes by vm.sleepSelectedMinutes.collectAsStateWithLifecycle()
    val sleepCustomMinutes by vm.sleepCustomMinutes.collectAsStateWithLifecycle()
    val cacheManager by vm.cacheManager.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var snackJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val accessibility = androidx.compose.ui.platform.LocalAccessibilityManager.current
    val context = LocalContext.current
    val themeSettings by MadusApp.instance.themePrefs.flow.collectAsState(
        initial = ThemeSettings(),
    )
    val liquid = themeSettings.visualTheme == VisualTheme.Canvas
    LaunchedEffect(liquid, themeSettings.wallpaperMode) {
        if (liquid) {
            MadusApp.instance.themePrefs.ensureDailyWallpaper(force = false)
        }
    }
    var showQualityPicker by remember { mutableStateOf(false) }
    var showSleepPicker by remember { mutableStateOf(false) }
    /** 清屏短视频内搜索浮层（不切 Tab，避免退出残留） */
    var immersiveSearchOpen by remember { mutableStateOf(false) }
    var showShortGuide by remember { mutableStateOf(false) }
    /** 识曲悬浮球：提升到 Root 记忆，切 tab 不丢位置/收起态 */
    var biliFabOffsetY by remember { mutableFloatStateOf(0f) }
    var biliFabExpanded by remember { mutableStateOf(true) }
    // initial=false：未读到 DataStore 前宁可先出指引，避免漏第一次
    val gestureGuideSeen by MadusApp.instance.playerPrefs
        .guideSeenForModeFlow(playerSettings.gestureMode)
        .collectAsState(initial = false)

    fun shareCurrent() {
        val text = vm.shareTextForCurrent() ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, "分享"))
    }

    val sleepLabel = if (sleepRemainingMs > 0) {
        val m = (sleepRemainingMs / 60_000).toInt()
        val s = ((sleepRemainingMs / 1000) % 60).toInt()
        "${m}:${s.toString().padStart(2, '0')}"
    } else null

    /**
     * 打开歌单详情：轻量进栈，少做 pop/跳转，退出后再点不卡手。
     * 仍避免叠在 recommend 上。
     */
    fun navigateToPlaylistScreen() {
        val cur = nav.currentBackStackEntry?.destination?.route
        if (cur == Routes.PLAYLIST) {
            // 已在详情：openPlaylist 已刷新数据
            return
        }
        if (cur == RootTab.Recommend.route) {
            // 轻量：弹回首页再进歌单，避免叠在播放台上
            nav.popBackStack(RootTab.Home.route, inclusive = false)
        }
        nav.navigate(Routes.PLAYLIST) {
            launchSingleTop = true
            restoreState = false
        }
    }

    /** 打开歌单详情：只浏览；极短保护防连点误触播放 */
    fun openPlaylistScreen(pl: com.madus.mobile.domain.Playlist) {
        vm.openPlaylist(pl)
        navigateToPlaylistScreen()
    }

    /** 离开歌单详情：一发 pop，尽量干脆 */
    fun leavePlaylistScreen() {
        if (nav.currentBackStackEntry?.destination?.route == Routes.PLAYLIST) {
            nav.popBackStack()
        }
        vm.cancelPlaylistLoad()
        // 若下面是推荐台，弹回首页（避免「关歌单却进播放」）
        if (nav.currentBackStackEntry?.destination?.route == RootTab.Recommend.route) {
            nav.popBackStack(RootTab.Home.route, inclusive = false)
        }
    }

    /** 跳到推荐页电台台面（搜索/点播/迷你条）。歌单详情点播放不再走这里。 */
    fun openRecommendPlayer() {
        runCatching { nav.popBackStack(Routes.PLAYLIST, inclusive = true) }
        vm.cancelPlaylistLoad()
        nav.navigate(RootTab.Recommend.route) {
            popUpTo(nav.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    /** 点歌 → 进推荐页当电台台面播放，不另开独立播放页 */
    fun playAndOpen(
        track: com.madus.mobile.domain.Track,
        queue: List<com.madus.mobile.domain.Track>,
        sourceLabel: String? = null,
        sourceId: String? = null,
        loopAll: Boolean = false,
    ) {
        // 先点播（同步 suppress 推荐自动播），再跳转
        // 有明确歌单/列表上下文时默认整表循环，不接推荐无限流
        val finiteContext = !sourceId.isNullOrBlank() && sourceId != "recommend"
        vm.playTrack(
            track = track,
            queue = queue,
            loopAll = loopAll || finiteContext,
            resumeIfSame = false,
            sourceLabel = sourceLabel,
            sourceId = sourceId,
        )
        if (!liquid) openRecommendPlayer()
    }

    /**
     * 主搜索 Tab 点播：原逻辑插播 + 进推荐台。
     * 清屏短视频搜索走浮层，不经过这里。
     */
    fun playSearchAndOpen(track: com.madus.mobile.domain.Track) {
        vm.clearSearchFromImmersiveVideo()
        vm.playSearchTrack(track)
        if (!liquid) openRecommendPlayer()
    }

    LaunchedEffect(onRecommend) {
        if (onRecommend) vm.onEnterRecommend()
    }

    fun flashSnack(msg: String, action: AppViewModel.ActionToast? = null) {
        snackJob?.cancel()
        snackbar.currentSnackbarData?.dismiss()
        snackJob = scope.launch {
            val hasAction = !action?.actionLabel.isNullOrBlank()
            val base = if (hasAction) 4_000L else (action?.holdMs ?: 1_100L).coerceIn(800L, 1_400L)
            val duration = accessibility?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = base, containsIcons = false,
                containsText = true, containsControls = hasAction,
            ) ?: base
            val result = kotlinx.coroutines.withTimeoutOrNull(duration) {
                snackbar.showSnackbar(msg, actionLabel = action?.actionLabel, duration = SnackbarDuration.Indefinite)
            }
            if (result == SnackbarResult.ActionPerformed && action?.actionId == AppViewModel.ACTION_UNDO_NOT_INTERESTED) {
                vm.undoNotInterested()
            }
        }
    }

    LaunchedEffect(collect.toast) {
        val msg = collect.toast ?: return@LaunchedEffect
        flashSnack(msg)
        vm.clearCollectToast()
    }

    LaunchedEffect(toast) {
        val msg = toast ?: return@LaunchedEffect
        flashSnack(msg)
        vm.clearToast()
    }

    LaunchedEffect(actionToast) {
        val t = actionToast ?: return@LaunchedEffect
        flashSnack(t.message, t)
        vm.clearActionToast()
    }

    fun selectRootTab(tab: RootTab) {
        if (tab == RootTab.Home || tab == RootTab.Library) {
            runCatching { nav.popBackStack(Routes.PLAYLIST, inclusive = true) }
            if (tab == RootTab.Home) {
                runCatching { nav.popBackStack(Routes.BILI_FAVS, inclusive = true) }
            }
            vm.cancelPlaylistLoad()
        }
        if (tab == RootTab.Search) {
            vm.clearSearchFromImmersiveVideo()
        }
        nav.navigate(tab.route) {
            popUpTo(nav.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = tab != RootTab.Home
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = if (liquid) androidx.compose.ui.graphics.Color.Transparent
        else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        snackbarHost = {
            val snackLift = if (liquid) {
                LiquidChromeMetrics.contentBottom(
                    showMini = playback.current != null &&
                        !onRecommend &&
                        !onTogetherJoined &&
                        route != Routes.NOW_PLAYING &&
                        route != Routes.FULLSCREEN_VIDEO,
                ) - LiquidChromeMetrics.contentExtra
            } else {
                0.dp
            }
            SnackbarHost(
                snackbar,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = snackLift),
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    modifier = Modifier.clickable { data.dismiss() },
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        bottomBar = {
            if (!liquid && (showTabChrome || showPlaylistMini)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.navigationBars),
                ) {
                    // 推荐台本身是播放器，一起听房间内自带舞台；其它页显示迷你条
                    if (playback.current != null && !onRecommend && !onTogetherJoined) {
                        MiniPlayerBar(
                            playback = playback,
                            onToggle = {
                                if (togetherState.isJoined) {
                                    MadusApp.instance.togetherManager.togglePlayPause()
                                } else {
                                    vm.togglePlay()
                                }
                            },
                            onNext = vm::next,
                            onPrevious = vm::previous,
                            // 房间中点迷你条回一起听，否则进推荐台
                            onOpenNowPlaying = {
                                if (togetherState.isJoined) {
                                    selectRootTab(RootTab.Together)
                                } else {
                                    openRecommendPlayer()
                                }
                            },
                            onOpenQueue = {
                                if (togetherState.isJoined) {
                                    selectRootTab(RootTab.Together)
                                } else {
                                    nav.navigate(Routes.QUEUE) { launchSingleTop = true }
                                }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    if (showTabChrome) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        LineSketchBottomBar(
                            route = route,
                            inTogetherRoom = togetherState.isJoined,
                            onSelect = ::selectRootTab,
                        )
                    }
                }
            }
        },
    ) { padding ->
        val bgHazeState = rememberHazeState()
        val density = LocalDensity.current
        val showMiniNow = liquid && playback.current != null &&
            !onRecommend &&
            !onTogetherJoined &&
            route != Routes.NOW_PLAYING && route != Routes.FULLSCREEN_VIDEO
        var chromeBottom by remember {
            mutableStateOf(LiquidChromeMetrics.contentBottom(showMiniNow))
        }
        LaunchedEffect(showMiniNow) {
            chromeBottom = LiquidChromeMetrics.contentBottom(showMiniNow)
        }
        CompositionLocalProvider(
            LocalHazeState provides bgHazeState.takeIf { liquid },
            LocalLiquidChromeBottom provides chromeBottom,
        ) {
        Box(Modifier.fillMaxSize()) {
        if (liquid) {
            LiquidBackground(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(bgHazeState),
            )
        }
        val contentPad = if (liquid) {
            androidx.compose.foundation.layout.PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = 0.dp,
            )
        } else {
            padding
        }
        Box(
            Modifier
                .padding(contentPad)
                .fillMaxSize(),
        ) {
            // 超长曲听太久：顶部轻提示条（像通知，不挡操作）
            if (!longPlayHint.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .zIndex(8f)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clickable { vm.dismissLongPlayHint() },
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 2.dp,
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            longPlayHint.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "知道了",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { vm.dismissLongPlayHint() }
                                .padding(start = 12.dp),
                        )
                    }
                }
            }
            NavHost(
                navController = nav,
                startDestination = RootTab.Home.route,
                modifier = Modifier.fillMaxSize(),
                enterTransition = {
                    MadusMotion.enterFor(
                        initialState.destination.route,
                        targetState.destination.route,
                    )
                },
                exitTransition = {
                    MadusMotion.exitFor(
                        initialState.destination.route,
                        targetState.destination.route,
                    )
                },
                popEnterTransition = {
                    MadusMotion.popEnterFor(
                        initialState.destination.route,
                        targetState.destination.route,
                    )
                },
                popExitTransition = {
                    MadusMotion.popExitFor(
                        initialState.destination.route,
                        targetState.destination.route,
                    )
                },
            ) {
                composable(RootTab.Home.route) {
                    HomeScreen(
                        state = home,
                        // 首页最近播放是有限列表，必须带 source，避免沿用「recommend」后自动塞推荐
                        onPlayTrack = { track, queue ->
                            playAndOpen(
                                track,
                                queue,
                                sourceLabel = "最近播放",
                                sourceId = "recent",
                                loopAll = true,
                            )
                        },
                        onOpenPlaylist = { pl -> openPlaylistScreen(pl) },
                        onCollectTrack = { vm.openCollectSheet(it) },
                        onRemoveRecent = vm::removeFromRecent,
                        onClearRecent = vm::clearRecent,
                        onOpenMe = {
                            nav.navigate(RootTab.Me.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onOpenRecentTab = {
                            if (liquid) {
                                vm.openRecentPlaylist()
                                nav.navigate(Routes.PLAYLIST) { launchSingleTop = true }
                            } else {
                                nav.navigate(RootTab.Recommend.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                                vm.setRecommendSegment(com.madus.mobile.ui.RecommendSegment.Recent)
                            }
                        },
                        onOpenLibrary = { selectRootTab(RootTab.Library) },
                        onOpenBiliList = {
                            nav.navigate(Routes.BILI_FAVS) { launchSingleTop = true }
                        },
                        onOpenRadio = { openRecommendPlayer() },
                        onOpenBiliLogin = { vm.requestLogin(MusicSourceType.BILIBILI) },
                        onStartRadio = { vm.startRecommendIfReady() },
                        onNextRadio = {
                            if (playback.current != null) vm.next() else vm.startRecommendIfReady()
                        },
                    )
                }
                composable(RootTab.Search.route) {
                    SearchScreen(
                        state = search,
                        onQueryChange = vm::onSearchQueryChange,
                        onSubmit = vm::submitSearch,
                        onSuggestionClick = vm::applySearchSuggestion,
                        onLoadMore = vm::loadMoreSearch,
                        onPlayTrack = { track ->
                            if (trackReplace.active) {
                                vm.applyReplaceTrack(track)
                                // 换歌后回队列或歌单更顺手
                                runCatching { nav.popBackStack(Routes.QUEUE, inclusive = false) }
                            } else {
                                playSearchAndOpen(track)
                            }
                        },
                        onCollectTrack = { vm.openCollectSheet(it) },
                        onOpenAiSearch = {
                            if (!trackReplace.active) {
                                nav.navigate(Routes.AI_CHAT) { launchSingleTop = true }
                            }
                        },
                        replaceHintTitle = trackReplace.oldTitle.takeIf { trackReplace.active },
                        onCancelReplace = if (trackReplace.active) {
                            { vm.cancelReplaceTrack() }
                        } else {
                            null
                        },
                        browseRecent = home.recent,
                    )
                }
                composable(RootTab.Recommend.route) {
                    RecommendScreen(
                        state = recommend,
                        playback = playback,
                        onSegment = vm::setRecommendSegment,
                        onUpdateMusicTaste = vm::updateMusicTaste,
                        onUpdateTasteMode = vm::updateTasteMode,
                        onStyleFeedback = vm::setMusicStyleFeedback,
                        onFeedbackNotInterested = vm::toggleNotInterested,
                        onToggle = vm::togglePlay,
                        onNext = vm::next,
                        onPrevious = vm::previous,
                        onToggleLike = vm::toggleLikeCurrent,
                        onNotInterested = { vm.toggleNotInterested() },
                        onPlayTrack = { track, queue ->
                            // 推荐页「最近」分段：有限列表循环，勿继承 recommend 无限流
                            if (recommend.segment == com.madus.mobile.ui.RecommendSegment.Recent) {
                                playAndOpen(
                                    track,
                                    queue,
                                    sourceLabel = "最近播放",
                                    sourceId = "recent",
                                    loopAll = true,
                                )
                            } else {
                                playAndOpen(
                                    track,
                                    queue,
                                    sourceLabel = recommend.sourceLabel,
                                    sourceId = recommend.sourceId,
                                )
                            }
                        },
                        onOpenQueue = {
                            nav.navigate(Routes.QUEUE) { launchSingleTop = true }
                        },
                        onSeek = vm::seek,
                        onCollectCurrent = { vm.openCollectSheet(null, openBiliTab = false) },
                        onCollectTrack = { vm.openCollectSheet(it, openBiliTab = false) },
                        onBiliCollectCurrent = { vm.openBiliCollectSheet(null) },
                        onOpenPlaySource = { nav.navigate(Routes.QUEUE) { launchSingleTop = true } },
                        onRemoveRecent = vm::removeFromRecent,
                        onClearRecent = vm::clearRecent,
                        onImmersive = {
                            if (playback.current != null) {
                                nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true }
                            }
                        },
                        onShare = { shareCurrent() },
                        onComments = { vm.openComments() },
                        onCache = vm::cacheCurrentTrack,
                        onRelatedRadio = vm::playRelatedRadio,
                        onStartRadio = vm::startRecommendIfReady,
                        onRefreshRadio = vm::refreshForYouRecommend,
                        onLogin = { vm.requestLogin(MusicSourceType.BILIBILI) },
                        onQualityClick = { showQualityPicker = true },
                        onSleepClick = { showSleepPicker = true },
                        qualityLabel = playerSettings.quality.label,
                        sleepLabel = sleepLabel,
                        videoMode = playerSettings.videoMode,
                        onVideoModeChange = vm::setVideoMode,
                        // 视频也进清屏=心动模式（无边框全屏）
                        onFullscreen = {
                            if (playback.current != null) {
                                nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true }
                            }
                        },
                        onOpenUp = {
                            val t = playback.current ?: return@RecommendScreen
                            // 防双击双开：已在 UP 页则只刷新
                            if (nav.currentBackStackEntry?.destination?.route != Routes.UP_SPACE) {
                                nav.navigate(Routes.UP_SPACE) {
                                    launchSingleTop = true
                                }
                            }
                            vm.openUpSpace(t)
                        },
                        onOpenNowPlaying = {
                            nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true }
                        },
                        onOpenTogether = { selectRootTab(RootTab.Together) },
                        togetherJoined = togetherState.isJoined,
                    )
                }
                composable(RootTab.Together.route) {
                    val biliSession = me.sessions.firstOrNull { it.source == MusicSourceType.BILIBILI }
                    val defaultNick = biliSession?.displayName
                        ?.takeIf {
                            biliSession.isLoggedIn &&
                                it.isNotBlank() &&
                                it != "未登录 · 点此登录"
                        }
                        .orEmpty()
                    val tm = MadusApp.instance.togetherManager
                    TogetherScreen(
                        state = togetherState,
                        defaultNickname = defaultNick,
                        currentSoloTrack = playback.current.takeIf { !togetherState.isJoined },
                        recentTracks = home.recent,
                        recommendTracks = recommend.feed,
                        cachedTracks = cacheManager.items,
                        onMinimizeRoom = { selectRootTab(RootTab.Home) },
                        onJoinRoom = { rId, nick, pwd, initial ->
                            tm.joinRoom(rId, nick, pwd, initial)
                        },
                        onLeaveRoom = tm::leaveRoom,
                        onUpdateServerUrl = tm::updateServerUrl,
                        onPickTrack = tm::pickTrack,
                        onPlayQueue = { tracks, index, title, videoMode ->
                            tm.playQueue(tracks, index, title, videoMode)
                        },
                        onSkipNext = tm::skipToNext,
                        onSkipPrevious = tm::skipToPrevious,
                        onVideoModeChange = tm::setVideoExpanded,
                        onImportPlaylist = { vm.openImportPlaylistSheet() },
                        onCollectTrack = { track -> vm.openCollectSheet(track) },
                        onCacheCurrent = { vm.cacheCurrentTrack() },
                        onRefreshCache = { vm.refreshCacheManager() },
                        onRemoveFromQueue = tm::removeRoomQueueItem,
                        onClearQueue = tm::clearRoomQueue,
                        onExitLobby = { selectRootTab(RootTab.Recommend) },
                        onTogglePlayPause = tm::togglePlayPause,
                        onSeekToMs = tm::seekToMs,
                        onSetPlaybackRate = tm::setPlaybackRate,
                        onToggleVideoExpanded = tm::toggleVideoExpanded,
                        onToggleControlMode = tm::toggleControlMode,
                        onToggleMic = {
                            tm.toggleMic {
                                val req = MadusApp.instance.requestMicPermission
                                if (req != null) {
                                    req { granted ->
                                        if (granted) {
                                            tm.onMicPermissionGranted()
                                        } else {
                                            scope.launch { flashSnack("需要麦克风权限才能开麦语音") }
                                        }
                                    }
                                } else {
                                    scope.launch { flashSnack("请在系统设置中授予以允许开麦") }
                                }
                            }
                        },
                        onToggleSpeaker = tm::toggleSpeaker,
                        onToggleVolumeDrawer = tm::toggleVolumeDrawer,
                        onToggleDanmaku = tm::toggleDanmaku,
                        onSetMediaVolume = tm::setMediaVolume,
                        onSetVoiceGain = tm::setVoiceGain,
                        onSendChat = tm::sendChat,
                        onClearError = tm::clearError,
                    )
                }
                composable(RootTab.Library.route) {
                    LaunchedEffect(Unit) { vm.refreshLibrary() }
                    LibraryScreen(
                        state = library,
                        onOpenPlaylist = { pl -> openPlaylistScreen(pl) },
                        onOpenRecent = {
                            vm.openRecentPlaylist()
                            navigateToPlaylistScreen()
                        },
                        onOpenBiliList = {
                            nav.navigate(Routes.BILI_FAVS) { launchSingleTop = true }
                        },
                        onOpenCache = {
                            vm.refreshCacheManager()
                            nav.navigate(Routes.CACHE_MANAGER) { launchSingleTop = true }
                        },
                        onCreatePlaylist = vm::createLocalPlaylist,
                        onPlayTrack = { track, queue ->
                            playAndOpen(
                                track,
                                queue,
                                sourceLabel = "最近播放",
                                sourceId = "recent",
                                loopAll = true,
                            )
                        },
                        onCollectTrack = { vm.openCollectSheet(it) },
                        onRemoveRecent = vm::removeFromRecent,
                        onLoginBili = { vm.requestLogin(MusicSourceType.BILIBILI) },
                        onImportPlaylist = vm::openImportPlaylistSheet,
                    )
                }
                composable(RootTab.Me.route) {
                    LaunchedEffect(Unit) { vm.refreshMeStats() }
                    MeScreen(
                        state = me,
                        onOpenBiliLogin = { vm.requestLogin(MusicSourceType.BILIBILI) },
                        onLogoutBili = {
                            vm.requestLogout(MusicSourceType.BILIBILI)
                            scope.launch { flashSnack("已退出") }
                        },
                        onOpenSettings = {
                            nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        },
                        onOpenEasterEgg = {
                            nav.navigate(Routes.ABOUT_EASTER_EGG) { launchSingleTop = true }
                        },
                        onAboutSystemToast = { msg ->
                            scope.launch { flashSnack(msg) }
                        },
                        onToolClick = { key ->
                            when (key) {
                                "playback" -> nav.navigate(Routes.PLAYBACK_PREFS) { launchSingleTop = true }
                                "cache" -> {
                                    vm.refreshCacheManager()
                                    nav.navigate(Routes.CACHE_MANAGER) { launchSingleTop = true }
                                }
                                "import" -> vm.openImportPlaylistSheet()
                                "hidden" -> nav.navigate(Routes.NOT_INTERESTED) { launchSingleTop = true }
                                "update" -> nav.navigate(Routes.UPDATE) {
                                    launchSingleTop = true
                                    // 已在栈顶则不重复压入
                                    restoreState = true
                                }
                                "changelog" -> nav.navigate(Routes.CHANGELOG) { launchSingleTop = true }
                                else -> scope.launch {
                                    when (key) {
                                        "local" -> scope.launch { flashSnack("本地文件扫描 · 后续版本") }
                                        else -> { /* about 已在 MeScreen 内部处理，不再每次弹窗 */ }
                                    }
                                }
                            }
                        },
                    )
                }
                composable(Routes.AI_CHAT) {
                    val aiVm: AiChatViewModel = viewModel(factory = AiChatViewModel.factory())
                    val aiState by aiVm.ui.collectAsStateWithLifecycle()
                    AiChatScreen(
                        state = aiState,
                        onBack = { nav.popBackStack() },
                        onOpenConfig = {
                            nav.navigate(Routes.AI_CONFIG) { launchSingleTop = true }
                        },
                        onInputChange = aiVm::onInputChange,
                        onSend = aiVm::send,
                        onSelectProfile = aiVm::setActiveProfile,
                        onDismissGuide = aiVm::dismissGuide,
                        onOpenHistory = aiVm::openHistory,
                        onCloseHistory = aiVm::closeHistory,
                        onNewChat = aiVm::newChat,
                        onOpenSession = aiVm::openSession,
                        onDeleteSession = aiVm::deleteSession,
                        onToggleRecord = aiVm::toggleRecording,
                        onCancelRecord = aiVm::cancelRecording,
          onPickImage = aiVm::sendImage,
          onPickVideo = aiVm::sendVideo,
          currentTrack = playback.current,
          currentPositionMs = playback.positionMs,
          onTogglePlaybackRecording = aiVm::togglePlaybackRecording,
          onExpandModelProcess = aiVm::expandModelProcess,
          onCollapseModelProcess = aiVm::collapseModelProcess,
          onPlayTrack = ::playSearchAndOpen,
                        onCollectTrack = { vm.openCollectSheet(it) },
                        onSearchCandidate = aiVm::searchHummingCandidate,
                    )
                }
                composable(Routes.AI_CONFIG) {
                    AiConfigScreen(
                        store = MadusApp.instance.llmConfigStore,
                        hummingStore = MadusApp.instance.hummingConfigStore,
                        onBack = { nav.popBackStack() },
                        onSaved = {
                            // 回到对话；刷新配置
                            nav.popBackStack()
                        },
                    )
                }
                composable(Routes.UPDATE) {
                    UpdateScreen(
                        onBack = { nav.popBackStack() },
                        onOpenChangelog = {
                            nav.navigate(Routes.CHANGELOG) { launchSingleTop = true }
                        },
                    )
                }
                composable(Routes.CHANGELOG) {
                    ChangelogScreen(onBack = { nav.popBackStack() })
                }
                composable(Routes.ABOUT_EASTER_EGG) {
                    AboutEasterEggScreen(
                        version = me.appVersion,
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(Routes.PLAYBACK_PREFS) {
                    PlaybackPrefsScreen(
                        playerSettings = playerSettings,
                        cacheLabel = me.cacheSizeLabel,
                        onBack = { nav.popBackStack() },
                        onSoundFx = vm::setSoundFx,
                        onAutoCache = vm::setAutoCache,
                        onGameMixAudio = vm::setGameMixAudio,
                        onGameLiteMode = vm::setGameLiteMode,
                        onNetworkIntensity = vm::setNetworkIntensity,
                        onOpenCacheManager = {
                            vm.refreshCacheManager()
                            nav.navigate(Routes.CACHE_MANAGER) { launchSingleTop = true }
                        },
                    )
                }
                composable(Routes.NOT_INTERESTED) {
                    NotInterestedScreen(
                        tracks = notInterestedTracks,
                        onBack = { nav.popBackStack() },
                        onUndo = { vm.undoNotInterested(it) },
                        onPlay = { track ->
                            playAndOpen(
                                track,
                                listOf(track),
                                sourceLabel = "不喜欢",
                                sourceId = "not-interested",
                            )
                        },
                    )
                }
                composable(Routes.CACHE_MANAGER) {
                    LaunchedEffect(Unit) { vm.refreshCacheManager() }
                    CacheManagerScreen(
                        state = cacheManager,
                        onBack = { nav.popBackStack() },
                        onRemove = vm::removeCachedTrack,
                        onClearOffline = vm::clearOfflineCacheOnly,
                        onClearStream = vm::clearStreamCacheOnly,
                        onClearAll = vm::clearStreamCache,
                        onPlay = { cached ->
                            playAndOpen(
                                cached.track,
                                listOf(cached.track),
                                sourceLabel = "缓存",
                                sourceId = "cache",
                                loopAll = true,
                            )
                        },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        settings = themeSettings,
                        videoMode = playerSettings.videoMode,
                        gestureMode = playerSettings.gestureMode,
                        onBack = { nav.popBackStack() },
                        onVisualTheme = { theme ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setVisualTheme(theme)
                            }
                        },
                        onAppearance = { mode ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setAppearance(mode)
                            }
                        },
                        onColorTheme = { theme ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setColorTheme(theme)
                            }
                        },
                        onLiquidAppearance = { mode ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setLiquidAppearance(mode)
                            }
                        },
                        onGlassTint = { tint ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setGlassTint(tint)
                            }
                        },
                        onPickWallpaper = { uri ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setWallpaperFromUri(uri)
                            }
                        },
                        onClearWallpaper = {
                            scope.launch {
                                MadusApp.instance.themePrefs.clearWallpaper()
                            }
                        },
                        onWallpaperDim = { dim ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setWallpaperDim(dim)
                            }
                        },
                        onWallpaperBlur = { blur ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setWallpaperBlur(blur)
                            }
                        },
                        onFollowWallpaperColor = { follow ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setFollowWallpaperColor(follow)
                            }
                        },
                        onWallpaperMode = { mode ->
                            scope.launch {
                                MadusApp.instance.themePrefs.setWallpaperMode(mode)
                            }
                        },
                        onPinWallpaper = {
                            scope.launch {
                                MadusApp.instance.themePrefs.pinCurrentWallpaper()
                                flashSnack("已固定这张壁纸")
                            }
                        },
                        onRollWallpaper = {
                            scope.launch {
                                val ok = MadusApp.instance.themePrefs.rollNewDailyWallpaper()
                                if (!ok) flashSnack("换图失败，稍后再试")
                            }
                        },
                        onDownloadWallpaper = {
                            scope.launch {
                                val ok = MadusApp.instance.themePrefs.saveCurrentWallpaperToGallery()
                                flashSnack(if (ok) "已存到相册" else "保存失败")
                            }
                        },
                        onVideoMode = vm::setVideoMode,
                        onGestureMode = vm::setGestureMode,
                    )
                }
                composable(Routes.PLAYLIST) {
                    val pl = playlistDetail.playlist
                    val id = pl?.id.orEmpty()
                    val isLiked = id == com.madus.mobile.data.LikedStore.LIKED_ID
                    val isRecent = id == "recent"
                    val isLocal = id.startsWith("local-")
                    // 本地 / 喜欢 / B站收藏夹：都能换封面；最近播放不支持换封面/删除
                    val canCover = id.isNotBlank() && !isRecent
                    val canRename = isLocal && !isLiked
                    val canRemove = isLocal || isLiked || isRecent
                    val canDeletePlaylist = isLocal && !isLiked
                    val isBiliFav = !isLocal && !isRecent && !isLiked &&
                        pl?.source == com.madus.mobile.domain.MusicSourceType.BILIBILI
                    PlaylistDetailScreen(
                        state = playlistDetail,
                        isLocalPlaylist = isLocal || isRecent,
                        canChangeCover = canCover,
                        canRename = canRename,
                        canRemoveTrack = canRemove,
                        canDeletePlaylist = canDeletePlaylist,
                        canCleanInvalid = isBiliFav,
                        onCleanInvalid = if (isBiliFav) {
                            { vm.cleanInvalidInCurrentBiliFav() }
                        } else {
                            null
                        },
                        onBack = { leavePlaylistScreen() },
                        onPlayTrack = { track, queue ->
                            // 进页短门闩 + 详情页手指落定后才可播（挡退出后连点误触）
                            if (!vm.markExplicitPlaylistPlay()) return@PlaylistDetailScreen
                            vm.playFromPlaylistDetail(track, queue)
                        },
                        onPlayAll = {
                            val tracks = playlistDetail.tracks
                            if (tracks.isEmpty()) return@PlaylistDetailScreen
                            if (!vm.markExplicitPlaylistPlay()) return@PlaylistDetailScreen
                            vm.playFromPlaylistDetail(startTrack = null, pageTracks = tracks)
                        },
                        onRename = { name ->
                            val pid = pl?.id ?: return@PlaylistDetailScreen
                            if (canRename) vm.renameLocalPlaylist(pid, name)
                        },
                        onRemoveTrack = { trackId ->
                            val pid = pl?.id ?: return@PlaylistDetailScreen
                            if (canRemove) vm.removeFromLocalPlaylist(pid, trackId)
                        },
                        onDeletePlaylist = {
                            val pid = pl?.id ?: return@PlaylistDetailScreen
                            if (canDeletePlaylist) {
                                vm.deleteLocalPlaylist(pid)
                                leavePlaylistScreen()
                            }
                        },
                        onCollectTrack = { vm.openCollectSheet(it) },
                        onSetCover = { uri ->
                            val pid = pl?.id ?: return@PlaylistDetailScreen
                            if (canCover) vm.setPlaylistCover(pid, uri)
                        },
                        onLoadMore = vm::loadMorePlaylistTracks,
                        onPrevPage = vm::loadPlaylistPrevPage,
                        onNextPage = vm::loadPlaylistNextPage,
                        onOpenUp = { track ->
                            if (nav.currentBackStackEntry?.destination?.route != Routes.UP_SPACE) {
                                nav.navigate(Routes.UP_SPACE) { launchSingleTop = true }
                            }
                            vm.openUpSpace(track)
                        },
                        onReplaceTrack = { track ->
                            val pid = pl?.id
                            vm.beginReplaceTrack(track, playlistId = pid)
                            nav.navigate(RootTab.Search.route) {
                                launchSingleTop = true
                                popUpTo(RootTab.Home.route) { saveState = true }
                                restoreState = true
                            }
                        },
                    )
                }
                composable(Routes.UP_SPACE) {
                    UpSpaceScreen(
                        state = upSpace,
                        onBack = {
                            vm.clearUpSpace()
                            nav.popBackStack()
                        },
                        onTab = vm::setUpSpaceTab,
                        onPlayTrack = { track, queue ->
                            // UP 投稿/合集详情也是分页；拉全量再入队，避免只有当前页
                            vm.playFromUpSpace(track, queue)
                            if (!liquid) openRecommendPlayer()
                        },
                        onOpenSeason = vm::openUpSeason,
                        onCloseSeason = vm::closeUpSeason,
                        onPrevPage = vm::loadUpVideosPrevPage,
                        onNextPage = vm::loadUpVideosNextPage,
                        onToggleFollow = vm::toggleFollowUp,
                    )
                }
                composable(Routes.BILI_FAVS) {
                    BiliFavListScreen(
                        playlists = home.playlists,
                        onBack = { nav.popBackStack() },
                        onOpen = { pl -> openPlaylistScreen(pl) },
                        onCleanAllInvalid = { vm.cleanInvalidInAllBiliFavs() },
                    )
                }
                composable(Routes.QUEUE) {
                    QueueScreen(
                        tracks = queueTracks.ifEmpty { playback.queue },
                        currentId = playback.current?.id,
                        playMode = playMode,
                        sourceLabel = recommend.sourceLabel,
                        queueSearch = queueSearch,
                        onBack = {
                            vm.clearQueueSearch()
                            nav.popBackStack()
                        },
                        onPlayTrack = { track, queue ->
                            // 队列内点播：保留当前来源，有限歌单继续循环、不接推荐流
                            playAndOpen(
                                track,
                                queue,
                                sourceLabel = recommend.sourceLabel,
                                sourceId = recommend.sourceId,
                            )
                        },
                        onClear = vm::clearQueue,
                        onRemove = vm::removeFromQueue,
                        onReplaceTrack = { track ->
                            vm.beginReplaceTrack(track)
                            nav.navigate(RootTab.Search.route) {
                                launchSingleTop = true
                                // 从队列去搜索：保留返回栈
                            }
                        },
                        onPlayNext = vm::queuePlayNext,
                        onShuffle = vm::shuffleQueue,
                        onCycleMode = vm::cyclePlayMode,
                        onMove = vm::moveInQueue,
                        onOpenPlaySource = vm::openPlaySourceSheet,
                        onCollectCurrent = { vm.openCollectSheet(null) },
                        onSearchQueryChange = vm::onQueueSearchQueryChange,
                        onSearchSubmit = vm::submitQueueSearch,
                        onSearchClear = vm::clearQueueSearch,
                        onPlaySearchResult = { track ->
                            // 队列搜索 = 普通插播，不强制清屏
                            vm.playFromQueueSearch(track)
                        },
                    )
                }
                composable(
                    route = Routes.NOW_PLAYING,
                    enterTransition = { MadusMotion.sheetIn() },
                    exitTransition = { fadeOut(MadusMotion.fade) },
                    popEnterTransition = { fadeIn(MadusMotion.fade) },
                    popExitTransition = { MadusMotion.sheetOut() },
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val inVideoUi = (playerSettings.videoMode || MadusApp.instance.videoModeEnabled) &&
                            (playback.current?.isVideoStream == true || playback.isLoading)
                        // 每种操作模式第一次进短视频都要看专属指引
                        LaunchedEffect(inVideoUi, gestureGuideSeen, playerSettings.gestureMode) {
                            if (inVideoUi && !gestureGuideSeen) showShortGuide = true
                        }
                        // 短视频右侧 UP 头像：切歌时懒加载 face
                        var shortUpFace by remember { mutableStateOf("") }
                        LaunchedEffect(playback.current?.id, playback.current?.ownerFace) {
                            val t = playback.current
                            shortUpFace = t?.ownerFace.orEmpty()
                            if (shortUpFace.isBlank() && t != null) {
                                shortUpFace = vm.loadOwnerFace(t)
                            }
                        }
                        NowPlayingScreen(
                            playback = playback,
                            liked = playback.current?.id?.let { recommend.likedIds.contains(it) } == true,
                            notInterested = playback.current?.id?.let { recommend.notInterestedIds.contains(it) } == true,
                            onBack = {
                                immersiveSearchOpen = false
                                showShortGuide = false
                                nav.popBackStack()
                            },
                            onToggle = vm::togglePlay,
                            onNext = vm::next,
                            onPrevious = vm::previous,
                            onSeek = vm::seek,
                            onToggleLike = vm::toggleLikeCurrent,
                            onNotInterested = { vm.toggleNotInterested() },
                            onOpenQueue = {
                                nav.navigate(Routes.QUEUE) { launchSingleTop = true }
                            },
                            onCollectLocal = { vm.openCollectSheet(null, openBiliTab = false) },
                            onCollectBili = { vm.openBiliCollectSheet(null) },
                            onComments = { vm.openComments() },
                            onCache = vm::cacheCurrentTrack,
                            onShare = { shareCurrent() },
                            onSearch = {
                                // 浮层搜索：不离开清屏页，避免 Surface/底栏残留
                                immersiveSearchOpen = true
                            },
                            onQualityClick = { showQualityPicker = true },
                            onSleepClick = { showSleepPicker = true },
                            qualityLabel = playerSettings.quality.label,
                            sleepLabel = sleepLabel,
                            playMode = playMode,
                            onCyclePlayMode = vm::cyclePlayMode,
                            soundFx = playerSettings.soundFx,
                            onCycleSoundFx = vm::cycleSoundFx,
                            videoMode = playerSettings.videoMode || MadusApp.instance.videoModeEnabled,
                            gestureMode = playerSettings.gestureMode,
                            onFullscreen = {
                                nav.navigate(Routes.FULLSCREEN_VIDEO) { launchSingleTop = true }
                            },
                            onSetSpeed = vm::setPlaybackSpeed,
                            onGetSpeed = vm::currentPlaybackSpeed,
                            onPlaySeries = { vm.playSeriesContinuous(null) },
                            ownerFaceUrl = shortUpFace,
                            onOpenUp = {
                                val t = playback.current ?: return@NowPlayingScreen
                                if (nav.currentBackStackEntry?.destination?.route != Routes.UP_SPACE) {
                                    nav.navigate(Routes.UP_SPACE) { launchSingleTop = true }
                                }
                                vm.openUpSpace(t)
                            },
                        )

                        if (showShortGuide && inVideoUi) {
                            ShortVideoGuideOverlay(
                                gestureMode = playerSettings.gestureMode,
                                onDismiss = {
                                    showShortGuide = false
                                    scope.launch {
                                        MadusApp.instance.playerPrefs
                                            .setGuideSeenForMode(playerSettings.gestureMode, true)
                                    }
                                },
                                modifier = Modifier.zIndex(3f),
                            )
                        }

                        if (immersiveSearchOpen) {
                            BackHandler { immersiveSearchOpen = false }
                            Surface(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f),
                                color = MaterialTheme.colorScheme.background,
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        IconButton(onClick = { immersiveSearchOpen = false }) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = "关闭搜索",
                                            )
                                        }
                                        Text(
                                            text = "搜索视频",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                    SearchScreen(
                                        state = search,
                                        onQueryChange = vm::onSearchQueryChange,
                                        onSubmit = vm::submitSearch,
                                        onSuggestionClick = vm::applySearchSuggestion,
                                        onLoadMore = vm::loadMoreSearch,
                                        onPlayTrack = { track ->
                                            vm.playSearchTrackFromImmersiveVideo(track)
                                            immersiveSearchOpen = false
                                        },
                                        onCollectTrack = { vm.openCollectSheet(it) },
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
                composable(Routes.FULLSCREEN_VIDEO) {
                    FullscreenVideoScreen(
                        playback = playback,
                        liked = playback.current?.id?.let { recommend.likedIds.contains(it) } == true,
                        notInterested = playback.current?.id?.let { recommend.notInterestedIds.contains(it) } == true,
                        qualityLabel = playerSettings.quality.label,
                        gestureMode = playerSettings.gestureMode,
                        onBack = { nav.popBackStack() },
                        onToggle = vm::togglePlay,
                        onNext = vm::next,
                        onPrevious = vm::previous,
                        onSeek = vm::seek,
                        onToggleLike = vm::toggleLikeCurrent,
                        onNotInterested = { vm.toggleNotInterested() },
                        onComments = { vm.openComments() },
                        onShare = { shareCurrent() },
                        onCollect = { vm.openCollectSheet(null, openBiliTab = false) },
                        onQualityClick = { showQualityPicker = true },
                        onSleepClick = { showSleepPicker = true },
                        onCache = vm::cacheCurrentTrack,
                        onSetSpeed = vm::setPlaybackSpeed,
                        onGetSpeed = vm::currentPlaybackSpeed,
                        onPlaySeries = { vm.playSeriesContinuous(null) },
                    )
                }
            }

            // 推荐页：B站识曲轻量悬浮球（空闲自动收起；非 LLM 半屏面板）
            if (onRecommend &&
                recommend.segment == com.madus.mobile.ui.RecommendSegment.Feed &&
                playback.current != null
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(8f),
                ) {
                    BiliRecognizeFab(
                        enabled = true,
                        state = biliRecognize,
                        onRecognize = vm::recognizeBiliBgmOnCurrent,
                        expanded = biliFabExpanded,
                        onExpandedChange = { biliFabExpanded = it },
                        offsetY = biliFabOffsetY,
                        onOffsetYDelta = { delta ->
                            val range = 280f * context.resources.displayMetrics.density
                            biliFabOffsetY = (biliFabOffsetY + delta).coerceIn(-range, range)
                        },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 0.dp),
                    )
                }
            }
        }
        if (liquid && (showTabChrome || showPlaylistMini)) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(LiquidChromeMetrics.edgeFade)
                    .offset(y = -(chromeBottom - LiquidChromeMetrics.contentExtra))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                androidx.compose.ui.graphics.Color.Transparent,
                                androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f),
                            ),
                        ),
                    ),
            )
            LiquidFloatingChrome(
                route = route,
                playback = playback,
                showMini = showMiniNow,
                showTabs = showTabChrome,
                onSelectTab = ::selectRootTab,
                onToggle = {
                    if (togetherState.isJoined) {
                        MadusApp.instance.togetherManager.togglePlayPause()
                    } else {
                        vm.togglePlay()
                    }
                },
                onPrevious = vm::previous,
                onNext = vm::next,
                onOpenMini = {
                    if (togetherState.isJoined) {
                        selectRootTab(RootTab.Together)
                    } else {
                        openRecommendPlayer()
                    }
                },
                inTogetherRoom = togetherState.isJoined,
                onChromeHeightPx = { px ->
                    chromeBottom = with(density) { px.toDp() } + LiquidChromeMetrics.contentExtra
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
        }

        if (biliRecognize.panelVisible) {
            BiliRecognizeResultSheet(
                state = biliRecognize,
                onDismiss = vm::dismissBiliRecognizePanel,
                onPlay = { track, queue ->
                    vm.playBiliRecognizeTrack(track, queue)
                },
            )
        }

        // Spotify-style add-to-playlist sheet
        val collectTrack = collect.track
        if (collect.visible && collectTrack != null) {
            CollectSheet(
                track = collectTrack,
                playlists = collect.playlists,
                tab = collect.tab,
                onTabChange = vm::setCollectTab,
                onDismiss = vm::dismissCollectSheet,
                onAddTo = vm::collectToPlaylist,
                onCreateAndAdd = vm::collectCreateAndAdd,
                onAddSeriesTo = vm::collectSeriesToLocal,
                onCreateSeriesAndAdd = vm::collectCreateSeriesAndAdd,
                biliLoggedIn = collect.biliLoggedIn,
                biliFolders = collect.biliFolders,
                selectedBiliFolderId = collect.selectedBiliFolderId,
                biliSyncing = collect.biliSyncing,
                onSelectBiliFolder = vm::setCollectBiliFolder,
                onConfirmBiliCollect = vm::collectToSelectedBiliFolder,
                onConfirmBiliSeriesCollect = vm::collectSeriesToSelectedBiliFolder,
                onLoginBili = { vm.requestLogin(MusicSourceType.BILIBILI) },
                onCreateBiliFolderAndCollect = vm::createBiliFolderAndCollect,
                seriesCount = collect.seriesCount,
            )
        }

        // 选择播放来源（换歌单听）
        if (playSource.visible) {
            PlaySourceSheet(
                currentSourceLabel = recommend.sourceLabel,
                sources = playSource.sources,
                onDismiss = vm::dismissPlaySourceSheet,
                onSelect = vm::selectPlaySource,
            )
        }

        if (comments.visible) {
            CommentsSheet(
                state = comments,
                onDismiss = vm::dismissComments,
                onDraftChange = vm::onCommentDraftChange,
                onPost = vm::postComment,
                onLoadMore = vm::loadMoreComments,
                onReply = vm::beginReplyComment,
                onCancelReply = vm::cancelReplyComment,
                onLoadAllReplies = vm::loadAllCommentReplies,
            )
        }

        if (importPlaylist.visible) {
            ImportPlaylistSheet(
                state = importPlaylist,
                onDismiss = vm::dismissImportPlaylistSheet,
                onInput = vm::onImportPlaylistInput,
                onStart = vm::startImportPlaylist,
                onContinue = vm::continueImportPlaylist,
            )
        }

        if (showQualityPicker) {
            QualityPickerSheet(
                current = playerSettings.quality,
                onSelect = vm::setQuality,
                onDismiss = { showQualityPicker = false },
            )
        }

        if (showSleepPicker) {
            SleepTimerSheet(
                activeMinutes = sleepSelectedMinutes.takeIf { it > 0 },
                remainingLabel = sleepLabel,
                lastCustomMinutes = sleepCustomMinutes.takeIf { it > 0 },
                onSelectMinutes = vm::setSleepTimer,
                onDismiss = { showSleepPicker = false },
            )
        }
    }
}

@Composable
private fun LineSketchBottomBar(
    route: String?,
    inTogetherRoom: Boolean = false,
    onSelect: (RootTab) -> Unit,
) {
    // 6 栏均衡：首页 · 搜索 · 推荐 · 一起听 · 曲库 · 我的
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        classicTabs.forEach { item ->
            BottomTabItem(
                item = item,
                selected = route == item.tab.route,
                showDot = inTogetherRoom && item.tab == RootTab.Together,
                onClick = { onSelect(item.tab) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomTabItem(
    item: TabItem,
    selected: Boolean,
    showDot: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .iosClickable(pressScale = 0.92f, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.tab.label,
                modifier = Modifier.size(22.dp),
                tint = if (selected) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (showDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.tab.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.onBackground
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .size(width = if (selected) 16.dp else 0.dp, height = 1.dp)
                .background(MaterialTheme.colorScheme.onBackground),
        )
    }
}
