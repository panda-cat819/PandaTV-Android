package com.pandatv.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.OfflineDownloadManager
import com.pandatv.android.model.DownloadState
import com.pandatv.android.model.VideoItem

private sealed class OverlayRoute {
    data class Detail(val video: VideoItem, val variants: List<VideoItem>) : OverlayRoute()
    data class Player(val request: PlayerRequest) : OverlayRoute()
}

@Composable
fun PandaTVApp(
    repository: AppRepository,
    downloadManager: OfflineDownloadManager
) {
    val downloads by downloadManager.items.collectAsState()
    val activeDownloadCount = remember(downloads) { downloads.count { it.state != DownloadState.COMPLETED } }

    LaunchedEffect(Unit) {
        repository.syncDailyPresetSources(force = false)
        if (repository.cloudSync.isSignedIn) {
            repository.cloudSync.syncAll(isInitialMerge = true)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val backStack = remember { mutableStateListOf<OverlayRoute>() }

    BackHandler(enabled = backStack.isNotEmpty()) {
        backStack.removeLastOrNull()
    }

    val topRoute = backStack.lastOrNull()
    if (topRoute != null) {
        when (topRoute) {
            is OverlayRoute.Detail -> DetailScreen(
                initialVideo = topRoute.video,
                variants = topRoute.variants,
                repository = repository,
                downloadManager = downloadManager,
                onBack = { backStack.removeLastOrNull() },
                onPlay = { video, group, idx ->
                    backStack.add(OverlayRoute.Player(PlayerRequest.Online(video, group, idx)))
                }
            )
            is OverlayRoute.Player -> PlayerScreen(
                request = topRoute.request,
                repository = repository,
                downloadManager = downloadManager,
                onBack = { backStack.removeLastOrNull() }
            )
        }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Movie, null) },
                    label = { Text("探索") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.LiveTv, null) },
                    label = { Text("直播") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Search, null) },
                    label = { Text("搜尋") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (activeDownloadCount > 0) {
                                    Badge { Text("$activeDownloadCount") }
                                }
                            }
                        ) {
                            Icon(Icons.Default.DownloadForOffline, null)
                        }
                    },
                    label = { Text("離線") }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Default.Tune, null) },
                    label = { Text("設定") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> HomeScreen(
                    repository = repository,
                    onOpenVideo = { video, variants ->
                        backStack.add(OverlayRoute.Detail(video, variants))
                    },
                    onResumeHistory = { item ->
                        val localEps = downloadManager.items.value
                            .filter { it.state == DownloadState.COMPLETED && it.videoTitle.trim().equals(item.video.title.trim(), ignoreCase = true) }
                            .sortedBy { it.episodeIndex }
                        if (item.video.sourceID == "offline" && localEps.isNotEmpty()) {
                            val idx = localEps.indexOfFirst { it.episodeIndex == item.episodeIndex }.takeIf { it >= 0 } ?: 0
                            backStack.add(OverlayRoute.Player(PlayerRequest.OfflinePlaylist(localEps, idx)))
                        } else {
                            val hasLiveSource = repository.activeSources().any { it.id == item.video.sourceID }
                            val grp = item.video.playGroups.firstOrNull { it.name == item.groupName }
                                ?: item.video.preferredPlayGroup
                            if (hasLiveSource && grp != null) {
                                val idx = item.episodeIndex.coerceIn(0, grp.episodes.lastIndex)
                                backStack.add(OverlayRoute.Player(PlayerRequest.Online(item.video, grp, idx)))
                            } else {
                                backStack.add(OverlayRoute.Detail(item.video, listOf(item.video)))
                            }
                        }
                    },
                    onOpenSettings = { selectedTab = 4 }
                )
                1 -> LiveScreen(
                    repository = repository,
                    onPlayChannel = { ch ->
                        backStack.add(OverlayRoute.Player(PlayerRequest.Live(ch)))
                    }
                )
                2 -> SearchScreen(
                    repository = repository,
                    onOpenVideo = { video, variants ->
                        backStack.add(OverlayRoute.Detail(video, variants))
                    }
                )
                3 -> DownloadsScreen(
                    repository = repository,
                    downloadManager = downloadManager,
                    onPlayOffline = { episodes, idx ->
                        backStack.add(OverlayRoute.Player(PlayerRequest.OfflinePlaylist(episodes, idx)))
                    }
                )
                4 -> SettingsScreen(
                    repository = repository,
                    downloadManager = downloadManager
                )
            }
        }
    }
}
