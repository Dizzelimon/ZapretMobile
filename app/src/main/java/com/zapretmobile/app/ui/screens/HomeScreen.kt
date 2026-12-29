package com.zapretmobile.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import com.zapretmobile.app.VideoActivity
import com.zapretmobile.app.vpn.LoopbackProxy
import com.zapretmobile.app.vpn.LocalProxyService
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import com.zapretmobile.app.R
import com.zapretmobile.app.data.AppLogger
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.sync.FlowsealListInfo
import com.zapretmobile.app.ui.theme.ZapretColors
import com.zapretmobile.app.vpn.VpnRuntimeState
import com.zapretmobile.app.vpn.VpnStatus

@Composable
fun HomeScreen(
    proxy: Boolean,
    boot: Boolean,
    onSelectMode: (Boolean) -> Unit,
    onBoot: (Boolean) -> Unit,
    vpnState: VpnRuntimeState,
    settings: UserSettings,
    listSummaries: List<FlowsealListInfo>,
    isSyncing: Boolean,
    onToggleVpn: () -> Unit,
    onOpenAutoTest: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenStrategies: () -> Unit,
    onOpenLists: () -> Unit
) {
    val isConnected = vpnState.status == VpnStatus.RUNNING
    val isBusy = vpnState.status == VpnStatus.STARTING || vpnState.status == VpnStatus.STOPPING

    val accentColor by animateColorAsState(
        targetValue = when (vpnState.status) {
            VpnStatus.RUNNING -> ZapretColors.Connected
            VpnStatus.STARTING, VpnStatus.STOPPING -> ZapretColors.Warning
            VpnStatus.ERROR -> ZapretColors.Error
            VpnStatus.STOPPED -> ZapretColors.Primary
        },
        animationSpec = tween(300),
        label = "vpnAccent"
    )

    val statusText = when (vpnState.status) {
        VpnStatus.RUNNING -> if (proxy) "Прокси запущен" else "VPN подключён"
        VpnStatus.STARTING -> if (proxy) "Запуск прокси…" else "Запуск VPN…"
        VpnStatus.STOPPING -> "Остановка…"
        VpnStatus.ERROR -> "Ошибка запуска"
        VpnStatus.STOPPED -> "Отключено"
    }

    val totalDomains = listSummaries.filter { !it.fileName.startsWith("ipset") }.sumOf { it.entryCount }
    val totalIps = listSummaries.filter { it.fileName.startsWith("ipset") }.sumOf { it.entryCount }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = ZapretColors.TextPrimary
                )
                Text(
                    text = if (proxy) "Локальный прокси без VPN" else "VPN на устройстве",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZapretColors.TextSecondary
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = accentColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
            ) {
                Text(
                    text = if (isConnected) "ВКЛ" else "ВЫКЛ",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = accentColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(selected = proxy, enabled = !isBusy && !isConnected,
                onClick = { onSelectMode(true) }, label = { Text("Служба без VPN") })
            FilterChip(selected = !proxy, enabled = !isBusy && !isConnected,
                onClick = { onSelectMode(false) }, label = { Text("VPN") })
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 26.dp, horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(144.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    accentColor.copy(alpha = 0.25f),
                                    accentColor.copy(alpha = 0.06f)
                                )
                            )
                        )
                        .border(2.5.dp, accentColor, CircleShape)
                        .clickable(enabled = !isBusy, onClick = onToggleVpn),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(48.dp),
                            color = accentColor,
                            strokeWidth = 3.5.dp
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.PowerSettingsNew,
                                contentDescription = if (isConnected) "Отключить" else "Подключить",
                                tint = accentColor,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (isConnected) "ОТКЛЮЧИТЬ" else "ПОДКЛЮЧИТЬ",
                                color = accentColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleMedium,
                    color = ZapretColors.TextPrimary
                )

                if (vpnState.status == VpnStatus.ERROR && !vpnState.lastError.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = ZapretColors.ErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = ZapretColors.Error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = vpnState.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFECACA)
                            )
                        }
                    }
                }

                if (proxy) {
                    val count by LocalProxyService.connections.collectAsState()
                    Spacer(Modifier.height(6.dp))
                    Text(if (isConnected) "Подключений через службу • $count" else "Сначала запустите службу",
                        color = ZapretColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                    val context = LocalContext.current
                    Button(
                        onClick = { context.startActivity(Intent(context, VideoActivity::class.java)) },
                        enabled = isConnected, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ZapretColors.PrimaryContainer, contentColor = ZapretColors.Primary)
                    ) { Text("Открыть YouTube") }
                    Text("Встроенный просмотр через Wi‑Fi или мобильную сеть. Для официального приложения выберите VPN.",
                        color = ZapretColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                if (isConnected) {
                    Spacer(Modifier.height(8.dp))
                    Text("Для смены режима сначала отключите текущий.", style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextMuted)
                }
                if (isConnected && !proxy) {
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ZapretColors.SurfaceVariant)
                            .padding(vertical = 10.dp, horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        StatMetric("Исходящий", formatTraffic(vpnState.txBytes), "${vpnState.txPackets} пак.")
                        StatMetric("Входящий", formatTraffic(vpnState.rxBytes), "${vpnState.rxPackets} пак.")
                    }
                }
            }
        }

        if (proxy) ProxySettings(boot, onBoot)

        Button(
            onClick = onOpenAutoTest,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ZapretColors.PrimaryContainer,
                contentColor = ZapretColors.Primary
            )
        ) {
            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (settings.videoProfile != null) "Проверить видеосерверы" else "Проверить сайты",
                style = MaterialTheme.typography.titleMedium,
                fontSize = 15.sp
            )
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenStrategies),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
            border = BorderStroke(1.dp, ZapretColors.Border)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = ZapretColors.Primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Активная стратегия", style = MaterialTheme.typography.labelMedium, color = ZapretColors.TextSecondary)
                    }
                    if (settings.blockQuic) {
                        Surface(
                            color = ZapretColors.ConnectedContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                "QUIC заблокирован",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                color = ZapretColors.Connected,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = (if (isConnected) vpnState.activeStrategyName else settings.activeStrategyTitle) +
                        (settings.videoProfile?.let { "\nВидео • ${it.title}" } ?: ""),
                    style = MaterialTheme.typography.titleMedium,
                    color = ZapretColors.TextPrimary
                )
                if (settings.videoProfile != null) {
                    val video by AppLogger.videoStats.collectAsState()
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Серверы видео • ≥128 КиБ — ${video.bulk}\n" +
                            "Без ответа — ${video.zero} • До 128 КиБ — ${video.partial}\n" +
                            "Повторы — ${video.retries} • Смена способа — ${video.rotations}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (video.bulk > 0) ZapretColors.Connected else ZapretColors.TextSecondary
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isConnected) vpnState.activeStrategyArgs else settings.activeStrategyArgs,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = ZapretColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLists),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
            border = BorderStroke(1.dp, ZapretColors.Border)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = ZapretColors.Connected, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Списки Flowseal", style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
                    }
                    IconButton(onClick = onSyncNow, enabled = !isSyncing, modifier = Modifier.size(34.dp)) {
                        if (isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ZapretColors.Primary)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Обновить", tint = ZapretColors.Primary)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                val verText = buildString {
                    if (settings.flowsealVersion.isNotBlank()) append("v${settings.flowsealVersion} • ")
                    append("коммит ${settings.shortCommitSha}")
                    if (settings.flowsealCommitDate.length >= 10) {
                        append(" от ${settings.flowsealCommitDate.take(10)}")
                    }
                }
                Text(
                    text = verText,
                    style = MaterialTheme.typography.bodySmall,
                    color = ZapretColors.TextSecondary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Доменов: $totalDomains • IP-подсетей: $totalIps • Режим: ${settings.filterMode.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZapretColors.TextMuted
                )
            }
        }

        if (!proxy) Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLists),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
            border = BorderStroke(1.dp, ZapretColors.Border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Dns, contentDescription = null, tint = ZapretColors.TextSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "DNS: ${settings.dnsServer} • IPv6: ${if (settings.enableIpv6) "вкл" else "выкл"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZapretColors.TextPrimary
                        )
                        Text(
                            text = "Приложения: ${settings.splitTunnelMode.title}" +
                                if (settings.selectedAppPackages.isNotEmpty()) " (${settings.selectedAppPackages.size})" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZapretColors.TextSecondary
                        )
                    }
                }
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = ZapretColors.TextMuted, modifier = Modifier.size(20.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StatMetric(label: String, value: String, sub: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
        Text(value, style = MaterialTheme.typography.titleMedium, color = ZapretColors.TextPrimary)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = ZapretColors.TextMuted)
    }
}

