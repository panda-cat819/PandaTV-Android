package com.pandatv.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.pandatv.android.data.AppRepository
import com.pandatv.android.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun VideoPosterCard(
    video: VideoItem,
    sourceCountBadge: Int? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (!video.posterURL.isNullOrBlank()) {
                AsyncImage(
                    model = video.posterURL,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    Icons.Default.Movie,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.align(Alignment.Center).size(32.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
            )

            if (!video.remarks.isNullOrBlank()) {
                Text(
                    video.remarks,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }

            if (sourceCountBadge != null && sourceCountBadge > 1) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                ) {
                    Text(
                        "$sourceCountBadge 源",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Text(
            video.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            video.sourceName,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repository: AppRepository,
    onOpenVideo: (VideoItem, List<VideoItem>) -> Unit,
    onResumeHistory: (WatchHistoryItem) -> Unit,
    onOpenSettings: () -> Unit
) {
    val sources by repository.sources.collectAsState()
    val filterAdult by repository.filterAdult.collectAsState()
    val favorites by repository.favoriteVideos.collectAsState()
    val history by repository.historyItems.collectAsState()
    val latencyMap by repository.latencyMap.collectAsState()

    val activeSources = remember(sources, filterAdult) {
        sources.filter { it.isEnabled && (!filterAdult || !it.isAdult) }
    }

    var selectedSourceId by remember { mutableStateOf<String?>(null) } // null = 全部資源（預設）
    val selectedSource = remember(activeSources, selectedSourceId) {
        selectedSourceId?.let { id -> activeSources.firstOrNull { it.id == id } }
    }
    val targetSources = remember(activeSources, selectedSource) {
        if (selectedSource != null) listOf(selectedSource) else activeSources
    }

    var selectedCategory by remember { mutableStateOf(ExploreCategory.LATEST) }
    var selectedSort by remember { mutableStateOf(ExploreSortOrder.LATEST) }
    var showSourceMenu by remember { mutableStateOf(false) }

    var videos by remember { mutableStateOf<List<AggregatedVideo>>(emptyList()) }
    var bannerVideos by remember { mutableStateOf<List<AggregatedVideo>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var isLoading by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadInitial() {
        val srcs = targetSources
        if (srcs.isEmpty()) {
            videos = emptyList(); bannerVideos = emptyList(); return
        }
        isLoading = true
        errorMessage = null
        currentPage = 1
        try {
            val fetched = repository.cmsClient.fetchExplore(
                sources = srcs,
                category = selectedCategory,
                sort = selectedSort,
                page = 1
            )
            videos = fetched
            val withPosters = fetched.filter { !it.primary.posterURL.isNullOrBlank() }
            bannerVideos = (withPosters.ifEmpty { fetched }).take(5)
        } catch (t: Throwable) {
            val label = selectedSource?.name ?: "全部資源"
            errorMessage = "無法從 $label 載入「${selectedCategory.label}」：${t.message}"
        }
        isLoading = false
    }

    LaunchedEffect(selectedSource?.id, activeSources.size, selectedCategory, selectedSort) {
        loadInitial()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PandaTV", fontWeight = FontWeight.Bold) },
                actions = {
                    if (activeSources.isNotEmpty()) {
                        Box {
                            FilledTonalButton(
                                onClick = { showSourceMenu = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Text(selectedSource?.name ?: "全部資源", fontSize = 12.sp, maxLines = 1)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = showSourceMenu, onDismissRequest = { showSourceMenu = false }) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "全部資源（整合）",
                                            fontWeight = if (selectedSource == null) FontWeight.Bold else FontWeight.Normal,
                                            color = if (selectedSource == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = {
                                        selectedSourceId = null
                                        showSourceMenu = false
                                    }
                                )
                                HorizontalDivider()
                                activeSources.forEach { src ->
                                    val ms = latencyMap[src.id]
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    src.name,
                                                    fontWeight = if (selectedSource?.id == src.id) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (selectedSource?.id == src.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (ms != null) {
                                                    Text(
                                                        if (ms < 0) "逾時" else "${ms}ms",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = when {
                                                            ms < 0 -> MaterialTheme.colorScheme.error
                                                            ms < 1200 -> Color(0xFF22C55E)
                                                            else -> Color(0xFFF59E0B)
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            selectedSourceId = src.id
                                            showSourceMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Hero Banner Carousel
            if (bannerVideos.isNotEmpty()) {
                item {
                    val pagerState = rememberPagerState(pageCount = { bannerVideos.size })
                    LaunchedEffect(bannerVideos) {
                        while (bannerVideos.size > 1) {
                            delay(5000)
                            pagerState.animateScrollToPage((pagerState.currentPage + 1) % bannerVideos.size)
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        HorizontalPager(
                            state = pagerState,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            pageSpacing = 12.dp,
                            modifier = Modifier.fillMaxWidth().height(180.dp)
                        ) { page ->
                            val agg = bannerVideos[page]
                            HeroBannerCard(video = agg.primary, onClick = { onOpenVideo(agg.primary, agg.variants) })
                        }
                        if (bannerVideos.size > 1) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 8.dp)
                            ) {
                                repeat(bannerVideos.size) { i ->
                                    Box(
                                        modifier = Modifier
                                            .size(if (pagerState.currentPage == i) 8.dp else 6.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (pagerState.currentPage == i) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Favorites Watchlist
            if (favorites.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("❤️ 我的收藏 / 追劇清單", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("${favorites.size} 部", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(favorites, key = { it.id }) { video ->
                                VideoPosterCard(
                                    video = video,
                                    onClick = { onOpenVideo(video, listOf(video)) },
                                    modifier = Modifier.width(104.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Continue Watching
            if (history.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("繼續觀看", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { repository.clearHistory() }) {
                                Text("清除全部", fontSize = 12.sp)
                            }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(history.take(20), key = { it.id }) { item ->
                                Column(
                                    modifier = Modifier.width(108.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        VideoPosterCard(
                                            video = item.video,
                                            onClick = { onResumeHistory(item) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.68f),
                                            shape = CircleShape,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .clickable { repository.removeHistoryItem(item) }
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "刪除此紀錄",
                                                tint = Color.White,
                                                modifier = Modifier.padding(3.dp)
                                            )
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { item.progressRatio },
                                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                                    )
                                    Text(
                                        "${item.episodeTitle} · ${item.formattedPosition}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (activeSources.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("尚未啟用點播片源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("請前往「片源設定」啟用或匯入片源。", style = MaterialTheme.typography.bodySmall)
                            Button(onClick = onOpenSettings) { Text("前往設定片源") }
                        }
                    }
                }
            } else {
                // Category Pills (最新上架 / 動漫 / 電影 / 電視劇 / 綜藝) + Sort Pills
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(ExploreCategory.entries) { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    label = { Text(cat.label) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ExploreSortOrder.entries.forEach { order ->
                                FilterChip(
                                    selected = selectedSort == order,
                                    onClick = { selectedSort = order },
                                    label = { Text(order.label, fontSize = 11.sp) }
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = if (selectedSource == null) "整合前 ${minOf(activeSources.size, 6)} 源 · 年份優先" else selectedSource.name,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (isLoading && videos.isEmpty()) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (errorMessage != null && videos.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(errorMessage.orEmpty(), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = { scope.launch { loadInitial() } }) { Text("重試") }
                        }
                    }
                } else {
                    // Crisp 3-column rows inside LazyColumn
                    val rows = videos.chunked(3)
                    items(rows) { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowItems.forEach { agg ->
                                VideoPosterCard(
                                    video = agg.primary,
                                    sourceCountBadge = if (agg.sourceCount > 1) agg.sourceCount else null,
                                    onClick = { onOpenVideo(agg.primary, agg.variants) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(3 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    if (videos.isNotEmpty()) {
                        item {
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                if (isLoadingMore) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                } else {
                                    FilledTonalButton(onClick = {
                                        val srcs = targetSources
                                        if (srcs.isEmpty()) return@FilledTonalButton
                                        scope.launch {
                                            isLoadingMore = true
                                            val next = currentPage + 1
                                            val batch = runCatching {
                                                repository.cmsClient.fetchExplore(
                                                    sources = srcs,
                                                    category = selectedCategory,
                                                    sort = selectedSort,
                                                    page = next
                                                )
                                            }.getOrDefault(emptyList())
                                            val existingKeys = videos.map { it.normalizedTitle }.toSet()
                                            val unique = batch.filter { it.normalizedTitle !in existingKeys }
                                            if (unique.isNotEmpty()) {
                                                videos = videos + unique
                                                currentPage = next
                                            }
                                            isLoadingMore = false
                                        }
                                    }) {
                                        Text("載入更多")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroBannerCard(video: VideoItem, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
    ) {
        if (!video.posterURL.isNullOrBlank()) {
            AsyncImage(
                model = video.posterURL,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.45f))))
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(142.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.3f))
            ) {
                if (!video.posterURL.isNullOrBlank()) {
                    AsyncImage(
                        model = video.posterURL,
                        contentDescription = video.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(50)) {
                    Text(
                        "精選推薦",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Text(
                    video.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(video.year, video.area, video.remarks).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(2.dp))
                Surface(color = Color.White, shape = RoundedCornerShape(50)) {
                    Text(
                        "▶ 立即觀看",
                        color = Color.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}
