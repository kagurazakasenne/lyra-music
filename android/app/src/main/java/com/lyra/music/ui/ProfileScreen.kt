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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lyra.music.AppContainer
import com.lyra.music.core.User

@Composable
fun ProfileScreen(
    app: AppContainer,
    user: User,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val version by app.dataVersion.collectAsStateSafe()
    val offlineItems by app.offline.items.collectAsStateSafe()
    val themeMode by app.themeMode.collectAsStateSafe()
    val wifiOnly by app.wifiOnly.collectAsStateSafe()
    var retry by remember { mutableIntStateOf(0) }
    var confirmLogout by remember { mutableStateOf(false) }
    val meState = loadState(version, retry) { app.api!!.me() }
    val offlineSize = offlineItems.values.sumOf { it.bytes }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item { LargeTitle("我的") }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(user.displayName.ifBlank { user.username }, user.avatarHue, 60.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                user.displayName.ifBlank { user.username },
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(8.dp))
                            Pill(if (user.isAdmin) "管理员" else "成员", if (user.isAdmin) Accent else MaterialTheme.colorScheme.tertiary)
                        }
                        Text("@${user.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (user.bio.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(user.bio, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item {
            val stats = (meState as? LoadState.Ok)?.data?.stats
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ProfileStat("收藏", stats?.favorites?.toString() ?: "—", Modifier.weight(1f))
                ProfileStat("播放次数", stats?.plays?.toString() ?: "—", Modifier.weight(1f))
                ProfileStat("离线歌曲", offlineItems.size.toString(), Modifier.weight(1f))
            }
        }

        item { SectionHeader("音乐与存储") }
        item {
            GroupCard {
                Column {
                    NavRow(
                        icon = Icons.Filled.CloudDownload,
                        title = "离线下载",
                        subtitle = if (offlineItems.isEmpty()) "还没有离线歌曲" else "${offlineItems.size} 首 · 占用 ${formatBytes(offlineSize)}",
                        onClick = onOpenDownloads,
                    )
                    DividerLine()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("仅 Wi-Fi 下载", style = MaterialTheme.typography.bodyLarge)
                            Text("避免使用移动流量下载歌曲", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = wifiOnly, onCheckedChange = { app.setWifiOnly(it) })
                    }
                }
            }
        }

        item { SectionHeader("外观") }
        item {
            GroupCard {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(
                            Icons.Filled.DarkMode,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("主题", style = MaterialTheme.typography.bodyLarge)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEach { (mode, label) ->
                            FilterChip(selected = themeMode == mode, onClick = { app.setThemeMode(mode) }, label = { Text(label) })
                        }
                    }
                }
            }
        }

        item { SectionHeader("设置") }
        item {
            GroupCard {
                Column {
                    NavRow(
                        icon = Icons.Filled.Tune,
                        title = "音乐库与缓存设置",
                        subtitle = if (user.isAdmin) "音乐库位置、固态热缓存、预取" else "服务器地址与加密信息",
                        onClick = onOpenSettings,
                    )
                }
            }
        }

        item {
            TextButton(
                onClick = { confirmLogout = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("退出登录", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录？") },
            text = { Text("退出后需要重新输入密码登录。已下载的离线歌曲仍会保留在手机中。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    app.logout()
                }) { Text("退出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ProfileStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(1.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
