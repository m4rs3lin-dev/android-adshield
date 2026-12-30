package com.adshield.blocker.vpn

import kotlinx.coroutines.flow.MutableStateFlow

sealed interface VpnStatus {
    data object Stopped : VpnStatus
    data object Starting : VpnStatus
    data object Running : VpnStatus
    data class Error(val message: String) : VpnStatus
}

object VpnState {
    val status = MutableStateFlow<VpnStatus>(VpnStatus.Stopped)
}
