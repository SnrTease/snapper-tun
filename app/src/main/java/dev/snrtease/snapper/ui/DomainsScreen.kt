package dev.snrtease.snapper.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.snrtease.snapper.R
import dev.snrtease.snapper.config.RulePreset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DomainsScreen(
    state: SnapperUiState,
    onBack: () -> Unit,
    onInputChange: (String) -> Unit,
    onSubmitDomain: () -> Unit,
    onRemoveDomain: (String) -> Unit,
    onApplyPreset: (RulePreset) -> Unit,
    onOpenCapture: () -> Unit,
    onOpenSmartDns: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val domains = state.sortedDomains

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Домены и пресеты",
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
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OutlinedTextField(
                        value = state.domainInput,
                        onValueChange = onInputChange,
                        modifier = Modifier.weight(1f),
                        label = { Text("Домен или URL") },
                        placeholder = { Text("example.com") },
                        singleLine = true,
                        isError = state.domainError != null,
                        supportingText = {
                            if (state.domainError != null) {
                                Text(state.domainError)
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { onSubmitDomain() },
                        ),
                    )
                    Button(
                        onClick = onSubmitDomain,
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Text("Добавить")
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Быстрые пресеты (WARP)",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.warpPresets.forEach { preset ->
                            val isApplied = preset.packages.all { it in state.rules.selectedPackages } &&
                                preset.domains.all { it in state.rules.customDomains }
                            OutlinedButton(
                                onClick = {
                                    onApplyPreset(preset)
                                    val msg = if (isApplied) {
                                        "Пресет «${preset.title}» уже добавлен"
                                    } else {
                                        buildString {
                                            append("Добавлен «${preset.title}»")
                                            if (preset.packages.isNotEmpty() || preset.domains.isNotEmpty()) {
                                                append(" (приложений: ${preset.packages.size}, доменов: ${preset.domains.size})")
                                            }
                                        }
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Text(
                                    text = if (isApplied) "✓ ${preset.title}" else "+ ${preset.title}",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        OutlinedButton(onClick = onOpenCapture) {
                            Text("Поймать домены", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = onOpenSmartDns) {
                            Text("Smart DNS", maxLines = 1, softWrap = false)
                        }
                    }
                    Text(
                        text = "WARP подходит для YouTube (приложение + 4 домена). Brawl Stars: геоблок Supercell не снимается WARP (loc=RU) — используйте Smart DNS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = colors.outlineVariant)

            if (domains.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Список доменов пуст",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(
                        items = domains,
                        key = { it },
                    ) { domain ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surface)
                                .clickable { copyTextToClipboard(context, domain) }
                                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { copyTextToClipboard(context, domain) }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_copy),
                                    contentDescription = "Скопировать $domain",
                                    modifier = Modifier.size(19.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onRemoveDomain(domain) }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_close),
                                    contentDescription = "Удалить $domain",
                                    modifier = Modifier.size(20.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
        }
    }
}
