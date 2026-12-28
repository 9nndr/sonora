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
        SonoraHeader("الإعدادات", onBack)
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
        SettingsSection.PLAYBACK -> Icons.Default.PlayArrow to "التشغيل التلقائي، الجودة، الصوت، فلتر AI"
        SettingsSection.DOWNLOADS -> Icons.Default.KeyboardArrowDown to "الجودة، المكان، MP3"
        SettingsSection.BACKUP -> Icons.Default.Refresh to "نسخ، استرجاع، استيراد قوائم"
        SettingsSection.CACHE -> Icons.Default.CheckCircle to "حد الحجم، أغاني محفوظة، مسح"
        SettingsSection.STORAGE -> Icons.Default.Delete to "أغاني بدون إنترنت، كاش، سجل"
        SettingsSection.REPORTS -> Icons.Default.Warning to "الكراش والأخطاء، مشاركة أو نسخ"
        SettingsSection.ABOUT -> Icons.Default.Info to "الإصدار والتحديثات"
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
                    SettingToggle("التشغيل التلقائي", "متوقفش: يفضل يضيف أغاني عشوائية لما القائمة تخلص", snapshot.autoplay, container.vault::setAutoplay)
                    ChoiceRow(
                        "جودة البث",
                        AudioQuality.entries,
                        snapshot.effectiveStreamQuality(),
                        { it.label },
                        engine::setStreamQuality,
                    )
                }
                SettingsCard("الصوت") {
                    SettingLink("استوديو الصوت", "سبيشال بوست، إعدادات الإيكولايزر، الباس، 3D، واللَودنس") { router.push(Destination.SoundStudio) }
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
                    ChoiceRow("مكان حفظ التحميلات", DownloadTarget.entries, snapshot.downloadTarget, { it.label }) { target ->
                        if (target == DownloadTarget.MUSIC) withMusicAccess { container.vault.setDownloadTarget(target) }
                        else container.vault.setDownloadTarget(target)
                    }
                    ChoiceRow(
                        "جودة MP3",
                        MP3_BITRATES_KBPS,
                        snapshot.mp3BitrateKbps,
                        { "$it ك.ب/ث" },
                        container.vault::setMp3Bitrate,
                    )
                }
                SettingsCard("أدوات") {
                    SettingLink("محوّل MP3", "حوّل أي ملف صوت لـ MP3 بالاسم والغلاف") { router.push(Destination.Mp3Converter) }
                }
            }
            SettingsSection.BACKUP -> {
                SettingsCard("النسخ الاحتياطي") {
                    SettingToggle(
                        "نسخ احتياطي تلقائي",
                        if (!container.backupManager.autoBackupSupported) "محتاج أندرويد 10 أو أحدث. استخدم التصدير تحت بدلًا منه."
                        else "بيحفظ نسخة في Download/Sonora/sonora-backup.json" + if (lastSaved > 0) " • محفوظ" else "",
                        snapshot.autoBackup && container.backupManager.autoBackupSupported,
                        container.vault::setAutoBackup,
                    )
                    SettingLink("تصدير نسخة احتياطية", "يكتب قوائم التشغيل والإعجابات والإعدادات في ملف JSON") { exportBackup() }
                    SettingLink("استرجاع نسخة احتياطية", "يدمج نسخة سونورا الاحتياطية في مكتبتك") { restoreBackup() }
                }
                SettingsCard("النقل") {
                    SettingLink("استيراد قائمة تشغيل", "من سبوتيفاي أو يوتيوب ميوزيك أو ملف CSV أو نص") { router.push(Destination.PlaylistImport) }
                }
            }
            SettingsSection.CACHE -> {
                SettingsCard("كاش بدون إنترنت") {
                    ChoiceRow(
                        "حد الحجم",
                        listOf(256, 512, 1024, 2048),
                        snapshot.cacheLimitMb,
                        { if (it >= 1024) "${it / 1024} ج.ب" else "$it م.ب" },
                    ) { mb ->
                        container.vault.setCacheLimit(mb)
                        scope.launch(Dispatchers.IO) { StreamCache.trim(context, mb * 1024L * 1024, engine.activeTrack?.id) }
                    }
                    SettingLink("أغاني محفوظة", "شغّل بدون إنترنت أو احذف واحدة واحدة") { router.push(Destination.CachedSongs) }
                    SettingLink("مسح الكاش", "فضّي مساحة. التحميلات بتفضل") {
                        prompt = ConfirmPrompt("أمسح الكاش؟", "كل الأغاني المحفوظة هتتمسح.", "مسح") {
                            scope.launch(Dispatchers.IO) { StreamCache.clear(context) }
                        }
                    }
                }
            }
            SettingsSection.STORAGE -> {
                SettingsCard("التخزين") {
                    SettingLink("تحميلات بدون إنترنت", "${snapshot.downloads.size} tracks • $downloadsMb MB") { router.push(Destination.Downloads) }
                }
                SettingsCard("السجل") {
                    SettingLink("مسح سجل الاستماع", "${snapshot.recentTracks.size} أغنية في السجل") {
                        prompt = ConfirmPrompt("أمسح سجل الاستماع؟", "هيتصفّر المشغّل حديثًا والاختيارات السريعة.", "مسح") {
                            container.vault.clearRecent()
                        }
                    }
                    SettingLink("مسح سجل البحث", "${snapshot.searchHistory.size} بحث محفوظ") {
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
                        SettingLink("صفحة التحديثات", "افتح صفحة التحديثات") { openUrl(context, BuildConfig.RELEASES_URL) }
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
