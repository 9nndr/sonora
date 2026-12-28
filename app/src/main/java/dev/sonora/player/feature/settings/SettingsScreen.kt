package com.anir.sonora.feature.settings

import com.anir.sonora.designsystem.LocalDockPadding
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anir.sonora.BuildConfig
import com.anir.sonora.core.model.AudioQuality
import com.anir.sonora.core.model.DownloadTarget
import com.anir.sonora.core.model.MP3_BITRATES_KBPS
import com.anir.sonora.core.network.ReleaseChecker
import com.anir.sonora.designsystem.ChoiceRow
import com.anir.sonora.designsystem.rememberMusicWriteAccess
import com.anir.sonora.designsystem.ConfirmPrompt
import com.anir.sonora.designsystem.ConfirmationDialog
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.SettingsCard
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.ValueBadge
import com.anir.sonora.designsystem.glassCard
import com.anir.sonora.engine.StreamCache
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import com.anir.sonora.navigation.SettingsSection
import com.anir.sonora.report.ReportActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings home: one entry per section, each opening its own screen. */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val router = LocalRouter.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = LocalDockPadding.current)) {
        SonoraHeader("Settings", onBack)
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSection.entries.forEach { section ->
                SectionEntry(section) { router.push(Destination.SettingsPage(section)) }
            }
        }
    }
}

@Composable
private fun SectionEntry(section: SettingsSection, onClick: () -> Unit) {
    val (icon, subtitle) = when (section) {
        SettingsSection.PLAYBACK -> Icons.Default.PlayArrow to "Autoplay, quality, sound, AI filter"
        SettingsSection.DOWNLOADS -> Icons.Default.KeyboardArrowDown to "Quality, location, MP3"
        SettingsSection.BACKUP -> Icons.Default.Refresh to "Backup, restore, import playlists"
        SettingsSection.CACHE -> Icons.Default.CheckCircle to "Size limit, cached songs, clear"
        SettingsSection.STORAGE -> Icons.Default.Delete to "Offline tracks, cache, history"
        SettingsSection.REPORTS -> Icons.Default.Warning to "Crashes and errors, share or copy"
        SettingsSection.ABOUT -> Icons.Default.Info to "Version and updates"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .glassCard()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = sonoraPalette.accentText, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(section.title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = sonoraPalette.textSecondary)
    }
}

