package com.zapretmobile.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zapretmobile.app.data.FilterMode
import com.zapretmobile.app.data.SplitTunnelMode
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.sync.FlowsealListInfo
import com.zapretmobile.app.ui.InstalledAppItem
import com.zapretmobile.app.ui.theme.ZapretColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListsScreen(
    proxy: Boolean,
    settings: UserSettings,
    listSummaries: List<FlowsealListInfo>,
    isSyncing: Boolean,
    installedApps: List<InstalledAppItem>,
    isLoadingApps: Boolean,
    onSyncNow: () -> Unit,
    onAutoSyncChanged: (Boolean, Boolean) -> Unit,
    onFilterModeChanged: (FilterMode) -> Unit,
    onUseIpsetChanged: (Boolean) -> Unit,
    onSaveCustomDomains: (String, String) -> Unit,
    onDnsChanged: (String) -> Unit,
    onIpv6Changed: (Boolean) -> Unit,
    onSplitTunnelModeChanged: (SplitTunnelMode) -> Unit,
    onSelectedAppsSaved: (Set<String>) -> Unit,
    onLoadInstalledApps: () -> Unit,
    onLoadListPreview: suspend (String) -> List<String>
) {
    val scope = rememberCoroutineScope()

    var includeInput by remember(settings.customIncludeDomains) { mutableStateOf(settings.customIncludeDomains) }
    var excludeInput by remember(settings.customExcludeDomains) { mutableStateOf(settings.customExcludeDomains) }
    var dnsInput by remember(settings.dnsServer) { mutableStateOf(settings.dnsServer) }

    var previewFile by remember { mutableStateOf<String?>(null) }
    var previewLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var previewLoading by remember { mutableStateOf(false) }

    var showAppPicker by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Списки Flowseal и сеть",
                style = MaterialTheme.typography.headlineSmall,
                color = ZapretColors.TextPrimary
            )
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Репозиторий Flowseal/zapret-discord-youtube",
                        style = MaterialTheme.typography.titleMedium,
                        color = ZapretColors.TextPrimary
                    )
                    val commitLine = buildString {
                        append("Коммит: ${settings.shortCommitSha}")
                        if (settings.flowsealVersion.isNotBlank()) append(" (v${settings.flowsealVersion})")
                        if (settings.flowsealCommitDate.length >= 10) {
                            append(" • дата: ${settings.flowsealCommitDate.take(10)}")
                        }
                    }
                    Text(commitLine, style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)

                    if (settings.flowsealLastSyncMillis > 0L) {
                        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                        Text(
                            text = "Последняя проверка: ${fmt.format(Date(settings.flowsealLastSyncMillis))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZapretColors.TextMuted
                        )
                    }

                    Button(
                        onClick = onSyncNow,
                        enabled = !isSyncing,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Обновление списков...")
                        } else {
                            Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Обновить списки Flowseal")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Автообновление раз в 24 ч", style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                            Text("Через Android WorkManager с кэшированием ETag", style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.autoSyncEnabled,
                            onCheckedChange = { onAutoSyncChanged(it, settings.autoSyncWifiOnly) }
                        )
                    }

                    if (settings.autoSyncEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Обновлять только по Wi-Fi", style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextSecondary)
                            Switch(
                                checked = settings.autoSyncWifiOnly,
                                onCheckedChange = { onAutoSyncChanged(true, it) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Режим фильтрации доменов", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    FilterMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFilterModeChanged(mode) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.filterMode == mode,
                                onClick = { onFilterModeChanged(mode) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(mode.title, style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                                Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
                            }
                        }
                    }

                    if (settings.filterMode == FilterMode.FLOWSEAL_LISTS_ONLY) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Подключить Flowseal ipset-all", style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                                Text("Также применять десинхронизацию по списку IP-подсетей", style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
                            }
                            Switch(
                                checked = settings.useFlowsealIpset,
                                onCheckedChange = onUseIpsetChanged
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Загруженные списки Flowseal", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    listSummaries.forEach { item ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    previewFile = item.fileName
                                    previewLoading = true
                                    scope.launch {
                                        previewLines = onLoadListPreview(item.fileName)
                                        previewLoading = false
                                    }
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = ZapretColors.SurfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Description, contentDescription = null, tint = ZapretColors.Primary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(item.fileName, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = ZapretColors.TextPrimary)
                                        Text(item.title, style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
                                    }
                                }
                                Text(
                                    text = "${item.entryCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = ZapretColors.Connected
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Пользовательские домены", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    OutlinedTextField(
                        value = includeInput,
                        onValueChange = { includeInput = it },
                        label = { Text("Свои домены для обхода (по строкам)") },
                        placeholder = { Text("example.com\ninstagram.com") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    OutlinedTextField(
                        value = excludeInput,
                        onValueChange = { excludeInput = it },
                        label = { Text("Свои исключения (напрямую без обхода)") },
                        placeholder = { Text("mybank.ru\nlocal.lan") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = { onSaveCustomDomains(includeInput, excludeInput) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Сохранить домены")
                        }
                    }
                }
            }
        }

        if (!proxy) item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Сетевые настройки (DNS и IPv6)", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto", "1.1.1.1", "8.8.8.8", "9.9.9.9", "77.88.8.8").forEach { presetDns ->
                            FilterChip(
                                selected = dnsInput.trim() == presetDns,
                                onClick = {
                                    dnsInput = presetDns
                                    onDnsChanged(presetDns)
                                },
                                label = { Text(if (presetDns == "auto") "DNS сети" else presetDns) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = dnsInput,
                            onValueChange = { dnsInput = it },
                            label = { Text("Кастомный DNS-сервер") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onDnsChanged(dnsInput) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("ОК")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Поддержка IPv6 в туннеле", style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                            Text("Включайте только если оператор поддерживает IPv6", style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.enableIpv6,
                            onCheckedChange = onIpv6Changed
                        )
                    }
                }
            }
        }

        if (!proxy) item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Раздельное туннелирование (Split-tunneling)", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    SplitTunnelMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSplitTunnelModeChanged(mode) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.splitTunnelMode == mode,
                                onClick = { onSplitTunnelModeChanged(mode) }
                            )
                            Text(mode.title, style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                        }
                    }

                    if (settings.splitTunnelMode != SplitTunnelMode.ALL) {
                        OutlinedButton(
                            onClick = {
                                onLoadInstalledApps()
                                showAppPicker = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Выбрать приложения (выбрано: ${settings.selectedAppPackages.size})")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (previewFile != null) {
        AlertDialog(
            onDismissRequest = { previewFile = null },
            containerColor = ZapretColors.Surface,
            title = { Text(previewFile.orEmpty(), fontFamily = FontFamily.Monospace) },
            text = {
                Box(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                    if (previewLoading) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            items(previewLines) { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = ZapretColors.TextPrimary
                                )
                            }
                            if (previewLines.size >= 300) {
                                item {
                                    Text(
                                        text = "... показаны первые 300 строк",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZapretColors.TextMuted,
                                        modifier = Modifier.padding(top = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { previewFile = null }) {
                    Text("Закрыть")
                }
            }
        )
    }

    if (showAppPicker) {
        AppPickerDialog(
            installedApps = installedApps,
            isLoading = isLoadingApps,
            initialSelected = settings.selectedAppPackages,
            onDismiss = { showAppPicker = false },
            onSave = { picked ->
                onSelectedAppsSaved(picked)
                showAppPicker = false
            }
        )
    }
}

@Composable
private fun AppPickerDialog(
    installedApps: List<InstalledAppItem>,
    isLoading: Boolean,
    initialSelected: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initialSelected.toMutableSet()) }

    val filtered = remember(installedApps, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZapretColors.Surface,
        title = { Text("Выбор приложений (${selected.size})") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.68f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Поиск приложения...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(filtered, key = { it.packageName }) { app ->
                            val isChecked = selected.contains(app.packageName)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val next = selected.toMutableSet()
                                        if (isChecked) next.remove(app.packageName) else next.add(app.packageName)
                                        selected = next
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        val next = selected.toMutableSet()
                                        if (checked) next.add(app.packageName) else next.remove(app.packageName)
                                        selected = next
                                    }
                                )
                                Column(modifier = Modifier.padding(start = 6.dp)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium, color = ZapretColors.TextPrimary)
                                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = ZapretColors.TextMuted)
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
        confirmButton = {
            Button(onClick = { onSave(selected.toSet()) }) { Text("Сохранить") }
        }
    )
}
