package com.anir.sonora

import android.content.Intent
import android.os.Bundle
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val app get() = application as SonoraApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
        if (savedInstanceState == null) handleSharedIntent(intent)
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
}
