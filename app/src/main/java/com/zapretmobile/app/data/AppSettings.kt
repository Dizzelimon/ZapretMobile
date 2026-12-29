package com.zapretmobile.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.zapretDataStore: DataStore<Preferences> by preferencesDataStore(name = "zapret_mobile_prefs")

enum class FilterMode(val title: String, val subtitle: String) {
    ALL_EXCEPT_EXCLUDES(
        "Весь трафик (кроме исключений Flowseal)",
        "Обходит DPI для всех сайтов, пропуская банки, Госуслуги, VK, Яндекс и list-exclude.txt напрямую"
    ),
    FLOWSEAL_LISTS_ONLY(
        "Только списки Flowseal",
        "Десинхронизация применяется только к доменам из list-general, list-google и вашим доменам"
    ),
    ALL_NO_LISTS(
        "Весь трафик без списков",
        "Применять выбранную стратегию ко всему TCP-трафику без фильтрации по доменам"
    );

    companion object {
        fun fromName(raw: String?): FilterMode =
            entries.firstOrNull { it.name == raw } ?: ALL_EXCEPT_EXCLUDES
    }
}

enum class SplitTunnelMode(val title: String) {
    ALL("Для всех приложений"),
    ALLOW_SELECTED("Только выбранные"),
    DISALLOW_SELECTED("Кроме выбранных");

