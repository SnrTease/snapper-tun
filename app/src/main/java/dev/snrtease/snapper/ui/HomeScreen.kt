package dev.snrtease.snapper.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.AppReleaseInfo
import dev.snrtease.snapper.core.ThroughputResult
import dev.snrtease.snapper.core.TunnelStatus
import dev.snrtease.snapper.data.UsqueTransport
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
    var showInfoSheet by remember { mutableStateOf(false) }
    var showTraceSheet by remember { mutableStateOf(false) }

    val hasUpdateBadge = state.updateState is UpdateUiState.UpdateAvailable ||
        state.updateState is UpdateUiState.ReadyToInstall

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // 1. Minimal top bar: Snapper + info/updates icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(start = 20.dp, end = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Snapper",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onBackground,
                )
                Box(contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = { showInfoSheet = true },
                        modifier = Modifier.tvFocusHighlight(CircleShape, colors.primary),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_info),
                            contentDescription = "О приложении и обновления",
                            modifier = Modifier.size(22.dp),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                    if (hasUpdateBadge) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 10.dp, end = 10.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                        )
                    }
                }
            }

            // Main content area: landscape split on Google TV / wide screens, portrait stack on phones
            val errorStatus = state.tunnelStatus as? TunnelStatus.Error
            val heroContent: @Composable () -> Unit = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HeroTunnelButton(
                        status = state.tunnelStatus,
                        isActive = state.isTunnelActive,
                        onClick = { onToggleVpn(!state.isTunnelActive) },
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = statusLabel(state.tunnelStatus),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = when (state.tunnelStatus) {
                            TunnelStatus.Connected -> colors.primary
                            is TunnelStatus.Error -> colors.error
                            else -> colors.onBackground
                        },
                    )

                    if (errorStatus != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = errorStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .tvFocusHighlight(RoundedCornerShape(8.dp), colors.primary)
                                .clickable(onClick = onOpenWarp)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    TraceStatusPill(
                        isTunnelActive = state.isTunnelActive,
                        traceState = state.traceState,
                        onPrimaryClick = {
                            when (state.traceState) {
                                is TraceUiState.Result, is TraceUiState.Error -> showTraceSheet = true
                                TraceUiState.Idle -> if (state.isTunnelActive) onCheckTrace()
                                TraceUiState.Checking -> Unit
                            }
                        },
                        onRefreshClick = {
                            if (state.isTunnelActive && state.traceState !is TraceUiState.Checking) {
                                onCheckTrace()
                            }
                        },
                    )
                }
            }

            val dashboardGridContent: @Composable () -> Unit = {
                HomeDashboardGrid(
                    state = state,
                    border = border,
                    onOpenWarp = onOpenWarp,
                    onOpenSmartDns = onOpenSmartDns,
                    onOpenApps = onOpenApps,
                    onOpenDomains = onOpenDomains,
                    onOpenCapture = onOpenCapture,
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val isWideLandscape = maxWidth > maxHeight && maxWidth >= 600.dp
                if (isWideLandscape) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 32.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.weight(0.44f),
                            contentAlignment = Alignment.Center,
                        ) {
                            heroContent()
                        }
                        Box(
                            modifier = Modifier.weight(0.56f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(modifier = Modifier.widthIn(max = 560.dp)) {
                                dashboardGridContent()
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(modifier = Modifier.weight(1f).heightIn(min = 16.dp))
                        heroContent()
                        Spacer(modifier = Modifier.weight(1.2f).heightIn(min = 24.dp))
                        dashboardGridContent()
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }

            // 6. Reserved sticky bottom slot for "Применить изменения" (no layout jumps or overlap)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.hasPendingChanges,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
                ) {
                    Button(
                        onClick = onReloadConfig,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusHighlight(CircleShape, colors.onPrimary),
                    ) {
                        Text(
                            text = "Применить изменения",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }

    if (showTraceSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTraceSheet = false },
            sheetState = sheetState,
            containerColor = colors.surface,
        ) {
            TraceDetailsSheetContent(
                state = state,
                onCheckAgain = {
                    if (state.isTunnelActive && state.traceState !is TraceUiState.Checking) {
                        onCheckTrace()
                    }
                },
            )
        }
    }

    if (showInfoSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showInfoSheet = false },
            sheetState = sheetState,
            containerColor = colors.surface,
        ) {
            AboutAndUpdatesSheetContent(
                state = state,
                onOpenBatterySettings = {
                    showInfoSheet = false
                    onOpenBatterySettings()
                },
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
private fun HeroTunnelButton(
    status: TunnelStatus,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val buttonSize = 168.dp

    val containerColor = when (status) {
        TunnelStatus.Connected -> colors.primaryContainer.copy(alpha = 0.28f)
        is TunnelStatus.Error -> colors.errorContainer.copy(alpha = 0.22f)
        TunnelStatus.Connecting, TunnelStatus.Disconnected -> colors.surface
    }
    val ringColor = when (status) {
        TunnelStatus.Connected -> colors.primary
        is TunnelStatus.Error -> colors.error
        TunnelStatus.Connecting -> colors.outlineVariant
        TunnelStatus.Disconnected -> colors.outlineVariant
    }
    val iconColor = when (status) {
        TunnelStatus.Connected -> colors.primary
        TunnelStatus.Connecting -> colors.primary.copy(alpha = 0.8f)
        is TunnelStatus.Error -> colors.error
        TunnelStatus.Disconnected -> colors.onSurfaceVariant.copy(alpha = 0.72f)
    }
    val borderWidth = when (status) {
        TunnelStatus.Connected, is TunnelStatus.Error -> 2.dp
        TunnelStatus.Connecting, TunnelStatus.Disconnected -> 1.5.dp
    }

    val stateDesc = statusLabel(status)
    val contentDesc = if (isActive) "Выключить туннель Snapper" else "Включить туннель Snapper"

    val rotation by if (status == TunnelStatus.Connecting) {
        val transition = rememberInfiniteTransition(label = "tunnel-connecting")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "arc-rotation",
        )
    } else {
        remember { mutableStateOf(0f) }
    }

    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .background(containerColor)
            .border(width = borderWidth, color = ringColor, shape = CircleShape)
            .tvFocusHighlight(CircleShape, colors.primary)
            .semantics {
                role = Role.Switch
                stateDescription = stateDesc
                contentDescription = contentDesc
            }
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (status == TunnelStatus.Connecting) {
            val arcColor = colors.primary
            Canvas(modifier = Modifier.fillMaxSize().padding(3.dp)) {
                drawArc(
                    color = arcColor,
                    startAngle = rotation,
                    sweepAngle = 92f,
                    useCenter = false,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Icon(
            painter = painterResource(id = R.drawable.ic_power),
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = iconColor,
        )
    }
}

@Composable
private fun TraceStatusPill(
    isTunnelActive: Boolean,
    traceState: TraceUiState,
    onPrimaryClick: () -> Unit,
    onRefreshClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isPartialFail = traceState is TraceUiState.Result &&
        traceState.trace.throughput?.ok == false

    val pillBorderColor = when {
        !isTunnelActive -> colors.outlineVariant.copy(alpha = 0.6f)
        traceState is TraceUiState.Error || isPartialFail -> colors.error.copy(alpha = 0.7f)
        traceState is TraceUiState.Result -> colors.primary.copy(alpha = 0.65f)
        else -> colors.outlineVariant
    }
    val textColor = when {
        !isTunnelActive -> colors.onSurfaceVariant.copy(alpha = 0.7f)
        traceState is TraceUiState.Error || isPartialFail -> colors.error
        traceState is TraceUiState.Result -> colors.primary
        else -> colors.onSurface
    }

    val label = when (traceState) {
        TraceUiState.Idle -> "Проверить связь"
        TraceUiState.Checking -> "Проверка…"
        is TraceUiState.Result -> {
            val throughput = traceState.trace.throughput
            if (throughput == null || throughput.ok) {
                "warp=${traceState.trace.warp} · ${traceState.trace.colo}"
            } else {
                "trace ОК · ${shortThroughputFailure(throughput)}"
            }
        }

        is TraceUiState.Error -> shortTraceError(traceState.message)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            modifier = Modifier
                .height(38.dp)
                .widthIn(max = 260.dp)
                .clip(CircleShape)
                .tvFocusHighlight(CircleShape, colors.primary)
                .clickable(
                    enabled = isTunnelActive && traceState !is TraceUiState.Checking,
                    onClick = onPrimaryClick,
                ),
            shape = CircleShape,
            color = colors.surface,
            border = BorderStroke(1.dp, pillBorderColor),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                when (traceState) {
                    TraceUiState.Checking -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = colors.primary,
                        )
                    }

                    TraceUiState.Idle -> {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = textColor,
                        )
                    }

                    is TraceUiState.Result, is TraceUiState.Error -> Unit
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = if (traceState is TraceUiState.Result) FontFamily.Monospace else FontFamily.Default,
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (traceState is TraceUiState.Result || traceState is TraceUiState.Error) {
            Surface(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .tvFocusHighlight(CircleShape, colors.primary)
                    .clickable(enabled = isTunnelActive, onClick = onRefreshClick),
                shape = CircleShape,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_refresh),
                        contentDescription = "Проверить снова",
                        modifier = Modifier.size(16.dp),
                        tint = if (isTunnelActive) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeDashboardGrid(
    state: SnapperUiState,
    border: BorderStroke,
    onOpenWarp: () -> Unit,
    onOpenSmartDns: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenDomains: () -> Unit,
    onOpenCapture: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DashboardTile(
                title = "WARP",
                border = border,
                onClick = onOpenWarp,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                val transport = when (state.warpSettings.usqueTransport) {
                    UsqueTransport.HTTP3 -> "HTTP/3"
                    UsqueTransport.HTTP2 -> "HTTP/2"
                }
                Text(
                    text = "$transport · ${state.warpSettings.sniAddress}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (state.isWarpConfigured) "готов" else "нужен config.json",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.isWarpConfigured) colors.primary else colors.error,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            val totalSmartDns = state.smartDnsProfiles.size
            val activeSmartDns = state.smartDnsProfiles.count { it.enabled && it.domains.isNotEmpty() }
            DashboardTile(
                title = "Smart DNS",
                border = border,
                onClick = onOpenSmartDns,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = when {
                        totalSmartDns == 0 -> "Не настроен"
                        activeSmartDns == 0 -> "Нет активных"
                        else -> "Активных: $activeSmartDns из $totalSmartDns"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (activeSmartDns > 0) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (totalSmartDns == 0) "DoT / DoH" else "Профилей: $totalSmartDns",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DashboardTile(
                title = "Приложения",
                border = border,
                onClick = onOpenApps,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = state.rules.selectedPackages.size.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
            }

            DashboardTile(
                title = "Домены",
                border = border,
                onClick = onOpenDomains,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = state.rules.customDomains.size.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedCard(
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusHighlight(CardDefaults.outlinedShape, colors.primary)
                .clickable(onClick = onOpenCapture),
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
                    text = "Поймать домены",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.capturedDomains.isNotEmpty()) {
                        Text(
                            text = state.capturedDomains.size.toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.primary,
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
}

@Composable
private fun DashboardTile(
    title: String,
    border: BorderStroke,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = modifier
            .heightIn(min = 96.dp)
            .tvFocusHighlight(CardDefaults.outlinedShape, colors.primary)
            .clickable(onClick = onClick),
        border = border,
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painter = painterResource(id = R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun TraceDetailsSheetContent(
    state: SnapperUiState,
    onCheckAgain: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Проверка выхода и скорости",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Запрос trace и загрузка 128 КБ через локальный SOCKS5-мост 127.0.0.1:1080.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        HorizontalDivider(color = colors.outlineVariant)

        when (val traceState = state.traceState) {
            TraceUiState.Idle -> {
                Text(
                    text = "Проверка ещё не выполнялась.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }

            TraceUiState.Checking -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                    Text(
                        text = "Выполняется проверка…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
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

        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = onCheckAgain,
            enabled = state.isTunnelActive && state.traceState !is TraceUiState.Checking,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Проверить снова", maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun AboutAndUpdatesSheetContent(
    state: SnapperUiState,
    onOpenBatterySettings: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (AppReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onInstallUpdate: (File, Boolean) -> Unit,
    onOpenReleaseInBrowser: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val updateState = state.updateState

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "О приложении и обновления",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Snapper · Версия ${state.currentVersionName} (${state.currentVersionCode})",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )

        if (!state.isBatteryOptimizationIgnored) {
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, colors.outlineVariant),
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Оптимизация батареи",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Отключите для стабильной работы в фоне",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Настроить", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        HorizontalDivider(color = colors.outlineVariant)

        when (updateState) {
            UpdateUiState.Idle -> {
                Text(
                    text = "Ручная проверка релизов в GitHub Releases",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            UpdateUiState.Checking -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                    Text(
                        text = "Запрос к GitHub Releases…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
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
                OutlinedButton(
                    onClick = onCancelUpdateDownload,
                    modifier = Modifier.fillMaxWidth(),
                ) {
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
                    OutlinedButton(
                        onClick = { onOpenReleaseInBrowser(fallbackRelease.htmlUrl) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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

        OutlinedButton(
            onClick = onCheckUpdates,
            enabled = updateState !is UpdateUiState.Checking && updateState !is UpdateUiState.Downloading,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (updateState is UpdateUiState.Checking) "Проверка…" else "Проверить обновления",
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private fun shortThroughputFailure(throughput: ThroughputResult): String {
    val msg = throughput.errorMessage.orEmpty()
    return when {
        msg.contains("403") -> "WAF 403"
        msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) -> "таймаут"
        msg.contains("HTTP", ignoreCase = true) -> msg.take(14)
        else -> "${throughput.bytesDownloaded / 1024} КБ"
    }
}

private fun shortTraceError(message: String): String = when {
    message.contains("timed out", ignoreCase = true) ||
        message.contains("timeout", ignoreCase = true) ||
        message.contains("ECONNREFUSED", ignoreCase = true) -> "Нет связи"
    else -> message.take(20)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f КБ", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f МБ", mb)
}

private fun statusLabel(status: TunnelStatus): String = when (status) {
    TunnelStatus.Disconnected -> "Отключено"
    TunnelStatus.Connecting -> "Подключение…"
    TunnelStatus.Connected -> "Подключено"
    is TunnelStatus.Error -> "Ошибка"
}
