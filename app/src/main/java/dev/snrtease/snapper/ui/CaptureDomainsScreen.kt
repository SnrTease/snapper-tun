package dev.snrtease.snapper.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.CapturedDomain

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CaptureDomainsScreen(
    state: SnapperUiState,
    onBack: () -> Unit,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onAddDomain: (String) -> Unit,
    onSelectTarget: (String?) -> Unit,
    onReloadConfig: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Поймать домены",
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
                .padding(paddingValues),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = border,
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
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
                                text = if (state.isCaptureRecording) {
                                    "Запись идёт: ${state.captureRemainingSeconds} с"
                                } else {
                                    "Готово к записи (20 с)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = when {
                                    state.isCaptureUsingStub -> "Источник логов не подключён (stub до libbox.aar)"
                                    !state.isTunnelActive -> "Включите туннель Snapper, чтобы ловить домены"
                                    else -> "Откройте нужное приложение, пока идёт таймер"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!state.isTunnelActive && !state.isCaptureUsingStub) {
                                    colors.error
                                } else {
                                    colors.onSurfaceVariant
                                },
                            )
                        }

                        if (state.isCaptureRecording) {
                            OutlinedButton(onClick = onStopCapture) {
                                Text("Стоп")
                            }
                        } else {
                            Button(
                                onClick = onStartCapture,
                                enabled = state.isTunnelActive,
                            ) {
                                Text("Старт")
                            }
                        }
                    }
                }

                if (state.smartDnsProfiles.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Добавлять пойманные домены:",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilterChip(
                                selected = state.captureTargetSmartDnsId == null,
                                onClick = { onSelectTarget(null) },
                                label = { Text("в WARP") },
                            )
                            for (profile in state.smartDnsProfiles) {
                                FilterChip(
                                    selected = state.captureTargetSmartDnsId == profile.id,
                                    onClick = { onSelectTarget(profile.id) },
                                    label = { Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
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
                                .padding(horizontal = 16.dp, vertical = 10.dp),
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
            }

            HorizontalDivider(color = colors.outlineVariant)

            if (state.capturedDomains.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            state.isCaptureRecording -> "Ожидание доменов из лога…"
                            !state.isTunnelActive -> "Сначала включите тумблер «Туннель» на главном экране"
                            else -> "Нажмите «Старт», чтобы записать обращения"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(
                        items = state.capturedDomains,
                        key = { it.domain },
                    ) { item ->
                        CapturedDomainRow(
                            item = item,
                            onAdd = { onAddDomain(item.domain) },
                        )
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CapturedDomainRow(
    item: CapturedDomain,
    onAdd: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .clickable { copyTextToClipboard(context, item.domain) }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.domain,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (item.isAlreadyAdded) {
                    "Обращений: ${item.hitCount} · уже в списке"
                } else {
                    "Обращений: ${item.hitCount} · нажмите, чтобы скопировать"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (item.isAlreadyAdded) colors.primary else colors.onSurfaceVariant,
            )
        }

        IconButton(onClick = { copyTextToClipboard(context, item.domain) }) {
            Icon(
                painter = painterResource(id = R.drawable.ic_copy),
                contentDescription = "Скопировать ${item.domain}",
                modifier = Modifier.size(19.dp),
                tint = colors.onSurfaceVariant,
            )
        }

        if (item.isAlreadyAdded) {
            Text(
                text = "Добавлен",
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        } else {
            IconButton(onClick = onAdd) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_add),
                    contentDescription = "Добавить ${item.domain}",
                    modifier = Modifier.size(22.dp),
                    tint = colors.primary,
                )
            }
        }
    }
}

internal fun copyTextToClipboard(context: Context, value: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("domain", value))
    Toast.makeText(context, "Скопировано: $value", Toast.LENGTH_SHORT).show()
}
