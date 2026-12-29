package com.anir.sonora.navigation

import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.anir.sonora.designsystem.LocalDockPadding
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import com.anir.sonora.feature.player.PlayerSheet
import com.anir.sonora.feature.player.rememberPlayerSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anir.sonora.core.storage.VaultLoadState
import com.anir.sonora.designsystem.AmbientBackdrop
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.LocalTrackMenu
import com.anir.sonora.designsystem.SonoraIcons
import com.anir.sonora.designsystem.TrackActionsSheet
import com.anir.sonora.designsystem.TrackMenuRequest
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.di.SonoraContainer
import com.anir.sonora.engine.EngineBridge
import com.anir.sonora.feature.artist.ArtistProfileScreen
import com.anir.sonora.feature.collection.CollectionDetailScreen
import com.anir.sonora.feature.collection.DownloadsScreen
import com.anir.sonora.feature.converter.Mp3ConverterScreen
import com.anir.sonora.feature.collection.HistoryScreen
import com.anir.sonora.feature.collection.LikedTracksScreen
import com.anir.sonora.feature.collection.LocalPlaylistScreen
import com.anir.sonora.feature.discover.DiscoverScreen
import com.anir.sonora.feature.explore.ExploreScreen
import com.anir.sonora.feature.explore.ExploreViewModel
import com.anir.sonora.feature.explore.GenreBrowseScreen
import com.anir.sonora.feature.importer.PlaylistImportScreen
import com.anir.sonora.feature.library.CachedSongsScreen
import com.anir.sonora.feature.library.GtaRadioScreen
import com.anir.sonora.feature.library.LibraryScreen
import com.anir.sonora.feature.player.FloatingMiniPlayer
import com.anir.sonora.feature.player.FullPlayerOverlay
import com.anir.sonora.feature.settings.SettingsScreen
import com.anir.sonora.report.ErrorReporter
import com.anir.sonora.feature.settings.SettingsSectionScreen
import com.anir.sonora.feature.sound.SoundStudioScreen

private data class NavTab(val label: String, val icon: ImageVector)

private val primaryTabs = listOf(
    NavTab("الرئيسية", Icons.Default.Home),
    NavTab("البحث", Icons.Default.Search),
    NavTab("المكتبة", SonoraIcons.Library),
)

