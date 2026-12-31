# 微信输入法 Ring1 音效（LSPosed 模块）

把微信输入法（WeType）的按键音效替换为华为小艺输入法里的 `ring1.ogg`。

- 基于最新的 **libxposed API 102**（`io.github.libxposed:api:102.0.0`），适配 LSPosed v2.x。
- 面向 **微信输入法 4.0.5 (versionCode 1446)**，包名 `com.tencent.wetype`。
- 模块本身不重绘图标，使用 Android 默认机器人头（`@android:drawable/sym_def_app_icon`）。

## 原理

微信输入法的按键音在 `com.tencent.wetype.plugin.hld.utils.n1` 里播放：

```java
private final void q3(Context context, int pathId, int stream, float volume)
```

它通过 `SoundPool.load(context.getAssets().openFd(...))` 加载 `assets/sound/key_press_*.wav`。
本模块 Hook 这个私有方法：

1. 拦截到调用后，从模块 APK 的 `assets/ring1.ogg` 解出到目标应用 cache 目录；
2. 用同样流类型、同样音量的 `SoundPool` 播放 `ring1.ogg`；
3. 不再执行原来的 WAV 播放；
4. 如果自定义播放出现任何异常，则回退执行原方法，保证输入法仍能发声、不崩溃。

首次按键时音频需要异步载入，载入完成后会立刻补播这一次按键音；之后按键即时发声。

## 目录结构

```
.
├── .github/workflows/build.yml          # GitHub Actions 自动构建（release + debug）
├── keystore/
│   ├── wxkb-release.jks                 # Release 签名密钥（自签名，仓库内自带）
│   └── keystore.properties              # 签名配置，可用环境变量覆盖
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── assets/ring1.ogg                 # 内置音效
│   ├── java/com/wxkb/ring1sound/ModuleMain.java
│   ├── res/values/strings.xml
│   └── resources/META-INF/xposed/
│       ├── java_init.list               # 入口类
│       ├── module.prop                  # minApiVersion=101 / targetApiVersion=102
│       └── scope.list                   # com.tencent.wetype
├── build.gradle.kts
├── settings.gradle.kts
└── gradle/libs.versions.toml
```

## 使用

1. 安装构建出来的 `wxkb-ring1-sound-release.apk`（推荐，R8 优化 + 正式签名）；
2. 打开 LSPosed 管理器 → 模块 → 启用「微信输入法 Ring1 音效」；
3. 作用域勾选 **微信输入法**（`com.tencent.wetype`），如未自动勾选请手动添加；
4. 强行停止微信输入法（或在 LSPosed 里点“重启应用”），重新调用键盘即可；
5. 若没生效，重启手机后再试。可在 LSPosed 日志里搜索 `WxkbRing1Sound` 查看 Hook 日志。

> 微信输入法设置里的“按键声音”开关、音量滑块仍然生效：关闭按键音后不会播放任何声音。

## 构建

推送到 GitHub 后，Actions 会自动执行 `.github/workflows/build.yml`，同时构建：

| 产物 | 说明 |
|---|---|
| `wxkb-ring1-sound-release.apk` | **Release**：R8 混淆/压缩、资源裁剪、v2+v3 签名，可直接安装（约 22KB） |
| `wxkb-ring1-sound-debug.apk` | Debug：不混淆、debug 签名，便于排查问题 |

推送 `v*` 标签（如 `git tag v1.0.1 && git push origin v1.0.1`）时，CI 还会自动创建 GitHub Release 并上传 release APK。

本地构建需要 JDK 21、Android SDK Platform 37.0 与 Build-Tools 37.0.0：

```bash
./gradlew assembleRelease   # 产物：app/build/outputs/apk/release/app-release.apk
./gradlew assembleDebug
```

### 签名说明

Release 包使用 `keystore/wxkb-release.jks`（RSA 4096、有效期 30 年、自签名）签名，配置写在
`keystore/keystore.properties` 中，CI 与本地构建都可直接用。若不想把密钥放在仓库里，可在
GitHub Actions 里配置同名环境变量覆盖：`RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、
`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`。

> 由于签名不同，从 debug 版切换过来时需要先卸载旧模块（在 LSPosed 里先停用也可以），再安装 release 版。

## 说明

- 仅适配微信输入法 4.0.5 (1446)。输入法更新后类名/方法名可能变化，需要重新确认 Hook 点。
- 没有做额外图标，沿用 Android 默认图标。
