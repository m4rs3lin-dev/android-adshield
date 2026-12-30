package com.adshield.blocker.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress

data class NetworkInfo(
    val connected: Boolean = false,
    val dnsServers: List<InetAddress> = emptyList(),
    /** Имя сервера «Частного DNS» в строгом режиме, иначе null. */
    val privateDns: String? = null,
)

/**
 * Следит за сетью по умолчанию. Наше приложение само исключено из VPN,
 * поэтому пока VPN работает, это физическая сеть (Wi-Fi/мобильная).
 */
class NetworkMonitor(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _info = MutableStateFlow(NetworkInfo())
    val info = _info.asStateFlow()

    init {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                _info.value = NetworkInfo(
                    connected = true,
                    dnsServers = lp.dnsServers.filterNot { it in OWN_ADDRESSES },
                    privateDns = if (Build.VERSION.SDK_INT >= 28) lp.privateDnsServerName else null,
                )
            }

            override fun onLost(network: Network) {
                _info.value = NetworkInfo()
            }
        })
    }

    /** Есть ли уже активный VPN (вызывать, только когда наш выключен). */
    @Suppress("DEPRECATION")
    fun isOtherVpnActive(): Boolean = connectivity.allNetworks.any {
        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private companion object {
        val OWN_ADDRESSES = setOf(
            InetAddress.getByName(AdBlockVpnService.DNS4),
            InetAddress.getByName(AdBlockVpnService.DNS6),
        )
    }
}
