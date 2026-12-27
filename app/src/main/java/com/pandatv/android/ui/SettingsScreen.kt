package com.pandatv.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.OfflineDownloadManager
import com.pandatv.android.model.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    repository: AppRepository,
    downloadManager: OfflineDownloadManager
) {
    val sources by repository.sources.collectAsState()
    val liveSources by repository.liveSources.collectAsState()
    val filterAdult by repository.filterAdult.collectAsState()
    val autoSkip by repository.autoSkipEnabled.collectAsState()
    val wifiOnly by repository.wifiOnlyDownloads.collectAsState()
    val proxyPrefix by repository.proxyPrefixURL.collectAsState()
    val latencyMap by repository.latencyMap.collectAsState()
    val history by repository.historyItems.collectAsState()

    var isTesting by remember { mutableStateOf(false) }
    var showAddSingleDialog by remember { mutableStateOf(false) }
    var showImportJsonDialog by remember { mutableStateOf(false) }
    var showSubUrlDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    fun toast(msg: String) {
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("片源設定", fontWeight = FontWeight.Bold) }) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Quick import actions
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("新增與匯入片源", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { showSubUrlDialog = true }, modifier = Modifier.weight(1f)) {
                                Text("遠端訂閱", fontSize = 12.sp)
                            }
                            FilledTonalButton(onClick = { showImportJsonDialog = true }, modifier = Modifier.weight(1f)) {
                                Text("貼上 JSON", fontSize = 12.sp)
                            }
                            FilledTonalButton(onClick = { showAddSingleDialog = true }, modifier = Modifier.weight(1f)) {
                                Text("手動新增", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Mainland China proxy URL
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("內地直連優化 / 自訂反代中轉", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = proxyPrefix,
                            onValueChange = { repository.setProxyPrefix(it) },
                            placeholder = { Text("https://你的反代網域/?url=（選填，留空直連）", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "在內地網路若多數片源逾時，可點下方「一鍵測活 → 停用逾時源」只留可直連片源；或填入 Cloudflare Worker 反代前綴。",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Preferences
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("播放與下載偏好", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("自動跳過片頭／片尾", modifier = Modifier.weight(1f))
                            Switch(checked = autoSkip, onCheckedChange = { repository.setAutoSkip(it) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("僅限 Wi-Fi 下載影片", modifier = Modifier.weight(1f))
                            Switch(checked = wifiOnly, onCheckedChange = { repository.setWifiOnly(it) })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("成人內容過濾 (隱藏 18+ 片源)", modifier = Modifier.weight(1f))
                            Switch(checked = filterAdult, onCheckedChange = { repository.setFilterAdult(it) })
                        }
                        HorizontalDivider()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    repository.restoreDefaultSources()
                                    toast("已恢復預設片源（置頂整合點播源 + 34 直播源）")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("恢復預設片源", fontSize = 12.sp) }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(repository.exportJSON()))
                                    toast("已將片源 JSON 複製到剪貼簿")
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("匯出 JSON", fontSize = 12.sp) }
                        }
                        TextButton(onClick = { repository.clearHistory(); toast("已清除所有觀看紀錄") }) {
                            Text("清除觀看紀錄 (${history.size})", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    }
                }
            }

            // VOD Sources header & ping controls
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "點播片源 (${repository.activeSources().size}/${sources.size} 啟用)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            enabled = !isTesting,
                            onClick = {
                                isTesting = true
                                scope.launch {
                                    sources.map { s ->
                                        async(Dispatchers.IO) {
                                            val ms = repository.cmsClient.ping(s) ?: -1
                                            repository.setLatency(s.id, ms)
                                        }
                                    }.awaitAll()
                                    isTesting = false
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(if (isTesting) "測速中…" else "一鍵測活", fontSize = 12.sp)
                        }
                    }
                    if (latencyMap.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val c = repository.disableTimedOutSources()
                                toast(if (c > 0) "已停用 $c 個逾時片源" else "目前沒有已啟用的逾時片源")
                            }) { Text("停用逾時源", fontSize = 12.sp) }
                            OutlinedButton(onClick = {
                                repository.sortSourcesByLatency()
                                toast("已將最快的片源排到最上方")
                            }) { Text("按速度排序", fontSize = 12.sp) }
                        }
                    }
                }
            }

            items(sources, key = { it.id }) { src ->
                val ms = latencyMap[src.id]
                val blockedByAdult = src.isAdult && filterAdult
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = src.isEnabled && !blockedByAdult,
                            enabled = !blockedByAdult,
                            onCheckedChange = { repository.toggleSource(src.id) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(src.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (src.backupURLs.isNotEmpty()) {
                                    Text("+${src.backupURLs.size} 備用", fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                                }
                                if (src.isAdult) {
                                    Text("18+", fontSize = 10.sp, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(src.hostDisplay, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        if (ms != null) {
                            Text(
                                if (ms < 0) "逾時" else "${ms}ms",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    ms < 0 -> MaterialTheme.colorScheme.error
                                    ms < 800 -> Color(0xFF22C55E)
                                    else -> Color(0xFFF97316)
                                },
                                modifier = Modifier.padding(end = 4.dp)
                            )
                        }
                        IconButton(onClick = { repository.deleteSource(src.id) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            item {
                Text(
                    "直播片源 (${liveSources.count { it.isEnabled }}/${liveSources.size} 啟用)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            items(liveSources, key = { it.id }) { live ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = live.isEnabled, onCheckedChange = { repository.toggleLiveSource(live.id) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(live.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(live.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = { repository.deleteLiveSource(live.id) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("關於 PandaTV Android", fontWeight = FontWeight.Bold)
                        Text("版本：1.5.2（支援 Android 8.0–16 / Android 11 完整相容）", fontSize = 12.sp)
                        Text("離線影片佔用：${formatBytes(downloadManager.totalStorageBytes())}", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showAddSingleDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var isAdult by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddSingleDialog = false },
            title = { Text("手動新增點播源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("片源名稱") }, singleLine = true)
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("API 網址 (.../api.php/provide/vod)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("成人內容 (18+)", modifier = Modifier.weight(1f))
                        Switch(checked = isAdult, onCheckedChange = { isAdult = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.trim().startsWith("http", true)) {
                        repository.addSource(name, url, isAdult)
                        toast("已新增片源")
                        showAddSingleDialog = false
                    }
                }) { Text("新增") }
            },
            dismissButton = { TextButton(onClick = { showAddSingleDialog = false }) { Text("取消") } }
        )
    }

    if (showImportJsonDialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportJsonDialog = false },
            title = { Text("貼上 LibreTV / TVBox JSON") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text("貼上 JSON 內容…") },
                        minLines = 5,
                        maxLines = 8
                    )
                    TextButton(onClick = { text = clipboard.getText()?.text.orEmpty() }) {
                        Text("從剪貼簿貼上")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { repository.importJSON(text) }
                        .onSuccess { res ->
                            toast("匯入成功：${res.vodSources.size} 點播源、${res.liveSources.size} 直播源")
                            showImportJsonDialog = false
                        }
                        .onFailure { err -> toast("匯入失敗：${err.message}") }
                }) { Text("匯入") }
            },
            dismissButton = { TextButton(onClick = { showImportJsonDialog = false }) { Text("取消") } }
        )
    }

    if (showSubUrlDialog) {
        var subUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSubUrlDialog = false },
            title = { Text("匯入遠端訂閱連結") },
            text = {
                OutlinedTextField(
                    value = subUrl,
                    onValueChange = { subUrl = it },
                    placeholder = { Text("https://example.com/sources.json") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = subUrl.trim()
                    if (target.startsWith("http", true)) {
                        showSubUrlDialog = false
                        scope.launch {
                            runCatching {
                                val raw = repository.cmsClient.fetchRawText(target)
                                repository.importJSON(raw)
                            }.onSuccess { res ->
                                toast("訂閱匯入成功：${res.vodSources.size} 點播、${res.liveSources.size} 直播")
                            }.onFailure { err ->
                                toast("訂閱失敗：${err.message}")
                            }
                        }
                    }
                }) { Text("匯入") }
            },
            dismissButton = { TextButton(onClick = { showSubUrlDialog = false }) { Text("取消") } }
        )
    }
}
