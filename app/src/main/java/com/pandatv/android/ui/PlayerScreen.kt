package com.pandatv.android.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.OfflineDownloadManager
import com.pandatv.android.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

sealed class PlayerRequest {
    data class Online(val video: VideoItem, val group: PlaySourceGroup, val startIndex: Int) : PlayerRequest()
    data class OfflinePlaylist(val episodes: List<DownloadItem>, val startIndex: Int) : PlayerRequest()
    data class Live(val channel: LiveChannel) : PlayerRequest()
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    request: PlayerRequest,
    repository: AppRepository,
    downloadManager: OfflineDownloadManager,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val config = LocalConfiguration.current
    val isTablet = config.smallestScreenWidthDp >= 600
    var isFullscreen by remember { mutableStateOf(false) }
    var userDismissedLandscapeFullscreen by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()

    val resizeModes = remember {
        listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "原比例",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "滿版裁切",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "拉伸填滿"
        )
    }
    var resizeModeIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(config.orientation) {
        if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            if (!isTablet && !userDismissedLandscapeFullscreen) {
                isFullscreen = true
            }
        } else {
            userDismissedLandscapeFullscreen = false
            isFullscreen = false
        }
    }

    fun toggleFullscreen(enter: Boolean) {
        isFullscreen = enter
        if (enter) {
            userDismissedLandscapeFullscreen = false
            if (!isTablet) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else {
            userDismissedLandscapeFullscreen = true
            if (!isTablet) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                uiScope.launch {
                    delay(1500)
                    if (!isFullscreen) {
                        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            } else {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // Pressing hardware/gesture Back in fullscreen ALWAYS exits fullscreen first on both phones & tablets
    BackHandler(enabled = isFullscreen) {
        toggleFullscreen(false)
    }

    val downloads by downloadManager.items.collectAsState()
    val autoSkipEnabled by repository.autoSkipEnabled.collectAsState()
    val skipRules by repository.skipRules.collectAsState()

    var currentIndex by remember(request) {
        mutableIntStateOf(
            when (request) {
                is PlayerRequest.Online -> request.startIndex
                is PlayerRequest.OfflinePlaylist -> request.startIndex
                is PlayerRequest.Live -> 0
            }
        )
    }

    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSkipDialog by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var skipBanner by remember { mutableStateOf<String?>(null) }
    var canUndoSkip by remember { mutableStateOf(false) }
    var isPlayingOffline by remember { mutableStateOf(false) }
    var hasSkippedOutro by remember { mutableStateOf(false) }

    val totalCount = when (request) {
        is PlayerRequest.Online -> request.group.episodes.size
        is PlayerRequest.OfflinePlaylist -> request.episodes.size
        is PlayerRequest.Live -> 1
    }

    val showTitle = when (request) {
        is PlayerRequest.Online -> request.video.title
        is PlayerRequest.OfflinePlaylist -> request.episodes.getOrNull(currentIndex)?.videoTitle.orEmpty()
        is PlayerRequest.Live -> request.channel.name
    }

    val topTitle = when (request) {
        is PlayerRequest.Online -> {
            val ep = request.group.episodes.getOrNull(currentIndex)
            "${request.video.title}${if (ep != null) " · ${ep.title}" else ""}"
        }
        is PlayerRequest.OfflinePlaylist -> request.episodes.getOrNull(currentIndex)?.displayTitle ?: "離線播放"
        is PlayerRequest.Live -> "LIVE · ${request.channel.name}"
    }

    // Single ExoPlayer owned strictly by this screen and released immediately onDispose (zero ghost audio!)
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }

    fun saveCurrentProgress() {
        val posSec = exoPlayer.currentPosition / 1000.0
        val durSec = (exoPlayer.duration.takeIf { it > 0 } ?: 0L) / 1000.0
        if (posSec < 1.0) return
        when (request) {
            is PlayerRequest.Online -> {
                val ep = request.group.episodes.getOrNull(currentIndex) ?: return
                repository.recordOnlineProgress(
                    video = request.video,
                    groupName = request.group.name,
                    episodeIndex = currentIndex,
                    episodeTitle = ep.title,
                    positionSeconds = posSec,
                    durationSeconds = durSec
                )
            }
            is PlayerRequest.OfflinePlaylist -> {
                val ep = request.episodes.getOrNull(currentIndex) ?: return
                repository.recordOfflineProgress(
                    item = ep,
                    positionSeconds = posSec,
                    durationSeconds = durSec
                )
            }
            is PlayerRequest.Live -> Unit
        }
    }

    // Auto-hide Android status & navigation bars in Fullscreen + keep screen awake while watching
    DisposableEffect(isFullscreen) {
        val window = activity?.window
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            if (isFullscreen) {
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Release ExoPlayer cleanly and restore orientation when leaving PlayerScreen
    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && currentIndex + 1 < totalCount) {
                    saveCurrentProgress()
                    currentIndex += 1
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            saveCurrentProgress()
            exoPlayer.removeListener(listener)
            exoPlayer.stop()
            exoPlayer.release()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Load media whenever episode changes
    LaunchedEffect(request, currentIndex) {
        hasSkippedOutro = false
        statusText = ""
        skipBanner = null
        canUndoSkip = false

        var mediaUri: Uri? = null
        var resumeSec = 0.0

        when (request) {
            is PlayerRequest.Online -> {
                val ep = request.group.episodes.getOrNull(currentIndex)
                if (ep != null) {
                    val localDone = downloadManager.completedForUrl(ep.url)
                    if (localDone?.localPlayPath != null) {
                        mediaUri = Uri.fromFile(File(localDone.localPlayPath))
                        isPlayingOffline = true
                    } else {
                        mediaUri = Uri.parse(ep.url)
                        isPlayingOffline = false
                    }
                    val saved = repository.savedPosition(request.video.title, currentIndex)
                    if (saved > 5.0) resumeSec = saved
                }
            }
            is PlayerRequest.OfflinePlaylist -> {
                val ep = request.episodes.getOrNull(currentIndex)
                if (ep?.localPlayPath != null && File(ep.localPlayPath).exists()) {
                    mediaUri = Uri.fromFile(File(ep.localPlayPath))
                    isPlayingOffline = true
                    val saved = repository.savedPosition(ep.videoTitle, ep.episodeIndex)
                    if (saved > 5.0) resumeSec = saved
                }
            }
            is PlayerRequest.Live -> {
                mediaUri = Uri.parse(request.channel.streamURL)
                isPlayingOffline = false
            }
        }

        if (mediaUri == null) {
            statusText = "無法載入影片網址，請嘗試切換其他線路"
            return@LaunchedEffect
        }

        exoPlayer.setMediaItem(MediaItem.fromUri(mediaUri))
        exoPlayer.prepare()
        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)

        val rule = repository.skipRule(showTitle)
        if (resumeSec > 0.0) {
            exoPlayer.seekTo((resumeSec * 1000).toLong())
            statusText = "已續播上次觀看位置 ${formatTime(resumeSec)}"
        } else if (request !is PlayerRequest.Live && autoSkipEnabled && rule.isEnabled && rule.introSeconds > 2.0) {
            exoPlayer.seekTo((rule.introSeconds * 1000).toLong())
            skipBanner = "已自動跳過片頭 ${formatTime(rule.introSeconds)}"
            canUndoSkip = true
        }
        exoPlayer.play()
    }

    // Periodic 1s timer: save progress every 5s + check outro skip
    LaunchedEffect(request, currentIndex) {
        var tick = 0
        while (true) {
            delay(1000)
            tick++
            if (tick % 5 == 0) {
                saveCurrentProgress()
            }
            if (request !is PlayerRequest.Live && !hasSkippedOutro && autoSkipEnabled) {
                val rule = repository.skipRule(showTitle)
                val durSec = (exoPlayer.duration.takeIf { it > 0 } ?: 0L) / 1000.0
                val posSec = exoPlayer.currentPosition / 1000.0
                if (rule.isEnabled && rule.outroSeconds > 2.0 && durSec > 60.0 && posSec >= durSec - rule.outroSeconds) {
                    hasSkippedOutro = true
                    skipBanner = "已自動跳過片尾"
                    canUndoSkip = false
                    if (currentIndex + 1 < totalCount) {
                        saveCurrentProgress()
                        currentIndex += 1
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullscreen) Color.Black else MaterialTheme.colorScheme.background)
    ) {
        if (!isFullscreen) {
            TopAppBar(
                title = {
                    Text(topTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }

        // Video player view: fills 100% of screen in Fullscreen/Landscape, 16:9 in Portrait!
        Box(
            modifier = if (isFullscreen) {
                Modifier.fillMaxSize().background(Color.Black)
            } else {
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)
            }
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        resizeMode = resizeModes[resizeModeIdx].first
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setFullscreenButtonClickListener { _ ->
                            toggleFullscreen(!isFullscreen)
                        }
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) view.player = exoPlayer
                    view.resizeMode = resizeModes[resizeModeIdx].first
                    view.setFullscreenButtonClickListener { _ ->
                        toggleFullscreen(!isFullscreen)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (isFullscreen) {
                Surface(
                    color = Color.Black.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable { toggleFullscreen(false) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "退出全螢幕",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("退出全螢幕", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (isPlayingOffline && !isFullscreen) {
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                ) {
                    Text(
                        "離線播放",
                        color = Color(0xFF4ADE80),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        if (!isFullscreen) {
            // Skip banner with Undo
            skipBanner?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.weight(1f))
                    if (canUndoSkip) {
                        TextButton(onClick = {
                            exoPlayer.seekTo(0L)
                            skipBanner = null
                            canUndoSkip = false
                        }) {
                            Text("撤銷")
                        }
                    }
                }
            }

            // Playback controls toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (totalCount > 1) {
                    FilledTonalButton(
                        onClick = { saveCurrentProgress(); currentIndex-- },
                        enabled = currentIndex > 0,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("上一集", fontSize = 11.sp)
                    }
                    FilledTonalButton(
                        onClick = { saveCurrentProgress(); currentIndex++ },
                        enabled = currentIndex + 1 < totalCount,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("下一集", fontSize = 11.sp)
                    }
                }

                Box {
                    FilledTonalButton(
                        onClick = { showSpeedMenu = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text("${playbackSpeed}x", fontSize = 11.sp)
                    }
                    DropdownMenu(expanded = showSpeedMenu, onDismissRequest = { showSpeedMenu = false }) {
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { r ->
                            DropdownMenuItem(
                                text = { Text("${r}x") },
                                onClick = {
                                    playbackSpeed = r
                                    exoPlayer.playbackParameters = PlaybackParameters(r)
                                    showSpeedMenu = false
                                }
                            )
                        }
                    }
                }

                FilledTonalButton(
                    onClick = { resizeModeIdx = (resizeModeIdx + 1) % resizeModes.size },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(resizeModes[resizeModeIdx].second, fontSize = 11.sp)
                }

                if (request !is PlayerRequest.Live) {
                    val hasRule = skipRules[showTitle.trim().lowercase()]?.hasActiveRule == true
                    FilledTonalButton(
                        onClick = { showSkipDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(if (hasRule) "跳過已設" else "跳過", fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.weight(1f))

                IconButton(onClick = { toggleFullscreen(true) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Fullscreen, contentDescription = "全螢幕")
                }

                if (request is PlayerRequest.Online) {
                    val ep = request.group.episodes.getOrNull(currentIndex)
                    if (ep != null) {
                        val dl = downloads.firstOrNull { it.streamURL == ep.url }
                        when (dl?.state) {
                            DownloadState.COMPLETED -> Text("已離線", color = Color(0xFF22C55E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            DownloadState.DOWNLOADING, DownloadState.QUEUED -> Text("${(dl.progress * 100).toInt()}%", fontSize = 11.sp)
                            else -> IconButton(onClick = { downloadManager.enqueue(request.video, ep) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.Download, contentDescription = "下載本集")
                            }
                        }
                    }
                }
            }

            if (statusText.isNotEmpty()) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            HorizontalDivider()

            // Episode Grid below player
            when (request) {
                is PlayerRequest.Online -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 86.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(request.group.episodes) { idx, ep ->
                            val isCurrent = idx == currentIndex
                            val isOff = downloads.any { it.streamURL == ep.url && it.state == DownloadState.COMPLETED }
                            Surface(
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        saveCurrentProgress()
                                        currentIndex = idx
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        ep.title,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isOff) {
                                        Spacer(Modifier.width(3.dp))
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = if (isCurrent) Color.White else Color(0xFF22C55E),
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                is PlayerRequest.OfflinePlaylist -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 86.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(request.episodes) { idx, ep ->
                            val isCurrent = idx == currentIndex
                            Surface(
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        saveCurrentProgress()
                                        currentIndex = idx
                                    }
                            ) {
                                Text(
                                    ep.episodeTitle,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
                is PlayerRequest.Live -> {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(request.channel.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("分組：${request.channel.group}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Text("提示：將手機打橫即可自動全螢幕觀看", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    if (showSkipDialog) {
        val currentRule = repository.skipRule(showTitle)
        var intro by remember { mutableDoubleStateOf(currentRule.introSeconds) }
        var outro by remember { mutableDoubleStateOf(currentRule.outroSeconds) }
        var enabled by remember { mutableStateOf(currentRule.isEnabled) }
        val curPos = exoPlayer.currentPosition / 1000.0
        val curDur = (exoPlayer.duration.takeIf { it > 0 } ?: 0L) / 1000.0

        AlertDialog(
            onDismissRequest = { showSkipDialog = false },
            title = { Text("自動跳過片頭 / 片尾") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("對此劇啟用自動跳過", modifier = Modifier.weight(1f))
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                    Text("片頭跳過：${formatTime(intro)}", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { intro = (intro - 15).coerceAtLeast(0.0) }) { Text("-15s") }
                        OutlinedButton(onClick = { intro = (intro + 15).coerceAtMost(600.0) }) { Text("+15s") }
                        FilledTonalButton(onClick = { intro = kotlin.math.floor(curPos) }) { Text("設當前時間") }
                    }
                    Text("片尾提前跳過：${formatTime(outro)}", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { outro = (outro - 15).coerceAtLeast(0.0) }) { Text("-15s") }
                        OutlinedButton(onClick = { outro = (outro + 15).coerceAtMost(600.0) }) { Text("+15s") }
                        if (curDur > 60) {
                            FilledTonalButton(onClick = { outro = (curDur - curPos).coerceAtLeast(0.0) }) { Text("設當前位置") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    repository.setSkipRule(showTitle, SkipRule(intro, outro, enabled))
                    showSkipDialog = false
                }) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { showSkipDialog = false }) { Text("取消") }
            }
        )
    }
}
