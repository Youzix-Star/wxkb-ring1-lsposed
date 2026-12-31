package com.wxkb.ring1sound

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.wxkb.ring1sound.ui.Ring1Theme
import com.wxkb.ring1sound.ui.SettingsScreen
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as Ring1App
        val repository = app.repository
        val packs = app.packs
        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "1.1.0"

        setContent {
            val settings by repository.settings.collectAsState()
            Ring1Theme(settings) {
                val view = LocalView.current
                val light = MiuixTheme.colorScheme.surface.luminance() >= 0.5f
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = light
                    controller.isAppearanceLightNavigationBars = light
                }
                SettingsScreen(
                    repository = repository,
                    packs = packs,
                    versionName = versionName,
                )
            }
        }
    }
}
