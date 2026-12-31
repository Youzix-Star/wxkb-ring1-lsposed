package com.wxkb.ring1sound.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.wxkb.ring1sound.AppSettings
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/** 根主题：颜色模式与平滑圆角都由设置页配置并立即生效。 */
@Composable
fun Ring1Theme(settings: AppSettings, content: @Composable () -> Unit) {
    val controller = remember(settings.colorMode) {
        ThemeController(colorSchemeMode = settings.colorMode)
    }
    CompositionLocalProvider(LocalSquircleEnabled provides settings.smoothCorners) {
        MiuixTheme(controller = controller, content = content)
    }
}
