package com.lyra.music.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyra.music.AppContainer
import com.lyra.music.core.CacheStatus
import com.lyra.music.core.LibrarySettings
import com.lyra.music.core.RootSetting
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(app: AppContainer, isAdmin: Boolean) {
    val api = app.api
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { LargeTitle("设置", if (isAdmin) "服务器、音乐库位置与固态热缓存" else "服务器与加密连接") }
        item { ServerSecurityCard(app) }
        if (isAdmin && api != null) {
            item { LibraryLocationsSection(app) }
            item { CacheSection(app) }
        }
        item {
            Text(
                "Lyra 手机端 ${com.lyra.music.BuildConfig.VERSION_NAME} · 所有连接均经过证书指纹固定的 HTTPS 加密",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ server & security

@Composable
private fun ServerSecurityCard(app: AppContainer) {
    val api = app.api ?: return
    Column {
        SectionHeader("服务器与安全")
        GroupCard {
            Column {
                InfoRow("服务器地址", api.config.display)
                DividerLine()
                InfoRow("传输加密", "HTTPS · TLS 1.2+ · ECDHE")
                DividerLine()
                InfoRow("身份校验", "证书指纹固定（SHA-256）")
            }
        }
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text("服务器证书指纹", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(
                    api.config.fingerprint,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "该指纹与 NAS 网页端「设置 › 加密连接」中显示的一致。如果指纹变化，App 会拒绝连接，防止中间人攻击。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ library locations

@Composable
private fun LibraryLocationsSection(app: AppContainer) {
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val state = loadState(retry, tick) { app.api!!.librarySettings() }
    var draft by remember { mutableStateOf<List<RootSetting>?>(null) }
    var customPath by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val settings = (state as? LoadState.Ok)?.data
    val serverRoots = remember(settings) { settings?.roots?.map { RootSetting(it.path, it.name) } ?: emptyList() }
    val current = draft ?: serverRoots
    val dirty = draft != null && draft != serverRoots
    val scanning = settings?.scan?.running == true

    // Poll scan progress while a scan is running; refresh folder views when it finishes.
    var wasScanning by remember { mutableStateOf(false) }
    LaunchedEffect(scanning) {
        if (scanning) {
            wasScanning = true
            while (scanning) {
                delay(1000)
                tick++
            }
        } else if (wasScanning) {
            wasScanning = false
            app.bumpLibrary()
            app.bumpData()
            tick++
        }
    }

    fun save(scanAfter: Boolean) {
        if (saving) return
        if (current.isEmpty()) {
            app.toast("至少保留一个音乐库目录")
            return
        }
        saving = true
        scope.launch {
            try {
                app.api!!.putLibrarySettings(current)
                draft = null
                if (scanAfter) {
                    app.api!!.scan()
                    app.toast("已保存，开始扫描音乐库")
                } else {
                    app.toast("已保存，扫描音乐库后生效")
                }
                app.bumpLibrary()
                tick++
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                saving = false
            }
        }
    }

    fun startScan() {
        scope.launch {
            try {
                app.api!!.scan()
                app.bumpLibrary()
                tick++
                app.toast("开始扫描音乐库")
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            }
        }
    }

    Column {
        SectionHeader("音乐库位置", action = "刷新", onAction = { tick++ })
        when (state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
            is LoadState.Ok -> {
                val s: LibrarySettings = state.data
                if (s.needsRescan && !s.scan.running) {
                    Surface(
                        color = WarnOrange.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "音乐库位置已修改，需要重新扫描后生效。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { startScan() }) { Text("立即扫描") }
                        }
                    }
                }

                GroupCard {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        current.forEachIndexed { index, root ->
                            val info = s.roots.firstOrNull { it.path == root.path }
                            RootItem(
                                index = index,
                                root = root,
                                tracks = info?.tracks ?: 0,
                                exists = info?.exists ?: true,
                                isDir = info?.isDir ?: true,
                                mounted = info?.mounted ?: false,
                                pending = info == null,
                                canRemove = current.size > 1,
                                onRemove = { draft = current.filterIndexed { i, _ -> i != index } },
                            )
                            if (index != current.lastIndex) DividerLine()
                        }
                    }
                }
                Text(
                    "支持添加多个目录（最多 8 个）。添加多个目录后，每个目录会以文件夹名称作为顶层目录显示在「资料库 › 文件夹」中；只保留一个目录时，它的子文件夹直接显示在最外层。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )

                // Detected mount points
                val candidates = s.candidates.filter { c -> current.none { it.path == c.path } }
                if (candidates.isNotEmpty()) {
                    Text(
                        "检测到的挂载目录",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp),
                    )
                    GroupCard {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            candidates.forEachIndexed { i, c ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(c.path, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
                                            if (c.mounted) Pill("已挂载", GoodGreen)
                                            if (c.exists) Pill("目录存在", MaterialTheme.colorScheme.tertiary) else Pill("目录不存在", MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (c.name.isNotBlank()) Pill(c.name, Accent)
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = { draft = current + RootSetting(c.path, "") },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("添加")
                                    }
                                }
                                if (i != candidates.lastIndex) DividerLine()
                            }
                        }
                    }
                }

                // Manual path entry
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("手动添加目录", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customPath,
                            onValueChange = { customPath = it },
                            label = { Text("容器内路径，如 /music2 或 /vol1/1000/音乐") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = customName,
                                onValueChange = { customName = it },
                                label = { Text("显示名称（可选）") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(onClick = {
                                val path = customPath.trim()
                                if (path.isEmpty() || !path.startsWith("/")) {
                                    app.toast("请输入以 / 开头的绝对路径")
                                    return@FilledTonalButton
                                }
                                if (current.any { it.path == path }) {
                                    app.toast("该目录已在列表中")
                                    return@FilledTonalButton
                                }
                                draft = current + RootSetting(path, customName.trim())
                                customPath = ""
                                customName = ""
                            }) { Text("添加") }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "路径是 Lyra 容器内看到的路径，需要先在 docker-compose.yml 中把 NAS 上的音乐目录挂载进容器（例如 - /vol1/1000/音乐2:/music2:ro），保存后重启容器即可在这里看到。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { save(false) }, enabled = dirty && !saving && !s.scan.running, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Text("仅保存")
                    }
                    Button(onClick = { save(true) }, enabled = (dirty || s.needsRescan) && !saving && !s.scan.running, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Text("保存并扫描")
                    }
                }

                if (s.scan.running) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("正在扫描音乐库…", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(8.dp))
                            val progress = if (s.scan.total > 0) s.scan.processed.toFloat() / s.scan.total else 0f
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "已处理 ${s.scan.processed}/${s.scan.total} · 新增 ${s.scan.added} · 更新 ${s.scan.updated} · 移除 ${s.scan.removed}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (s.scan.lastScanAt > 0) "上次扫描：${formatRelativeTime(s.scan.lastScanAt * 1000)}" else "尚未完成扫描",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (s.scan.lastError.isNotBlank()) {
                                Text("上次错误：${s.scan.lastError}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = { startScan() }) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重新扫描")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RootItem(
    index: Int,
    root: RootSetting,
    tracks: Int,
    exists: Boolean,
    isDir: Boolean,
    mounted: Boolean,
    pending: Boolean,
    canRemove: Boolean,
    onRemove: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
            Text(
                "${index + 1}",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(root.path, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            if (root.name.isNotBlank()) {
                Text("显示名称：${root.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                if (pending) Pill("待保存", WarnOrange)
                if (mounted) Pill("已挂载", GoodGreen)
                if (!exists || !isDir) Pill("目录不存在", MaterialTheme.colorScheme.error)
                Pill("$tracks 首", MaterialTheme.colorScheme.tertiary)
            }
        }
        IconButton(onClick = onRemove, enabled = canRemove) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "移除目录",
                tint = if (canRemove) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ SSD hot cache

private val CACHE_PRESETS = listOf(512L to "512 MB", 1024L to "1 GB", 2048L to "2 GB", 4096L to "4 GB", 8192L to "8 GB", 16384L to "16 GB")

@Composable
private fun CacheSection(app: AppContainer) {
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    val state = loadState(retry, tick) { app.api!!.cacheStatus() }
    var busy by remember { mutableStateOf(false) }
    val cache = (state as? LoadState.Ok)?.data
    val prefetching = cache?.prefetch?.running == true

    LaunchedEffect(prefetching) {
        while (prefetching) {
            delay(1000)
            tick++
        }
    }

    fun update(enabled: Boolean? = null, limitMb: Long? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                app.api!!.putCacheSettings(enabled, limitMb)
                tick++
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    fun prefetch(scopeName: String, label: String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val res = app.api!!.prefetch(scope = scopeName)
                app.toast(if (res.queued > 0) "$label：已加入 ${res.queued} 首预取" else "$label：没有需要预取的歌曲")
                tick++
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                busy = false
            }
        }
    }

    Column {
        SectionHeader("固态热缓存与预取", action = "刷新", onAction = { tick++ })
        when (state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Err -> ErrorBox(state.message, onRetry = { retry++ })
            is LoadState.Ok -> {
                val c: CacheStatus = state.data
                GroupCard {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("固态热缓存", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "常听的歌曲复制到 NAS 固态硬盘，重复播放不唤醒机械硬盘",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = c.enabled, enabled = !busy, onCheckedChange = { update(enabled = it) })
                        }
                        Spacer(Modifier.height(12.dp))
                        val usedFraction = if (c.limitBytes > 0) (c.usedBytes.toFloat() / c.limitBytes).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { usedFraction }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("已用 ${formatBytes(c.usedBytes)} / ${formatBytes(c.limitBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${c.files} 个文件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "转码缓存：${formatBytes(c.transcodeUsedBytes)}（${c.transcodeFiles} 个文件）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Text(
                    "缓存容量上限",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CACHE_PRESETS.take(3).forEach { (mb, label) ->
                        FilterChip(
                            selected = c.limitBytes == mb * 1024 * 1024,
                            onClick = { if (c.enabled) update(limitMb = mb) else app.toast("请先开启固态热缓存") },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CACHE_PRESETS.drop(3).forEach { (mb, label) ->
                        FilterChip(
                            selected = c.limitBytes == mb * 1024 * 1024,
                            onClick = { if (c.enabled) update(limitMb = mb) else app.toast("请先开启固态热缓存") },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Text(
                    "预取到固态缓存",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = { prefetch("favorites", "我的收藏") }, enabled = c.enabled && !busy && !prefetching, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("预取收藏", maxLines = 1)
                    }
                    FilledTonalButton(onClick = { prefetch("recent", "最近播放") }, enabled = c.enabled && !busy && !prefetching, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("预取最近播放", maxLines = 1)
                    }
                    FilledTonalButton(onClick = { prefetch("all", "整个音乐库") }, enabled = c.enabled && !busy && !prefetching, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("预取整个库", maxLines = 1)
                    }
                }
                if (c.prefetch.running || c.prefetch.queued > 0) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("正在预取到固态缓存…", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(8.dp))
                            val progress = if (c.prefetch.total > 0) c.prefetch.done.toFloat() / c.prefetch.total else 0f
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "已完成 ${c.prefetch.done}/${c.prefetch.total} · 失败 ${c.prefetch.failed} · 排队 ${c.prefetch.queued}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    "工作方式：首次在线播放某首歌时，Lyra 从机械硬盘读取并同时在后台复制一份到 NAS 固态硬盘的 hotcache 目录；之后再次播放会直接读取固态缓存，机械硬盘保持休眠。预取可以在空闲时提前把收藏、最近播放或整个音乐库复制到固态。转码类格式（如 APE、WMA）的转码结果同样缓存在固态上。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}
