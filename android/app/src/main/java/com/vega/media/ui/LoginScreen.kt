package com.vega.media.ui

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import com.vega.media.AppContainer
import com.vega.media.core.AddressParser
import com.vega.media.core.AppPrefs
import com.vega.media.core.ProbeResult
import com.vega.media.core.ServerConfig
import com.vega.media.core.TlsPinException
import com.vega.media.core.VegaApi
import com.vega.media.core.sameFingerprint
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
            val api = VegaApi(ServerConfig(host, portNum, fingerprint), app.secure)
            api.onUnauthorized = {}
            try {
                val status = api.authStatus()
                if (status.setupRequired) {
                    fail("这台服务器还没有管理员账号，请先用浏览器打开网页版完成初始化")
                    return@launch
                }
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
                val probe = VegaApi.probe(parsed.host, portNum)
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
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(22.dp))
            VegaLogo(84.dp)
            Spacer(Modifier.height(14.dp))
            Text("Vega", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "无需刮削的 NAS 影视与有声书库\n局域网加密直连，手机与平板都能用",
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
                "连接全程使用 HTTPS 加密并固定服务器证书指纹，密码不会以明文传输。\n端口默认 8443（HTTPS）。",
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
private fun TrustDialog(state: LoginPhase.ConfirmTrust, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black.copy(alpha = 0.45f)) {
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
                            "已找到 Vega 服务器（${state.probe.health.name.ifBlank { "Vega" }} ${state.probe.health.version}）。" +
                                "请确认下方 SHA-256 指纹与服务器「设置 › 安全与连接」中显示的证书指纹一致："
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
