package com.zapretmobile.app.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zapretmobile.app.ZapretApp
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.FilterMode
import com.zapretmobile.app.data.LogEntry
import com.zapretmobile.app.data.SplitTunnelMode
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.data.VideoProfiles
import com.zapretmobile.app.sync.FlowsealListInfo
import com.zapretmobile.app.sync.FlowsealSyncWorker
import com.zapretmobile.app.sync.SyncResult
import com.zapretmobile.app.tester.StrategyTestResult
import com.zapretmobile.app.tester.StrategyTestState
import com.zapretmobile.app.tester.StrategyTester
import com.zapretmobile.app.vpn.ServiceMode
import com.zapretmobile.app.vpn.ZapretTileService
import com.zapretmobile.app.vpn.VpnRuntimeState
import com.zapretmobile.app.vpn.VpnStateHolder
import com.zapretmobile.app.vpn.VpnStatus
import com.zapretmobile.app.vpn.ZapretVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isSystem: Boolean
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ZapretApp
    private val settingsRepo = app.settingsRepo
    private val syncManager = app.syncManager
    private val networks = app.getSystemService(ConnectivityManager::class.java)
    private val strategyTester = StrategyTester(syncManager) { networks?.activeNetwork?.networkHandle }

    val settings: StateFlow<UserSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val vpnState: StateFlow<VpnRuntimeState> = VpnStateHolder.state
    val testerState: StateFlow<StrategyTestState> = strategyTester.state
    val logs: StateFlow<List<LogEntry>> = AppLogger.logs

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _listSummaries = MutableStateFlow<List<FlowsealListInfo>>(emptyList())
    val listSummaries: StateFlow<List<FlowsealListInfo>> = _listSummaries.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppItem>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            syncManager.ensureBundledListsExtracted()
            refreshListSummaries()
        }
    }

    fun refreshListSummaries() {
        viewModelScope.launch {
            _listSummaries.value = syncManager.getListSummaries()
        }
    }

    suspend fun loadListPreview(fileName: String): List<String> {
        return syncManager.readListPreview(fileName, maxLines = 300)
    }

    private val _proxy: MutableStateFlow<Boolean> = MutableStateFlow(ServiceMode.proxy(app))
    val proxy: StateFlow<Boolean> = _proxy.asStateFlow()
    private val _boot = MutableStateFlow(ServiceMode.atBoot(app))
    val boot: StateFlow<Boolean> = _boot.asStateFlow()

    fun selectMode(proxy: Boolean) {
        if (ServiceMode.select(app, proxy)) {
            _proxy.value = proxy
            _boot.value = ServiceMode.atBoot(app)
            ZapretTileService.requestSync(app)
        } else {
            _snackbarEvents.tryEmit("Дождитесь остановки службы")
        }
    }

    fun setBoot(enabled: Boolean) {
        ServiceMode.setBoot(app, enabled)
        _boot.value = ServiceMode.atBoot(app)
    }

    fun startVpnService() {
        try {
            ContextCompat.startForegroundService(app, ServiceMode.command(app, ZapretVpnService.ACTION_START))
        } catch (e: RuntimeException) {
            VpnStateHolder.setError("Android не разрешил запуск службы")
            AppLogger.e("APP", "Ошибка запуска", e)
        }
    }

    fun stopVpnService() {
        app.startService(ServiceMode.command(app, ZapretVpnService.ACTION_STOP))
    }

    fun restartVpnIfActive() {
        if (vpnState.value.status == VpnStatus.RUNNING || vpnState.value.status == VpnStatus.STARTING) {
            ContextCompat.startForegroundService(app, ServiceMode.command(app, ZapretVpnService.ACTION_RESTART))
        }
    }

    fun selectStrategy(presetId: String) {
        viewModelScope.launch {
            settingsRepo.setSelectedStrategy(presetId)
            restartVpnIfActive()
            _snackbarEvents.tryEmit("Стратегия применена")
        }
    }

    fun applyCustomArgs(enabled: Boolean, args: String) {
        viewModelScope.launch {
            settingsRepo.setCustomArgs(enabled, args.trim())
            restartVpnIfActive()
            if (enabled) _snackbarEvents.tryEmit("Ручные флаги ciadpi сохранены")
        }
    }

    fun applyTestedStrategy(result: StrategyTestResult) {
        viewModelScope.launch {
            if (result.successCount == 0) return@launch
            if (result.videoOnly) {
                settingsRepo.setVideoProfile(VideoProfiles.prefer(result.presetId).id)
            } else if (result.isCustom && proxy.value) {
                _snackbarEvents.tryEmit("Ручные флаги доступны только в режиме VPN")
                return@launch
            } else if (result.isCustom) {
                settingsRepo.setCustomArgs(true, result.args)
            } else {
                settingsRepo.setSelectedStrategy(result.presetId)
            }
            restartVpnIfActive()
            _snackbarEvents.tryEmit(
                if (result.videoOnly) "Сначала «${result.name}», затем запасные способы"
                else "Применена стратегия: ${result.name}"
            )
        }
    }

    fun setBlockQuic(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setBlockQuic(enabled)
            if (!proxy.value) restartVpnIfActive()
        }
    }

    fun setFilterMode(mode: FilterMode) {
        viewModelScope.launch {
            settingsRepo.setFilterMode(mode)
            restartVpnIfActive()
        }
    }

    fun setUseFlowsealIpset(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setUseFlowsealIpset(enabled)
            restartVpnIfActive()
        }
    }

    fun saveCustomDomains(include: String, exclude: String) {
        viewModelScope.launch {
            settingsRepo.setCustomDomains(include, exclude)
            syncManager.rebuildCompiledLists(include, exclude)
            refreshListSummaries()
            restartVpnIfActive()
            _snackbarEvents.tryEmit("Пользовательские домены обновлены")
        }
    }

    fun setDnsServer(dns: String) {
        viewModelScope.launch {
            val value = dns.trim()
            if (value.isNotEmpty() && !value.equals("auto", ignoreCase = true)) {
                if (!android.net.InetAddresses.isNumericAddress(value)) {
                    _snackbarEvents.tryEmit("Укажите IP-адрес DNS или выберите DNS сети")
                    return@launch
                }
                if (!settings.value.enableIpv6 && value.contains(':')) {
                    _snackbarEvents.tryEmit("Сначала включите IPv6 или выберите DNS сети")
                    return@launch
                }
            }
            settingsRepo.setDnsServer(value)
            if (!proxy.value) restartVpnIfActive()
            _snackbarEvents.tryEmit("DNS обновлён: ${dns.trim().ifEmpty { "1.1.1.1" }}")
        }
    }

    fun setEnableIpv6(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled && settings.value.dnsServer.contains(':')) {
                _snackbarEvents.tryEmit("Сначала выберите DNS сети или DNS с адресом IPv4")
                return@launch
            }
            settingsRepo.setEnableIpv6(enabled)
            restartVpnIfActive()
        }
    }

    fun setSplitTunnelMode(mode: SplitTunnelMode) {
        viewModelScope.launch {
            settingsRepo.setSplitTunnelMode(mode)
            if (!proxy.value) restartVpnIfActive()
        }
    }

    fun setSelectedAppPackages(packages: Set<String>) {
        viewModelScope.launch {
            settingsRepo.setSelectedAppPackages(packages)
            if (!proxy.value) restartVpnIfActive()
            _snackbarEvents.tryEmit("Список приложений обновлён (${packages.size})")
        }
    }

    fun setAutoSync(enabled: Boolean, wifiOnly: Boolean) {
        viewModelScope.launch {
            settingsRepo.setAutoSync(enabled, wifiOnly)
            FlowsealSyncWorker.schedule(app, enabled, wifiOnly)
        }
    }

    fun syncFlowsealNow(force: Boolean = true) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                when (val res = syncManager.syncFromGitHub(force = force)) {
                    is SyncResult.Updated -> {
                        refreshListSummaries()
                        restartVpnIfActive()
                        _snackbarEvents.tryEmit("Обновлено ${res.filesUpdated} списков Flowseal (${res.commitSha.take(7)})")
                    }
                    is SyncResult.UpToDate -> {
                        _snackbarEvents.tryEmit("Списки Flowseal уже актуальны (${res.commitSha.take(7)})")
                    }
                    is SyncResult.Error -> {
                        _snackbarEvents.tryEmit("Ошибка обновления: ${res.message}")
                    }
                }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun startStrategyAutoTest(customDomainsText: String, playbackUrl: String) {
        viewModelScope.launch {
            val domains = when {
                playbackUrl.isNotBlank() -> emptyList()
                customDomainsText.isBlank() -> {
                    settingsRepo.setCustomTestDomains("")
                    syncManager.getDefaultTestDomains()
                }
                else -> syncManager.normalizeDomainLines(customDomainsText).also {
                    settingsRepo.setCustomTestDomains(it.joinToString("\n"))
                }
            }
            syncManager.ensureBundledListsExtracted()
            strategyTester.startTest(domains, settingsRepo.getSnapshot(), playbackUrl)
        }
    }

    fun testVideoServers() {
        viewModelScope.launch {
            syncManager.ensureBundledListsExtracted()
            strategyTester.startTest(emptyList(), settingsRepo.getSnapshot(), recentServers = true)
        }
    }

    fun setVideoProfile(id: String) {
        viewModelScope.launch {
            settingsRepo.setVideoProfile(id)
            restartVpnIfActive()
        }
    }

    fun stopStrategyAutoTest() {
        strategyTester.stopTest()
    }

    fun loadInstalledAppsIfNeeded() {
        if (_installedApps.value.isNotEmpty() || _isLoadingApps.value) return
        viewModelScope.launch {
            _isLoadingApps.value = true
            try {
                val apps = withContext(Dispatchers.IO) {
                    val pm = app.packageManager
                    val selfPkg = app.packageName
                    pm.getInstalledApplications(PackageManager.GET_META_DATA)
                        .asSequence()
                        .filter { it.packageName != selfPkg }
                        .filter {
                            pm.getLaunchIntentForPackage(it.packageName) != null ||
                                (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                        }
                        .map { info ->
                            val label = runCatching { pm.getApplicationLabel(info).toString() }
                                .getOrDefault(info.packageName)
                            InstalledAppItem(
                                packageName = info.packageName,
                                label = label,
                                isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                            )
                        }
                        .sortedWith(compareBy<InstalledAppItem> { it.isSystem }.thenBy { it.label.lowercase() })
                        .toList()
                }
                _installedApps.value = apps
            } finally {
                _isLoadingApps.value = false
            }
        }
    }

    fun clearLogs() {
        AppLogger.clear()
    }

    fun exportVideoText(): String = AppLogger.exportVideoText()
    fun exportLogsText(): String = AppLogger.exportAllText()

    override fun onCleared() {
        strategyTester.stopTest()
        super.onCleared()
    }
}
