package com.wxkb.ring1sound

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/** 模块 App 入口：向 LSPosed 注册服务监听，拿到服务后由仓库负责与 Hook 侧同步配置。 */
class Ring1App : Application(), XposedServiceHelper.OnServiceListener {

    lateinit var repository: SettingsRepository
        private set

    lateinit var packs: PackRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = SettingsRepository(this)
        packs = PackRepository(this)
        XposedServiceHelper.registerListener(this)
    }

    override fun onServiceBind(service: XposedService) {
        repository.attachService(service)
    }

    override fun onServiceDied(service: XposedService) {
        repository.attachService(null)
    }
}
