plugins {
    // 根项目同时声明 AGP 与 Kotlin Compose 插件（apply false），确保两者在同一类加载器中解析
    alias(libs.plugins.agp.app) apply false
    alias(libs.plugins.compose.compiler) apply false
}
