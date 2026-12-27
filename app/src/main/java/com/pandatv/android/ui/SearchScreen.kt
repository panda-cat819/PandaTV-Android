package com.pandatv.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pandatv.android.data.AppleCMSClient
import com.pandatv.android.data.AppRepository
import com.pandatv.android.model.AggregatedVideo
import com.pandatv.android.model.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    repository: AppRepository,
    onOpenVideo: (VideoItem, List<VideoItem>) -> Unit
) {
    val recentQueries by repository.recentSearches.collectAsState()
    var query by remember { mutableStateOf("") }
    var rawResults by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var aggregated by remember { mutableStateOf<List<AggregatedVideo>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var doneCount by remember { mutableIntStateOf(0) }
    var totalCount by remember { mutableIntStateOf(0) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun runSearch(term: String) {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        repository.addRecentSearch(trimmed)
        val active = repository.activeSources()
        rawResults = emptyList()
        aggregated = emptyList()
        doneCount = 0
        totalCount = active.size
        isSearching = true
        hasSearched = true

        searchJob = scope.launch {
            repository.cmsClient.searchStream(active, trimmed).collect { (_, batch) ->
                doneCount++
                if (batch.isNotEmpty()) {
                    rawResults = rawResults + batch
                    aggregated = AppleCMSClient.aggregateSearchResults(rawResults, trimmed)
                }
            }
            isSearching = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("聚合搜尋", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    if (it.isBlank()) {
                        searchJob?.cancel()
                        isSearching = false
                        hasSearched = false
                        rawResults = emptyList()
                        aggregated = emptyList()
                    }
                },
                placeholder = { Text("輸入電影、影集、綜藝或動漫名稱") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            query = ""
                            searchJob?.cancel()
                            isSearching = false
                            hasSearched = false
                            aggregated = emptyList()
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )

            if (!hasSearched) {
                if (recentQueries.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("搜尋紀錄", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { repository.clearRecentSearches() }) { Text("清除", fontSize = 12.sp) }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(recentQueries) { term ->
                            AssistChip(
                                onClick = { query = term; runSearch(term) },
                                label = { Text(term) }
                            )
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "已啟用 ${repository.activeSources().size} 個點播源，支援邊搜邊顯示",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (isSearching && aggregated.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("搜尋中 ($doneCount/$totalCount)… 有結果立即顯示", style = MaterialTheme.typography.bodySmall)
                }
            } else if (!isSearching && aggregated.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("找不到與「$query」相符的影片。\n若在內地直連，建議先到設定頁「一鍵測活 → 停用逾時源」。", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isSearching) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("搜尋中 $doneCount/$totalCount · 已找到 ${aggregated.size} 部", fontSize = 12.sp)
                    } else {
                        Text("找到 ${aggregated.size} 部相關作品（已聚合同名片源）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(aggregated.chunked(3)) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            row.forEach { agg ->
                                VideoPosterCard(
                                    video = agg.primary,
                                    sourceCountBadge = agg.sourceCount,
                                    onClick = { onOpenVideo(agg.primary, agg.variants) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}
