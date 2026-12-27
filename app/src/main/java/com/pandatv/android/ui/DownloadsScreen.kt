package com.pandatv.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    repository: AppRepository,
    downloadManager: OfflineDownloadManager,
    onPlayOffline: (List<DownloadItem>, Int) -> Unit
) {
    val items by downloadManager.items.collectAsState()
    val isOnWiFi by downloadManager.isOnWiFi.collectAsState()
    val wifiOnly by repository.wifiOnlyDownloads.collectAsState()
    val showRecords by repository.showRecords.collectAsState()

    var openFolderId by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }

    val active = remember(items) { items.filter { it.state != DownloadState.COMPLETED } }
    val folders = remember(items) { downloadManager.completedFolders() }
    val openFolder = remember(folders, openFolderId) { folders.firstOrNull { it.normalizedTitle == openFolderId } }

    if (openFolder != null) {
        val record = showRecords[openFolder.normalizedTitle]
        val resumeIdx = if (record != null) {
            openFolder.episodes.indexOfFirst { it.episodeIndex == record.lastEpisodeIndex }.takeIf { it >= 0 } ?: 0
        } else 0

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(openFolder.videoTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = { openFolderId = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Button(
                        onClick = { onPlayOffline(openFolder.episodes, resumeIdx) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (record != null) "繼續離線觀看 ${record.lastEpisodeTitle} · ${record.formattedLastTimecode}"
                            else "離線連續播放全部 (${openFolder.episodes.size} 集)"
                        )
                    }
                }

                itemsIndexed(openFolder.episodes) { idx, ep ->
                    val epProg = record?.episodePositions?.get(ep.episodeIndex)
                    val isLast = record?.lastEpisodeIndex == ep.episodeIndex
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onPlayOffline(openFolder.episodes, idx) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        ep.episodeTitle,
                                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isLast) {
                                        Text("上次看到", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("已離線", fontSize = 11.sp, color = Color(0xFF22C55E))
                                    if (epProg != null && epProg.positionSeconds > 5.0) {
                                        Text("進度 ${epProg.formattedPosition}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(ep.formattedSize, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = { downloadManager.delete(ep) }) {
                                Icon(Icons.Default.Delete, contentDescription = "刪除", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("離線下載", fontWeight = FontWeight.Bold) },
                actions = {
                    if (folders.isNotEmpty()) {
                        TextButton(onClick = { showClearDialog = true }) {
                            Text("清空", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("本機已使用空間", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.weight(1f))
                            Text(
                                formatBytes(downloadManager.totalStorageBytes()),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("僅限 Wi-Fi 下載", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (isOnWiFi) "目前網路：Wi-Fi" else "目前網路：行動數據",
                                    fontSize = 11.sp,
                                    color = if (isOnWiFi) Color(0xFF22C55E) else Color(0xFFF97316)
                                )
                            }
                            Switch(checked = wifiOnly, onCheckedChange = { repository.setWifiOnly(it) })
                        }
                    }
                }
            }

            if (active.isNotEmpty()) {
                item {
                    Text("下載佇列 (${active.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                items(active, key = { it.id }) { item ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.displayTitle, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${item.sourceName} · ${item.state.label}",
                                        fontSize = 11.sp,
                                        color = if (item.state == DownloadState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (item.state == DownloadState.DOWNLOADING) {
                                    IconButton(onClick = { downloadManager.pause(item) }) { Icon(Icons.Default.Pause, "暫停") }
                                } else {
                                    IconButton(onClick = { downloadManager.retry(item) }) { Icon(Icons.Default.Refresh, "重試") }
                                }
                                IconButton(onClick = { downloadManager.delete(item) }) { Icon(Icons.Default.Close, "刪除") }
                            }
                            LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth())
                            Row {
                                Text("${(item.progress * 100).toInt()}%", fontSize = 11.sp)
                                Spacer(Modifier.weight(1f))
                                if (!item.errorMessage.isNullOrBlank()) {
                                    Text(item.errorMessage, fontSize = 11.sp, color = MaterialTheme.colorScheme.error, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text("已下載劇集資料夾（離線自動連播）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }

            if (folders.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.FolderCopy, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("尚無已下載的影片", fontWeight = FontWeight.Bold)
                            Text(
                                "在影片詳情頁或播放器點選下載按鈕，同部劇的各集會自動收合成資料夾，無網路時也能連續播放一整季。",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(folders, key = { it.normalizedTitle }) { folder ->
                    Card(modifier = Modifier.fillMaxWidth().clickable { openFolderId = folder.normalizedTitle }) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .height(74.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                if (!folder.posterURL.isNullOrBlank()) {
                                    AsyncImage(
                                        model = folder.posterURL,
                                        contentDescription = folder.videoTitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.Default.Folder, null, modifier = Modifier.align(Alignment.Center))
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(folder.videoTitle, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("已下載 ${folder.episodes.size} 集 · ${folder.sourceName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("離線可連播", fontSize = 11.sp, color = Color(0xFF22C55E), fontWeight = FontWeight.Bold)
                                    Text(folder.formattedSize, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = { downloadManager.deleteFolder(folder) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "刪除資料夾", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空已下載影片") },
            text = { Text("確定要刪除所有已下載的離線影片並釋放空間嗎？") },
            confirmButton = {
                TextButton(onClick = { downloadManager.deleteAllCompleted(); showClearDialog = false }) {
                    Text("全部刪除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            }
        )
    }
}
