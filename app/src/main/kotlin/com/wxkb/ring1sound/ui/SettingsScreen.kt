package com.wxkb.ring1sound.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wxkb.ring1sound.AppSettings
import com.wxkb.ring1sound.CustomImport
import com.wxkb.ring1sound.PackRepository
import com.wxkb.ring1sound.SettingsRepository
import com.wxkb.ring1sound.SoundCatalog
import com.wxkb.ring1sound.SoundOption
import com.wxkb.ring1sound.SoundPack
import com.wxkb.ring1sound.SoundPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Export
import top.yukonga.miuix.kmp.icon.symbol.FilePackage
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Sound
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.roundToInt

private sealed interface DialogState {
    data class Message(val title: String, val body: String) : DialogState
}

private val colorModeGroups: List<List<Pair<ColorSchemeMode, String>>> = listOf(
    listOf(
        ColorSchemeMode.System to "跟随系统",
        ColorSchemeMode.Light to "浅色",
        ColorSchemeMode.Dark to "深色",
    ),
    listOf(
        ColorSchemeMode.MonetSystem to "动态取色 · 跟随系统",
        ColorSchemeMode.MonetLight to "动态取色 · 浅色",
        ColorSchemeMode.MonetDark to "动态取色 · 深色",
    ),
)

private val tabTitles = listOf("音效", "音效包", "设置")

private fun cardModifier(): Modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)

private fun sanitizeFileName(name: String): String {
    val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.')
    return cleaned.ifEmpty { "soundpack" }
}

