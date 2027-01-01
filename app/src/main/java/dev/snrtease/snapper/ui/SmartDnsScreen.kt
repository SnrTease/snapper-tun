package dev.snrtease.snapper.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.core.SmartDnsCheckResult
import dev.snrtease.snapper.data.SmartDnsCatalogEntry
import dev.snrtease.snapper.data.SmartDnsCatalogValidator
import dev.snrtease.snapper.data.SmartDnsProfile
import dev.snrtease.snapper.data.SmartDnsProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SmartDnsScreen(
    state: SnapperUiState,
    onBack: () -> Unit,
    onReloadConfig: () -> Unit,
    onCatalogUrlChange: (String) -> Unit,
    onResetCatalogUrl: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onCheckCatalogEntry: (SmartDnsCatalogEntry) -> Unit,
    onAddCatalogEntry: (SmartDnsCatalogEntry) -> Unit,
    onUpdateProfileFromCatalog: (SmartDnsCatalogEntry) -> Unit,
    onStartAddProfile: () -> Unit,
    onEditProfile: (SmartDnsProfile) -> Unit,
    onCancelEdit: () -> Unit,
    onToggleProfileEnabled: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onCheckProfile: (SmartDnsProfile) -> Unit,
    onOpenCaptureForProfile: (String?) -> Unit,
    onFormNameChange: (String) -> Unit,
    onFormProtocolChange: (SmartDnsProtocol) -> Unit,
    onFormServerChange: (String) -> Unit,
    onFormNoteChange: (String) -> Unit,
    onFormDomainInputChange: (String) -> Unit,
    onFormAddDomain: () -> Unit,
    onFormAddExistingDomain: (String) -> Unit,
    onFormRemoveDomain: (String) -> Unit,
    onSaveForm: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, colors.outlineVariant)
    val form = state.smartDnsForm

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Smart DNS",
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
            // Privacy notice
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                border = border,
                colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceVariant),
            ) {
                Text(
                    text = "Сторонний DNS видит домены запросов и применяется только к выбранным доменам (не ко всему телефону).",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Списки изменены",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = onReloadConfig) {
                            Text("Применить изменения", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (!form.isOpen) {
                Button(
                    onClick = onStartAddProfile,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("+ Добавить профиль")
                }
            } else {
                SmartDnsFormCard(
                    form = form,
                    availableDomains = state.sortedDomains.filter { it !in form.domains },
                    onNameChange = onFormNameChange,
                    onProtocolChange = onFormProtocolChange,
                    onServerChange = onFormServerChange,
                    onNoteChange = onFormNoteChange,
                    onDomainInputChange = onFormDomainInputChange,
                    onAddDomain = onFormAddDomain,
                    onAddExistingDomain = onFormAddExistingDomain,
                    onRemoveDomain = onFormRemoveDomain,
                    onSave = onSaveForm,
                    onCancel = onCancelEdit,
                    onOpenCapture = { onOpenCaptureForProfile(form.editingId) },
                )
            }

            Text(
                text = "Ваши профили",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )

            if (state.smartDnsProfiles.isEmpty() && !form.isOpen) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = border,
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Профилей пока нет",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Для обхода геоблока (например, Brawl Stars) добавьте свой DoT или DoH-сервер и нужные домены вручную или выберите профиль из каталога ниже.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            } else {
                for (profile in state.smartDnsProfiles) {
                    SmartDnsProfileCard(
                        profile = profile,
                        checkState = state.smartDnsCheckStates[profile.id] ?: SmartDnsCheckUiState.Idle,
                        border = border,
                        onToggleEnabled = { onToggleProfileEnabled(profile.id) },
                        onCheck = { onCheckProfile(profile) },
                        onEdit = { onEditProfile(profile) },
                        onDelete = { onDeleteProfile(profile.id) },
                        onCapture = { onOpenCaptureForProfile(profile.id) },
                    )
                }
            }

            HorizontalDivider(color = colors.outlineVariant)

            SmartDnsCatalogSection(
                state = state,
                border = border,
                onCatalogUrlChange = onCatalogUrlChange,
                onResetCatalogUrl = onResetCatalogUrl,
                onRefreshCatalog = onRefreshCatalog,
                onCheckCatalogEntry = onCheckCatalogEntry,
                onAddCatalogEntry = onAddCatalogEntry,
                onUpdateProfileFromCatalog = onUpdateProfileFromCatalog,
            )
        }
    }
}

