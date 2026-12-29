package com.zapretmobile.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.zapretmobile.app.ui.MainViewModel
import com.zapretmobile.app.ui.screens.HomeScreen
import com.zapretmobile.app.ui.screens.ListsScreen
import com.zapretmobile.app.ui.screens.LogsScreen
import com.zapretmobile.app.ui.screens.StrategiesScreen
import com.zapretmobile.app.ui.theme.ZapretColors
import com.zapretmobile.app.ui.theme.ZapretMobileTheme
import com.zapretmobile.app.vpn.VpnStatus
import com.zapretmobile.app.vpn.ZapretTileService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.startVpnService()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        requestVpnConsentAndStart()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.getBooleanExtra(ZapretTileService.EXTRA_AUTO_START_VPN, false) == true) {
            initiateVpnStart()
        }

        setContent {
            ZapretMobileTheme {
                ZapretMainApp(
                    viewModel = viewModel,
                    onToggleVpn = { toggleVpn() },
                    onCopyText = { text -> copyToClipboard(text) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(ZapretTileService.EXTRA_AUTO_START_VPN, false)) {
            initiateVpnStart()
        }
    }

    private fun toggleVpn() {
        val status = viewModel.vpnState.value.status
        if (status == VpnStatus.RUNNING || status == VpnStatus.STARTING) {
            viewModel.stopVpnService()
        } else {
            initiateVpnStart()
        }
    }

    private fun initiateVpnStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        requestVpnConsentAndStart()
    }

    private fun requestVpnConsentAndStart() {
        if (viewModel.proxy.value) {
            viewModel.startVpnService()
            return
        }
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.startVpnService()
        }
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("ZapretMobile Logs", text))
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    HOME("Главная", Icons.Rounded.Home),
    STRATEGIES("Стратегии", Icons.Rounded.Tune),
    LISTS("Списки", Icons.Rounded.CloudSync),
    LOGS("Логи", Icons.Rounded.Terminal)
}

@Composable
private fun ZapretMainApp(
    viewModel: MainViewModel,
    onToggleVpn: () -> Unit,
    onCopyText: (String) -> Unit
) {
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var autoLaunchTest by remember { mutableStateOf(false) }

    val proxy by viewModel.proxy.collectAsState()
    val boot by viewModel.boot.collectAsState()
    val saved by viewModel.settings.collectAsState()
    val settings = if (proxy) saved.copy(useCustomArgs = false, blockQuic = false) else saved
    val vpnState by viewModel.vpnState.collectAsState()
    val testerState by viewModel.testerState.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val listSummaries by viewModel.listSummaries.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val installedApps by viewModel.installedApps.collectAsState()
    val isLoadingApps by viewModel.isLoadingApps.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        containerColor = ZapretColors.Background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(containerColor = ZapretColors.Surface) {
                NavTab.entries.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTabIndex == idx,
                        onClick = { selectedTabIndex = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = ZapretColors.Primary,
                            selectedTextColor = ZapretColors.Primary,
                            indicatorColor = ZapretColors.PrimaryContainer,
                            unselectedIconColor = ZapretColors.TextSecondary,
                            unselectedTextColor = ZapretColors.TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (NavTab.entries[selectedTabIndex]) {
                NavTab.HOME -> HomeScreen(
                    proxy = proxy,
                    boot = boot,
                    onSelectMode = viewModel::selectMode,
                    onBoot = viewModel::setBoot,
                    vpnState = vpnState,
                    settings = settings,
                    listSummaries = listSummaries,
                    isSyncing = isSyncing,
                    onToggleVpn = onToggleVpn,
                    onOpenAutoTest = {
                        autoLaunchTest = true
                        selectedTabIndex = NavTab.STRATEGIES.ordinal
                    },
                    onSyncNow = { viewModel.syncFlowsealNow(force = true) },
                    onOpenStrategies = { selectedTabIndex = NavTab.STRATEGIES.ordinal },
                    onOpenLists = { selectedTabIndex = NavTab.LISTS.ordinal }
                )

                NavTab.STRATEGIES -> StrategiesScreen(
                    proxy = proxy,
                    settings = settings,
                    testerState = testerState,
                    autoLaunchTest = autoLaunchTest,
                    onAutoLaunchConsumed = { autoLaunchTest = false },
                    onSelectPreset = { viewModel.selectStrategy(it) },
                    onApplyCustomArgs = { enabled, args -> viewModel.applyCustomArgs(enabled, args) },
                    onBlockQuicChanged = { viewModel.setBlockQuic(it) },
                    onStartAutoTest = viewModel::startStrategyAutoTest,
                    onTestVideoServers = viewModel::testVideoServers,
                    onVideoProfile = viewModel::setVideoProfile,
                    onStopAutoTest = { viewModel.stopStrategyAutoTest() },
                    onApplyTestResult = { viewModel.applyTestedStrategy(it) }
                )

                NavTab.LISTS -> ListsScreen(
                    proxy = proxy,
                    settings = settings,
                    listSummaries = listSummaries,
                    isSyncing = isSyncing,
                    installedApps = installedApps,
                    isLoadingApps = isLoadingApps,
                    onSyncNow = { viewModel.syncFlowsealNow(force = true) },
                    onAutoSyncChanged = { enabled, wifiOnly -> viewModel.setAutoSync(enabled, wifiOnly) },
                    onFilterModeChanged = { viewModel.setFilterMode(it) },
                    onUseIpsetChanged = { viewModel.setUseFlowsealIpset(it) },
                    onSaveCustomDomains = { inc, exc -> viewModel.saveCustomDomains(inc, exc) },
                    onDnsChanged = { viewModel.setDnsServer(it) },
                    onIpv6Changed = { viewModel.setEnableIpv6(it) },
                    onSplitTunnelModeChanged = { viewModel.setSplitTunnelMode(it) },
                    onSelectedAppsSaved = { viewModel.setSelectedAppPackages(it) },
                    onLoadInstalledApps = { viewModel.loadInstalledAppsIfNeeded() },
                    onLoadListPreview = { file -> viewModel.loadListPreview(file) }
                )

                NavTab.LOGS -> LogsScreen(
                    logs = logs,
                    onCopyVideo = {
                        val txt = viewModel.exportVideoText()
                        if (txt.isBlank()) {
                            scope.launch { snackbarHostState.showSnackbar("Пока нет подключений к видеосерверам") }
                        } else {
                            onCopyText(txt)
                            scope.launch { snackbarHostState.showSnackbar("Отчёт по видео скопирован без адресов и имён сайтов") }
                        }
                    },
                    onCopyLogs = {
                        val txt = viewModel.exportLogsText()
                        if (txt.isBlank()) {
                            scope.launch { snackbarHostState.showSnackbar("Лог пуст") }
                        } else {
                            onCopyText(txt)
                            scope.launch { snackbarHostState.showSnackbar("Лог скопирован в буфер обмена") }
                        }
                    },
                    onClearLogs = { viewModel.clearLogs() }
                )
            }
        }
    }
}