@Composable
fun SettingsScreen(
    repository: SettingsRepository,
    packs: PackRepository,
    versionName: String,
    modifier: Modifier = Modifier,
) {
    val settings by repository.settings.collectAsState()
    val connected by repository.connected.collectAsState()
    val framework by repository.frameworkInfo.collectAsState()
    val scope by repository.scope.collectAsState()
    val packList by packs.packs.collectAsState()

    val context = LocalContext.current
    val preview = remember { SoundPreview(context) }
    DisposableEffect(preview) {
        onDispose { preview.release() }
    }
    val coroutineScope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var messageDialog by remember { mutableStateOf<DialogState.Message?>(null) }
    var showMessageDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var packToDelete by remember { mutableStateOf<SoundPack?>(null) }
    var exportPack by remember { mutableStateOf<SoundPack?>(null) }

    fun showMessage(title: String, body: String) {
        messageDialog = DialogState.Message(title, body)
        showMessageDialog = true
    }

    val previewSound: (String) -> Unit = { id ->
        when (id) {
            SoundCatalog.SOUND_ORIGINAL -> Unit
            SoundCatalog.SOUND_CUSTOM -> preview.playFile(repository.customAudioFile())
            else -> preview.playAsset(id)
        }
    }

    val previewPackSound: (SoundPack, SoundOption) -> Unit = { pack, sound ->
        if (pack.builtin) {
            preview.playAsset(sound.id)
        } else {
            preview.playFile(packs.audioFile(pack.id, sound.id))
        }
    }

    val selectPackSound: (SoundPack, SoundOption) -> Unit = { pack, sound ->
        if (pack.builtin) {
            repository.setSoundId(sound.id)
            preview.playAsset(sound.id)
        } else {
            val file = packs.audioFile(pack.id, sound.id)
            if (file == null) {
                showMessage("找不到音效文件", "该音效的音频文件可能已被移除，请尝试重新导入音效包。")
            } else {
                val connectedNow = repository.connected.value
                coroutineScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        repository.selectPackSound(pack.id, pack.name, sound, file)
                    }
                    if (saved) {
                        preview.playFile(file)
                        if (!connectedNow) {
                            showMessage("已保存到本机", "当前尚未连接 LSPosed，所选音效会在框架服务可用后自动同步到微信输入法。")
                        }
                    } else if (connectedNow) {
                        showMessage("同步失败", "音效已保存到本机，但写入 LSPosed 共享文件失败，请确认框架服务正常后重试。")
                    } else {
                        showMessage("保存失败", "无法保存所选音效，请检查设备存储空间后重试。")
                    }
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val audio = CustomImport.readAudio(context, uri)
                val connectedNow = repository.connected.value
                val saved = repository.importCustom(audio.bytes, audio.name)
                if (saved) {
                    repository.customAudioFile()?.let { preview.playFile(it) }
                    if (!connectedNow) {
                        showMessage("已保存到本机", "当前尚未连接 LSPosed，自定义音频会在框架服务可用后自动同步到微信输入法。")
                    }
                } else if (connectedNow) {
                    showMessage("同步失败", "自定义音频已保存到本机，但写入 LSPosed 共享文件失败，请确认框架服务正常后重新导入。")
                } else {
                    showMessage("保存失败", "无法保存自定义音频，请检查设备存储空间后重试。")
                }
            } catch (e: IllegalArgumentException) {
                showMessage("无法导入", e.message ?: "无法识别所选音频文件")
            } catch (t: Throwable) {
                showMessage("无法导入", t.message ?: "读取音频文件时发生错误")
            }
        }
    }

    val packPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    val pack = withContext(Dispatchers.IO) { packs.importPack(uri) }
                    showMessage(
                        "已导入音效包",
                        "「${pack.name}」已导入，共 ${pack.sounds.size} 个音效，可在下方列表中选择使用。",
                    )
                } catch (e: IllegalArgumentException) {
                    showMessage("无法导入音效包", e.message ?: "音效包格式不正确")
                } catch (t: Throwable) {
                    showMessage("无法导入音效包", t.message ?: "读取音效包时发生错误")
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PackRepository.MIME_TYPE),
    ) { uri ->
        val pack = exportPack
        exportPack = null
        if (uri != null && pack != null) {
            coroutineScope.launch {
                val ok = withContext(Dispatchers.IO) { packs.exportPack(pack, uri) }
                if (ok) {
                    showMessage(
                        "已导出音效包",
                        "「${pack.name}」已导出为 .${PackRepository.PACK_EXTENSION} 文件。",
                    )
                } else {
                    showMessage("导出失败", "无法写入所选位置，请重试。")
                }
            }
        }
    }

    fun requestExport(pack: SoundPack) {
        exportPack = pack
        exportLauncher.launch(
            "${sanitizeFileName(pack.name)}.${PackRepository.PACK_EXTENSION}",
        )
    }

    val runtimeShaderSupported = isRuntimeShaderSupported()
    val blurActive = settings.blurEnabled && runtimeShaderSupported
    val surface = MiuixTheme.colorScheme.surface

    val pageBackdrop = if (blurActive) rememberLayerBackdrop() else null
    val bodyBackdrop = if (blurActive) rememberLayerBackdrop(backgroundColor = surface) else null
    val scroll = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    LaunchedEffect(tab) {
        listState.scrollToItem(0)
    }

    val navItems = remember {
        listOf(
            GlassNavigationItem(icon = MiuixIcons.Symbol.Sound.toImageVector(), label = tabTitles[0]),
            GlassNavigationItem(icon = MiuixIcons.Symbol.FilePackage.toImageVector(), label = tabTitles[1]),
            GlassNavigationItem(icon = MiuixIcons.Symbol.Settings.toImageVector(), label = tabTitles[2]),
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            GlassNavigationBar(
                items = navItems,
                selectedIndex = tab,
                onSelect = { tab = it },
                backdrop = bodyBackdrop,
                capsuleMaxWidth = GlassNavigationBarDefaults.maxWidth(navItems.size),
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        },
    ) { outer ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier),
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    GlassTopAppBar(
                        title = tabTitles[tab],
                        isContentScrolled = listState.canScrollBackward,
                        scrollBehavior = scroll,
                        backdrop = bodyBackdrop,
                        progressiveBlur = blurActive,
                    )
                },
            ) { inner ->
                val bottomInset = outer.calculateBottomPadding() + inner.calculateBottomPadding()
                val topInset = outer.calculateTopPadding() + inner.calculateTopPadding()
                val contentPadding = PaddingValues(
                    top = topInset,
                    bottom = bottomInset + 12.dp,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (bodyBackdrop != null) {
                                Modifier.layerBackdrop(bodyBackdrop)
                            } else {
                                Modifier.background(surface)
                            },
                        ),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 840.dp)
                            .overScrollVertical()
                            .nestedScroll(scroll.nestedScrollConnection)
                            .consumeWindowInsets(inner),
                        overscrollEffect = null,
                        contentPadding = contentPadding,
                    ) {
                        when (tab) {
                            0 -> {
                                item(key = "title_sound") { SmallTitle(text = "音效方案") }
                                item(key = "card_sound") {
                                    SoundCard(
                                        settings = settings,
                                        hasCustom = settings.customName.isNotBlank(),
                                        onSelect = { id ->
                                            repository.setSoundId(id)
                                            previewSound(id)
                                        },
                                        onPreview = previewSound,
                                    )
                                }

                                item(key = "title_custom") { SmallTitle(text = "自定义音效") }
                                item(key = "card_custom") {
                                    CustomCard(
                                        settings = settings,
                                        hasCustom = settings.customName.isNotBlank(),
                                        onPick = { picker.launch(arrayOf("audio/*")) },
                                        onPreview = { previewSound(SoundCatalog.SOUND_CUSTOM) },
                                        onDelete = { showDeleteDialog = true },
                                    )
                                }

                                item(key = "title_playback") { SmallTitle(text = "播放调节") }
                                item(key = "card_playback") {
                                    PlaybackCard(
                                        volumeScale = settings.volumeScale,
                                        onCommit = repository::setVolumeScale,
                                    )
                                }
                            }

                            1 -> {
                                item(key = "title_packs") { SmallTitle(text = "音效包") }
                                item(key = "card_pack_import") {
                                    Card(modifier = cardModifier()) {
                                        ArrowPreference(
                                            title = "导入音效包",
                                            summary = "选择 .${PackRepository.PACK_EXTENSION} 文件（ZIP 格式，包含 manifest.json 与音频文件）",
                                            onClick = { packPicker.launch(arrayOf("*/*")) },
                                        )
                                    }
                                }
                                packList.forEach { pack ->
                                    item(key = "pack_title_${pack.id}") {
                                        SmallTitle(text = pack.name)
                                    }
                                    item(key = "pack_card_${pack.id}") {
                                        PackCard(
                                            pack = pack,
                                            settings = settings,
                                            onSelect = { sound -> selectPackSound(pack, sound) },
                                            onPreview = { sound -> previewPackSound(pack, sound) },
                                            onExport = { requestExport(pack) },
                                            onDelete = { packToDelete = pack },
                                        )
                                    }
                                }
                            }

                            else -> {
                                item(key = "title_status") { SmallTitle(text = "LSPosed") }
                                item(key = "card_status") {
                                    StatusCard(
                                        connected = connected,
                                        framework = framework,
                                        scope = scope,
                                        onRequestScope = repository::requestScope,
                                    )
                                }

                                item(key = "title_appearance") { SmallTitle(text = "外观") }
                                item(key = "card_appearance") {
                                    AppearanceCard(
                                        settings = settings,
                                        blurActive = blurActive,
                                        runtimeShaderSupported = runtimeShaderSupported,
                                        page = pageBackdrop,
                                        onColorMode = repository::setColorMode,
                                        onSmoothCorners = repository::setSmoothCorners,
                                        onBlur = repository::setBlurEnabled,
                                    )
                                }

                                item(key = "title_about") { SmallTitle(text = "关于") }
                                item(key = "card_about") {
                                    AboutCard(versionName = versionName)
                                }
                            }
                        }
                    }
                }
            }
        }

        val message = messageDialog
        GlassDialog(
            show = showMessageDialog,
            title = message?.title,
            summary = message?.body,
            backdrop = pageBackdrop,
            onDismissRequest = { showMessageDialog = false },
            onDismissFinished = {
                if (!showMessageDialog) messageDialog = null
            },
        ) {
            GlassDialogButton(
                onClick = { showMessageDialog = false },
                role = GlassDialogButtonRole.Primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                Text(text = "知道了", style = MiuixTheme.textStyles.button)
            }
        }

        GlassDialog(
            show = showDeleteDialog,
            title = "删除自定义音频？",
            summary = "删除后无法再使用该自定义音效；若当前正在使用，会自动切回提示音 1。",
            backdrop = pageBackdrop,
            onDismissRequest = { showDeleteDialog = false },
            onDismissFinished = {},
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = { showDeleteDialog = false },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "取消", style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = {
                        repository.removeCustom()
                        showDeleteDialog = false
                    },
                    role = GlassDialogButtonRole.Destructive,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "删除", style = MiuixTheme.textStyles.button)
                }
            }
        }

        val deletingPack = packToDelete
        GlassDialog(
            show = deletingPack != null,
            title = "删除音效包？",
            summary = if (deletingPack != null) {
                "将删除「${deletingPack.name}」及其 ${deletingPack.sounds.size} 个音效。若当前正在使用该音效包，会切回提示音 1。"
            } else {
                ""
            },
            backdrop = pageBackdrop,
            onDismissRequest = { packToDelete = null },
            onDismissFinished = {},
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = { packToDelete = null },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "取消", style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = {
                        val target = deletingPack
                        packToDelete = null
                        if (target != null) {
                            coroutineScope.launch {
                                withContext(Dispatchers.IO) {
                                    packs.deletePack(target.id)
                                    repository.onPackRemoved(target.id)
                                }
                                preview.stop()
                            }
                        }
                    },
                    role = GlassDialogButtonRole.Destructive,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = "删除", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    connected: Boolean,
    framework: String,
    scope: List<String>,
    onRequestScope: () -> Unit,
) {
    Card(modifier = cardModifier()) {
        BasicComponent(
            title = if (connected) "已连接 LSPosed" else "未连接 LSPosed",
            summary = if (connected) {
                "$framework · 修改设置后会实时同步到微信输入法"
            } else {
                "请在 LSPosed 管理器中启用本模块并勾选「微信输入法」。未连接时设置暂存本机，连接后自动同步。"
            },
        )
        if (connected) {
            val authorized = scope.contains(SettingsRepository.WeTypePackage)
            ArrowPreference(
                title = "作用域授权",
                summary = if (authorized) {
                    "已授权：微信输入法（${SettingsRepository.WeTypePackage}）"
                } else {
                    "尚未授权微信输入法，点击在 LSPosed 中确认作用域"
                },
                onClick = onRequestScope,
            )
        }
    }
}

