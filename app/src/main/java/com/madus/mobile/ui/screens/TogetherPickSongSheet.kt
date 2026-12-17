package com.madus.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.madus.mobile.MadusApp
import com.madus.mobile.data.AppearanceMode
import com.madus.mobile.data.BilibiliApi
import com.madus.mobile.data.LocalPlaylistStore
import com.madus.mobile.domain.MusicSourceType
import com.madus.mobile.domain.Track
import com.madus.mobile.ui.components.CoverArt
import com.madus.mobile.ui.components.TrackRow
import com.madus.mobile.ui.theme.appearanceTokens
import com.madus.mobile.ui.theme.iosClickable
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TogetherPickSongSheet(
    recentTracks: List<Track>,
    onPick: (Track) -> Unit,
    onPlayQueue: (List<Track>, Int, String, Boolean) -> Unit = { tracks, idx, _, _ ->
        tracks.getOrNull(idx)?.let(onPick)
    },
    onImportPlaylist: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val tokens = appearanceTokens()
    val app = MadusApp.instance

    // 0 = 视频/音乐搜索, 1 = 导入歌单, 2 = B站收藏, 3 = 我喜欢, 4 = 最近听过
    var tabIndex by remember { mutableIntStateOf(0) }
    // false = 听歌，true = 看视频（同步给房间内所有人）
    var videoMode by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }

    var likedTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var localPlaylists by remember { mutableStateOf<List<LocalPlaylistStore.LocalPlaylist>>(emptyList()) }
    var selectedPlaylist by remember { mutableStateOf<LocalPlaylistStore.LocalPlaylist?>(null) }
    var favFolders by remember { mutableStateOf<List<BilibiliApi.FavFolder>>(emptyList()) }
    var selectedFolder by remember { mutableStateOf<BilibiliApi.FavFolder?>(null) }
    var folderTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var folderLoading by remember { mutableStateOf(false) }

    fun playableOf(list: List<Track>): List<Track> = list.filter {
        it.bvid.isNotBlank() || !it.streamUrl.isNullOrBlank()
    }

    fun playFrom(tracks: List<Track>, index: Int, title: String) {
        if (tracks.isEmpty()) return
        onPlayQueue(tracks, index.coerceIn(0, tracks.lastIndex), title, videoMode)
        onDismiss()
    }

    fun shuffleAndPlay(tracks: List<Track>, title: String) {
        if (tracks.isEmpty()) return
        playFrom(tracks.shuffled(), 0, "$title · 随机")
    }

    LaunchedEffect(Unit) {
        likedTracks = playableOf(
            runCatching { app.likedStore.tracks() }
                .getOrDefault(emptyList())
                .filter { it.source == MusicSourceType.BILIBILI },
        )
        localPlaylists = runCatching { app.localPlaylistStore.listNonEmpty() }
            .getOrDefault(emptyList())
            .map { pl -> pl.copy(tracks = playableOf(pl.tracks)) }
            .filter { it.tracks.isNotEmpty() }
        favFolders = runCatching { app.biliApi.favFolders() }.getOrDefault(emptyList())
    }

    fun runSearch(raw: String) {
        val clean = raw.trim()
        if (clean.isEmpty()) return
        keyboard?.hide()
        searchLoading = true
        searchError = null
        scope.launch {
            val bv = BilibiliApi.parseBvid(clean)
            val list = runCatching {
                if (bv != null) {
                    val parts = app.biliApi.listArchiveParts(bv)
                    parts.ifEmpty { app.biliApi.search(clean, 24) }
                } else {
                    app.biliApi.search(clean, 24)
                }
            }.getOrElse { err ->
                searchError = err.message ?: "搜索失败"
                emptyList()
            }
            searchResults = playableOf(list)
            searchLoading = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "一起听 · 点歌",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "所有人都可点歌 · 支持听歌 / 看视频 · 歌单与 B 站收藏一键连播",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            val tabs = listOf("搜索", "歌单", "收藏", "喜欢", "最近")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tabs.forEachIndexed { idx, label ->
                    val selected = tabIndex == idx
                    val shape = RoundedCornerShape(tokens.cornerSm)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .border(
                                width = tokens.borderWidth,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(
                                        alpha = if (tokens.mode == AppearanceMode.SoftGlass) 0.25f else 0.7f,
                                    )
                                },
                                shape = shape,
                            )
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            )
                            .iosClickable {
                                tabIndex = idx
                                selectedFolder = null
                                selectedPlaylist = null
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            PickerVideoModeSwitch(
                videoMode = videoMode,
                onChange = { videoMode = it },
            )
            Spacer(Modifier.height(12.dp))

            if (tabIndex == 0) {
                val inputShape = RoundedCornerShape(tokens.cornerSm)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(inputShape)
                        .border(
                            tokens.borderWidth,
                            MaterialTheme.colorScheme.outline.copy(
                                alpha = if (tokens.mode == AppearanceMode.SoftGlass) 0.28f else 0.9f,
                            ),
                            inputShape,
                        )
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    if (videoMode) "搜 MV / 视频 / 歌名 / BV号，点下去全房间一起看…" else "搜歌名 / UP主 / BV 号，点下去全房间一起听…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(tokens.cornerXs))
                            .background(MaterialTheme.colorScheme.primary)
                            .iosClickable { runSearch(query) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "搜索",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            when (tabIndex) {
                0 -> {
                    when {
                        searchLoading -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }

                        searchError != null -> Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                searchError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }

                        searchResults.isEmpty() -> EmptyHint(
                            if (videoMode) "搜一个 B 站视频，马上全房间一起看" else "搜一首 B 站歌曲，马上全房间一起听",
                        )

                        else -> {
                            val searchTitle = "搜索 · ${query.trim()}"
                            Column(Modifier.fillMaxSize()) {
                                PickerActionRow(
                                    count = searchResults.size,
                                    onPlayAll = { playFrom(searchResults, 0, searchTitle) },
                                    onShuffle = { shuffleAndPlay(searchResults, searchTitle) },
                                )
                                PickerTrackList(searchResults, videoMode) { idx ->
                                    playFrom(searchResults, idx, searchTitle)
                                }
                            }
                        }
                    }
                }

                1 -> {
                    val current = selectedPlaylist
                    if (current == null) {
                        Column(Modifier.fillMaxSize()) {
                            PickerImportShortcut {
                                onDismiss()
                                onImportPlaylist()
                            }
                            Spacer(Modifier.height(8.dp))
                            if (localPlaylists.isEmpty()) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) { EmptyHint("暂无已导入歌单，点上方按钮从网易云 / QQ / B站链接导入") }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 24.dp),
                                ) {
                                    items(localPlaylists, key = { it.id }) { pl ->
                                        val plTracks = pl.tracks
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { selectedPlaylist = pl }
                                                .padding(vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CoverArt(
                                                coverUrl = pl.customCoverPath ?: plTracks.firstOrNull()?.coverUrl,
                                                size = 48.dp,
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    pl.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    "${plTracks.size} 首 · 点击查看并可一键连播",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                            Text(
                                                "播放",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .iosClickable { playFrom(plTracks, 0, pl.title) }
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                            )
                                            Icon(
                                                Icons.Default.ChevronRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        val plTracks = current.tracks
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IconButton(onClick = { selectedPlaylist = null }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回歌单")
                                }
                                Text(
                                    current.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PickerActionRow(
                                count = plTracks.size,
                                onPlayAll = { playFrom(plTracks, 0, current.title) },
                                onShuffle = { shuffleAndPlay(plTracks, current.title) },
                            )
                            if (plTracks.isEmpty()) {
                                EmptyHint("该歌单暂无可用 B 站曲目")
                            } else {
                                PickerTrackList(plTracks, videoMode) { idx ->
                                    playFrom(plTracks, idx, current.title)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    val curFolder = selectedFolder
                    if (curFolder == null) {
                        if (favFolders.isEmpty()) {
                            EmptyHint("登录后可查看你的 B 站收藏夹")
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 24.dp),
                            ) {
                                items(favFolders, key = { it.id }) { folder ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedFolder = folder
                                                folderLoading = true
                                                folderTracks = emptyList()
                                                scope.launch {
                                                    folderTracks = playableOf(
                                                        runCatching {
                                                            app.biliApi.favTracks(folder.id, maxPages = 20)
                                                        }.getOrDefault(emptyList()),
                                                    )
                                                    folderLoading = false
                                                }
                                            }
                                            .padding(vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CoverArt(coverUrl = folder.cover.takeIf { it.isNotBlank() }, size = 48.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                folder.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${folder.count} 个内容",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Icon(
                                            Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                                    )
                                }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IconButton(onClick = { selectedFolder = null }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回收藏夹")
                                }
                                Text(
                                    curFolder.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (folderLoading) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        CircularProgressIndicator()
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            "正在读取完整收藏夹…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else if (folderTracks.isEmpty()) {
                                EmptyHint("该收藏夹暂无可用内容")
                            } else {
                                PickerActionRow(
                                    count = folderTracks.size,
                                    onPlayAll = { playFrom(folderTracks, 0, curFolder.title) },
                                    onShuffle = { shuffleAndPlay(folderTracks, curFolder.title) },
                                )
                                PickerTrackList(folderTracks, videoMode) { idx ->
                                    playFrom(folderTracks, idx, curFolder.title)
                                }
                            }
                        }
                    }
                }

                3 -> {
                    if (likedTracks.isEmpty()) {
                        EmptyHint("「我喜欢」里暂无 B 站曲目")
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            PickerActionRow(
                                count = likedTracks.size,
                                onPlayAll = { playFrom(likedTracks, 0, "我喜欢") },
                                onShuffle = { shuffleAndPlay(likedTracks, "我喜欢") },
                            )
                            PickerTrackList(likedTracks, videoMode) { idx ->
                                playFrom(likedTracks, idx, "我喜欢")
                            }
                        }
                    }
                }

                4 -> {
                    val biliRecent = remember(recentTracks) {
                        playableOf(
                            recentTracks.filter { it.source == MusicSourceType.BILIBILI },
                        )
                    }
                    if (biliRecent.isEmpty()) {
                        EmptyHint("最近播放暂无 B 站曲目")
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            PickerActionRow(
                                count = biliRecent.size,
                                onPlayAll = { playFrom(biliRecent, 0, "最近听过") },
                                onShuffle = { shuffleAndPlay(biliRecent, "最近听过") },
                            )
                            PickerTrackList(biliRecent, videoMode) { idx ->
                                playFrom(biliRecent, idx, "最近听过")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerVideoModeSwitch(
    videoMode: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "播放方式",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        PickerModeChip(
            label = "听歌",
            selected = !videoMode,
            onClick = { onChange(false) },
        )
        PickerModeChip(
            label = "看视频",
            selected = videoMode,
            onClick = { onChange(true) },
        )
    }
}

@Composable
private fun PickerModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                },
                shape = shape,
            )
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .iosClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun PickerImportShortcut(onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), shape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
            .iosClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "＋ 从网易云 / QQ / B站歌单链接快速导入",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PickerActionRow(
    count: Int,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary)
                .iosClickable(onClick = onPlayAll)
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "播放全部（$count 首）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    RoundedCornerShape(10.dp),
                )
                .iosClickable(onClick = onShuffle)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Shuffle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "随机",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyHint(msg: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            msg,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PickerTrackList(
    tracks: List<Track>,
    videoMode: Boolean,
    onSelect: (Int) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        items(tracks.size, key = { idx -> "${tracks[idx].id}#$idx" }) { idx ->
            val track = tracks[idx]
            TrackRow(
                track = track,
                onClick = { onSelect(idx) },
                trailing = {
                    Text(
                        if (videoMode) "看视频" else "点歌",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
        }
    }
}
