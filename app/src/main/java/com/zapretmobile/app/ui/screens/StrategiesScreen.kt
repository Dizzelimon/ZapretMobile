package com.zapretmobile.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zapretmobile.app.data.StrategyPreset
import com.zapretmobile.app.data.StrategyPresets
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.data.VideoProfiles
import com.zapretmobile.app.tester.StrategyTestResult
import com.zapretmobile.app.tester.StrategyTestState
import com.zapretmobile.app.ui.theme.ZapretColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StrategiesScreen(
    proxy: Boolean,
    settings: UserSettings,
    testerState: StrategyTestState,
    autoLaunchTest: Boolean,
    onAutoLaunchConsumed: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onApplyCustomArgs: (Boolean, String) -> Unit,
    onBlockQuicChanged: (Boolean) -> Unit,
    onStartAutoTest: (String, String) -> Unit,
    onTestVideoServers: () -> Unit,
    onVideoProfile: (String) -> Unit,
    onStopAutoTest: () -> Unit,
    onApplyTestResult: (StrategyTestResult) -> Unit
) {
    var customArgsInput by remember(settings.customArgs) { mutableStateOf(settings.customArgs) }
    var testDomainsInput by remember(settings.customTestDomains) { mutableStateOf(settings.customTestDomains) }
    // Signed playback links must never be restored from disk.
    var playback by remember { mutableStateOf("") }
    var showTestDomainsEditor by remember { mutableStateOf(false) }

    LaunchedEffect(autoLaunchTest) {
        if (autoLaunchTest) {
            onAutoLaunchConsumed()
            if (!testerState.isRunning) {
                if (settings.videoProfile != null) onTestVideoServers()
                else onStartAutoTest(testDomainsInput, "")
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Стратегии DPI (ciadpi)",
                style = MaterialTheme.typography.headlineSmall,
                color = ZapretColors.TextPrimary
            )
        }

        if (!proxy) item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Блокировать QUIC (UDP 443)",
                            style = MaterialTheme.typography.titleMedium,
                            color = ZapretColors.TextPrimary
                        )
                        Text(
                            text = "Заставляет YouTube/Chrome/Discord использовать TCP-десинхронизацию вместо HTTP/3 QUIC, сохраняя DNS и голос Discord",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZapretColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = settings.blockQuic,
                        onCheckedChange = onBlockQuicChanged
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(1.dp, ZapretColors.Primary.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Автоподбор стратегии",
                                style = MaterialTheme.typography.titleMedium,
                                color = ZapretColors.TextPrimary
                            )
                            Text(
                                text = "Для ленты и видео можно подобрать разные настройки.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZapretColors.TextSecondary
                            )
                        }
                    }

                    Text(
                        text = "Видео YouTube • ${settings.videoProfile?.title ?: "общая стратегия"}",
                        style = MaterialTheme.typography.titleSmall,
                        color = ZapretColors.TextPrimary
                    )
                    Text(
                        text = "Авто выбирает из шести способов для googlevideo.com. На одно подключение даётся до трёх попыток. Проверка TLS на двух последних серверах помогает выбрать первый способ. Воспроизведение проверьте в YouTube.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ZapretColors.TextSecondary
                    )
                    if (!testerState.isRunning) {
                        Button(onClick = onTestVideoServers, modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)) {
                            Text("Проверить видеосерверы")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onVideoProfile(VideoProfiles.retry.id) },
                                enabled = settings.videoProfile != VideoProfiles.retry) {
                                Text("Авто для видео")
                            }
                            OutlinedButton(onClick = { onVideoProfile("") },
                                enabled = settings.videoProfile != null) {
                                Text("Как для сайтов")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showTestDomainsEditor = !showTestDomainsEditor }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (testDomainsInput.isBlank()) "Тестовые домены: из списков Flowseal (авто)" else "Свои тестовые домены заданы",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZapretColors.Primary
                        )
                        Icon(
                            imageVector = if (showTestDomainsEditor) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = ZapretColors.Primary
                        )
                    }

                    if (showTestDomainsEditor) {
                        OutlinedTextField(
                            value = testDomainsInput,
                            onValueChange = { testDomainsInput = it },
                            label = { Text("Тестовые домены (по одному на строку)") },
                            placeholder = { Text("youtube.com\ndiscord.com\ngooglevideo.com") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }

                    if (!testerState.isRunning) {
                        OutlinedTextField(
                            value = playback,
                            onValueChange = { playback = it.trim() },
                            label = { Text("Видео • ссылка googlevideo.com (необязательно)") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (playback.isNotBlank()) {
                            Text(
                                "Свежая ссылка /videoplayback из браузера на этой сети. По 128 КиБ на стратегию, минимум 128 кбит/с. Ссылка не сохраняется.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZapretColors.TextSecondary
                            )
                        }
                    }

                    if (testerState.isRunning) {
                        val progress = if (testerState.totalCount > 0) {
                            testerState.currentIndex.toFloat() / testerState.totalCount.toFloat()
                        } else 0f
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = ZapretColors.Primary,
                            trackColor = ZapretColors.SurfaceVariant
                        )
                        Text(
                            text = testerState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = ZapretColors.TextSecondary
                        )
                        OutlinedButton(
                            onClick = onStopAutoTest,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ZapretColors.Error),
                            border = BorderStroke(1.dp, ZapretColors.Error.copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Остановить проверку")
                        }
                    } else {
                        if (testerState.statusMessage.isNotBlank()) {
                            Text(
                                text = testerState.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (testerState.results.any { it.successCount > 0 })
                                    ZapretColors.Connected else ZapretColors.Warning
                            )
                        }
                        Button(
                            onClick = {
                                onStartAutoTest(testDomainsInput, playback)
                                playback = ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (playback.isBlank()) "Проверить сайты" else "Проверить видео")
                        }
                    }

                    if (testerState.results.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Результаты (от лучших к худшим):",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZapretColors.TextSecondary
                            )
                            testerState.results.forEach { result ->
                                TestResultRow(
                                    result = result,
                                    canApply = !testerState.isRunning,
                                    onApply = { onApplyTestResult(result) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!proxy) item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
                border = BorderStroke(
                    1.dp,
                    if (settings.useCustomArgs) ZapretColors.Primary else ZapretColors.Border
                )
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ручные флаги ciadpi",
                                style = MaterialTheme.typography.titleMedium,
                                color = ZapretColors.TextPrimary
                            )
                            Text(
                                text = "Например: -r1+s -s1+s -f-1 -t6 -n google.com -Qr -Mh,d",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZapretColors.TextMuted
                            )
                        }
                        Switch(
                            checked = settings.useCustomArgs,
                            onCheckedChange = { enabled -> onApplyCustomArgs(enabled, customArgsInput) }
                        )
                    }

                    OutlinedTextField(
                        value = customArgsInput,
                        onValueChange = { customArgsInput = it },
                        label = { Text("Строка аргументов ciadpi") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(
                            onClick = { onApplyCustomArgs(true, customArgsInput) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Применить флаги")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Пресеты стратегий (адаптация Flowseal)",
                style = MaterialTheme.typography.titleMedium,
                color = ZapretColors.TextPrimary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(StrategyPresets.all, key = { it.id }) { preset ->
            val isSelected = !settings.useCustomArgs && settings.selectedStrategyId == preset.id
            StrategyPresetCard(
                preset = preset,
                isSelected = isSelected,
                onClick = { onSelectPreset(preset.id) }
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun TestResultRow(
    result: StrategyTestResult,
    canApply: Boolean,
    onApply: () -> Unit
) {
    val badgeColor = when {
        result.successPercent >= 80 -> ZapretColors.Connected
        result.successPercent >= 40 -> ZapretColors.Warning
        else -> ZapretColors.Error
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ZapretColors.SurfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = result.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = ZapretColors.TextPrimary
                )
                if (result.videoOnly || result.totalCount == 1) result.domainResults.forEach { probe ->
                    Text(
                        text = if (result.videoOnly) "${probe.domain.removeSuffix(".googlevideo.com")} • ${probe.detail}" else probe.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (probe.success) ZapretColors.TextSecondary else ZapretColors.Warning
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${result.successPercent}% (${result.successCount}/${result.totalCount})",
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                    if (result.avgLatencyMs > 0L) {
                        Text(
                            text = "• ${result.avgLatencyMs} мс",
                            style = MaterialTheme.typography.labelMedium,
                            color = ZapretColors.TextSecondary
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = onApply,
                enabled = canApply && result.successCount > 0,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
            ) {
                Text(if (result.videoOnly) "Начать с него" else "Применить", color = badgeColor, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StrategyPresetCard(
    preset: StrategyPreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) ZapretColors.PrimaryContainer.copy(alpha = 0.45f) else ZapretColors.Surface
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) ZapretColors.Primary else ZapretColors.Border
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = ZapretColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) ZapretColors.Primary else ZapretColors.TextMuted,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = preset.description,
                style = MaterialTheme.typography.bodySmall,
                color = ZapretColors.TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                preset.tags.forEach { tag ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ZapretColors.SurfaceVariant
                    ) {
                        Text(
                            text = tag,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZapretColors.Primary
                        )
                    }
                }
            }
            Text(
                text = preset.args,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = ZapretColors.TextMuted
            )
        }
    }
}
