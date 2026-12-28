package com.zapretmobile.app.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VpnStatus {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR
}

data class VpnRuntimeState(
    val status: VpnStatus = VpnStatus.STOPPED,
    val activeStrategyName: String = "",
    val activeStrategyArgs: String = "",
    val connectedSinceMillis: Long = 0L,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val txPackets: Long = 0L,
    val rxPackets: Long = 0L,
    val lastError: String? = null
)

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnRuntimeState())
    val state: StateFlow<VpnRuntimeState> = _state.asStateFlow()

    val isRunningOrStarting: Boolean
        get() = _state.value.status == VpnStatus.RUNNING || _state.value.status == VpnStatus.STARTING

    fun setStarting(strategyName: String, strategyArgs: String) {
        _state.value = VpnRuntimeState(
            status = VpnStatus.STARTING,
            activeStrategyName = strategyName,
            activeStrategyArgs = strategyArgs,
            lastError = null
        )
    }

    fun setRunning(strategyName: String, strategyArgs: String) {
        _state.value = VpnRuntimeState(
            status = VpnStatus.RUNNING,
            activeStrategyName = strategyName,
            activeStrategyArgs = strategyArgs,
            connectedSinceMillis = System.currentTimeMillis(),
            lastError = null
        )
    }

    fun updateStats(txPackets: Long, txBytes: Long, rxPackets: Long, rxBytes: Long) {
        _state.update {
            if (it.status == VpnStatus.RUNNING) {
                it.copy(
                    txPackets = txPackets,
                    txBytes = txBytes,
                    rxPackets = rxPackets,
                    rxBytes = rxBytes
                )
            } else {
                it
            }
        }
    }

    fun setStopping() {
        _state.update { it.copy(status = VpnStatus.STOPPING) }
    }

    fun setStopped() {
        _state.value = VpnRuntimeState(status = VpnStatus.STOPPED)
    }

    fun setError(message: String) {
        _state.value = VpnRuntimeState(
            status = VpnStatus.ERROR,
            lastError = message
        )
    }
}