@Composable
private fun SmartDnsProfileCard(
    profile: SmartDnsProfile,
    checkState: SmartDnsCheckUiState,
    border: BorderStroke,
    onToggleEnabled: () -> Unit,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCapture: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val protocolLabel = when (profile.protocol) {
        SmartDnsProtocol.DOT -> "DoT"
        SmartDnsProtocol.DOH -> "DoH"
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$protocolLabel · ${profile.server}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (profile.domains.isEmpty()) {
                            "Домены не заданы (неактивен в конфиге)"
                        } else {
                            "Доменов: ${profile.domains.size}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (profile.domains.isEmpty()) colors.error else colors.onSurfaceVariant,
                    )
                    if (profile.note.isNotBlank()) {
                        Text(
                            text = profile.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = profile.enabled,
                    onCheckedChange = { onToggleEnabled() },
                )
            }

            when (checkState) {
                SmartDnsCheckUiState.Idle -> Unit
                SmartDnsCheckUiState.Checking -> {
                    Text(
                        text = "Проверка DNS…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                is SmartDnsCheckUiState.Done -> {
                    when (val result = checkState.result) {
                        is SmartDnsCheckResult.Alive -> {
                            Text(
                                text = "жив · ${result.latencyMs} мс (${result.rcodeName})",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.primary,
                            )
                        }

                        SmartDnsCheckResult.Timeout -> {
                            Text(
                                text = "таймаут",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }

                        is SmartDnsCheckResult.TlsError -> {
                            Text(
                                text = "ошибка TLS: ${result.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }

                        is SmartDnsCheckResult.Error -> {
                            Text(
                                text = "ошибка: ${result.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onCheck,
                    enabled = checkState != SmartDnsCheckUiState.Checking,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("Проверить", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("Изм.", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onCapture,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("Захват", maxLines = 1, softWrap = false)
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_close),
                        contentDescription = "Удалить ${profile.name}",
                        modifier = Modifier.size(20.dp),
                        tint = colors.error,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartDnsFormCard(
    form: SmartDnsFormState,
    availableDomains: List<String>,
    onNameChange: (String) -> Unit,
    onProtocolChange: (SmartDnsProtocol) -> Unit,
    onServerChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onDomainInputChange: (String) -> Unit,
    onAddDomain: () -> Unit,
    onAddExistingDomain: (String) -> Unit,
    onRemoveDomain: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onOpenCapture: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val sortedDomains = form.domains.sorted()

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, colors.primary),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (form.editingId == null) "Новый профиль Smart DNS" else "Редактирование профиля",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )

            OutlinedTextField(
                value = form.name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Название") },
                placeholder = { Text("Мой Smart DNS") },
                singleLine = true,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = form.protocol == SmartDnsProtocol.DOT,
                    onClick = { onProtocolChange(SmartDnsProtocol.DOT) },
                    label = { Text("DoT (853)") },
                )
                FilterChip(
                    selected = form.protocol == SmartDnsProtocol.DOH,
                    onClick = { onProtocolChange(SmartDnsProtocol.DOH) },
                    label = { Text("DoH (HTTPS)") },
                )
            }

            OutlinedTextField(
                value = form.server,
                onValueChange = onServerChange,
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(if (form.protocol == SmartDnsProtocol.DOT) "Хост DoT" else "URL DoH (https://...)")
                },
                placeholder = {
                    Text(
                        if (form.protocol == SmartDnsProtocol.DOT) {
                            "dot.example.com"
                        } else {
                            "https://dns.example.com/dns-query"
                        },
                    )
                },
                singleLine = true,
                isError = form.serverError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            if (form.serverError != null) {
                Text(
                    text = form.serverError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            OutlinedTextField(
                value = form.note,
                onValueChange = onNoteChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Заметка (необязательно)") },
                singleLine = true,
            )

            HorizontalDivider(color = colors.outlineVariant)

            Text(
                text = "Домены для этого Smart DNS",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = form.domainInput,
                    onValueChange = onDomainInputChange,
                    modifier = Modifier.weight(1f),
                    label = { Text("Домен") },
                    placeholder = { Text("example.com") },
                    singleLine = true,
                    isError = form.domainError != null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onAddDomain() }),
                )
                OutlinedButton(onClick = onAddDomain) {
                    Text("Добавить", maxLines = 1, softWrap = false)
                }
            }
            if (form.domainError != null) {
                Text(
                    text = form.domainError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            if (availableDomains.isNotEmpty()) {
                var showDomainPicker by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { showDomainPicker = true },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "Выбрать из списка (${availableDomains.size})",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                if (showDomainPicker) {
                    ExistingDomainsPickerDialog(
                        availableDomains = availableDomains,
                        onDismiss = { showDomainPicker = false },
                        onConfirm = { picked ->
                            picked.forEach(onAddExistingDomain)
                            showDomainPicker = false
                        },
                    )
                }
            }

            if (sortedDomains.isNotEmpty()) {
                var showAllDomains by remember(form.editingId) { mutableStateOf(false) }
                val shouldCollapse = sortedDomains.size > FORM_COLLAPSED_DOMAINS_LIMIT && !showAllDomains
                val visibleDomains = if (shouldCollapse) {
                    sortedDomains.take(FORM_COLLAPSED_DOMAINS_PREVIEW)
                } else {
                    sortedDomains
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (domain in visibleDomains) {
                        Row(
                            modifier = Modifier
                                .background(colors.surfaceVariant)
                                .clickable { copyTextToClipboard(context, domain) }
                                .padding(start = 10.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                            IconButton(
                                onClick = { onRemoveDomain(domain) },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_close),
                                    contentDescription = "Удалить $domain",
                                    modifier = Modifier.size(14.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (sortedDomains.size > FORM_COLLAPSED_DOMAINS_LIMIT) {
                    TextButton(
                        onClick = { showAllDomains = !showAllDomains },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = if (showAllDomains) {
                                "Свернуть домены"
                            } else {
                                "Показать все домены (${sortedDomains.size})"
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (form.editingId != null) {
                OutlinedButton(
                    onClick = onOpenCapture,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Поймать домены для этого профиля")
                }
            }

            if (form.formError != null) {
                Text(
                    text = form.formError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSave,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Сохранить")
                }
                OutlinedButton(onClick = onCancel) {
                    Text("Отмена", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun SmartDnsCatalogSection(
    state: SnapperUiState,
    border: BorderStroke,
    onCatalogUrlChange: (String) -> Unit,
    onResetCatalogUrl: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onCheckCatalogEntry: (SmartDnsCatalogEntry) -> Unit,
    onAddCatalogEntry: (SmartDnsCatalogEntry) -> Unit,
    onUpdateProfileFromCatalog: (SmartDnsCatalogEntry) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cache = state.smartDnsCatalogCache
    val catalog = cache.catalog
    val existingIds = state.smartDnsProfiles.map { it.id }.toSet()
    var isExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val filteredEntries = remember(catalog.entries, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            catalog.entries
        } else {
            catalog.entries.filter { entry ->
                entry.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.server.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    entry.domains.any { it.contains(normalizedQuery) } ||
                    entry.apps.any { it.lowercase(Locale.ROOT).contains(normalizedQuery) }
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (catalog.entries.isEmpty()) {
                            "Каталог Smart DNS"
                        } else {
                            "Каталог Smart DNS (${catalog.entries.size})"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    val summaryParts = buildList {
                        if (catalog.updatedAt.isNotBlank()) add(catalog.updatedAt)
                        if (cache.lastFetchedAtEpochMs > 0L) {
                            add("кэш: ${formatCatalogDate(cache.lastFetchedAtEpochMs)}")
                        }
                    }
                    if (summaryParts.isNotEmpty()) {
                        Text(
                            text = summaryParts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { isExpanded = !isExpanded },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (isExpanded) "Скрыть" else "Показать",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onRefreshCatalog,
                    enabled = !state.isRefreshingCatalog,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = if (state.isRefreshingCatalog) "Загрузка…" else "Обновить каталог",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (state.catalogUrlInput.trim() != SmartDnsCatalogValidator.DEFAULT_CATALOG_URL) {
                    OutlinedButton(
                        onClick = onResetCatalogUrl,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text("Сбросить", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (state.catalogStatusMessage != null) {
                Text(
                    text = state.catalogStatusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                )
            }
            if (state.catalogError != null) {
                Text(
                    text = state.catalogError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }

            if (isExpanded) {
                Text(
                    text = "Записи каталога — сторонние серверы, не принадлежат Snapper и видят домены запросов. Добавляются всегда выключенными.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = state.catalogUrlInput,
                    onValueChange = onCatalogUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("HTTPS URL каталога") },
                    singleLine = true,
                    isError = state.catalogUrlError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (state.catalogUrlError != null) {
                    Text(
                        text = state.catalogUrlError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }

                if (catalog.entries.isEmpty()) {
                    Text(
                        text = "Каталог пока пуст — нажмите «Обновить каталог» или добавьте профиль вручную.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    if (catalog.entries.size > 4) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Поиск по названию или домену") },
                            singleLine = true,
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_close),
                                            contentDescription = "Очистить поиск",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                        )
                    }

                    if (filteredEntries.isEmpty()) {
                        Text(
                            text = "Ничего не найдено по запросу «${searchQuery.trim()}»",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        for (entry in filteredEntries) {
                            HorizontalDivider(color = colors.outlineVariant)
                            SmartDnsCatalogEntryItem(
                                entry = entry,
                                alreadyAdded = entry.id in existingIds,
                                checkState = state.catalogCheckStates[entry.id] ?: SmartDnsCheckUiState.Idle,
                                onCheck = { onCheckCatalogEntry(entry) },
                                onAdd = { onAddCatalogEntry(entry) },
                                onUpdateExisting = { onUpdateProfileFromCatalog(entry) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartDnsCatalogEntryItem(
    entry: SmartDnsCatalogEntry,
    alreadyAdded: Boolean,
    checkState: SmartDnsCheckUiState,
    onCheck: () -> Unit,
    onAdd: () -> Unit,
    onUpdateExisting: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val protocolLabel = when (entry.protocol) {
        SmartDnsProtocol.DOT -> "DoT"
        SmartDnsProtocol.DOH -> "DoH"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "$protocolLabel · ${entry.server}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val details = buildList {
            add("Доменов: ${entry.domains.size}")
            if (entry.apps.isNotEmpty()) add("Приложений: ${entry.apps.size}")
            if (entry.verifiedAt.isNotBlank()) add("проверено: ${entry.verifiedAt}")
        }
        Text(
            text = details.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (entry.note.isNotBlank()) {
            Text(
                text = entry.note,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }

        when (checkState) {
            SmartDnsCheckUiState.Idle -> Unit
            SmartDnsCheckUiState.Checking -> Text(
                text = "Проверка DNS…",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )

            is SmartDnsCheckUiState.Done -> when (val result = checkState.result) {
                is SmartDnsCheckResult.Alive -> Text(
                    text = "жив · ${result.latencyMs} мс (${result.rcodeName})",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.primary,
                )

                SmartDnsCheckResult.Timeout -> Text(
                    text = "таймаут",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )

                is SmartDnsCheckResult.TlsError -> Text(
                    text = "ошибка TLS: ${result.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )

                is SmartDnsCheckResult.Error -> Text(
                    text = "ошибка: ${result.message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onCheck,
                enabled = checkState != SmartDnsCheckUiState.Checking,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text("Проверить", maxLines = 1, softWrap = false)
            }
            if (alreadyAdded) {
                OutlinedButton(
                    onClick = onUpdateExisting,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("Обновить", maxLines = 1, softWrap = false)
                }
            } else {
                Button(
                    onClick = onAdd,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("Добавить", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

private fun formatCatalogDate(epochMs: Long): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return formatter.format(Date(epochMs))
}

@Composable
private fun ExistingDomainsPickerDialog(
    availableDomains: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val filtered = remember(availableDomains, search) {
        val q = search.trim()
        if (q.isEmpty()) availableDomains else availableDomains.filter { it.contains(q, ignoreCase = true) }
    }
    val allFilteredSelected = filtered.isNotEmpty() && filtered.all { it in selected }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.onSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Домены из общего списка",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Выбрано: ${selected.size} из ${availableDomains.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected.isNotEmpty()) colors.primary else colors.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Поиск домена") },
                    singleLine = true,
                    trailingIcon = {
                        if (search.isNotEmpty()) {
                            IconButton(onClick = { search = "" }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_close),
                                    contentDescription = "Очистить поиск",
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )

                if (filtered.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (search.isBlank()) {
                                "Показано: ${filtered.size}"
                            } else {
                                "Найдено: ${filtered.size}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                selected = if (allFilteredSelected) {
                                    selected - filtered.toSet()
                                } else {
                                    selected + filtered
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (allFilteredSelected) "Сбросить" else "Выбрать все",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    colors = CardDefaults.outlinedCardColors(containerColor = colors.background),
                ) {
                    if (filtered.isEmpty()) {
                        Text(
                            text = "Ничего не найдено",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp),
                        ) {
                            items(items = filtered, key = { it }) { domain ->
                                val isChecked = domain in selected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isChecked) {
                                                colors.primary.copy(alpha = 0.12f)
                                            } else {
                                                colors.surface
                                            },
                                        )
                                        .clickable {
                                            selected = if (isChecked) selected - domain else selected + domain
                                        }
                                        .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selected = if (checked) selected + domain else selected - domain
                                        },
                                    )
                                    Text(
                                        text = domain,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (isChecked) FontWeight.Medium else FontWeight.Normal,
                                        color = if (isChecked) colors.primary else colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                HorizontalDivider(color = colors.outlineVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selected) },
                enabled = selected.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (selected.isEmpty()) "Добавить" else "Добавить (${selected.size})",
                    maxLines = 1,
                    softWrap = false,
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Отмена", maxLines = 1, softWrap = false)
            }
        },
    )
}

private const val FORM_COLLAPSED_DOMAINS_LIMIT = 10
private const val FORM_COLLAPSED_DOMAINS_PREVIEW = 8