@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
fun SettingsSectionScreen(section: SettingsSection, onBack: () -> Unit) {
    val container = LocalContainer.current
    val engine = LocalEngine.current
    val router = LocalRouter.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot by container.vault.snapshot.collectAsStateWithLifecycle()
    val lastSaved by container.backupManager.lastSavedAt.collectAsStateWithLifecycle()

    var checkingUpdate by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<ConfirmPrompt?>(null) }
    ConfirmationDialog(prompt) { prompt = null }

    val downloadsMb by produceState(0L, snapshot.downloads.size) {
        value = withContext(Dispatchers.IO) { container.offlineManager.storageUsedBytes() / (1024 * 1024) }
    }
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1.0"
    }

    val exportBackup = rememberBackupExportLauncher()
    val restoreBackup = rememberBackupRestoreLauncher()
    val withMusicAccess = rememberMusicWriteAccess()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = LocalDockPadding.current)) {
        SonoraHeader(section.title, onBack)

        when (section) {
            SettingsSection.PLAYBACK -> {
                SettingsCard("التشغيل") {
                    SettingToggle("Autoplay", "Never stop: keep adding random songs when the queue runs out", snapshot.autoplay, container.vault::setAutoplay)
                    ChoiceRow(
                        "جودة البث",
                        AudioQuality.entries,
                        snapshot.effectiveStreamQuality(),
                        { it.label },
                        engine::setStreamQuality,
                    )
                }
                SettingsCard("الصوت") {
                    SettingLink("Sound Studio", "SpatialBoost, Equalizer presets, Bass, 3D & Loudness") { router.push(Destination.SoundStudio) }
                }
                SettingsCard("فلتر المحتوى") {
                    SettingToggle(
                        "امنع الأغاني المولّدة بالذكاء الاصطناعي",
                        "فلتر صارم: بيشيل الأغاني وأغلفة الألبومات وقنوات الفنانين المولّدة بالذكاء الاصطناعي من البحث والترند وصفحات الفنانين والقوائم",
                        snapshot.blockAiGeneratedSongs,
                        container.vault::setBlockAiGeneratedSongs,
                    )
                }
            }
            SettingsSection.DOWNLOADS -> {
                SettingsCard("الجودة والمكان") {
                    ChoiceRow(
                        "جودة التحميل",
                        AudioQuality.entries,
                        snapshot.downloadQuality,
                        { it.label },
                        container.vault::setDownloadQuality,
                    )
                    ChoiceRow("Save downloads to", DownloadTarget.entries, snapshot.downloadTarget, { it.label }) { target ->
                        if (target == DownloadTarget.MUSIC) withMusicAccess { container.vault.setDownloadTarget(target) }
                        else container.vault.setDownloadTarget(target)
                    }
                    ChoiceRow(
                        "جودة MP3",
                        MP3_BITRATES_KBPS,
                        snapshot.mp3BitrateKbps,
                        { "$it kbps" },
                        container.vault::setMp3Bitrate,
                    )
                }
                SettingsCard("أدوات") {
                    SettingLink("MP3 converter", "Turn any audio file into MP3 with name and cover") { router.push(Destination.Mp3Converter) }
                }
            }
            SettingsSection.BACKUP -> {
                SettingsCard("النسخ الاحتياطي") {
                    SettingToggle(
                        "نسخ احتياطي تلقائي",
                        if (!container.backupManager.autoBackupSupported) "Requires Android 10+. Use Export below instead."
                        else "Saves a copy in Download/Sonora/sonora-backup.json" + if (lastSaved > 0) " • saved" else "",
                        snapshot.autoBackup && container.backupManager.autoBackupSupported,
                        container.vault::setAutoBackup,
                    )
                    SettingLink("Export backup", "Write playlists, likes and settings to a JSON file") { exportBackup() }
                    SettingLink("Restore backup", "Merge a Sonora backup JSON into your library") { restoreBackup() }
                }
                SettingsCard("النقل") {
                    SettingLink("Import playlist", "From Spotify, YouTube Music, CSV or text file") { router.push(Destination.PlaylistImport) }
                }
            }
            SettingsSection.CACHE -> {
                SettingsCard("كاش بدون إنترنت") {
                    ChoiceRow(
                        "حد الحجم",
                        listOf(256, 512, 1024, 2048),
                        snapshot.cacheLimitMb,
                        { if (it >= 1024) "${it / 1024} GB" else "$it MB" },
                    ) { mb ->
                        container.vault.setCacheLimit(mb)
                        scope.launch(Dispatchers.IO) { StreamCache.trim(context, mb * 1024L * 1024, engine.activeTrack?.id) }
                    }
                    SettingLink("Cached songs", "Play offline or delete one by one") { router.push(Destination.CachedSongs) }
                    SettingLink("Clear cache", "Free up space. Downloads are kept") {
                        prompt = ConfirmPrompt("أمسح الكاش؟", "كل الأغاني المحفوظة هتتمسح.", "مسح") {
                            scope.launch(Dispatchers.IO) { StreamCache.clear(context) }
                        }
                    }
                }
            }
            SettingsSection.STORAGE -> {
                SettingsCard("التخزين") {
                    SettingLink("Offline downloads", "${snapshot.downloads.size} tracks • $downloadsMb MB") { router.push(Destination.Downloads) }
                }
                SettingsCard("السجل") {
                    SettingLink("Clear listening history", "${snapshot.recentTracks.size} tracks in History") {
                        prompt = ConfirmPrompt("أمسح سجل الاستماع؟", "هيتصفّر المشغّل حديثًا والاختيارات السريعة.", "مسح") {
                            container.vault.clearRecent()
                        }
                    }
                    SettingLink("Clear search history", "${snapshot.searchHistory.size} saved searches") {
                        prompt = ConfirmPrompt("أمسح سجل البحث؟", "يشيل كل عمليات البحث المحفوظة.", "مسح") {
                            container.vault.clearSearchHistory()
                        }
                    }
                }
            }
            SettingsSection.REPORTS -> {
                SettingsCard("التشخيص") {
                    SettingLink("افتح التقرير الكامل", "تفاصيل الجهاز، آخر كراش، والأخطاء الأخيرة") {
                        context.startActivity(Intent(context, ReportActivity::class.java))
                    }
                }
            }
            SettingsSection.ABOUT -> {
                SettingsCard("التحديثات") {
                    SettingLink("المطوّر", "أنير · تواصل معايا على تليجرام") { openUrl(context, "https://t.me/k9_9i") }
                    SettingLink(
                        title = "الإصدار",
                        subtitle = if (checkingUpdate) "بيتحقق من التحديثات…" else "دوس للتحقق من التحديثات",
                        badge = versionName,
                        enabled = !checkingUpdate,
                    ) {
                        checkingUpdate = true
                        scope.launch {
                            try {
                                val status = withContext(Dispatchers.IO) {
                                    ReleaseChecker.check(container.httpClient, BuildConfig.GITHUB_REPO, BuildConfig.VERSION_CODE)
                                }
                                if (status.hasUpdate) openUrl(context, status.releaseUrl)
                                else Toast.makeText(context, "انت على أحدث إصدار", Toast.LENGTH_SHORT).show()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(context, e.message ?: "مش قادر أتحقق من التحديثات", Toast.LENGTH_SHORT).show()
                            } finally {
                                checkingUpdate = false
                            }
                        }
                    }
                    if (BuildConfig.RELEASES_URL.isNotBlank()) {
                        SettingLink("GitHub Releases", "Open project releases page") { openUrl(context, BuildConfig.RELEASES_URL) }
                    }
                }
            }
        }
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "مفيش متصفح على الجهاز. افتح الرابط: $url", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SettingToggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = sonoraPalette.accent, checkedThumbColor = sonoraPalette.onAccent),
        )
    }
}

@Composable
private fun SettingLink(
    title: String,
    subtitle: String,
    badge: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = sonoraPalette.textSecondary)
        }
        if (badge != null) ValueBadge(badge, Modifier.padding(end = 6.dp))
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = sonoraPalette.textSecondary)
    }
}