private fun formatTraffic(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes Б"
        bytes < 1024L * 1024L -> String.format("%.1f КБ", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format("%.2f МБ", bytes / (1024.0 * 1024.0))
        else -> String.format("%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

@Composable
private fun ProxySettings(boot: Boolean, onBoot: (Boolean) -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = ZapretColors.Surface),
        border = BorderStroke(1.dp, ZapretColors.Border)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Запускать службу после перезагрузки", modifier = Modifier.weight(1f),
                    color = ZapretColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                Switch(checked = boot, onCheckedChange = onBoot)
            }
            Text("Для других приложений", color = ZapretColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
            Text("${LoopbackProxy.HOST}   •   порт ${LoopbackProxy.PORT}", fontFamily = FontFamily.Monospace, color = ZapretColors.Primary)
            Text("При необходимости укажите HTTP-прокси в приложении или в настройках сети Wi‑Fi → Изменить → Прокси → Вручную. Некоторые приложения игнорируют прокси.",
                style = MaterialTheme.typography.bodySmall, color = ZapretColors.TextSecondary)
            Text("Если настроили прокси в Wi‑Fi, перед остановкой службы верните «Прокси → Нет», иначе сеть может перестать работать.",
                style = MaterialTheme.typography.bodySmall, color = ZapretColors.Warning)
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                    .onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }, modifier = Modifier.fillMaxWidth()) { Text("Настройки Wi‑Fi", color = ZapretColors.Primary) }
        }
    }
}
