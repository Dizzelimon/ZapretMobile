package com.zapretmobile.app.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zapretmobile.app.data.LogEntry
import com.zapretmobile.app.data.LogLevel
import com.zapretmobile.app.ui.theme.ZapretColors

@Composable
fun LogsScreen(
    logs: List<LogEntry>,
    onCopyLogs: () -> Unit,
    onCopyVideo: () -> Unit,
    onClearLogs: () -> Unit
) {
    var selectedTag by remember { mutableStateOf("ALL") }
    val listState = rememberLazyListState()

    val filteredLogs = remember(logs, selectedTag) {
        if (selectedTag == "ALL") logs else logs.filter { it.tag == selectedTag }
    }

    LaunchedEffect(filteredLogs.size) {
        if (filteredLogs.isNotEmpty()) {
            listState.scrollToItem(filteredLogs.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Логи работы",
                style = MaterialTheme.typography.headlineSmall,
                color = ZapretColors.TextPrimary
            )
            Text(
                text = "${filteredLogs.size} записей",
                style = MaterialTheme.typography.bodySmall,
                color = ZapretColors.TextSecondary
            )
        }

        Button(
            onClick = onCopyVideo,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Скопировать отчёт по видео")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCopyLogs,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Скопировать лог")
            }
            OutlinedButton(
                onClick = onClearLogs,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ZapretColors.Border)
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Очистить")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("ALL" to "Все", "PROXY" to "Прокси", "VPN" to "VPN", "CIADPI" to "ciadpi", "TUNNEL" to "Туннель", "SYNC" to "Flowseal").forEach { (tag, label) ->
                FilterChip(
                    selected = selectedTag == tag,
                    onClick = { selectedTag = tag },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(14.dp),
            color = ZapretColors.Surface,
            border = BorderStroke(1.dp, ZapretColors.Border)
        ) {
            if (filteredLogs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Логи пока пусты.\nЗапустите службу, VPN или проверку стратегии.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ZapretColors.TextMuted
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(filteredLogs, key = { it.id }) { entry ->
                        val color = when (entry.level) {
                            LogLevel.ERROR -> ZapretColors.Error
                            LogLevel.WARN -> ZapretColors.Warning
                            LogLevel.DEBUG -> ZapretColors.TextMuted
                            LogLevel.INFO -> when (entry.tag) {
                                "CIADPI" -> ZapretColors.Primary
                                "SYNC" -> ZapretColors.Connected
                                else -> ZapretColors.TextPrimary
                            }
                        }
                        Text(
                            text = entry.formatLine(),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = color
                        )
                    }
                }
            }
        }
    }
}
