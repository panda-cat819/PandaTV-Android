package com.pandatv.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.SourceParser
import com.pandatv.android.model.LiveChannel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(
    repository: AppRepository,
    onPlayChannel: (LiveChannel) -> Unit
) {
    val liveSources by repository.liveSources.collectAsState()
    val favoriteChannels by repository.favoriteChannels.collectAsState()
    val activeLive = remember(liveSources) { liveSources.filter { it.isEnabled } }

    var selectedSourceId by remember { mutableStateOf<String?>(null) }
    val selectedSource = remember(activeLive, selectedSourceId) {
        activeLive.firstOrNull { it.id == selectedSourceId } ?: activeLive.firstOrNull()
    }

    var showMenu by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var selectedGroup by remember { mutableStateOf("全部") }
    var searchText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val favGroup = "⭐ 收藏"

    suspend fun loadList() {
        val src = selectedSource ?: run { channels = emptyList(); return }
        isLoading = true
        errorMessage = null
        selectedGroup = "全部"
        try {
            val raw = repository.cmsClient.fetchRawText(src.url)
            channels = SourceParser.parseLivePlaylist(raw)
            if (channels.isEmpty()) errorMessage = "此直播源暫無可用頻道，請切換其他直播源。"
        } catch (t: Throwable) {
            errorMessage = "載入「${src.name}」失敗：${t.message}"
            channels = emptyList()
        }
        isLoading = false
    }

    LaunchedEffect(selectedSource?.id) { loadList() }

    val groups = remember(channels, favoriteChannels) {
        val list = mutableListOf<String>()
        if (favoriteChannels.isNotEmpty()) list.add(favGroup)
        list.add("全部")
        list.addAll(channels.map { it.group }.distinct().take(25))
        list
    }

    val filtered = remember(channels, favoriteChannels, selectedGroup, searchText) {
        val base = if (selectedGroup == favGroup) favoriteChannels
        else channels.filter { selectedGroup == "全部" || it.group == selectedGroup }
        val q = searchText.trim()
        if (q.isEmpty()) base else base.filter {
            it.name.contains(q, ignoreCase = true) || it.group.contains(q, ignoreCase = true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("直播", fontWeight = FontWeight.Bold) },
                actions = {
                    if (activeLive.isNotEmpty()) {
                        Box {
                            FilledTonalButton(
                                onClick = { showMenu = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.padding(end = 8.dp)
                            ) {
                                Text(selectedSource?.name ?: "選擇直播源", fontSize = 12.sp, maxLines = 1)
                                Icon(Icons.Default.ArrowDropDown, null, modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                activeLive.forEach { src ->
                                    DropdownMenuItem(
                                        text = { Text(src.name) },
                                        onClick = { selectedSourceId = src.id; showMenu = false }
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                placeholder = { Text("搜尋電視頻道名稱") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            )

            if (groups.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(groups) { g ->
                        FilterChip(
                            selected = selectedGroup == g,
                            onClick = { selectedGroup = g },
                            label = { Text(g, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (isLoading && channels.isEmpty() && selectedGroup != favGroup) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (errorMessage != null && channels.isEmpty() && selectedGroup != favGroup) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(errorMessage.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { scope.launch { loadList() } }) { Text("重試") }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered.take(300), key = { it.id }) { ch ->
                        val isFav = repository.isFavoriteChannel(ch)
                        ListItem(
                            headlineContent = { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(ch.group, fontSize = 11.sp) },
                            leadingContent = { Icon(Icons.Default.LiveTv, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                IconButton(onClick = { repository.toggleFavoriteChannel(ch) }) {
                                    Icon(
                                        if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = "收藏頻道",
                                        tint = if (isFav) Color(0xFFFACC15) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            modifier = Modifier.clickable { onPlayChannel(ch) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