@Composable
private fun SoundCard(
    settings: AppSettings,
    hasCustom: Boolean,
    onSelect: (String) -> Unit,
    onPreview: (String) -> Unit,
) {
    Card(modifier = cardModifier()) {
        Column(modifier = Modifier.selectableGroup()) {
            val originalSelected = settings.soundId == SoundCatalog.SOUND_ORIGINAL
            RadioButtonPreference(
                title = "原生按键音",
                summary = "使用微信输入法自带音效，不做替换",
                selected = originalSelected,
                onClick = { onSelect(SoundCatalog.SOUND_ORIGINAL) },
                modifier = Modifier.semantics { this.selected = originalSelected },
            )

            if (hasCustom) {
                val customSelected = settings.soundId == SoundCatalog.SOUND_CUSTOM
                RadioButtonPreference(
                    title = "自定义音频",
                    summary = settings.customName.ifBlank { "已导入自定义音频" },
                    selected = customSelected,
                    onClick = { onSelect(SoundCatalog.SOUND_CUSTOM) },
                    modifier = Modifier.semantics { this.selected = customSelected },
                    endActions = {
                        IconButton(onClick = { onPreview(SoundCatalog.SOUND_CUSTOM) }) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                                contentDescription = "试听自定义音频",
                            )
                        }
                    },
                )
            }

            SoundCatalog.builtIn.forEach { option ->
                SoundRow(
                    option = option,
                    selected = settings.soundId == option.id,
                    onSelect = { onSelect(option.id) },
                    onPreview = { onPreview(option.id) },
                )
            }
        }
    }
}

