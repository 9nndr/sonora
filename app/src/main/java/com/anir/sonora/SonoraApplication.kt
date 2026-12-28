package com.anir.sonora

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.anir.sonora.di.SonoraContainer
import com.anir.sonora.engine.EngineBridge
import com.anir.sonora.report.ErrorReporter
import java.io.File

class SonoraApplication : Application(), ImageLoaderFactory {
    lateinit var container: SonoraContainer
        private set
    lateinit var engine: EngineBridge
        private set

    override fun onCreate() {
        super.onCreate()
        // The report screen's process needs none of the app, and must stay up if startup is broken.
        if (isReportProcess()) return
        ErrorReporter.install(this)
        ErrorReporter.log("app", "Started")
        container = SonoraContainer(this)
        engine = EngineBridge(container)
    }

    private fun isReportProcess(): Boolean = runCatching {
        File("/proc/self/cmdline").readText().trim('\u0000').endsWith(":report")
    }.getOrDefault(false)

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(container.httpClient)
        .crossfade(160)
        .respectCacheHeaders(false)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork")).maxSizeBytes(200L * 1024 * 1024).build() }
        .build()
}
