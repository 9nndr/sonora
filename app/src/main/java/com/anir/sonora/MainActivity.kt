package com.anir.sonora

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.anir.sonora.designsystem.SonoraTheme
import com.anir.sonora.navigation.SonoraShell
import com.anir.sonora.report.ErrorReporter
import com.anir.sonora.report.ReportActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as SonoraApplication

    // Scaling the activity's density (not just Compose's) also shrinks dialogs, sheets and menus.
    override fun attachBaseContext(newBase: Context) {
        val base = newBase.resources.configuration
        val scaled = Configuration(base).apply {
            densityDpi = (base.densityDpi * UI_SCALE).toInt()
            screenWidthDp = (base.screenWidthDp / UI_SCALE).toInt()
            screenHeightDp = (base.screenHeightDp / UI_SCALE).toInt()
            smallestScreenWidthDp = (base.smallestScreenWidthDp / UI_SCALE).toInt()
        }
        super.attachBaseContext(newBase.createConfigurationContext(scaled))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        // Android 11 draws a scrim behind three-button navigation unless it is turned off.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        setContent {
            val dark = isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            SonoraTheme(darkTheme = dark) {
                // Arabic interface: the whole tree lays out right-to-left.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    SonoraShell(container = app.container, engine = app.engine)
                }
            }
        }
        if (savedInstanceState == null) {
            handleSharedIntent(intent)
            requestBatteryExemptionOnce()
            // A crash in the background couldn't open the report then, so show it now.
            if (ErrorReporter.hasUnseenCrash(this)) startActivity(Intent(this, ReportActivity::class.java))
        }
    }

    // Some vendors kill a playing app swiped from recents unless it is exempt from battery optimization.
    @SuppressLint("البطارية")
    private fun requestBatteryExemptionOnce() {
        val prefs = getSharedPreferences("background_playback", MODE_PRIVATE)
        if (prefs.getBoolean("battery_exemption_asked", false)) return
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        if (runCatching { startActivity(request) }.isSuccess) {
            prefs.edit().putBoolean("battery_exemption_asked", true).apply()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSharedIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        app.engine.connect(this)
    }

    override fun onStop() {
        app.engine.disconnect()
        super.onStop()
    }

    private fun handleSharedIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val videoId = intent.getStringExtra(Intent.EXTRA_TEXT)?.let(app.container.catalog::extractVideoId) ?: return
        lifecycleScope.launch {
            val track = withContext(Dispatchers.IO) {
                runCatching { app.container.catalog.trackFromStreamInfo(app.container.catalog.fetchStreamInfo(videoId)) }.getOrNull()
            }
            if (track == null) {
                Toast.makeText(this@MainActivity, "مش قادر أفتح الرابط اللي شاركته", Toast.LENGTH_SHORT).show()
            } else {
                app.engine.startRadio(track)
            }
        }
    }

    private companion object {
        const val UI_SCALE = 0.8f
    }
}
