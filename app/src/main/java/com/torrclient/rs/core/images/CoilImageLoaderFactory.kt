package com.torrclient.rs.core.images

import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import coil3.request.crossfade
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

object CoilImageLoaderFactory {

    fun createOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(TmdbMirrorInterceptor())
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    fun create(
        context: Context,
        httpClient: OkHttpClient = createOkHttpClient(),
    ): ImageLoader = ImageLoader.Builder(context.applicationContext)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { httpClient }))
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context.applicationContext, 0.15)
                .build()
        }
        .crossfade(false)
        .allowHardware(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        .build()
}
