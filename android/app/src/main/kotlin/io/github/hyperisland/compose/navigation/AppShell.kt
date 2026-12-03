package io.github.hyperisland.compose.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.BuildConfig
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.BarBackdropContent
import io.github.hyperisland.compose.component.BarBlurHost
import io.github.hyperisland.compose.component.LocalRootBottomBarPadding
import io.github.hyperisland.compose.component.LiquidGlassNavigationBar
import io.github.hyperisland.compose.component.LAYER_EXIT_DURATION
import io.github.hyperisland.compose.component.NoticeDialogHost
import io.github.hyperisland.compose.component.PredictiveNavigationBackHandler
import io.github.hyperisland.compose.component.PredictiveNavigationBackdrop
import io.github.hyperisland.compose.component.PredictiveNavigationLayer
import io.github.hyperisland.compose.component.UpdateDialogHost
import io.github.hyperisland.compose.component.UpdateDialogState
import io.github.hyperisland.compose.component.barBackdrop
import io.github.hyperisland.compose.component.navigationBarBlur
import io.github.hyperisland.compose.component.predictiveNavigationBackground
import io.github.hyperisland.compose.component.rememberPredictiveNavigationLayerState
import io.github.hyperisland.compose.component.requiresBackdropCapture
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.InstalledApp
import io.github.hyperisland.compose.data.channel.BatchChannelTarget
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.compose.data.rememberLongPreference
import io.github.hyperisland.compose.page.AppsPage
import io.github.hyperisland.compose.page.AboutPage
import io.github.hyperisland.compose.page.ChangelogPage
import io.github.hyperisland.compose.page.DonorsPage
import io.github.hyperisland.compose.page.apps.NotificationChannelsPage
import io.github.hyperisland.compose.page.apps.channel.ChannelEditorPage
import io.github.hyperisland.compose.page.apps.channel.BatchChannelSettingsPage
import io.github.hyperisland.compose.page.apps.MediaNotificationPage
import io.github.hyperisland.compose.page.apps.ToastSettingsPage
import io.github.hyperisland.compose.page.apps.toast.BatchToastSettingsPage
import io.github.hyperisland.compose.page.home.OverviewPage
import io.github.hyperisland.compose.page.home.rememberHomeOverviewState
import io.github.hyperisland.compose.page.onboarding.OnboardingPage
import io.github.hyperisland.compose.page.SettingsDetail
import io.github.hyperisland.pet.CatDenPage
import io.github.hyperisland.pet.CatDenSettings
import io.github.hyperisland.pet.PetModelsPage
import io.github.hyperisland.compose.page.SettingsPage
import io.github.hyperisland.compose.page.settings.HideBehaviorPage
import io.github.hyperisland.compose.page.settings.appearance.AppearancePage
import io.github.hyperisland.compose.page.settings.appearance.SoftGlassSceneBrightnessPage
import io.github.hyperisland.compose.page.settings.IslandMaterialPage
import io.github.hyperisland.compose.page.settings.DefaultConfigPage
import io.github.hyperisland.compose.page.settings.AiConfigPage
import io.github.hyperisland.compose.page.settings.BackupRestorePage
import io.github.hyperisland.compose.page.settings.BlurEffectSettingsPage
import io.github.hyperisland.compose.page.settings.DebugToolsPage
import io.github.hyperisland.compose.page.settings.FilterRulesPage
import io.github.hyperisland.compose.page.settings.IslandOtherPage
import io.github.hyperisland.compose.page.settings.KeepIslandPage
import io.github.hyperisland.compose.page.settings.extensions.MoreIslandsPage
import io.github.hyperisland.compose.page.settings.PrivacyIslandPage
import io.github.hyperisland.compose.page.settings.MiscPage
import io.github.hyperisland.compose.page.settings.PresetConfigPage
import io.github.hyperisland.compose.page.settings.ReferencesPage
import io.github.hyperisland.compose.page.settings.ThemeSettingsPage
import io.github.hyperisland.compose.page.settings.WallpaperSettingsPage
import io.github.hyperisland.compose.page.settings.extensions.BluetoothIslandPage
import io.github.hyperisland.compose.page.settings.extensions.ChargeIslandPage
import io.github.hyperisland.compose.page.settings.extensions.DownloadManagerHookPage
import io.github.hyperisland.compose.page.settings.extensions.FaceUnlockIslandPage
import io.github.hyperisland.compose.page.settings.extensions.HeartRateIslandPage
import io.github.hyperisland.compose.page.settings.extensions.HookExtensionDetail
import io.github.hyperisland.compose.page.settings.extensions.HookExtensionPage
import io.github.hyperisland.compose.page.settings.extensions.homeassistant.HomeAssistantPage
import io.github.hyperisland.compose.page.settings.extensions.LockscreenNegativePage
import io.github.hyperisland.compose.page.settings.extensions.MusicIslandSpectrumPage
import io.github.hyperisland.compose.page.settings.extensions.ScreenRecorderHookPage
import io.github.hyperisland.compose.page.settings.extensions.ScreenshotHookPage
import io.github.hyperisland.compose.page.settings.extensions.SecurityCenterHookPage
import io.github.hyperisland.compose.page.settings.extensions.SystemSettingsHookPage
import io.github.hyperisland.compose.page.settings.extensions.SystemUiHookPage
import io.github.hyperisland.compose.page.settings.extensions.ExtensionSettingsDetail
import io.github.hyperisland.compose.page.settings.extensions.XmsfHookPage
import io.github.hyperisland.compose.service.UpdateService
import io.github.hyperisland.compose.service.AppNotice
import io.github.hyperisland.compose.service.HubClient
import io.github.hyperisland.compose.service.NoticeService
import io.github.hyperisland.compose.theme.DEFAULT_PREDICTIVE_BACK_TRANSLATION_PERCENT
import io.github.hyperisland.compose.theme.LocalNavigationBarGlassSettings
import io.github.hyperisland.compose.theme.PREF_PREDICTIVE_BACK_MAX_TRANSLATION
import io.github.hyperisland.compose.theme.NavigationBarStyle
import io.github.hyperisland.compose.theme.isGlassEnabled
import io.github.hyperisland.compose.theme.rememberNavigationBarStyle
import io.github.hyperisland.compose.theme.uiGlassMaterial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.FloatingToolbarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Pet
import top.yukonga.miuix.kmp.icon.symbol.Settings

