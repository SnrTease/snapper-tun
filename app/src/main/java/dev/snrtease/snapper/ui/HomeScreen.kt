package dev.snrtease.snapper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.TunnelStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: SnapperUiState,
    onToggleVpn: (Boolean) -> Unit,
    onReloadConfig: () -> Unit,
    onCheckTrace: () -> Unit,
    onRegisterWarp: () -> Unit,
    onImportWarpConfig: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenDomains: () -> Unit,
    onOpenCapture: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Snapper",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.surface,
                    titleContentColor = colors.onSurface,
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
            // Primary tunnel control card
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Туннель",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = statusLabel(state.tunnelStatus),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (state.tunnelStatus is TunnelStatus.Error) {
                                    colors.error
                                } else if (state.tunnelStatus == TunnelStatus.Connected) {
                                    colors.primary
                                } else {
                                    colors.onSurfaceVariant
                                },
                            )
                        }
                        Switch(
                            checked = state.isTunnelActive,
                            onCheckedChange = onToggleVpn,
                        )
                    }

                    val errorStatus = state.tunnelStatus as? TunnelStatus.Error
                    if (errorStatus != null) {
                        Text(
                            text = errorStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                }
            }

            // WARP config card: register directly or import an existing config.json without dropping active VPN
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = border,
                colors = CardDefaults.outlinedCardColors(
                    containerColor = if (state.isWarpConfigured) colors.surface else colors.surfaceVariant,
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
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "Конфиг WARP",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = state.warpConfigMessage ?: "config.json готов",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.warpConfigMessage != null) {
                                        colors.primary
                                    } else {
                                        colors.onSurfaceVariant
                                    },
                                )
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
                        }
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

            // Pending changes banner when rules are edited during active VPN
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
                            text = "Списки изменены",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onReloadConfig) {
                            Text("Применить изменения")
                        }
                    }
                }
            }

            // TraceChecker status card
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Проверка выхода (trace)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        OutlinedButton(
                            onClick = onCheckTrace,
                            enabled = state.isTunnelActive && state.traceState !is TraceUiState.Checking,
                        ) {
                            Text(
                                text = if (state.traceState is TraceUiState.Checking) {
                                    "Проверка…"
                                } else {
                                    "Проверить"
                                },
                            )
                        }
                    }

                    when (val traceState = state.traceState) {
                        TraceUiState.Idle -> {
                            Text(
                                text = if (state.isTunnelActive) {
                                    "Нажмите «Проверить» для запроса к 127.0.0.1:1080"
                                } else {
                                    "Включите туннель, чтобы проверить warp / loc / colo"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        TraceUiState.Checking -> {
                            Text(
                                text = "Выполняется запрос…",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        is TraceUiState.Result -> {
                            Text(
                                text = "warp=${traceState.trace.warp}  loc=${traceState.trace.loc}  colo=${traceState.trace.colo}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                text = "ip=${traceState.trace.ip}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        is TraceUiState.Error -> {
                            Text(
                                text = "Ошибка: ${traceState.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }
                    }
                }
            }

            // Navigation items with counters
            NavigationCounterRow(
                title = "Приложения",
                count = state.rules.selectedPackages.size,
                border = border,
                onClick = onOpenApps,
            )

            NavigationCounterRow(
                title = "Домены и пресеты",
                count = state.rules.customDomains.size,
                border = border,
                onClick = onOpenDomains,
            )

            NavigationCounterRow(
                title = "Поймать домены",
                count = if (state.capturedDomains.isEmpty()) null else state.capturedDomains.size,
                border = border,
                onClick = onOpenCapture,
            )

            // Compact battery optimization hint card
            if (!state.isBatteryOptimizationIgnored) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = border,
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Оптимизация батареи",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Отключите ограничения для стабильной работы VPN",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = onOpenBatterySettings) {
                            Text("Настроить")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationCounterRow(
    title: String,
    count: Int?,
    border: BorderStroke,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        border = border,
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (count != null) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Icon(
                    painter = painterResource(id = R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

private fun statusLabel(status: TunnelStatus): String = when (status) {
    TunnelStatus.Disconnected -> "Отключено"
    TunnelStatus.Connecting -> "Подключение…"
    TunnelStatus.Connected -> "Подключено"
    is TunnelStatus.Error -> "Ошибка"
}
