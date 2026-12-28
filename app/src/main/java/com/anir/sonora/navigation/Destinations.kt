package com.anir.sonora.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.anir.sonora.core.model.ArtistSummary
import com.anir.sonora.core.model.CollectionSummary
import com.anir.sonora.report.ErrorReporter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class SettingsSection(val title: String) {
    PLAYBACK("التشغيل والصوت"),
    DOWNLOADS("التحميلات"),
    BACKUP("النسخ الاحتياطي والنقل"),
    CACHE("الكاش بدون إنترنت"),
    STORAGE("التخزين والسجل"),
    REPORTS("تقرير الأخطاء"),
    ABOUT("عن سونورا"),
}

@Serializable
sealed interface Destination {
    @Serializable data object LikedTracks : Destination
    @Serializable data object History : Destination
    @Serializable data object Downloads : Destination
    @Serializable data object CachedSongs : Destination
    @Serializable data object GtaRadio : Destination
    @Serializable data object Settings : Destination
    @Serializable data class SettingsPage(val section: SettingsSection) : Destination
    @Serializable data object SoundStudio : Destination
    @Serializable data object PlaylistImport : Destination
    @Serializable data object Mp3Converter : Destination
    @Serializable data class LocalPlaylist(val playlistId: String) : Destination
    @Serializable data class Collection(val summary: CollectionSummary) : Destination
    @Serializable data class Artist(val summary: ArtistSummary) : Destination
    @Serializable data class Genre(val label: String) : Destination
}

@Serializable
data class RouterState(
    val activeTab: Int = 0,
    val backStacks: List<List<Destination>> = List(SonoraRouter.TAB_COUNT) { emptyList() },
    val playerExpanded: Boolean = false,
)

class SonoraRouter(initial: RouterState = RouterState()) {
    var activeTab by mutableIntStateOf(initial.activeTab.coerceIn(0, TAB_COUNT - 1))
        private set
    var playerExpanded by mutableStateOf(initial.playerExpanded)
    private val stacks = List(TAB_COUNT) { idx ->
        mutableStateListOf<Destination>().apply { addAll(initial.backStacks.getOrNull(idx).orEmpty()) }
    }

    val current: Destination? get() = stacks[activeTab].lastOrNull()
    val canPop: Boolean get() = playerExpanded || stacks[activeTab].isNotEmpty() || activeTab != 0

    fun push(destination: Destination) {
        playerExpanded = false
        ErrorReporter.log("screen", destination.toString().take(80))
        stacks[activeTab].add(destination)
    }

    fun switchTab(index: Int) {
        if (index == activeTab) stacks[index].clear() else activeTab = index
    }

    fun pop() {
        when {
            playerExpanded -> playerExpanded = false
            stacks[activeTab].isNotEmpty() -> stacks[activeTab].removeAt(stacks[activeTab].lastIndex)
            else -> activeTab = 0
        }
    }

    fun snapshot() = RouterState(activeTab, stacks.map { it.toList() }, playerExpanded)

    companion object {
        const val TAB_COUNT = 3
        private val json = Json { ignoreUnknownKeys = true }

        val Saver: Saver<SonoraRouter, String> = Saver(
            save = { json.encodeToString(RouterState.serializer(), it.snapshot()) },
            restore = { raw -> runCatching { SonoraRouter(json.decodeFromString(RouterState.serializer(), raw)) }.getOrNull() },
        )
    }
}

val LocalRouter = staticCompositionLocalOf<SonoraRouter> { error("SonoraRouter not provided") }
