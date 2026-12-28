package com.zapretmobile.app

import android.app.Application
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.AppSettingsRepository
import com.zapretmobile.app.sync.FlowsealSyncManager
import com.zapretmobile.app.sync.FlowsealSyncWorker
import com.zapretmobile.app.vpn.ZapretVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ZapretApp : Application() {

    lateinit var settingsRepo: AppSettingsRepository
        private set

    lateinit var syncManager: FlowsealSyncManager
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        settingsRepo = AppSettingsRepository(this)
        syncManager = FlowsealSyncManager(this, settingsRepo)
        ZapretVpnService.createNotificationChannel(this)

        appScope.launch {
            AppLogger.i("APP", "ZapretMobile инициализирован (API ${android.os.Build.VERSION.SDK_INT})")
            syncManager.ensureBundledListsExtracted()
            val snap = settingsRepo.getSnapshot()
            FlowsealSyncWorker.schedule(this@ZapretApp, snap.autoSyncEnabled, snap.autoSyncWifiOnly)
        }
    }
}
