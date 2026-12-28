package dev.sonora.player.feature.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import dev.sonora.player.designsystem.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun rememberBackupExportLauncher(): () -> Unit {
    val context = LocalContext.current
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { container.backupManager.exportToUri(uri) } }
            Toast.makeText(context, if (result.isSuccess) "تم تصدير النسخة الاحتياطية" else "التصدير فشل", Toast.LENGTH_SHORT).show()
        }
    }
    return {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        launcher.launch("sonora-backup-$stamp.json")
    }
}

@Composable
fun rememberBackupRestoreLauncher(): () -> Unit {
    val context = LocalContext.current
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { container.backupManager.restoreFromUri(uri) } }
            val message = result.fold(
                onSuccess = { count -> "Restored successfully ($count playlists)" },
                onFailure = { err -> err.message ?: "Restore failed" },
            )
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    return { launcher.launch(arrayOf("application/json", "application/octet-stream", "text/*", "*/*")) }
}