    companion object {
        fun fromName(raw: String?): SplitTunnelMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

data class UserSettings(
    val selectedStrategyId: String = StrategyPresets.DEFAULT_ID,
    val useCustomArgs: Boolean = false,
    val videoProfileId: String = "",
    val customArgs: String = StrategyPresets.findById(StrategyPresets.DEFAULT_ID).args,
    val blockQuic: Boolean = true,
    val filterMode: FilterMode = FilterMode.ALL_EXCEPT_EXCLUDES,
    val useFlowsealIpset: Boolean = false,
    val customIncludeDomains: String = "",
    val customExcludeDomains: String = "",
    val customTestDomains: String = "",
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.ALL,
    val selectedAppPackages: Set<String> = emptySet(),
    val dnsServer: String = "1.1.1.1",
    val enableIpv6: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val autoSyncWifiOnly: Boolean = false,
    val flowsealCommitSha: String = "",
    val flowsealCommitDate: String = "",
    val flowsealVersion: String = "",
    val flowsealLastSyncMillis: Long = 0L,
    val flowsealCommitEtag: String = "",
    val flowsealListsEtag: String = ""
) {
    val activeStrategyArgs: String
        get() = if (useCustomArgs && customArgs.isNotBlank()) {
            customArgs.trim()
        } else {
            StrategyPresets.findById(selectedStrategyId).args
        }

    val videoProfile: VideoProfile? get() = VideoProfiles.find(videoProfileId)

    val activeStrategyTitle: String
        get() = if (useCustomArgs && customArgs.isNotBlank()) {
            "Ручные флаги"
        } else {
            StrategyPresets.findById(selectedStrategyId).name
        }

    val shortCommitSha: String
        get() = if (flowsealCommitSha.length >= 7) flowsealCommitSha.take(7) else flowsealCommitSha.ifBlank { "встроенные" }
}

class AppSettingsRepository(private val context: Context) {

    private val preview = context.packageName.endsWith(".video")
    private object Keys {
        val VIDEO_PROFILE = stringPreferencesKey("video_profile")
        val SELECTED_STRATEGY_ID = stringPreferencesKey("selected_strategy_id")
        val USE_CUSTOM_ARGS = booleanPreferencesKey("use_custom_args")
        val CUSTOM_ARGS = stringPreferencesKey("custom_args")
        val BLOCK_QUIC = booleanPreferencesKey("block_quic")
        val FILTER_MODE = stringPreferencesKey("filter_mode")
        val USE_FLOWSEAL_IPSET = booleanPreferencesKey("use_flowseal_ipset")
        val CUSTOM_INCLUDE_DOMAINS = stringPreferencesKey("custom_include_domains")
        val CUSTOM_EXCLUDE_DOMAINS = stringPreferencesKey("custom_exclude_domains")
        val CUSTOM_TEST_DOMAINS = stringPreferencesKey("custom_test_domains")
        val SPLIT_TUNNEL_MODE = stringPreferencesKey("split_tunnel_mode")
        val SELECTED_APP_PACKAGES = stringSetPreferencesKey("selected_app_packages")
        val DNS_SERVER = stringPreferencesKey("dns_server")
        val ENABLE_IPV6 = booleanPreferencesKey("enable_ipv6")
        val AUTO_SYNC_ENABLED = booleanPreferencesKey("auto_sync_enabled")
        val AUTO_SYNC_WIFI_ONLY = booleanPreferencesKey("auto_sync_wifi_only")
        val FLOWSEAL_COMMIT_SHA = stringPreferencesKey("flowseal_commit_sha")
        val FLOWSEAL_COMMIT_DATE = stringPreferencesKey("flowseal_commit_date")
        val FLOWSEAL_VERSION = stringPreferencesKey("flowseal_version")
        val FLOWSEAL_LAST_SYNC_MILLIS = longPreferencesKey("flowseal_last_sync_millis")
        val FLOWSEAL_COMMIT_ETAG = stringPreferencesKey("flowseal_commit_etag")
        val FLOWSEAL_LISTS_ETAG = stringPreferencesKey("flowseal_lists_etag")
    }

    val settingsFlow: Flow<UserSettings> = context.zapretDataStore.data.map { p ->
        UserSettings(
            selectedStrategyId = p[Keys.SELECTED_STRATEGY_ID] ?: if (preview) "multi_split_sni" else StrategyPresets.DEFAULT_ID,
            videoProfileId = p[Keys.VIDEO_PROFILE] ?: if (preview) VideoProfiles.retry.id else "",
            useCustomArgs = p[Keys.USE_CUSTOM_ARGS] ?: false,
            customArgs = p[Keys.CUSTOM_ARGS] ?: StrategyPresets.findById(StrategyPresets.DEFAULT_ID).args,
            blockQuic = p[Keys.BLOCK_QUIC] ?: true,
            filterMode = FilterMode.fromName(p[Keys.FILTER_MODE]),
            useFlowsealIpset = p[Keys.USE_FLOWSEAL_IPSET] ?: false,
            customIncludeDomains = p[Keys.CUSTOM_INCLUDE_DOMAINS] ?: "",
            customExcludeDomains = p[Keys.CUSTOM_EXCLUDE_DOMAINS] ?: "",
            customTestDomains = p[Keys.CUSTOM_TEST_DOMAINS] ?: "",
            splitTunnelMode = if (preview && p[Keys.SPLIT_TUNNEL_MODE] == null) SplitTunnelMode.ALLOW_SELECTED
                else SplitTunnelMode.fromName(p[Keys.SPLIT_TUNNEL_MODE]),
            selectedAppPackages = p[Keys.SELECTED_APP_PACKAGES]
                ?: if (preview) setOf("com.google.android.youtube") else emptySet(),
            dnsServer = p[Keys.DNS_SERVER] ?: "1.1.1.1",
            enableIpv6 = p[Keys.ENABLE_IPV6] ?: false,
            autoSyncEnabled = p[Keys.AUTO_SYNC_ENABLED] ?: true,
            autoSyncWifiOnly = p[Keys.AUTO_SYNC_WIFI_ONLY] ?: false,
            flowsealCommitSha = p[Keys.FLOWSEAL_COMMIT_SHA] ?: "",
            flowsealCommitDate = p[Keys.FLOWSEAL_COMMIT_DATE] ?: "",
            flowsealVersion = p[Keys.FLOWSEAL_VERSION] ?: "",
            flowsealLastSyncMillis = p[Keys.FLOWSEAL_LAST_SYNC_MILLIS] ?: 0L,
            flowsealCommitEtag = p[Keys.FLOWSEAL_COMMIT_ETAG] ?: "",
            flowsealListsEtag = p[Keys.FLOWSEAL_LISTS_ETAG] ?: ""
        )
    }

    suspend fun getSnapshot(): UserSettings = settingsFlow.first()

    suspend fun setSelectedStrategy(id: String) {
        context.zapretDataStore.edit {
            it[Keys.SELECTED_STRATEGY_ID] = id
            it[Keys.USE_CUSTOM_ARGS] = false
        }
    }

    suspend fun setCustomArgs(enabled: Boolean, args: String) {
        context.zapretDataStore.edit {
            it[Keys.USE_CUSTOM_ARGS] = enabled
            it[Keys.CUSTOM_ARGS] = args
        }
    }

    suspend fun setVideoProfile(id: String) {
        require(id.isEmpty() || VideoProfiles.find(id) != null)
        context.zapretDataStore.edit { it[Keys.VIDEO_PROFILE] = id }
    }

    suspend fun setBlockQuic(enabled: Boolean) {
        context.zapretDataStore.edit { it[Keys.BLOCK_QUIC] = enabled }
    }

    suspend fun setFilterMode(mode: FilterMode) {
        context.zapretDataStore.edit { it[Keys.FILTER_MODE] = mode.name }
    }

    suspend fun setUseFlowsealIpset(enabled: Boolean) {
        context.zapretDataStore.edit { it[Keys.USE_FLOWSEAL_IPSET] = enabled }
    }

    suspend fun setCustomDomains(include: String, exclude: String) {
        context.zapretDataStore.edit {
            it[Keys.CUSTOM_INCLUDE_DOMAINS] = include
            it[Keys.CUSTOM_EXCLUDE_DOMAINS] = exclude
        }
    }

    suspend fun setCustomTestDomains(domains: String) {
        context.zapretDataStore.edit { it[Keys.CUSTOM_TEST_DOMAINS] = domains }
    }

    suspend fun setSplitTunnelMode(mode: SplitTunnelMode) {
        context.zapretDataStore.edit { it[Keys.SPLIT_TUNNEL_MODE] = mode.name }
    }

    suspend fun setSelectedAppPackages(packages: Set<String>) {
        context.zapretDataStore.edit { it[Keys.SELECTED_APP_PACKAGES] = packages }
    }

    suspend fun setDnsServer(dns: String) {
        context.zapretDataStore.edit { it[Keys.DNS_SERVER] = dns.trim().ifEmpty { "1.1.1.1" } }
    }

    suspend fun setEnableIpv6(enabled: Boolean) {
        context.zapretDataStore.edit { it[Keys.ENABLE_IPV6] = enabled }
    }

    suspend fun setAutoSync(enabled: Boolean, wifiOnly: Boolean) {
        context.zapretDataStore.edit {
            it[Keys.AUTO_SYNC_ENABLED] = enabled
            it[Keys.AUTO_SYNC_WIFI_ONLY] = wifiOnly
        }
    }

    suspend fun updateFlowsealMetadata(
        commitSha: String,
        commitDate: String,
        version: String,
        lastSyncMillis: Long,
        commitEtag: String,
        listsEtag: String
    ) {
        context.zapretDataStore.edit {
            if (commitSha.isNotBlank()) it[Keys.FLOWSEAL_COMMIT_SHA] = commitSha
            if (commitDate.isNotBlank()) it[Keys.FLOWSEAL_COMMIT_DATE] = commitDate
            if (version.isNotBlank()) it[Keys.FLOWSEAL_VERSION] = version
            it[Keys.FLOWSEAL_LAST_SYNC_MILLIS] = lastSyncMillis
            if (commitEtag.isNotBlank()) it[Keys.FLOWSEAL_COMMIT_ETAG] = commitEtag
            if (listsEtag.isNotBlank()) it[Keys.FLOWSEAL_LISTS_ETAG] = listsEtag
        }
    }
}
