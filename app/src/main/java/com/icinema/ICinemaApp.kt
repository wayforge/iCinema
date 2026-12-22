package com.icinema

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.icinema.ui.brand.BrandLaunchGate
import com.icinema.util.NotificationHelper
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import okhttp3.OkHttpClient
import android.util.Log
import com.icinema.source.runtime.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class ICinemaApp : Application(), ImageLoaderFactory {
    internal val brandLaunchGate = BrandLaunchGate()

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var plugins: PluginManager

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannel(this)
        applicationScope.launch {
            val result = plugins.refreshPlugins()
            if (result.manifestFailed) Log.i("iCinemaPlugins", "catalog unavailable; keeping local plugins")
            result.plugins.forEach {
                Log.i("iCinemaPlugins", "id=${it.id} version=${it.version} status=${it.status}")
            }
        }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(okHttpClient)
        .build()

}
