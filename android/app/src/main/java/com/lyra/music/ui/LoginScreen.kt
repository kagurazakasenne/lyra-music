package com.lyra.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lyra.music.AppContainer
import com.lyra.music.core.AddressParser
import com.lyra.music.core.AppPrefs
import com.lyra.music.core.LyraApi
import com.lyra.music.core.ProbeResult
import com.lyra.music.core.ServerConfig
import com.lyra.music.core.TlsPinException
import com.lyra.music.core.sameFingerprint
import kotlinx.coroutines.launch

private sealed interface LoginPhase {
    data object Idle : LoginPhase
    data object Working : LoginPhase
    data class ConfirmTrust(
        val host: String,
        val port: Int,
        val probe: ProbeResult,
        val changed: Boolean,
        val username: String,
        val password: String,
    ) : LoginPhase
}

@Composable
fun LoginScreen(app: AppContainer, notice: String? = null) {
    val scope = rememberCoroutineScope()
    val prefs = app.prefs
    val saved = remember { prefs.server() }

    var address by rememberSaveable { mutableStateOf(saved?.host ?: prefs.serverHost) }
    var port by rememberSaveable { mutableStateOf((saved?.port ?: prefs.serverPort).toString()) }
    var username by rememberSaveable { mutableStateOf(prefs.lastUsername) }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var phase by remember { mutableStateOf<LoginPhase>(LoginPhase.Idle) }
    var error by remember { mutableStateOf<String?>(null) }

    fun fail(message: String) {
        error = message
        phase = LoginPhase.Idle
    }

    fun loginWith(host: String, portNum: Int, fingerprint: String, user: String, pass: String) {
        phase = LoginPhase.Working
        error = null
        scope.launch {
            val api = LyraApi(ServerConfig(host, portNum, fingerprint), app.secure)
            api.onUnauthorized = {}
            try {
                val logged = api.login(user, pass)
                prefs.lastUsername = user
                app.onLoggedIn(api, logged)
            } catch (e: TlsPinException) {
                prefs.serverFingerprint = ""
                fail("${e.message}。请重新连接并核对服务器指纹")
            } catch (e: Exception) {
                fail(AppContainer.describeError(e))
            }
        }
    }

    fun submit() {
        val parsed = AddressParser.parse(address, AppPrefs.DEFAULT_PORT)
        if (parsed == null) {
            fail("请输入正确的服务器地址，例如 192.168.1.20")
            return
        }
        val portNum = port.trim().toIntOrNull() ?: AppPrefs.DEFAULT_PORT
        if (portNum !in 1..65535) {
            fail("端口号应在 1–65535 之间")
            return
        }
        val user = username.trim()
        if (user.isEmpty()) {
            fail("请输入用户名")
            return
        }
        if (password.isEmpty()) {
            fail("请输入密码")
            return
        }
        error = null
        // Already trust this exact server: skip the probe and log in over the pinned client.
        if (saved != null && saved.host == parsed.host && saved.port == portNum && saved.fingerprint.isNotEmpty()) {
            loginWith(parsed.host, portNum, saved.fingerprint, user, password)
            return
        }
        phase = LoginPhase.Working
        scope.launch {
            try {
                val probe = LyraApi.probe(parsed.host, portNum)
                val previous = prefs.serverFingerprint.takeIf { prefs.serverHost == parsed.host && prefs.serverPort == portNum }
                val changed = !previous.isNullOrEmpty() && !sameFingerprint(previous, probe.fingerprint)
                phase = LoginPhase.ConfirmTrust(parsed.host, portNum, probe, changed, user, password)
            } catch (e: Exception) {
                fail(AppContainer.describeError(e))
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.07f),
                        MaterialTheme.colorScheme.background,
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(22.dp))
            LyraLogo(84.dp)
            Spacer(Modifier.height(14.dp))
            Text("Lyra 音乐", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "连接到你的 NAS 音乐库 · 局域网加密直连",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(26.dp))

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    if (!notice.isNullOrBlank()) {
                        NoticeBanner(notice, error = false)
                        Spacer(Modifier.height(12.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it; error = null },
                            label = { Text("服务器地址") },
                            placeholder = { Text("192.168.1.20") },
                            leadingIcon = { Icon(Icons.Filled.Dns, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { v -> port = v.filter { it.isDigit() }.take(5); error = null },
                            label = { Text("端口") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.width(96.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; error = null },
                        label = { Text("用户名") },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        label = { Text("密码") },
                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                )
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (phase !is LoginPhase.Working) submit() }),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    val err = error
                    if (err != null) {
                        Spacer(Modifier.height(12.dp))
                        NoticeBanner(err, error = true)
                    }

                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = { if (phase !is LoginPhase.Working) submit() },
                        enabled = phase !is LoginPhase.Working,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) {
                        if (phase is LoginPhase.Working) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在连接…")
                        } else {
                            Text("连接并登录", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "连接全程使用 HTTPS 加密并固定服务器证书指纹，密码不会以明文传输。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }

        val trust = phase as? LoginPhase.ConfirmTrust
        if (trust != null) {
            TrustDialog(
                state = trust,
                onCancel = { phase = LoginPhase.Idle },
                onConfirm = {
                    prefs.saveServer(trust.host, trust.port, trust.probe.fingerprint)
                    loginWith(trust.host, trust.port, trust.probe.fingerprint, trust.username, trust.password)
                },
            )
        }
    }
}

@Composable
private fun NoticeBanner(text: String, error: Boolean) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(color = color.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun TrustDialog(state: LoginPhase.ConfirmTrust, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize().padding(0.dp),
        color = Color.Black.copy(alpha = 0.45f),
    ) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        if (state.changed) "服务器证书已变更" else "首次连接，请核对指纹",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (state.changed) {
                            "这台服务器之前使用的证书指纹与现在不同。如果服务器没有重装或更换数据目录，请取消连接。"
                        } else {
                            "已找到 Lyra 服务器（${state.probe.health.name.ifBlank { "Lyra" }} ${state.probe.health.version}）。" +
                                "请确认下方 SHA-256 指纹与服务器「设置 › 加密连接」中显示的一致："
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            state.probe.fingerprint,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${state.host}:${state.port}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Text("取消")
                        }
                        Button(onClick = onConfirm, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                            Text(if (state.changed) "仍然信任" else "信任并登录")
                        }
                    }
                }
            }
        }
    }
}

/** Brand mark: coral squircle with a white vinyl record. */
@Composable
fun LyraLogo(size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.235f))
            .background(Brush.linearGradient(listOf(Color(0xFFFF9C80), Color(0xFFE8552F), Color(0xFFB5351B)))),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size * 0.62f)
                .clip(CircleShape)
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(size * 0.40f)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFFFFB199), Color(0xFFE8552F)))),
            )
            Box(
                modifier = Modifier
                    .size(size * 0.09f)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}
