package dev.snrtease.snapper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.UsqueTransport
import dev.snrtease.snapper.data.WarpSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarpScreen(
    state: SnapperUiState,
    onBack: () -> Unit,
    onSelectUsqueTransport: (UsqueTransport) -> Unit,
    onSniInputChange: (String) -> Unit,
    onApplySniPreset: (String) -> Unit,
    onSaveSni: () -> Unit,
    onRegisterWarp: () -> Unit,
    onImportWarpConfig: () -> Unit,
    onReloadConfig: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)
    val selectedTransport = state.warpSettings.usqueTransport
    val activeSni = state.warpSettings.sniAddress

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "WARP",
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
                .consumeWindowInsets(paddingValues)
                .imePadding()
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
                            text = "Настройки изменены",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onReloadConfig) {
                            Text("Применить изменения")
                        }
                    }
                }
            }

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
                    TransportOptionRow(
                        label = "HTTP/3 (QUIC, рекомендуется)",
                        subtitle = "Флаг -s $activeSni",
                        selected = selectedTransport == UsqueTransport.HTTP3,
                        onClick = { onSelectUsqueTransport(UsqueTransport.HTTP3) },
                    )
                    TransportOptionRow(
                        label = "HTTP/2 (TCP)",
                        subtitle = "Флаги --http2 -S -d 1.1.1.1 -s $activeSni",
                        selected = selectedTransport == UsqueTransport.HTTP2,
                        onClick = { onSelectUsqueTransport(UsqueTransport.HTTP2) },
                    )
                }
            }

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
                        text = "SNI для usque",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Проверка ключа endpoint_pub_key остаётся включённой",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (preset in WarpSettings.SNI_PRESETS) {
                            FilterChip(
                                selected = activeSni == preset,
                                onClick = { onApplySniPreset(preset) },
                                label = { Text(preset) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.sniInput,
                            onValueChange = onSniInputChange,
                            modifier = Modifier.weight(1f),
                            label = { Text("Домен SNI") },
                            singleLine = true,
                            isError = state.sniError != null,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onSaveSni() }),
                        )
                        Button(onClick = onSaveSni) {
                            Text("Сохранить", maxLines = 1, softWrap = false)
                        }
                    }
                    if (state.sniError != null) {
                        Text(
                            text = state.sniError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    } else if (state.sniMessage != null) {
                        Text(
                            text = state.sniMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.primary,
                        )
                    }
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
                                    text = "Создайте config.json (работает без стороннего VPN) или импортируйте готовый файл",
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
    }
}

@Composable
private fun TransportOptionRow(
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
