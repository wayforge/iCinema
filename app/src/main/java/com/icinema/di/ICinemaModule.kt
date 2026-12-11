package com.icinema.di

import com.google.gson.Gson
import com.icinema.data.api.CmsApiService
import com.icinema.data.local.VideoSnapshots
import com.icinema.data.network.NetworkStatus
import com.icinema.data.network.ResourceDomainInterceptor
import com.icinema.data.network.ResourceUrlResolver
import com.icinema.data.repository.CmsRepositoryImpl
import com.icinema.data.repository.ICmsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import android.util.Log
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import javax.inject.Named
import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext

@Module
@InstallIn(SingletonComponent::class)
object ICinemaModule {

    private const val BASE_URL = "https://api.dyttcj.com/"

    @Provides
    @Singleton
    fun provideGson(): Gson {
        return Gson()
    }

    @Provides
    @Singleton
    fun provideRetrofit(
        gson: Gson,
        okHttpClient: OkHttpClient
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(resourceUrlResolver: ResourceUrlResolver): OkHttpClient {
        return OkHttpClient.Builder()
            // Migrate only outbound requests, keeping stored URLs and HLS cache keys intact.
            // Host-only diagnostics avoid logging signed queries or large media bodies.
            .addInterceptor(
                ResourceDomainInterceptor(resourceUrlResolver) { message ->
                    Log.d("iCinemaNetwork", message)
                }
            )
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideCmsApiService(retrofit: Retrofit): CmsApiService {
        return retrofit.create(CmsApiService::class.java)
    }

    @Provides
    @Singleton
    @Named("player_prefs")
    fun providePlayerPrefs(@ApplicationContext context: Context): SharedPreferences {
        return context.getSharedPreferences("player_settings", Context.MODE_PRIVATE)
    }

    @Provides
    @Singleton
    @Named("session_prefs")
    fun provideSessionPrefs(@ApplicationContext context: Context): SharedPreferences {
        return context.getSharedPreferences("user_session", Context.MODE_PRIVATE)
    }

    @Provides
    @Singleton
    fun provideCmsRepository(
        apiService: CmsApiService,
        categoryDao: com.icinema.data.local.dao.CategoryDao,
        playbackHistoryDao: com.icinema.data.local.dao.PlaybackHistoryDao,
        favoriteDao: com.icinema.data.local.dao.FavoriteDao,
        searchHistoryDao: com.icinema.data.local.dao.SearchHistoryDao,
        downloadTaskDao: com.icinema.data.local.dao.DownloadTaskDao,
        videoSnapshots: VideoSnapshots,
        network: NetworkStatus,
        @Named("session_prefs") sessionPrefs: SharedPreferences
    ): ICmsRepository {
        return CmsRepositoryImpl(
            apiService,
            categoryDao,
            playbackHistoryDao,
            favoriteDao,
            searchHistoryDao,
            downloadTaskDao,
            sessionPrefs,
            videoSnapshots,
            network
        )
    }
}
