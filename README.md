# 微信输入法音效（LSPosed 模块）

把微信输入法（WeType）的按键音效替换为华为小艺输入法内置的 **17 种音效**，也可以导入自己的音频或 **音效包（`.wxkbpack`）**，并提供一个基于 **Miuix（HyperOS 4 风格）**、带底部导航栏的设置界面来实时切换、导入导出与调节。

- 基于最新的 **libxposed API 102**（`io.github.libxposed:api:102.0.0`），适配 LSPosed v2.x。
- 面向 **微信输入法 4.0.5 (versionCode 1446)**，包名 `com.tencent.wetype`。
- 模块本身不重绘图标，使用 Android 默认机器人头（`@android:drawable/sym_def_app_icon`）。
- 设置界面使用 [Miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5（Compose），支持 OS4 玻璃顶栏、平滑圆角、Material You 配色与深色模式。

## 功能

| 功能 | 说明 |
|---|---|
| 音效切换 | 内置 17 种小艺输入法音效（提示音、敲杯、打字机、橡皮鸭、消音枪、机械键盘、默认按键、旋律按键等），点击即选中并试听 |
| 自定义音频 | 从文件选择器导入 `ogg / mp3 / wav / m4a` 等音频，限制 ≤ 2 MB、≤ 10 秒；可试听、可删除 |
| 音效包 | 内置「小艺输入法」音效包；支持导入/导出 `.wxkbpack` 音效包（ZIP：`manifest.json` + 音频文件），导入后可试听、选用、删除 |
| 底部导航栏 | 底部 Miuix OS4 玻璃导航栏，分为「音效」「音效包」「设置」三页 |
| 恢复原生 | 选择「原生按键音」即完全回退到微信输入法自带音效 |
| 音量倍率 | 20% – 200% 调节，实时作用于按键音 |
| 外观 | 颜色模式（跟随系统 / 浅色 / 深色 / Material You 取色）、平滑圆角、背景模糊（需设备支持 AGSL RuntimeShader） |
| 实时生效 | 通过 LSPosed Remote Preferences / Remote Files 通信，改设置无需重启微信输入法，下次按键立刻生效 |

设置界面里的所有改动会同时写入模块本地存储与微信输入法进程内的远程配置，输入法进程里的 Hook 读取远程配置决定播放哪个音频。

## 原理

微信输入法的按键音在 `com.tencent.wetype.plugin.hld.utils.n1` 里播放：

```java
private final void q3(Context context, int pathId, int stream, float volume)
```

它通过 `SoundPool.load(context.getAssets().openFd(...))` 加载 `assets/sound/key_press_*.wav`。
本模块 Hook 这个私有方法：

1. 拦截到调用后，读取远程配置里的 `sound_id`（内置音效 ID / `custom` / `original`）与 `volume_multiplier`；
2. 内置音效从模块 APK 的 `assets/sounds/<id>.ogg` 解出到目标应用 cache 目录；`custom` 时通过 `openRemoteFile("custom.audio")` 取出设置界面写入的自定义音频；
3. 用同样流类型、按倍率缩放后的音量的 `SoundPool` 播放选中音频；
4. 不再执行原来的 WAV 播放；`original` 或自定义播放出现任何异常时回退执行原方法，保证输入法仍能发声、不崩溃。

首次按键或更换音效后音频需要异步载入，载入完成后会立刻补播这一次按键音；之后按键即时发声。自定义音频每次导入/删除都会递增 `sound_rev`，Hook 侧据此丢弃缓存重新加载。

## 目录结构

```
.
├── .github/workflows/build.yml          # GitHub Actions 自动构建（release + debug）
├── keystore/
│   ├── wxkb-release.jks                 # Release 签名密钥（自签名，仓库内自带）
│   └── keystore.properties              # 签名配置，可用环境变量覆盖
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── assets/sounds/                   # 内置 17 个小艺输入法音效（OGG）
│   ├── java/com/wxkb/ring1sound/ModuleMain.java        # Hook 入口（Java，R8 混淆）
│   ├── kotlin/com/wxkb/ring1sound/
│   │   ├── MainActivity.kt              # Compose 设置界面宿主
│   │   ├── Ring1App.kt                  # Application，监听 LSPosed 服务绑定
│   │   ├── SettingsRepository.kt        # 本地 + 远程配置读写、作用域申请、音效包选用
│   │   ├── SoundCatalog.kt              # 17 种内置音效目录与限制常量
│   │   ├── PackRepository.kt            # 音效包解析、导入、导出、删除与内置音效包
│   │   ├── CustomImport.kt              # 自定义音频读取与校验（大小/时长）
│   │   ├── SoundPreview.kt              # 界面内试听（MediaPlayer）
│   │   └── ui/{Theme.kt,SettingsScreen.kt}  # 三页底部导航 + 音效/音效包/设置
│   ├── res/values{,-night,-v27,-night-v27}/themes.xml  # 启动窗口主题（跟随系统深浅色）
│   ├── res/values/strings.xml
│   └── resources/META-INF/xposed/
│       ├── java_init.list               # 入口类
│       ├── module.prop                  # minApiVersion=101 / targetApiVersion=102
│       └── scope.list                   # com.tencent.wetype
├── build.gradle.kts
├── settings.gradle.kts
└── gradle/libs.versions.toml
```

## 音效包格式（`.wxkbpack`）

音效包就是一个 ZIP，扩展名 `.wxkbpack`：

```
manifest.json
sounds/<soundId>.<ext>
```

`manifest.json` 示例：

```json
{
  "format": 1,
  "id": "celia",
  "name": "小艺输入法",
  "author": "华为小艺输入法",
  "description": "CeliaKeyboard 内置的 17 个键盘音效",
  "sounds": [
    {
      "id": "ring1",
      "title": "提示音 1",
      "category": "铃声",
      "file": "sounds/ring1.ogg",
      "durationMs": 300
    }
  ]
}
```

限制与校验：

- `id` 与每个音效 `id`：1–32 位小写字母、数字、下划线；`id` 不能是内置保留值 `builtin_celia`。
- 音效数量 1–64；单个音频 ≤ 3 MB、时长 ≤ 30 秒；整个包解压后 ≤ 20 MB。
- 支持 `ogg / mp3 / wav / m4a / flac / aac / opus`，导入时会用 `MediaMetadataRetriever` 校验可播放性。
- 音效包保存在应用私有目录 `filesDir/packs/<id>/`，选中某个音效时会复制为自定义音频并经 LSPosed Remote Files 同步给输入法进程。
- 内置音效包「小艺输入法（内置）」使用 APK 自带的 17 个音频；内置包也可以导出为 `.wxkbpack`。

## 使用

1. 安装构建出来的 `wxkb-ring1-sound-release.apk`（推荐，R8 优化 + 正式签名）；
2. 打开 LSPosed 管理器 → 模块 → 启用「微信输入法音效」；
3. 作用域勾选 **微信输入法**（`com.tencent.wetype`），或在模块设置页的「LSPosed → 作用域授权」里一键申请；
4. 强行停止微信输入法（或在 LSPosed 里点“重启应用”）；
5. 打开模块的「微信输入法音效」应用：在「音效」页选择内置音效或导入自定义音频；在「音效包」页导入 `.wxkbpack` 音效包并选择其中的音效，按键立即生效；
6. 若没生效，重启手机后再试。可在 LSPosed 日志里搜索 `WxkbRing1Sound` 查看 Hook 日志。

> 微信输入法设置里的“按键声音”开关、音量滑块仍然生效：关闭按键音后不会播放任何声音。
> 模块界面标题栏下方会显示与 LSPosed 的连接状态：未启用模块/未授权作用域时仍可在本机保存设置，连接成功后自动同步给输入法进程。

## 构建

推送到 GitHub 后，Actions 会自动执行 `.github/workflows/build.yml`，同时构建：

| 产物 | 说明 |
|---|---|
| `wxkb-ring1-sound-release.apk` | **Release**：R8 混淆/压缩、v2+v3 签名，可直接安装（约 1.5MB，内含 17 个 OGG、Compose/Miuix 界面与音效包功能） |
| `wxkb-ring1-sound-debug.apk` | Debug：不混淆、debug 签名，便于排查问题 |

推送 `v*` 标签（如 `git tag v1.3.0 && git push origin v1.3.0`）时，CI 还会自动创建 GitHub Release 并上传 release APK。

本地构建需要 JDK 21、Android SDK Platform 37.2 与 Build-Tools 37.0.0：

```bash
./gradlew assembleRelease   # 产物：app/build/outputs/apk/release/app-release.apk
./gradlew assembleDebug
```

### 工具链版本

- Gradle 9.6.0、AGP 9.5.3（AGP 内置 Kotlin，配合 `org.jetbrains.kotlin.plugin.compose` 2.5.0）
- `compileSdk 37.2` / `targetSdk 37` / `minSdk 26`
- Miuix `0.9.5-rc08`（`miuix-ui-android`、`miuix-preference-android`、`miuix-glass-android`、`miuix-icons-symbol-android`）

### 签名说明

Release 包使用 `keystore/wxkb-release.jks`（RSA 4096、有效期 30 年、自签名）签名，配置写在
`keystore/keystore.properties` 中，CI 与本地构建都可直接用。若不想把密钥放在仓库里，可在
GitHub Actions 里配置同名环境变量覆盖：`RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、
`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`。

> 由于签名不同，从 debug 版切换过来时需要先卸载旧模块（在 LSPosed 里先停用也可以），再安装 release 版。

## 说明

- 仅适配微信输入法 4.0.5 (1446)。输入法更新后类名/方法名可能变化，需要重新确认 Hook 点。
- 没有做额外图标，沿用 Android 默认图标。
- 设置界面的配置键与 Hook 侧共享：`sound_id`、`custom_name`、`volume_multiplier`、`sound_rev`、`custom.audio`（远程文件），组名 `config`，与 `META-INF/xposed/scope.list` 中的目标包一致；`selected_pack` / `selected_pack_sound` 仅用于界面高亮当前选中的音效包音效。
- 从音效包选择音效时，会复用「自定义音频」通道（`sound_id=custom` + `custom.audio`），因此 Hook 侧无需改动即可播放任意导入的音效包音频。
