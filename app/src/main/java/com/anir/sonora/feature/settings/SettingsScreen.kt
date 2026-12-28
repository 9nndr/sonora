package com.anir.sonora.feature.settings

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import com.anir.sonora.core.network.ReleaseChecker
import com.anir.sonora.designsystem.ConfirmPrompt
import com.anir.sonora.designsystem.ConfirmationDialog
import com.anir.sonora.designsystem.LocalContainer
import com.anir.sonora.designsystem.LocalEngine
import com.anir.sonora.designsystem.SettingsCard
import com.anir.sonora.designsystem.SonoraHeader
import com.anir.sonora.designsystem.ValueBadge
import com.anir.sonora.designsystem.sonoraPalette
import com.anir.sonora.navigation.Destination
import com.anir.sonora.navigation.LocalRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
fun SettingsScreen(onBack: () -> Unit) {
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SonoraHeader("الإعدادات", onBack)

        SettingsCard("التشغيل والصوت") {
            SettingToggle("التشغيل التلقائي", "يكمّل أغاني مشابهة بعد ما تخلص قائمة الانتظار", snapshot.autoplay, container.vault::setAutoplay)
            SettingToggle("صوت عالي الجودة", "يبث أعلى جودة Opus متاحة، وإيقافه يفعّل توفير البيانات", !snapshot.dataSaver) { engine.setHiResEnabled(it) }
            SettingToggle("جلب الكلمات تلقائيًا", "يبحث تلقائيًا عن كلمات متزامنة على lrclib.net", snapshot.autoLyrics, container.vault::setAutoLyrics)
            SettingLink("استوديو الصوت", "سبيشال بوست، إعدادات الإيكولايزر، الباس، 3D، واللَودنس") { router.push(Destination.SoundStudio) }
        }

        SettingsCard("النسخ الاحتياطي والنقل") {
            SettingToggle(
                "نسخ احتياطي تلقائي",
                if (!container.backupManager.autoBackupSupported) "محتاج أندرويد 10 أو أحدث. استخدم التصدير تحت بدلًا منه."
                else "بيحفظ نسخة في Download/Sonora/sonora-backup.json" + if (lastSaved > 0) " • محفوظ" else "",
                snapshot.autoBackup && container.backupManager.autoBackupSupported,
                container.vault::setAutoBackup,
            )
            SettingLink("تصدير نسخة احتياطية", "يكتب قوائم التشغيل والإعجابات والإعدادات في ملف JSON") { exportBackup() }
            SettingLink("استرجاع نسخة احتياطية", "يدمج نسخة سونورا الاحتياطية في مكتبتك") { restoreBackup() }
            SettingLink("استيراد قائمة تشغيل", "من سبوتيفاي أو يوتيوب ميوزيك أو ملف CSV أو نص") { router.push(Destination.PlaylistImport) }
        }

        SettingsCard("التخزين والسجل") {
            SettingLink("تحميلات بدون إنترنت", "${snapshot.downloads.size} أغنية • $downloadsMb م.ب") { router.push(Destination.Downloads) }
            SettingLink("ذاكرة البث المؤقتة", "ذاكرة مؤقتة 512 م.ب بتتدارى تلقائيًا")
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

        SettingsCard("عن سونورا") {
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
            SettingLink("المطوّر", "أنير · تواصل معايا على تليجرام") { openUrl(context, "https://t.me/k9_9i") }
            if (BuildConfig.RELEASES_URL.isNotBlank()) {
                SettingLink("صفحة التحديثات", "افتح صفحة التحديثات") { openUrl(context, BuildConfig.RELEASES_URL) }
            }
        }

        Text(
            "سونورا مشغّل موسيقى أونلاين بدون إعلانات. بيشغّل من يوتيوب ميوزيك مباشرة، والكلمات من LRCLIB. مكتبتك محفوظة على جهازك بس.",
            style = MaterialTheme.typography.bodySmall,
            color = sonoraPalette.textSecondary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
        )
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
