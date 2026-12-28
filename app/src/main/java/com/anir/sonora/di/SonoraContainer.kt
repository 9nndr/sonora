package com.anir.sonora.di

import android.content.Context
import com.anir.sonora.core.common.AiMusicFilter
import com.anir.sonora.core.network.AudioEndpointResolver
import com.anir.sonora.core.network.HttpBridge
import com.anir.sonora.core.network.InnerTubeSession
import com.anir.sonora.core.network.MusicCatalog
import com.anir.sonora.core.network.PlaylistImporter
import com.anir.sonora.core.storage.BackupManager
import com.anir.sonora.core.storage.LibraryVault
import com.anir.sonora.core.storage.Mp3Exporter
import com.anir.sonora.core.storage.MusicLibrary
import com.anir.sonora.core.storage.OfflineManager
import com.anir.sonora.engine.SoundProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Explicit dependency container owned by [com.anir.sonora.SonoraApplication].
 * Replaces scattered global object singletons so components receive explicit collaborators.
 */
class SonoraContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    init {
        InnerTubeSession.install(appContext, httpClient)
        val locale = Locale.getDefault()
        NewPipe.init(
            HttpBridge(httpClient),
            Localization.fromLocale(locale),
            ContentCountry(locale.country.ifEmpty { "US" }),
        )
    }

    val vault: LibraryVault = LibraryVault(appContext.filesDir)
    val catalog: MusicCatalog = MusicCatalog
    val resolver: AudioEndpointResolver = AudioEndpointResolver
    val importer: PlaylistImporter = PlaylistImporter(httpClient)
    val mp3Exporter: Mp3Exporter = Mp3Exporter(appContext, httpClient, MusicLibrary(appContext))
    val offlineManager: OfflineManager = OfflineManager(appContext, httpClient, vault, resolver, mp3Exporter)
    val backupManager: BackupManager = BackupManager(appContext, vault)
    val soundProcessor: SoundProcessor = SoundProcessor()

    init {
        appScope.launch {
            vault.snapshot.map { it.effectiveStreamQuality() }.distinctUntilChanged().collect { quality ->
                resolver.quality = quality
            }
        }
        appScope.launch {
            vault.snapshot.map { it.equalizer }.distinctUntilChanged().collect { profile ->
                soundProcessor.apply(profile)
            }
        }
        appScope.launch {
            vault.snapshot.map { it.blockAiGeneratedSongs }.distinctUntilChanged().collect { blocked ->
                AiMusicFilter.enabled = blocked
            }
        }
    }
}