private enum class RootDestination(@StringRes val title: Int, val icon: ImageVector) {
    Home(R.string.nav_home, MiuixIcons.Symbol.HomeScreen.imageVector),
    Apps(R.string.nav_apps, MiuixIcons.Symbol.GridView.imageVector),
    Den(R.string.cat_den_title, MiuixIcons.Symbol.Pet.imageVector),
    Settings(R.string.nav_settings, MiuixIcons.Symbol.Settings.imageVector),
    About(R.string.about, MiuixIcons.Symbol.Info.imageVector),
}

private enum class ThemeSubpage { BlurEffects, Wallpaper }

@Composable
internal fun HyperIslandApp(
    prefs: FlutterPrefsRepository,
    presetImportId: String?,
    onPresetImportOpened: (String) -> Unit,
) {
    val context = LocalContext.current
    val denInBottomBar by rememberBooleanPreference(
        prefs, CatDenSettings.SHOW_IN_BOTTOM_BAR, CatDenSettings.SHOW_IN_BOTTOM_BAR_DEFAULT,
    )
    val destinations = remember(denInBottomBar) {
        RootDestination.entries.filter { it != RootDestination.Den || denInBottomBar }
    }
    var lastRootDestination by rememberSaveable { mutableStateOf(RootDestination.Home) }
    // A pager must keep the same page count and content for the lifetime of its layout.
    val pagerState = key(denInBottomBar) {
        val initialPage = destinations.indexOf(lastRootDestination).takeIf { it >= 0 }
            ?: destinations.indexOf(RootDestination.Settings)
        rememberPagerState(initialPage = initialPage, pageCount = { destinations.size })
    }
    val pagerScope = key(denInBottomBar) { rememberCoroutineScope() }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            destinations.getOrNull(page)?.let { lastRootDestination = it }
        }
    }
    var appsSelectedMode by remember { mutableIntStateOf(0) }
    val homeOverviewState = rememberHomeOverviewState(prefs)
    val scope = rememberCoroutineScope()
    val rootSnackbarState = remember { SnackbarHostState() }
    val alreadyLatestMessage = stringResource(R.string.already_latest)
    var updateDialogState by remember { mutableStateOf<UpdateDialogState?>(null) }
    var notice by remember { mutableStateOf<AppNotice?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    val navigationBarStyle = rememberNavigationBarStyle(prefs)
    val navigationBarGlass = LocalNavigationBarGlassSettings.current
    val navigationBarGlassEnabled = isGlassEnabled(navigationBarGlass)
    val predictiveBackMaxTranslation = rememberLongPreference(
        prefs,
        PREF_PREDICTIVE_BACK_MAX_TRANSLATION,
        DEFAULT_PREDICTIVE_BACK_TRANSLATION_PERCENT,
    )
    var visibleDetail by remember { mutableStateOf<SettingsDetail?>(null) }
    var visibleChannelApp by remember { mutableStateOf<InstalledApp?>(null) }
    var visibleToastApp by remember { mutableStateOf<InstalledApp?>(null) }
    var detailShown by remember { mutableStateOf(false) }
    var mediaShown by remember { mutableStateOf(false) }
    var visibleChannelEditor by remember { mutableStateOf<io.github.hyperisland.compose.data.NotificationChannelInfo?>(null) }
    var batchChannelTarget by remember { mutableStateOf<BatchChannelTarget?>(null) }
    var batchToastPackages by remember { mutableStateOf<Set<String>?>(null) }
    var materialShown by remember { mutableStateOf(false) }
    var sceneBrightnessShown by remember { mutableStateOf(false) }
    var themeSubpage by remember { mutableStateOf(ThemeSubpage.Wallpaper) }
    var themeSubpageShown by remember { mutableStateOf(false) }
    var petModelsShown by remember { mutableStateOf(false) }
    var renderedPetModels by remember { mutableStateOf(false) }
    var denOpensOnSettings by remember { mutableStateOf(false) }
    var extensionDetail by remember { mutableStateOf<HookExtensionDetail?>(null) }
    var extensionSubDetail by remember { mutableStateOf<ExtensionSettingsDetail?>(null) }
    // Keep the last route composed until AnimatedVisibility finishes its exit transition.
    var renderedExtensionSubDetail by remember { mutableStateOf<ExtensionSettingsDetail?>(null) }
    val moreIslandDetailShown = visibleDetail == SettingsDetail.MoreIslands && extensionSubDetail != null
    val nestedDetailShown = mediaShown || materialShown || sceneBrightnessShown || themeSubpageShown ||
        moreIslandDetailShown || petModelsShown ||
        visibleChannelEditor != null || (visibleChannelApp != null && batchChannelTarget != null) ||
        extensionDetail != null
    val extensionSubDetailShown = extensionSubDetail != null && !moreIslandDetailShown
    val detailNavigationState = rememberPredictiveNavigationLayerState()
    val nestedNavigationState = rememberPredictiveNavigationLayerState()
    val extensionNavigationState = rememberPredictiveNavigationLayerState()
    val rootPetModelsShown = petModelsShown && !detailShown
    val bottomBarHidden = detailShown || rootPetModelsShown
    val rootNavigationState = if (!detailShown && renderedPetModels) {
        nestedNavigationState
    } else detailNavigationState
    val bottomBarProgress = remember { Animatable(0f) }
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var bottomBarComposed by remember { mutableStateOf(true) }
    val density = LocalDensity.current

    fun openPetModels() {
        renderedPetModels = true
        petModelsShown = true
    }

    LaunchedEffect(petModelsShown, nestedNavigationState.isLayerComposed) {
        if (!petModelsShown && !nestedNavigationState.isLayerComposed) renderedPetModels = false
    }

    fun openExtensionSettings(detail: ExtensionSettingsDetail) {
        renderedExtensionSubDetail = detail
        extensionSubDetail = detail
    }

    fun openSettingsDetail(detail: SettingsDetail) {
        batchChannelTarget = null
        batchToastPackages = null
        visibleChannelApp = null
        visibleToastApp = null
        visibleChannelEditor = null
        mediaShown = false
        materialShown = false
        sceneBrightnessShown = false
        themeSubpageShown = false
        petModelsShown = false
        denOpensOnSettings = false
        extensionDetail = null
        extensionSubDetail = null
        visibleDetail = detail
        detailShown = true
    }

    LaunchedEffect(presetImportId) {
        if (presetImportId != null) openSettingsDetail(SettingsDetail.Preset)
    }

    @Composable
    fun RootBottomBar(enabled: Boolean = true) {
        val backdrop = if (navigationBarGlassEnabled) barBackdrop() else null
        val surface = MiuixTheme.colorScheme.surface
        val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
        val onSelect: (Int) -> Unit = { index ->
            if (enabled && index in destinations.indices && pagerState.targetPage != index) {
                pagerScope.launch { pagerState.animateScrollToPage(index) }
            }
        }
        when (navigationBarStyle) {
            NavigationBarStyle.Default -> NavigationBar(
                modifier = Modifier.navigationBarBlur(backdrop, surface, navigationBarGlass),
                color = if (backdrop == null) surface else Color.Transparent,
            ) {
                destinations.forEachIndexed { index, destination ->
                    NavigationBarItem(
                        selected = pagerState.currentPage == index,
                        onClick = { onSelect(index) },
                        icon = destination.icon,
                        label = stringResource(destination.title),
                        enabled = enabled,
                    )
                }
            }
            NavigationBarStyle.Os3 -> FloatingNavigationBar(
                modifier = Modifier.navigationBarBlur(
                    backdrop,
                    surfaceContainer,
                    navigationBarGlass,
                    shape = RoundedCornerShape(FloatingToolbarDefaults.CornerRadius),
                ),
                color = if (backdrop == null) surfaceContainer else Color.Transparent,
            ) {
                destinations.forEachIndexed { index, destination ->
                    FloatingNavigationBarItem(
                        selected = pagerState.currentPage == index,
                        onClick = { onSelect(index) },
                        icon = destination.icon,
                        label = stringResource(destination.title),
                        enabled = enabled,
                    )
                }
            }
            NavigationBarStyle.Os4 -> GlassNavigationBar(
                selectedIndex = pagerState.currentPage.coerceAtMost(destinations.lastIndex),
                onSelect = onSelect,
                items = destinations.map { destination ->
                    GlassNavigationItem(icon = destination.icon, label = stringResource(destination.title))
                },
                backdrop = backdrop,
                material = uiGlassMaterial(GlassNavigationBarDefaults.material(), navigationBarGlass),
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .widthIn(max = 76.dp * destinations.size + GlassNavigationBarDefaults.ContentPaddingHorizontal * 2),
            )
            NavigationBarStyle.LiquidGlass -> LiquidGlassNavigationBar(
                selectedIndex = pagerState.settledPage.coerceAtMost(destinations.lastIndex),
                onTabSelected = onSelect,
                items = destinations.map { destination ->
                    val label = if (destination == RootDestination.Den) R.string.pet_den_tab_home else destination.title
                    NavigationItem(icon = destination.icon, label = stringResource(label))
                },
                backdrop = backdrop,
                blurRadius = navigationBarGlass.blurRadiusDp,
                tintStrength = navigationBarGlass.tintStrength,
                enabled = enabled,
            )
        }
    }

    fun requestUpdateCheck(showUpToDate: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        scope.launch {
            var showAlreadyLatest = false
            try {
                val update = UpdateService.fetchIfNewer(BuildConfig.VERSION_NAME)
                if (update != null) {
                    updateDialogState = UpdateDialogState.Available(
                        currentVersion = BuildConfig.VERSION_NAME,
                        update = update,
                    )
                } else if (showUpToDate) {
                    showAlreadyLatest = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                updateDialogState = UpdateDialogState.Failure
            } finally {
                isCheckingUpdate = false
            }
            if (showAlreadyLatest) {
                rootSnackbarState.showSnackbar(alreadyLatestMessage)
            }
        }
    }

    LaunchedEffect(prefs) {
        if (prefs.getBoolean(PREF_CHECK_UPDATE_ON_LAUNCH, true)) {
            requestUpdateCheck(showUpToDate = false)
        }
    }

    // 公告：每次冷启动拉一次。版本范围与系统版本由服务端筛（见 Hub 的 _lib/notice.js），
    // 客户端只比对哈希 —— 关过的就不再弹，服务端改了正文（哈希变了）就再弹一次。
    // 失败一律静默：公告是锦上添花，网络不通时不该在启动路径上留下任何痕迹。
    LaunchedEffect(prefs) {
        val fetched = runCatching {
            val hyperOs = withContext(Dispatchers.IO) { NoticeService.hyperOsVersionName() }
            HubClient.notice(BuildConfig.VERSION_NAME, hyperOs)
        }.getOrNull()
        if (fetched != null && !NoticeService.isDismissed(context, fetched.hash)) {
            notice = fetched
        }
    }

    fun closeDetail() {
        extensionSubDetail = null
        detailShown = false
        themeSubpageShown = false
        petModelsShown = false
        batchChannelTarget = null
        batchToastPackages = null
    }

    LaunchedEffect(bottomBarHidden, rootNavigationState.isBackActive) {
        if (rootNavigationState.isBackActive) {
            bottomBarComposed = true
        } else {
            if (!bottomBarHidden) bottomBarComposed = true
            bottomBarProgress.animateTo(
                if (bottomBarHidden) 1f else 0f,
                tween(
                    if (bottomBarHidden) BOTTOM_BAR_ENTER_DURATION else LAYER_EXIT_DURATION,
                    easing = FastOutSlowInEasing,
                ),
            )
            if (bottomBarHidden) bottomBarComposed = false
        }
    }

    PredictiveNavigationBackHandler(
        visible = detailShown,
        enabled = detailShown && !nestedDetailShown,
        state = detailNavigationState,
        maxTranslationPercent = predictiveBackMaxTranslation.value,
        onDismiss = {
            detailShown = false
            batchChannelTarget = null
            batchToastPackages = null
        },
        additionalCommitAnimation = { _, _ ->
            bottomBarProgress.animateTo(
                0f,
                tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
            )
        },
    )

    PredictiveNavigationBackHandler(
        visible = nestedDetailShown,
        enabled = nestedDetailShown && !extensionSubDetailShown,
        state = nestedNavigationState,
        maxTranslationPercent = predictiveBackMaxTranslation.value,
        onDismiss = {
            mediaShown = false
            materialShown = false
            sceneBrightnessShown = false
            themeSubpageShown = false
            petModelsShown = false
            visibleChannelEditor = null
            if (visibleChannelApp != null) batchChannelTarget = null
            extensionDetail = null
            extensionSubDetail = null
        },
    )

    PredictiveNavigationBackHandler(
        visible = extensionSubDetailShown,
        enabled = extensionSubDetailShown,
        state = extensionNavigationState,
        maxTranslationPercent = predictiveBackMaxTranslation.value,
        onDismiss = { extensionSubDetail = null },
    )

    BarBlurHost(
        captureForEffects = navigationBarGlassEnabled ||
            rootNavigationState.requiresBackdropCapture(bottomBarHidden),
        captureForGlass = false,
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(rootSnackbarState) },
            bottomBar = {
                // Reserve space without composing a transparent, clickable second navigation bar.
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { bottomBarHeightPx.toDp() }),
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize()) {
                BarBackdropContent(
                    modifier = Modifier.fillMaxSize(),
                    shareWallpaperWithChildPages = true,
                ) {
                    // Keep the wallpaper and its backdrop capture full-screen as the pager recedes.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .predictiveNavigationBackground(rootNavigationState),
                    ) {
                        CompositionLocalProvider(
                            LocalRootBottomBarPadding provides padding.calculateBottomPadding(),
                        ) {
                            key(pagerState) {
                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier.fillMaxSize(),
                                beyondViewportPageCount = 1,
                            ) { page ->
                            when (destinations.getOrNull(page)) {
                                RootDestination.Home -> OverviewPage(
                                    state = homeOverviewState,
                                    isActive = pagerState.settledPage == page,
                                    onOpenApps = {
                                        appsSelectedMode = 0
                                        pagerScope.launch { pagerState.animateScrollToPage(destinations.indexOf(RootDestination.Apps)) }
                                    },
                                    onOpenToastApps = {
                                        appsSelectedMode = 1
                                        pagerScope.launch { pagerState.animateScrollToPage(destinations.indexOf(RootDestination.Apps)) }
                                    },
                                    onOpenDonors = {
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        extensionDetail = null
                                        extensionSubDetail = null
                                        visibleDetail = SettingsDetail.Donors
                                        detailShown = true
                                    },
                                )
                                RootDestination.Apps -> AppsPage(
                                    prefs = prefs,
                                    // targetPage 在切换动画一开始就更新，菜单能立刻收起，
                                    // 不会在新页面上多浮半段动画。
                                    isActive = pagerState.targetPage == page,
                                    selectedMode = appsSelectedMode,
                                    onSelectedModeChange = { appsSelectedMode = it },
                                    onOpenChannels = { app ->
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleDetail = null
                                        visibleToastApp = null
                                        visibleChannelApp = app
                                        detailShown = true
                                    },
                                    onOpenToastSettings = { app ->
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleDetail = null
                                        visibleChannelApp = null
                                        visibleToastApp = app
                                        detailShown = true
                                    },
                                    onOpenBatchChannelSettings = { packages ->
                                        batchToastPackages = null
                                        visibleDetail = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        batchChannelTarget = BatchChannelTarget.Apps(packages)
                                        detailShown = true
                                    },
                                    onOpenBatchToastSettings = { packages ->
                                        batchChannelTarget = null
                                        visibleDetail = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        batchToastPackages = packages
                                        detailShown = true
                                    },
                                )
                                RootDestination.Settings -> SettingsPage(
                                    prefs = prefs,
                                    onOpenDetail = ::openSettingsDetail,
                                )
                                RootDestination.Den -> CatDenPage(
                                    prefs = prefs,
                                    onBack = null,
                                    previewPaused = pagerState.settledPage != page || detailShown || petModelsShown,
                                    onRemoveBottomBarEntry = {
                                        openSettingsDetail(SettingsDetail.CatDen)
                                        denOpensOnSettings = true
                                    },
                                    onManageModels = ::openPetModels,
                                )
                                RootDestination.About -> AboutPage(
                                    isActive = pagerState.currentPage == page,
                                    isCheckingUpdate = isCheckingUpdate,
                                    onCheckUpdate = { requestUpdateCheck(showUpToDate = true) },
                                    onOpenBackupRestore = {
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        visibleDetail = SettingsDetail.BackupRestore
                                        detailShown = true
                                    },
                                    onOpenReferences = {
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        visibleDetail = SettingsDetail.References
                                        detailShown = true
                                    },
                                    onOpenDebugTools = {
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        visibleDetail = SettingsDetail.DebugTools
                                        detailShown = true
                                    },
                                    onOpenChangelog = {
                                        batchChannelTarget = null
                                        batchToastPackages = null
                                        visibleChannelApp = null
                                        visibleToastApp = null
                                        visibleDetail = SettingsDetail.Changelog
                                        detailShown = true
                                    },
                                )
                                null -> Unit
                            }
                            }
                            }
                        }
                    }
                }

                PredictiveNavigationBackdrop(
                    state = detailNavigationState,
                    modifier = Modifier.fillMaxSize(),
                )

                BarBlurHost(
                    captureForEffects = nestedNavigationState.requiresBackdropCapture(nestedDetailShown),
                    preserveWallpaperAtEdges = true,
                ) {
                BarBackdropContent(modifier = Modifier.fillMaxSize(), showWallpaper = false) {
                    PredictiveNavigationLayer(
                        visible = detailShown,
                        state = detailNavigationState,
                        backgroundState = nestedNavigationState,
                        maxTranslationPercent = predictiveBackMaxTranslation.value,
                    ) {
                        val channelApp = visibleChannelApp
                        if (channelApp != null) {
                            NotificationChannelsPage(
                                app = channelApp,
                                prefs = prefs,
                                onBack = ::closeDetail,
                                onOpenMediaSettings = {
                                    materialShown = false
                                    visibleChannelEditor = null
                                    mediaShown = true
                                },
                                onOpenChannelSettings = { channel ->
                                    mediaShown = false
                                    materialShown = false
                                    visibleChannelEditor = channel
                                },
                                onOpenBatchChannelSettings = { channelIds ->
                                    mediaShown = false
                                    materialShown = false
                                    visibleChannelEditor = null
                                    batchChannelTarget = BatchChannelTarget.Channels(
                                        channelApp.packageName,
                                        channelIds,
                                    )
                                },
                            )
                        } else if (visibleToastApp != null) {
                            ToastSettingsPage(
                                app = visibleToastApp!!,
                                prefs = prefs,
                                onBack = ::closeDetail,
                            )
                        } else if (batchChannelTarget != null) {
                            BatchChannelSettingsPage(
                                target = batchChannelTarget!!,
                                prefs = prefs,
                                onBack = ::closeDetail,
                            )
                        } else if (batchToastPackages != null) {
                            BatchToastSettingsPage(
                                packageNames = batchToastPackages!!,
                                prefs = prefs,
                                onBack = ::closeDetail,
                            )
                        } else {
                            when (visibleDetail) {
                                SettingsDetail.Appearance -> AppearancePage(
                                    prefs = prefs,
                                    materialVisible = materialShown || sceneBrightnessShown,
                                    onOpenMaterial = {
                                        mediaShown = false
                                        sceneBrightnessShown = false
                                        materialShown = true
                                    },
                                    onOpenSceneBrightness = {
                                        mediaShown = false
                                        materialShown = false
                                        sceneBrightnessShown = true
                                    },
                                    onBack = ::closeDetail,
                                )
                                SettingsDetail.Theme -> ThemeSettingsPage(
                                    prefs = prefs,
                                    onBack = ::closeDetail,
                                    onOpenBlurSettings = {
                                        themeSubpage = ThemeSubpage.BlurEffects
                                        themeSubpageShown = true
                                    },
                                    onOpenWallpaper = {
                                        themeSubpage = ThemeSubpage.Wallpaper
                                        themeSubpageShown = true
                                    },
                                )
                                SettingsDetail.HideBehavior -> HideBehaviorPage(prefs, ::closeDetail)
                                SettingsDetail.DefaultConfig -> DefaultConfigPage(prefs, ::closeDetail)
                                SettingsDetail.Preset -> PresetConfigPage(
                                    prefs = prefs,
                                    onBack = ::closeDetail,
                                    presetImportId = presetImportId.takeIf { detailShown },
                                    onPresetImportOpened = onPresetImportOpened,
                                )
                                SettingsDetail.AiConfig -> AiConfigPage(prefs, ::closeDetail)
                                SettingsDetail.Misc -> MiscPage(
                                    prefs = prefs,
                                    onOpenOnboarding = {
                                        visibleDetail = SettingsDetail.Onboarding
                                    },
                                    onBack = ::closeDetail,
                                )
                                SettingsDetail.CatDen -> CatDenPage(
                                    prefs = prefs,
                                    onBack = ::closeDetail,
                                    previewPaused = petModelsShown,
                                    startOnSettings = denOpensOnSettings,
                                    onManageModels = ::openPetModels,
                                )
                                SettingsDetail.Other -> IslandOtherPage(prefs, ::closeDetail)
                                SettingsDetail.References -> ReferencesPage(::closeDetail)
                                SettingsDetail.Changelog -> ChangelogPage(::closeDetail)
                                SettingsDetail.Donors -> DonorsPage(::closeDetail)
                                SettingsDetail.BackupRestore -> BackupRestorePage(::closeDetail)
                                SettingsDetail.DebugTools -> DebugToolsPage(
                                    prefs = prefs,
                                    onBack = ::closeDetail,
                                )
                                SettingsDetail.FilterRules -> FilterRulesPage(prefs, ::closeDetail)
                                SettingsDetail.KeepIsland -> KeepIslandPage(prefs, ::closeDetail)
                                SettingsDetail.MoreIslands -> MoreIslandsPage(
                                    prefs = prefs,
                                    onOpenDetail = ::openExtensionSettings,
                                    onBack = ::closeDetail,
                                )
                                SettingsDetail.HookExtension -> HookExtensionPage(
                                    prefs = prefs,
                                    onOpenDetail = {
                                        extensionSubDetail = null
                                        extensionDetail = it
                                    },
                                    onBack = ::closeDetail,
                                )
                                SettingsDetail.Onboarding -> OnboardingPage(
                                    prefs = prefs,
                                    showCloseButton = true,
                                    onFinished = ::closeDetail,
                                )
                                null -> Unit
                            }
                        }
                    }
                }

                PredictiveNavigationBackdrop(
                    state = nestedNavigationState,
                    modifier = Modifier.fillMaxSize(),
                )

                BarBlurHost(
                    captureForEffects = extensionNavigationState.requiresBackdropCapture(
                        extensionSubDetailShown,
                    ),
                    preserveWallpaperAtEdges = true,
                ) {
                    BarBackdropContent(modifier = Modifier.fillMaxSize(), showWallpaper = false) {
                        PredictiveNavigationLayer(
                            visible = nestedDetailShown,
                            state = nestedNavigationState,
                            backgroundState = extensionNavigationState,
                            maxTranslationPercent = predictiveBackMaxTranslation.value,
                        ) {
                            when (extensionDetail) {
                                HookExtensionDetail.SystemUi -> SystemUiHookPage(
                                    prefs = prefs,
                                    onOpenDetail = ::openExtensionSettings,
                                    onBack = {
                                        extensionSubDetail = null
                                        extensionDetail = null
                                    },
                                )
                                HookExtensionDetail.SystemSettings -> SystemSettingsHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.SecurityCenter -> SecurityCenterHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.Xmsf -> XmsfHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.ScreenRecorder -> ScreenRecorderHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.Screenshot -> ScreenshotHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.DownloadManager -> DownloadManagerHookPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                HookExtensionDetail.HomeAssistant -> HomeAssistantPage(
                                    prefs = prefs,
                                    onBack = { extensionDetail = null },
                                )
                                null -> if (batchChannelTarget != null && visibleChannelApp != null) {
                                    BatchChannelSettingsPage(
                                        target = batchChannelTarget!!,
                                        prefs = prefs,
                                        onBack = { batchChannelTarget = null },
                                    )
                                } else if (visibleChannelEditor != null && visibleChannelApp != null) {
                                    ChannelEditorPage(
                                        appPackage = visibleChannelApp!!.packageName,
                                        channel = visibleChannelEditor!!,
                                        prefs = prefs,
                                        onBack = { visibleChannelEditor = null },
                                    )
                                } else if (renderedPetModels && (petModelsShown || !nestedDetailShown)) {
                                    PetModelsPage(prefs, onBack = { petModelsShown = false })
                                } else if (visibleDetail == SettingsDetail.MoreIslands) {
                                    ExtensionSubDetailPage(
                                        detail = renderedExtensionSubDetail,
                                        prefs = prefs,
                                        onBack = { extensionSubDetail = null },
                                    )
                                } else if (visibleDetail == SettingsDetail.Theme) {
                                    when (themeSubpage) {
                                        ThemeSubpage.BlurEffects -> BlurEffectSettingsPage(
                                            prefs = prefs,
                                            onBack = { themeSubpageShown = false },
                                        )
                                        ThemeSubpage.Wallpaper -> WallpaperSettingsPage(
                                            prefs = prefs,
                                            onBack = { themeSubpageShown = false },
                                        )
                                    }
                                } else if (sceneBrightnessShown) {
                                    SoftGlassSceneBrightnessPage(
                                        prefs = prefs,
                                        onBack = { sceneBrightnessShown = false },
                                    )
                                } else if (materialShown) {
                                    IslandMaterialPage(
                                        prefs = prefs,
                                        onBack = { materialShown = false },
                                    )
                                } else {
                                    visibleChannelApp?.let { app ->
                                        MediaNotificationPage(
                                            app = app,
                                            prefs = prefs,
                                            onBack = { mediaShown = false },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    PredictiveNavigationBackdrop(
                        state = extensionNavigationState,
                        modifier = Modifier.fillMaxSize(),
                    )

                    PredictiveNavigationLayer(
                        visible = extensionSubDetailShown,
                        state = extensionNavigationState,
                        maxTranslationPercent = predictiveBackMaxTranslation.value,
                    ) {
                        ExtensionSubDetailPage(
                            detail = renderedExtensionSubDetail,
                            prefs = prefs,
                            onBack = { extensionSubDetail = null },
                        )
                    }
                }
                }

                if (bottomBarComposed) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { bottomBarHeightPx = it.height }
                            .graphicsLayer {
                            translationY = size.height * bottomBarProgress.value
                            alpha = 1f - bottomBarProgress.value
                        },
                    ) {
                        RootBottomBar(enabled = !bottomBarHidden)
                    }
                }
            }
        }
    }

    UpdateDialogHost(
        state = updateDialogState,
        onDismiss = { updateDialogState = null },
        onViewUpdate = { releaseUrl ->
            updateDialogState = null
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)))
            }.onFailure {
                updateDialogState = UpdateDialogState.Failure
            }
        },
    )

    // 优先显示更新提示。关闭后再展示公告，并从头开始倒计时。
    NoticeDialogHost(
        notice = notice.takeIf { updateDialogState == null },
        onConfirm = { shown ->
            NoticeService.markDismissed(context, shown.hash)
            notice = null
        },
    )
}

@Composable
private fun ExtensionSubDetailPage(
    detail: ExtensionSettingsDetail?,
    prefs: FlutterPrefsRepository,
    onBack: () -> Unit,
) {
    when (detail) {
        ExtensionSettingsDetail.Bluetooth -> BluetoothIslandPage(prefs, onBack)
        ExtensionSettingsDetail.HeartRate -> HeartRateIslandPage(prefs, onBack)
        ExtensionSettingsDetail.Charge -> ChargeIslandPage(prefs, onBack)
        ExtensionSettingsDetail.FaceUnlock -> FaceUnlockIslandPage(prefs, onBack)
        ExtensionSettingsDetail.LockscreenNegativePage -> LockscreenNegativePage(prefs, onBack)
        ExtensionSettingsDetail.MusicIslandSpectrum -> MusicIslandSpectrumPage(prefs, onBack)
        ExtensionSettingsDetail.PrivacyIsland -> PrivacyIslandPage(prefs, onBack)
        null -> Unit
    }
}

private const val PREF_CHECK_UPDATE_ON_LAUNCH = "pref_check_update_on_launch"
private const val BOTTOM_BAR_ENTER_DURATION = 300
