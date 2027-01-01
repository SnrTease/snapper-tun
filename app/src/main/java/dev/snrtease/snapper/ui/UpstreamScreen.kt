package dev.snrtease.snapper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.UpstreamMode
import dev.snrtease.snapper.data.UsqueTransport

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpstreamScreen(
    state: SnapperUiState,
    onBack: () -> Unit,
    onSelectMode: (UpstreamMode) -> Unit,
    onSelectUsqueTransport: (UsqueTransport) -> Unit,
    onRegisterWarp: () -> Unit,
    onImportWarpConfig: () -> Unit,
    onVlessInputChange: (String) -> Unit,
    onSaveVless: () -> Unit,
    onClearVless: () -> Unit,
    onSocksHostChange: (String) -> Unit,
    onSocksPortChange: (String) -> Unit,
    onSocksUsernameChange: (String) -> Unit,
    onSocksPasswordChange: (String) -> Unit,
    onSaveSocks5: () -> Unit,
    onClearSocks5: () -> Unit,
    onReloadConfig: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)
    val upstream = state.upstream

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Upstream",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Назад",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.surface,
                    titleContentColor = colors.onSurface,
                    navigationIconContentColor = colors.onSurface,
                ),
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val tunnelError = state.tunnelStatus as? TunnelStatus.Error
            if (tunnelError != null) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, colors.error),
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
                ) {
                    Text(
                        text = tunnelError.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            if (state.hasPendingChanges) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, colors.primary),
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Upstream изменён",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onReloadConfig) {
                            Text("Применить изменения")
                        }
                    }
                }
            }

            // Mode selector
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Режим upstream",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    ModeOptionRow(
                        label = "Cloudflare WARP (usque)",
                        subtitle = "Отдельный процесс libusque.so на 127.0.0.1:1080",
                        selected = upstream.mode == UpstreamMode.USQUE,
                        onClick = { onSelectMode(UpstreamMode.USQUE) },
                    )
                    ModeOptionRow(
                        label = "VLESS (нативно в sing-box)",
                        subtitle = "TCP / WS, plain / TLS / Reality — без usque",
                        selected = upstream.mode == UpstreamMode.VLESS,
                        onClick = { onSelectMode(UpstreamMode.VLESS) },
                    )
                    ModeOptionRow(
                        label = "SOCKS5 (нативно в sing-box)",
                        subtitle = "Удалённый прокси-сервер — без usque",
                        selected = upstream.mode == UpstreamMode.SOCKS5,
                        onClick = { onSelectMode(UpstreamMode.SOCKS5) },
                    )
                }
            }

            when (upstream.mode) {
                UpstreamMode.USQUE -> {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = border,
                        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Транспорт usque",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            ModeOptionRow(
                                label = "HTTP/3 (QUIC)",
                                subtitle = "Стандартный режим с -s cloudflare.com",
                                selected = upstream.usqueTransport == UsqueTransport.HTTP3,
                                onClick = { onSelectUsqueTransport(UsqueTransport.HTTP3) },
                            )
                            ModeOptionRow(
                                label = "HTTP/2 (TCP)",
                                subtitle = "Флаги --http2 -S -d 1.1.1.1 -s cloudflare.com",
                                selected = upstream.usqueTransport == UsqueTransport.HTTP2,
                                onClick = { onSelectUsqueTransport(UsqueTransport.HTTP2) },
                            )
                        }
                    }

                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = border,
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (state.isWarpConfigured) {
                                colors.surface
                            } else {
                                colors.surfaceVariant
                            },
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val busy = state.isRegisteringWarp || state.isImportingWarpConfig
                            if (!state.isWarpConfigured) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Регистрация WARP",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "Создайте config.json (без отключения текущего VPN) или импортируйте готовый файл",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    Button(
                                        onClick = onRegisterWarp,
                                        enabled = !busy,
                                    ) {
                                        Text(if (state.isRegisteringWarp) "Регистрация…" else "Создать")
                                    }
                                }
                            } else {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "Конфиг WARP",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = state.warpConfigMessage ?: "config.json готов (0600)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state.warpConfigMessage != null) {
                                            colors.primary
                                        } else {
                                            colors.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = onImportWarpConfig,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (state.isImportingWarpConfig) {
                                        "Импорт…"
                                    } else {
                                        "Импортировать config.json"
                                    },
                                )
                            }
                            if (state.warpRegisterError != null) {
                                Text(
                                    text = state.warpRegisterError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error,
                                )
                            }
                        }
                    }
                }

                UpstreamMode.VLESS -> {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = border,
                        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Профиль VLESS",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            val saved = upstream.vless
                            if (saved != null) {
                                Text(
                                    text = "${saved.server}:${saved.serverPort} (${saved.security.name.lowercase()}, ${saved.transport.name.lowercase()})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                )
                                if (saved.remark.isNotBlank()) {
                                    Text(
                                        text = saved.remark,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            } else {
                                Text(
                                    text = "Профиль не задан",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            OutlinedTextField(
                                value = state.vlessInput,
                                onValueChange = onVlessInputChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Ссылка vless://") },
                                placeholder = { Text("vless://...") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                isError = state.vlessError != null,
                            )

                            if (state.vlessError != null) {
                                Text(
                                    text = state.vlessError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error,
                                )
                            }
                            if (state.vlessMessage != null) {
                                Text(
                                    text = state.vlessMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.primary,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = onSaveVless,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Сохранить VLESS")
                                }
                                if (saved != null) {
                                    OutlinedButton(onClick = onClearVless) {
                                        Text("Очистить")
                                    }
                                }
                            }
                            Text(
                                text = "Ссылка хранится локально в приватном DataStore и не логируется.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }

                UpstreamMode.SOCKS5 -> {
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = border,
                        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Удалённый SOCKS5",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            val saved = upstream.socks5
                            if (saved != null) {
                                val authLabel = if (!saved.username.isNullOrEmpty()) "с логином" else "без логина"
                                Text(
                                    text = "${saved.server}:${saved.serverPort} ($authLabel)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                )
                            } else {
                                Text(
                                    text = "Профиль не задан",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            OutlinedTextField(
                                value = state.socksHostInput,
                                onValueChange = onSocksHostChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Host / IP") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = state.socksPortInput,
                                onValueChange = onSocksPortChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            OutlinedTextField(
                                value = state.socksUsernameInput,
                                onValueChange = onSocksUsernameChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Username (необязательно)") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = state.socksPasswordInput,
                                onValueChange = onSocksPasswordChange,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Password (необязательно)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            )

                            if (state.socksError != null) {
                                Text(
                                    text = state.socksError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error,
                                )
                            }
                            if (state.socksMessage != null) {
                                Text(
                                    text = state.socksMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.primary,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = onSaveSocks5,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Сохранить SOCKS5")
                                }
                                if (saved != null) {
                                    OutlinedButton(onClick = onClearSocks5) {
                                        Text("Очистить")
                                    }
                                }
                            }
                            Text(
                                text = "Данные хранятся локально в приватном DataStore и не логируются.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeOptionRow(
    label: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