@Composable
private fun SoundRow(
    option: SoundOption,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
) {
    RadioButtonPreference(
        title = option.title,
        summary = option.summary,
        selected = selected,
        onClick = onSelect,
        modifier = Modifier.semantics { this.selected = selected },
        endActions = {
            IconButton(onClick = onPreview) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                    contentDescription = "试听${option.title}",
                )
            }
        },
    )
}

@Composable
private fun PackCard(
    pack: SoundPack,
    settings: AppSettings,
    onSelect: (SoundOption) -> Unit,
    onPreview: (SoundOption) -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = cardModifier()) {
        BasicComponent(
            title = pack.name,
            summary = buildString {
                if (pack.author.isNotBlank()) append(pack.author).append(" · ")
                append("${pack.sounds.size} 个音效")
                if (pack.description.isNotBlank()) append('\n').append(pack.description)
            },
            endActions = {
                IconButton(onClick = onExport) {
                    Icon(
                        imageVector = MiuixIcons.Symbol.Export.toImageVector(),
                        contentDescription = "导出音效包 ${pack.name}",
                    )
                }
                if (!pack.builtin) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Delete.toImageVector(),
                            contentDescription = "删除音效包 ${pack.name}",
                        )
                    }
                }
            },
        )
        Column(modifier = Modifier.selectableGroup()) {
            pack.sounds.forEach { sound ->
                val selected = if (pack.builtin) {
                    settings.soundId == sound.id && settings.selectedPack.isEmpty()
                } else {
                    settings.soundId == SoundCatalog.SOUND_CUSTOM &&
                        settings.selectedPack == pack.id &&
                        settings.selectedPackSound == sound.id
                }
                RadioButtonPreference(
                    title = sound.title,
                    summary = sound.summary,
                    selected = selected,
                    onClick = { onSelect(sound) },
                    modifier = Modifier.semantics { this.selected = selected },
                    endActions = {
                        IconButton(onClick = { onPreview(sound) }) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                                contentDescription = "试听${sound.title}",
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CustomCard(
    settings: AppSettings,
    hasCustom: Boolean,
    onPick: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = cardModifier()) {
        ArrowPreference(
            title = if (hasCustom) "更换自定义音频" else "导入自定义音频",
            summary = "支持 ogg / mp3 / wav / m4a / flac，单个文件不超过 2 MB、时长不超过 10 秒",
            onClick = onPick,
        )
        if (hasCustom) {
            BasicComponent(
                title = "当前自定义音频",
                summary = settings.customName +
                    if (settings.soundId == SoundCatalog.SOUND_CUSTOM) " · 正在使用" else "",
                endActions = {
                    IconButton(onClick = onPreview) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Play.toImageVector(),
                            contentDescription = "试听当前自定义音频",
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.Delete.toImageVector(),
                            contentDescription = "删除自定义音频",
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun PlaybackCard(
    volumeScale: Float,
    onCommit: (Float) -> Unit,
) {
    var draft by remember(volumeScale) { mutableStateOf(volumeScale) }
    Card(modifier = cardModifier()) {
        SliderPreference(
            title = "音量倍率",
            summary = "在微信输入法按键音原有音量的基础上按比例缩放",
            value = draft,
            valueRange = SettingsRepository.MIN_VOLUME..SettingsRepository.MAX_VOLUME,
            steps = 17,
            valueText = "${(draft * 100).roundToInt()}%",
            onValueChange = { draft = it },
            onValueChangeFinished = { onCommit(draft) },
        )
    }
}

@Composable
private fun AppearanceCard(
    settings: AppSettings,
    blurActive: Boolean,
    runtimeShaderSupported: Boolean,
    page: LayerBackdrop?,
    onColorMode: (ColorSchemeMode) -> Unit,
    onSmoothCorners: (Boolean) -> Unit,
    onBlur: (Boolean) -> Unit,
) {
    val entries = remember(settings.colorMode) {
        colorModeGroups.map { group ->
            DropdownEntry(
                items = group.map { (mode, label) ->
                    DropdownItem(
                        text = label,
                        selected = mode == settings.colorMode,
                        onClick = { onColorMode(mode) },
                    )
                },
            )
        }
    }
    Card(modifier = cardModifier()) {
        GlassDropdownPreference(
            entries = entries,
            title = "颜色模式",
            backdrop = page,
            collapseOnSelection = true,
        )

        val unsupportedReason = if (runtimeShaderSupported) null else "当前设备不支持 AGSL 着色器，无法启用"
        SwitchPreference(
            title = "平滑圆角",
            summary = unsupportedReason ?: "使用 Miuix 连续圆角绘制卡片与控件",
            checked = settings.smoothCorners && runtimeShaderSupported,
            enabled = runtimeShaderSupported,
            onCheckedChange = onSmoothCorners,
        )
        SwitchPreference(
            title = "背景模糊",
            summary = unsupportedReason ?: "顶栏、底栏与弹出层采样背景内容并进行模糊",
            checked = blurActive,
            enabled = runtimeShaderSupported,
            onCheckedChange = onBlur,
        )
    }
}

@Composable
private fun AboutCard(versionName: String) {
    Card(modifier = cardModifier()) {
        BasicComponent(
            title = "音效来源",
            summary = "华为小艺输入法（CeliaKeyboard）内置的 17 个 OGG 键盘音效，并支持导入 .wxkbpack 音效包",
        )
        BasicComponent(
            title = "适用版本",
            summary = "微信输入法 4.0.5 (1446) · ${SettingsRepository.WeTypePackage}",
        )
        BasicComponent(
            title = "模块版本",
            summary = "v$versionName · libxposed API 102",
        )
    }
}
