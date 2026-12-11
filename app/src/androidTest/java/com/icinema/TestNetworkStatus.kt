package com.icinema

import com.icinema.data.network.NetworkStatus
import kotlinx.coroutines.flow.MutableStateFlow

internal fun testNetworkStatus(online: Boolean = true): NetworkStatus = NetworkStatus(MutableStateFlow(online))
