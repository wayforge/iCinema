package com.icinema

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.icinema.ui.brand.BrandLaunchGate
import com.icinema.util.NotificationHelper
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import okhttp3.OkHttpClient

@HiltAndroidApp
class ICinemaApp : Application(), ImageLoaderFactory {
    internal val brandLaunchGate = BrandLaunchGate()

    @Inject
    lateinit var okHttpClient: OkHttpClient

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannel(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(okHttpClient)
        .build()

}
