package com.pandatv.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.OfflineDownloadManager
import com.pandatv.android.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    initialVideo: VideoItem,
    variants: List<VideoItem>,
    repository: AppRepository,
    downloadManager: OfflineDownloadManager,
    onBack: () -> Unit,
    onPlay: (VideoItem, PlaySourceGroup, Int) -> Unit
) {
    val favorites by repository.favoriteVideos.collectAsState()
    val showRecords by repository.showRecords.collectAsState()
    val downloads by downloadManager.items.collectAsState()
    val latencyMap by repository.latencyMap.collectAsState()

    var currentVideo by remember(initialVideo) { mutableStateOf(initialVideo) }
    var allVariants by remember(initialVideo, variants) {
        mutableStateOf(variants.ifEmpty { listOf(initialVideo) })
    }
    var selectedGroupIndex by remember(currentVideo.id) { mutableIntStateOf(0) }
    var isBatchMode by remember { mutableStateOf(false) }
    var selectedEpIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isSearchingAlternatives by remember { mutableStateOf(false) }
    var isPingingSources by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val activeGroup = currentVideo.playGroups.getOrNull(selectedGroupIndex) ?: currentVideo.playGroups.firstOrNull()
    val isFav = remember(favorites, currentVideo) { repository.isFavoriteVideo(currentVideo) }
    val savedRecord = remember(showRecords, currentVideo.title) { repository.showRecord(currentVideo.title) }

    suspend fun pingVariantSources(list: List<VideoItem>) {
        if (isPingingSources) return
        isPingingSources = true
        try {
            val allSources = repository.sources.value
            val targets = list.map { it.sourceID }.distinct()
                .mapNotNull { id -> allSources.firstOrNull { it.id == id } }
            coroutineScope {
                targets.map { src ->
                    async(Dispatchers.IO) {
                        val ms = repository.cmsClient.ping(src) ?: -1
                        repository.setLatency(src.id, ms)
                    }
                }.awaitAll()
            }
        } finally {
            isPingingSources = false
        }
    }

    suspend fun discoverAlternatives(autoSwitchIfDead: Boolean) {
        if (isSearchingAlternatives) return
        isSearchingAlternatives = true
        try {
            val found = repository.cmsClient.findAlternativeSources(
                title = currentVideo.title,
                sources = repository.activeSources(),
                excludingSourceId = currentVideo.sourceID
            )
            val existingIds = allVariants.map { it.sourceID }.toMutableSet()
            val merged = allVariants.toMutableList()
            for (item in found) {
                if (existingIds.add(item.sourceID)) {
                    merged.add(item)
                }
            }
            allVariants = merged

            if (autoSwitchIfDead && found.isNotEmpty()) {
                val best = found.first()
                currentVideo = best
                selectedGroupIndex = 0
                snackbarHostState.showSnackbar("原片源已失效，已自動切換至「${best.sourceName}」")
            }
            pingVariantSources(merged)
        } finally {
            isSearchingAlternatives = false
        }
    }

    LaunchedEffect(initialVideo.id) {
        val src = repository.sources.value.firstOrNull { it.id == currentVideo.sourceID }
        val isSourceLive = src != null && repository.activeSources().any { it.id == src.id }
        if (currentVideo.playGroups.isEmpty() && src != null) {
            isRefreshing = true
            repository.cmsClient.fetchDetail(src, currentVideo.vodID)?.let { full ->
                currentVideo = full
                allVariants = allVariants.map { if (it.id == full.id) full else it }
            }
            isRefreshing = false
        }
        val needsFallback = !isSourceLive || currentVideo.playGroups.isEmpty()
        if (needsFallback) {
            val existingPlayable = allVariants.firstOrNull { v ->
                v.id != currentVideo.id &&
                    v.playGroups.isNotEmpty() &&
                    repository.activeSources().any { it.id == v.sourceID }
            }
            if (existingPlayable != null) {
                currentVideo = existingPlayable
                selectedGroupIndex = 0
                snackbarHostState.showSnackbar("原片源已失效，已自動切換至「${existingPlayable.sourceName}」")
                launch { pingVariantSources(allVariants) }
            } else {
                discoverAlternatives(autoSwitchIfDead = true)
            }
        } else {
            launch { pingVariantSources(allVariants) }
            if (allVariants.size <= 1) {
                launch { discoverAlternatives(autoSwitchIfDead = false) }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentVideo.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        repository.toggleFavoriteVideo(currentVideo)
                        scope.launch {
                            snackbarHostState.showSnackbar(if (isFav) "已移出收藏清單" else "已加入追劇收藏清單")
                        }
                    }) {
                        Icon(
                            if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "收藏",
                            tint = if (isFav) Color(0xFFEC4899) else LocalContentColor.current
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        modifier = Modifier
                            .width(112.dp)
                            .height(162.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        if (!currentVideo.posterURL.isNullOrBlank()) {
                            AsyncImage(
                                model = currentVideo.posterURL,
                                contentDescription = currentVideo.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(currentVideo.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        currentVideo.remarks?.let {
                            Text(it, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        val meta = listOfNotNull(currentVideo.year, currentVideo.area, currentVideo.category).filter { it.isNotBlank() }.joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (savedRecord != null) {
                            Text(
                                "上次看到：${savedRecord.lastEpisodeTitle} · ${savedRecord.formattedLastTimecode}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF22C55E),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (!currentVideo.actors.isNullOrBlank()) {
                            Text("主演：${currentVideo.actors}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }

                        Spacer(Modifier.height(6.dp))

                        if (activeGroup != null && activeGroup.episodes.isNotEmpty()) {
                            val resumeIdx = (savedRecord?.lastEpisodeIndex ?: 0).coerceIn(0, activeGroup.episodes.lastIndex)
                            val label = if (savedRecord != null) {
                                "續看 ${savedRecord.lastEpisodeTitle} · ${savedRecord.formattedLastTimecode}"
                            } else "立即播放"
                            Button(
                                onClick = { onPlay(currentVideo, activeGroup, resumeIdx) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Cross-source switcher (always visible with live latency & alternative search)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "切換片源（共 ${allVariants.size} 個）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            enabled = !isSearchingAlternatives,
                            onClick = { scope.launch { discoverAlternatives(autoSwitchIfDead = false) } },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            if (isSearchingAlternatives) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(if (isSearchingAlternatives) "搜尋中…" else "搜尋其他片源", fontSize = 12.sp)
                        }
                        TextButton(
                            enabled = !isPingingSources,
                            onClick = { scope.launch { pingVariantSources(allVariants) } },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text(if (isPingingSources) "測速中…" else "測速", fontSize = 12.sp)
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(allVariants, key = { "${it.sourceID}_${it.vodID}" }) { v ->
                            val ms = latencyMap[v.sourceID]
                            FilterChip(
                                selected = v.id == currentVideo.id,
                                onClick = {
                                    currentVideo = v
                                    selectedGroupIndex = 0
                                    selectedEpIds = emptySet()
                                    if (v.playGroups.isEmpty()) {
                                        scope.launch {
                                            val src = repository.sources.value.firstOrNull { it.id == v.sourceID } ?: return@launch
                                            isRefreshing = true
                                            repository.cmsClient.fetchDetail(src, v.vodID)?.let { full ->
                                                currentVideo = full
                                                allVariants = allVariants.map { if (it.id == full.id) full else it }
                                            }
                                            isRefreshing = false
                                        }
                                    }
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(v.sourceName)
                                        if (ms != null) {
                                            Text(
                                                if (ms < 0) "逾時" else "${ms}ms",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = when {
                                                    ms < 0 -> MaterialTheme.colorScheme.error
                                                    ms < 1200 -> Color(0xFF22C55E)
                                                    else -> Color(0xFFF59E0B)
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Play group switcher
            if (currentVideo.playGroups.size > 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("播放線路", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(currentVideo.playGroups) { idx, grp ->
                                FilterChip(
                                    selected = idx == selectedGroupIndex,
                                    onClick = { selectedGroupIndex = idx; selectedEpIds = emptySet() },
                                    label = { Text(grp.name) }
                                )
                            }
                        }
                    }
                }
            }

            // Episodes header + batch controls
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("選集與離線下載", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    if (activeGroup != null && activeGroup.episodes.isNotEmpty()) {
                        TextButton(onClick = { isBatchMode = !isBatchMode; selectedEpIds = emptySet() }) {
                            Text(if (isBatchMode) "完成" else "批次下載")
                        }
                    }
                }
            }

            if (isBatchMode && activeGroup != null) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selectedEpIds = activeGroup.episodes.map { it.id }.toSet() }) {
                            Text("全選 (${activeGroup.episodes.size})")
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            enabled = selectedEpIds.isNotEmpty(),
                            onClick = {
                                val chosen = activeGroup.episodes.filter { it.id in selectedEpIds }
                                val ok = downloadManager.enqueueBatch(currentVideo, chosen)
                                isBatchMode = false
                                selectedEpIds = emptySet()
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (ok) "已將 ${chosen.size} 集加入離線下載" else "已開啟「僅限 Wi-Fi 下載」，請連線 Wi-Fi 後再試"
                                    )
                                }
                            }
                        ) {
                            Text("下載所選 (${selectedEpIds.size})")
                        }
                    }
                }
            }

            if (isRefreshing && activeGroup == null) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (activeGroup != null) {
                val rows = activeGroup.episodes.chunked(3)
                items(rows) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { ep ->
                            val dl = downloads.firstOrNull { it.streamURL == ep.url }
                            val epProg = savedRecord?.episodePositions?.get(ep.index)
                            val isLast = savedRecord?.lastEpisodeIndex == ep.index
                            val isSelected = ep.id in selectedEpIds

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = when {
                                    isBatchMode && isSelected -> MaterialTheme.colorScheme.primaryContainer
                                    isLast -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                },
                                border = if (isLast || (isBatchMode && isSelected)) {
                                    BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
                                } else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (isBatchMode) {
                                            selectedEpIds = if (isSelected) selectedEpIds - ep.id else selectedEpIds + ep.id
                                        } else {
                                            onPlay(currentVideo, activeGroup, ep.index)
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            ep.title,
                                            fontSize = 12.sp,
                                            fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (epProg != null && epProg.positionSeconds > 5.0) {
                                            Text(
                                                epProg.formattedPosition,
                                                fontSize = 9.sp,
                                                color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    if (!isBatchMode) {
                                        IconButton(
                                            onClick = {
                                                if (dl == null) {
                                                    val ok = downloadManager.enqueue(currentVideo, ep)
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            if (ok) "開始下載：${ep.title}" else "已開啟「僅限 Wi-Fi 下載」，請連線 Wi-Fi 後再試"
                                                        )
                                                    }
                                                } else if (dl.state == DownloadState.FAILED || dl.state == DownloadState.PAUSED) {
                                                    downloadManager.retry(dl)
                                                }
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            when (dl?.state) {
                                                DownloadState.COMPLETED -> Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF22C55E), modifier = Modifier.size(16.dp))
                                                DownloadState.DOWNLOADING, DownloadState.QUEUED -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                                DownloadState.FAILED, DownloadState.PAUSED -> Icon(Icons.Default.Refresh, null, tint = Color(0xFFF97316), modifier = Modifier.size(16.dp))
                                                null -> Icon(Icons.Default.Download, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            if (!currentVideo.synopsis.isNullOrBlank()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("劇情簡介", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(currentVideo.synopsis.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
