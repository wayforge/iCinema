package com.icinema.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

@Singleton
class NetworkStatus internal constructor(val online: StateFlow<Boolean>) {
    @Inject constructor(@ApplicationContext context: Context) : this(observeDefaultNetwork(context))

    internal suspend fun <T : Any> requestWhileOnline(request: suspend () -> T): T? {
        if (!online.value) return null
        return coroutineScope {
            val disconnected = async { online.first { !it } }
            val response = async { request() }
            try {
                select {
                    disconnected.onAwait { null }
                    response.onAwait { it }
                }
            } finally {
                disconnected.cancel()
                response.cancel()
            }
        }
    }

    private companion object {
        // One callback for the process, owned by the Hilt singleton.
        fun observeDefaultNetwork(context: Context): StateFlow<Boolean> {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: return MutableStateFlow(true)
            fun NetworkCapabilities?.hasInternet(): Boolean =
                this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

            fun isOnline() = manager.getNetworkCapabilities(manager.activeNetwork).hasInternet()
            val online = MutableStateFlow(isOnline())
            try {
                manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        online.value = capabilities.hasInternet()
                    }

                    override fun onLost(network: Network) {
                        online.value = isOnline()
                    }
                })
                online.value = isOnline()
            } catch (_: RuntimeException) {
                // If observation is unavailable, let requests determine reachability.
                online.value = true
            }
            return online
        }
    }
}