@Composable
fun SonoraShell(container: SonoraContainer, engine: EngineBridge) {
    val router = rememberSaveable(saver = SonoraRouter.Saver) { SonoraRouter() }
    var activeMenu by remember { mutableStateOf<TrackMenuRequest?>(null) }
    val exploreVm: ExploreViewModel = viewModel(key = "explore")
    val context = LocalContext.current
    val density = LocalDensity.current
    var dockHeight by remember { mutableStateOf(0.dp) }
    var navHidden by rememberSaveable { mutableStateOf(false) }
    val reservedBottom by animateDpAsState(dockHeight, label = "reservedBottom")

    LaunchedEffect(Unit) {
        when (val state = container.vault.loadState) {
            is VaultLoadState.Ready -> if (state.recoveredFromBackup) {
                Toast.makeText(context, "ملف المكتبة كان تالف وتم استرجاعه من النسخة الاحتياطية.", Toast.LENGTH_LONG).show()
            }
            is VaultLoadState.Corrupted -> Toast.makeText(
                context,
                "مش قادر أقرا المكتبة. اتحفظت نسخة تالفة والتحميلات سليمة.",
                Toast.LENGTH_LONG,
            ).show()
            VaultLoadState.FirstRun -> Unit
        }
    }

    val writeError by container.vault.writeError.collectAsStateWithLifecycle()
    LaunchedEffect(writeError) {
        writeError?.let { Toast.makeText(context, "مشكلة في الحفظ: $it", Toast.LENGTH_LONG).show() }
    }

    LaunchedEffect(engine.errorMessage) {
        engine.errorMessage?.let {
            ErrorReporter.log("message", it)
            Toast.makeText(context, "مشكلة في التشغيل: $it", Toast.LENGTH_SHORT).show()
            engine.errorMessage = null
        }
    }

    BackHandler(enabled = router.canPop) { router.pop() }

    val playerSheet = rememberPlayerSheetState(router.playerExpanded)
    val hasTrack = engine.activeTrack != null
    LaunchedEffect(router.playerExpanded, hasTrack) {
        if (!hasTrack) playerSheet.reset() else if (!playerSheet.isDragging) playerSheet.animateTo(router.playerExpanded)
    }

    // Vertical swipes on the mini player: up opens the player, or first brings back a hidden
    // nav bar; down tucks the nav bar away.
    var miniDragsSheet by remember { mutableStateOf<Boolean?>(null) }
    val miniDragState = rememberDraggableState { delta ->
        if (miniDragsSheet == null) {
            val opening = delta < 0 && !navHidden
            miniDragsSheet = opening
            if (opening) playerSheet.startDrag() else navHidden = delta > 0
        }
        if (miniDragsSheet == true) playerSheet.dragBy(delta)
    }
    val miniDrag = Modifier.draggable(
        state = miniDragState,
        orientation = Orientation.Vertical,
        onDragStarted = { miniDragsSheet = null },
        onDragStopped = { velocity ->
            if (miniDragsSheet == true) router.playerExpanded = playerSheet.endDrag(velocity, wasExpanded = false)
            miniDragsSheet = null
        },
    )

    CompositionLocalProvider(
        LocalContainer provides container,
        LocalEngine provides engine,
        LocalRouter provides router,
        LocalTrackMenu provides { activeMenu = it },
        LocalContentColor provides sonoraPalette.textPrimary,
        LocalDockPadding provides reservedBottom,
    ) {
        Box(Modifier.fillMaxSize().onSizeChanged { playerSheet.heightPx = it.height }) {
            AmbientBackdrop()

            Box(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    // Scrolling down tucks the bar away and lets the mini player drop to the bottom
                    // edge; scrolling up brings it back. Driven by the content, so it works on every
                    // screen and reverses mid-scroll.
                    .nestedScroll(remember {
                        object : NestedScrollConnection {
                            private var accum = 0f
                            private var lastSign = 0

                            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                                if (source != NestedScrollSource.UserInput || consumed.y == 0f) return Offset.Zero
                                val sign = if (consumed.y > 0f) 1 else -1
                                if (sign != lastSign) { accum = 0f; lastSign = sign }
                                // A short jitter must not flicker the bar: 8dp dead zone, 24dp to act.
                                accum += consumed.y
                                val act = 24f * density.density
                                val dead = 8f * density.density
                                if (kotlin.math.abs(accum) < dead) return Offset.Zero
                                if (accum > act) navHidden = false else if (accum < -act) navHidden = true
                                return Offset.Zero
                            }
                        }
                    })
            ) {
                when (val dest = router.current) {
                    null -> when (router.activeTab) {
                        0 -> DiscoverScreen(viewModel())
                        1 -> ExploreScreen(exploreVm)
                        else -> LibraryScreen()
                    }
                    Destination.LikedTracks -> LikedTracksScreen(onBack = router::pop)
                    Destination.History -> HistoryScreen(onBack = router::pop)
                    Destination.Downloads -> DownloadsScreen(onBack = router::pop)
                    Destination.CachedSongs -> CachedSongsScreen(onBack = router::pop)
                    Destination.GtaRadio -> GtaRadioScreen(onBack = router::pop)
                    Destination.Settings -> SettingsScreen(onBack = router::pop)
                    is Destination.SettingsPage -> SettingsSectionScreen(dest.section, onBack = router::pop)
                    Destination.SoundStudio -> SoundStudioScreen(onBack = router::pop)
                    Destination.PlaylistImport -> PlaylistImportScreen(onBack = router::pop)
                    Destination.Mp3Converter -> Mp3ConverterScreen(onBack = router::pop)
                    is Destination.LocalPlaylist -> LocalPlaylistScreen(dest.playlistId, onBack = router::pop)
                    is Destination.Collection -> CollectionDetailScreen(dest.summary, onBack = router::pop)
                    is Destination.Artist -> ArtistProfileScreen(dest.summary, onBack = router::pop)
                    is Destination.Genre -> GenreBrowseScreen(dest.label, onBack = router::pop)
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .onSizeChanged { dockHeight = with(density) { it.height.toDp() } }
                    // Swipe down on the dock to tuck the nav bar away, swipe up to bring it back.
                    .pointerInput(Unit) {
                        var drag = 0f
                        val threshold = 24.dp.toPx()
                        detectVerticalDragGestures(onDragStart = { drag = 0f }) { change, amount ->
                            change.consume()
                            drag += amount
                            if (drag < -threshold) navHidden = true else if (drag > threshold) navHidden = false
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FloatingMiniPlayer(onExpand = { router.playerExpanded = true }, modifier = miniDrag)
                // Without a mini player there would be nothing left to swipe up, so the bar stays.
                AnimatedVisibility(
                    visible = !navHidden || engine.activeTrack == null,
                    enter = expandVertically(tween(200)) + fadeIn(tween(200)),
                    exit = shrinkVertically(tween(200)) + fadeOut(tween(200)),
                ) {
                    FloatingNavBar(selected = router.activeTab, onSelect = router::switchTab)
                }
            }

            // Composed only while some of it is on screen.
            val sheetVisible by remember {
                derivedStateOf { router.playerExpanded || playerSheet.isDragging || playerSheet.progress > 0f }
            }
            if (sheetVisible && engine.activeTrack != null) {
                PlayerSheet(playerSheet, onExpandedChange = { router.playerExpanded = it }) {
                    FullPlayerOverlay(onCollapse = { router.playerExpanded = false })
                }
            }
        }

        activeMenu?.let { req -> TrackActionsSheet(req) { activeMenu = null } }
    }
}

@Composable
private fun FloatingNavBar(selected: Int, onSelect: (Int) -> Unit) {
    val palette = sonoraPalette
    Row(
        Modifier
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .fillMaxWidth()
            .glassCard(RoundedCornerShape(28.dp), fill = palette.surface.copy(alpha = 0.96f))
            .selectableGroup()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        primaryTabs.forEachIndexed { idx, tab ->
            val isActive = idx == selected
            val pillFill by animateColorAsState(
                if (isActive) palette.accent.copy(alpha = 0.16f) else Color.Transparent,
                tween(160),
                label = "navFill",
            )
            val tint by animateColorAsState(
                if (isActive) palette.accentText else palette.textSecondary,
                tween(160),
                label = "navTint",
            )
            Row(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(pillFill)
                    .selectable(selected = isActive, role = Role.Tab) { onSelect(idx) }
                    .semantics { contentDescription = tab.label }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(tab.icon, null, tint = tint, modifier = Modifier.size(20.dp))
                Text(
                    tab.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = tint,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                )
            }
        }
    }
}
