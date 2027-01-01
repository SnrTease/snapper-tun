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
import androidx.compose.material3.LinearProgressIndicator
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
import dev.snrtease.snapper.core.AppReleaseInfo
import dev.snrtease.snapper.core.TunnelStatus
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: SnapperUiState,
    onToggleVpn: (Boolean) -> Unit,
    onReloadConfig: () -> Unit,
    onCheckTrace: () -> Unit,
    onOpenWarp: () -> Unit,
    onOpenSmartDns: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenDomains: () -> Unit,
    onOpenCapture: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onInstallUpdate: (File, Boolean) -> Unit,
    onOpenReleaseInBrowser: (String) -> Unit,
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

            // WARP settings entry card (usque transport + config.json)
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenWarp),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "WARP",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = state.warpSummary,
                            style = MaterialTheme.typography.bodySmall,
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

            // Targeted Smart DNS entry card
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSmartDns),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Smart DNS",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = state.smartDnsSummary,
                            style = MaterialTheme.typography.bodySmall,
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Проверка выхода и скорости",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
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
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    when (val traceState = state.traceState) {
                        TraceUiState.Idle -> {
                            Text(
                                text = if (state.isTunnelActive) {
                                    "Нажмите «Проверить» (trace + загрузка 128 КБ через 127.0.0.1:1080)"
                                } else {
                                    "Включите туннель для проверки trace и загрузки >= 100 КБ"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }

                        TraceUiState.Checking -> {
                            Text(
                                text = "Выполняется проверка trace и загрузка 128 КБ…",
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
                            val throughput = traceState.trace.throughput
                            if (throughput != null) {
                                val downloadedKb = throughput.bytesDownloaded / 1024
                                val targetKb = throughput.targetBytes / 1024
                                if (throughput.ok) {
                                    Text(
                                        text = "Загрузка: $downloadedKb КБ за ${throughput.elapsedMs} мс (${throughput.speedKBps} КБ/с) — OK",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.primary,
                                    )
                                } else {
                                    val detail = throughput.errorMessage?.let { " ($it)" }.orEmpty()
                                    Text(
                                        text = "Загрузка: $downloadedKb/$targetKb КБ за ${throughput.elapsedMs} мс$detail",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.error,
                                    )
                                }
                            }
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
                            Text("Настроить", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // About & GitHub Releases updater card
            AppUpdateCard(
                state = state,
                border = border,
                onCheckUpdates = onCheckUpdates,
                onDownloadUpdate = onDownloadUpdate,
                onCancelUpdateDownload = onCancelUpdateDownload,
                onInstallUpdate = onInstallUpdate,
                onOpenReleaseInBrowser = onOpenReleaseInBrowser,
            )
        }
    }
}

@Composable
private fun AppUpdateCard(
    state: SnapperUiState,
    border: BorderStroke,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onInstallUpdate: (File, Boolean) -> Unit,
    onOpenReleaseInBrowser: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val updateState = state.updateState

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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "О приложении и обновления",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Версия ${state.currentVersionName} (${state.currentVersionCode})",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onCheckUpdates,
                    enabled = updateState !is UpdateUiState.Checking && updateState !is UpdateUiState.Downloading,
                ) {
                    Text(
                        text = if (updateState is UpdateUiState.Checking) "Проверка…" else "Проверить",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            when (updateState) {
                UpdateUiState.Idle -> {
                    Text(
                        text = "Ручная проверка релизов в GitHub Releases",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                UpdateUiState.Checking -> {
                    Text(
                        text = "Запрос к GitHub Releases…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                is UpdateUiState.UpToDate -> {
                    Text(
                        text = "У вас актуальная версия (${updateState.currentVersion})",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }

                is UpdateUiState.UpdateAvailable -> {
                    val release = updateState.release
                    val dateLabel = release.publishedAt.take(10)
                    val sizeLabel = release.apkAsset?.sizeBytes?.takeIf { it > 0 }?.let(::formatBytes)
                    Text(
                        text = buildString {
                            append("Доступна версия ${release.version}")
                            if (dateLabel.isNotEmpty()) append(" · $dateLabel")
                            if (sizeLabel != null) append(" · $sizeLabel")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primary,
                    )
                    if (release.body.isNotBlank()) {
                        Text(
                            text = release.body.lines().take(6).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (release.expectedSha256 == null) {
                        Text(
                            text = "SHA-256 не указана в релизе — перед установкой будет предупреждение.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (release.apkAsset != null) {
                            Button(
                                onClick = { onDownloadUpdate(release) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Скачать", maxLines = 1, softWrap = false)
                            }
                        }
                        if (release.htmlUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onOpenReleaseInBrowser(release.htmlUrl) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("В браузере", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                is UpdateUiState.Downloading -> {
                    val downloaded = formatBytes(updateState.downloadedBytes)
                    val total = if (updateState.totalBytes > 0) formatBytes(updateState.totalBytes) else "?"
                    val progress = if (updateState.totalBytes > 0) {
                        (updateState.downloadedBytes.toFloat() / updateState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    Text(
                        text = if (progress != null) {
                            "Скачивание: ${(progress * 100).toInt()}% ($downloaded / $total)"
                        } else {
                            "Скачивание: $downloaded"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = onCancelUpdateDownload) {
                        Text("Отмена", maxLines = 1, softWrap = false)
                    }
                }

                is UpdateUiState.ReadyToInstall -> {
                    val release = updateState.release
                    Text(
                        text = if (updateState.sha256Verified) {
                            "APK ${release.version} скачан и проверен по SHA-256."
                        } else {
                            "APK ${release.version} скачан без проверки SHA-256."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateState.sha256Verified) colors.primary else colors.error,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onInstallUpdate(updateState.file, updateState.sha256Verified) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Установить", maxLines = 1, softWrap = false)
                        }
                        if (release.htmlUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onOpenReleaseInBrowser(release.htmlUrl) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("В браузере", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                is UpdateUiState.Error -> {
                    Text(
                        text = updateState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                    val fallbackRelease = updateState.release
                    if (fallbackRelease != null && fallbackRelease.htmlUrl.isNotBlank()) {
                        OutlinedButton(onClick = { onOpenReleaseInBrowser(fallbackRelease.htmlUrl) }) {
                            Text("Открыть в браузере", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (!state.installError.isNullOrBlank()) {
                Text(
                    text = state.installError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f КБ", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f МБ", mb)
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
