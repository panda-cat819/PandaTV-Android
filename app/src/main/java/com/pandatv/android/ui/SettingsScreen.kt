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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val cloudSession by repository.cloudSync.session.collectAsState()
    val isCloudSyncing by repository.cloudSync.isSyncing.collectAsState()
    val lastSyncMs by repository.cloudSync.lastSyncMillis.collectAsState()
    val cloudError by repository.cloudSync.lastError.collectAsState()
    val isSyncingDaily by repository.isSyncingDailyPreset.collectAsState()
    val lastDailyMs by repository.lastDailyPresetSyncMs.collectAsState()

    var isTesting by remember { mutableStateOf(false) }
    var showCloudAuthDialog by remember { mutableStateOf(false) }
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
            // Cloud Account Sync Card
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("☁️ 雲端帳號同步", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        val activeSession = cloudSession
                        if (activeSession != null) {
                            Text(activeSession.email, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            val syncText = if (lastSyncMs > 0L) {
                                val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
                                "上次同步：${fmt.format(Date(lastSyncMs))}"
                            } else {
                                "已登入，將自動同步觀看紀錄與收藏"
                            }
                            Text(syncText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (cloudError != null) {
                                Text(cloudError ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            repository.cloudSync.syncAll(isInitialMerge = true)
                                            if (repository.cloudSync.lastError.value == null) {
                                                toast("雲端同步完成")
                                            }
                                        }
                                    },
                                    enabled = !isCloudSyncing,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (isCloudSyncing) "同步中…" else "立即同步")
                                }
                                OutlinedButton(
                                    onClick = {
                                        repository.cloudSync.signOut()
                                        toast("已登出雲端帳號（本機資料保留）")
                                    }
                                ) {
                                    Text("登出")
                                }
                            }
                        } else {
                            Text(
                                "登入或註冊帳號，跨 iPhone / Android / Mac 自動同步觀看紀錄、集數秒數進度、追劇收藏與跳過片頭設定。",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showCloudAuthDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("登入 / 註冊雲端帳號")
                            }
                        }
                    }
                }
            }

            // Quick import actions
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("新增與匯入片源", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Button(
                            onClick = {
                                scope.launch {
                                    val res = repository.syncDailyPresetSources(force = true)
                                    if (res != null) {
                                        toast("已更新每日預設片源：${res.first} 點播源、${res.second} 直播源")
                                    } else {
                                        toast("每日片源更新失敗，請檢查網路或反代設定")
                                    }
                                }
                            },
                            enabled = !isSyncingDaily,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val label = if (isSyncingDaily) "正在更新每日預設片源…" else if (lastDailyMs > 0L) {
                                val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
                                "立即更新每日預設片源（上次 ${fmt.format(Date(lastDailyMs))}）"
                            } else "立即更新每日預設片源（erxuw196）"
                            Text(label, fontSize = 12.sp)
                        }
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
                        Text("版本：1.9.0（支援 Android 8.0–16 / Android 11 完整相容）", fontSize = 12.sp)
                        Text("離線影片佔用：${formatBytes(downloadManager.totalStorageBytes())}", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showCloudAuthDialog) {
        var isRegister by remember { mutableStateOf(false) }
        var email by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var confirmPassword by remember { mutableStateOf("") }
        var isSubmitting by remember { mutableStateOf(false) }
        var errorMsg by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!isSubmitting) showCloudAuthDialog = false },
            title = { Text(if (isRegister) "註冊 PandaTV 帳號" else "登入 PandaTV 帳號") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isRegister,
                            onClick = { isRegister = false; errorMsg = null },
                            label = { Text("登入") }
                        )
                        FilterChip(
                            selected = isRegister,
                            onClick = { isRegister = true; errorMsg = null },
                            label = { Text("註冊新帳號") }
                        )
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email 地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密碼（至少 6 碼）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isRegister) {
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = { Text("再次輸入密碼") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (errorMsg != null) {
                        Text(errorMsg ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isSubmitting && email.isNotBlank() && password.isNotEmpty(),
                    onClick = {
                        if (isRegister && password != confirmPassword) {
                            errorMsg = "兩次輸入的密碼不一致"
                            return@Button
                        }
                        errorMsg = null
                        isSubmitting = true
                        scope.launch {
                            val result = if (isRegister) {
                                repository.cloudSync.signUp(email, password)
                            } else {
                                repository.cloudSync.signIn(email, password)
                            }
                            isSubmitting = false
                            result.onSuccess {
                                showCloudAuthDialog = false
                                toast(if (isRegister) "註冊成功，已同步至雲端" else "登入成功，已完成跨裝置同步")
                            }.onFailure { err ->
                                errorMsg = err.message ?: "操作失敗"
                            }
                        }
                    }
                ) {
                    Text(if (isSubmitting) "處理中…" else if (isRegister) "註冊並同步" else "登入並同步")
                }
            },
            dismissButton = {
                TextButton(enabled = !isSubmitting, onClick = { showCloudAuthDialog = false }) {
                    Text("取消")
                }
            }
        )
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
