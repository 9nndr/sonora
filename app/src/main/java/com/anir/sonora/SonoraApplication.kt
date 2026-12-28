package com.anir.sonora

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.anir.sonora.di.SonoraContainer
import com.anir.sonora.engine.EngineBridge

class SonoraApplication : Application(), ImageLoaderFactory {
    lateinit var container: SonoraContainer
        private set
    lateinit var engine: EngineBridge
        private set

    override fun onCreate() {
        super.onCreate()
        container = SonoraContainer(this)
        engine = EngineBridge(container)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(container.httpClient)
        .crossfade(160)
        .respectCacheHeaders(false)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork")).maxSizeBytes(200L * 1024 * 1024).build() }
        .build()
}
