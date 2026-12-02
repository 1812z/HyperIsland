package io.github.hyperisland.compose.page.onboarding

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppDialog
import io.github.hyperisland.compose.component.PrivacyPolicyMessage
import io.github.hyperisland.compose.component.WallpaperCardHost
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.service.OnboardingService
import io.github.hyperisland.compose.service.OnboardingStatus
import io.github.hyperisland.compose.service.PrivacyConsentStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Help
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class OnboardingDialog { Environment, FocusUnlock }

@Composable
internal fun OnboardingPage(
    prefs: FlutterPrefsRepository,
    showCloseButton: Boolean,
    onPrivacyAccepted: () -> Unit = {},
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val service = remember(context) { OnboardingService(context) }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { STEP_COUNT })
    val snackbarState = remember { SnackbarHostState() }
    var status by remember { mutableStateOf<OnboardingStatus?>(null) }
    var checking by remember { mutableStateOf(false) }
    var activeDialog by remember { mutableStateOf<OnboardingDialog?>(null) }
    var focusActionTaken by remember {
        mutableStateOf(
            prefs.getBoolean(KEY_UNLOCK_ALL_FOCUS, false) &&
                prefs.getBoolean(KEY_UNLOCK_FOCUS_AUTH, false),
        )
    }
    var defaultFocusNotification by remember {
        mutableStateOf(prefs.getBoolean(KEY_DEFAULT_FOCUS_NOTIFICATION, true))
    }
    var unlockAllFocus by remember { mutableStateOf(prefs.getBoolean(KEY_UNLOCK_ALL_FOCUS, false)) }
    var unlockFocusAuth by remember { mutableStateOf(prefs.getBoolean(KEY_UNLOCK_FOCUS_AUTH, false)) }
    var enablingUnlock by remember { mutableStateOf(false) }
    var notificationStyleWaitSeconds by remember { mutableStateOf(0) }
    var privacyTermsChecked by remember {
        mutableStateOf(PrivacyConsentStore.isAccepted(context))
    }

    fun checkEnvironment(onResult: ((OnboardingStatus) -> Unit)? = null) {
        if (checking) return
        checking = true
        scope.launch {
            val result = service.checkStatus()
            status = result
            checking = false
            onResult?.invoke(result)
        }
    }

    fun goToPage(page: Int) {
        scope.launch { pagerState.animateScrollToPage(page.coerceIn(0, STEP_COUNT - 1)) }
    }

    fun finish() {
        prefs.putBoolean(KEY_DEFAULT_FOCUS_NOTIFICATION, defaultFocusNotification)
        prefs.putBoolean(KEY_ONBOARDING_COMPLETED, true)
        onFinished()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { checkEnvironment() }

    LaunchedEffect(pagerState.currentPage) {
        notificationStyleWaitSeconds = if (pagerState.currentPage == NOTIFICATION_STYLE_STEP) {
            NOTIFICATION_STYLE_WAIT_SECONDS
        } else {
            0
        }
        while (notificationStyleWaitSeconds > 0) {
            delay(1_000)
            notificationStyleWaitSeconds--
        }
        if (pagerState.currentPage == ENVIRONMENT_STEP &&
            service.supportsMiuiAppListPermission() &&
            !service.hasAppListPermission()
        ) {
            permissionLauncher.launch(OnboardingService.APP_LIST_PERMISSION)
        } else if (pagerState.currentPage == ENVIRONMENT_STEP) {
            checkEnvironment()
        }
    }

    Scaffold(
        containerColor = MiuixTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarState) },
    ) { scaffoldPadding ->
        WallpaperCardHost(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.surface),
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(bottom = scaffoldPadding.calculateBottomPadding()),
            ) {
                OnboardingHeader(
                    currentPage = pagerState.currentPage,
                    showCloseButton = showCloseButton,
                    onClose = ::finish,
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    val contentMaxWidth = if (maxWidth >= 600.dp) maxWidth * 0.60f else maxWidth
                    Column(modifier = Modifier.fillMaxSize()) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            userScrollEnabled = false,
                            beyondViewportPageCount = 0,
                        ) { page ->
                            OnboardingStepPage(
                                page = page,
                                contentMaxWidth = contentMaxWidth,
                                checking = checking,
                                status = status,
                                defaultFocusNotification = defaultFocusNotification,
                                unlockAllFocus = unlockAllFocus,
                                unlockFocusAuth = unlockFocusAuth,
                                enablingUnlock = enablingUnlock,
                                privacyTermsChecked = privacyTermsChecked,
                                onPrivacyTermsCheckedChange = { privacyTermsChecked = it },
                                onOpenPrivacyPolicy = {
                                    val language = context.resources.configuration.locales.get(0).language
                                    val path = if (language.equals("zh", ignoreCase = true)) {
                                        "privacy"
                                    } else {
                                        "en/privacy"
                                    }
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://hyperisland.1812z.top/$path"),
                                        ),
                                    )
                                },
                                onFocusNotificationChanged = { defaultFocusNotification = it },
                                onOpenTutorial = {
                                    focusActionTaken = true
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(FOCUS_TUTORIAL_URL)),
                                    )
                                },
                                onEnableEmbedded = {
                                    if (!enablingUnlock) {
                                        focusActionTaken = true
                                        enablingUnlock = true
                                        scope.launch {
                                            runCatching {
                                                service.enableEmbeddedFocusUnlock()
                                                prefs.putBoolean(KEY_UNLOCK_ALL_FOCUS, true)
                                                prefs.putBoolean(KEY_UNLOCK_FOCUS_AUTH, true)
                                                unlockAllFocus = true
                                                unlockFocusAuth = true
                                            }.onSuccess {
                                                snackbarState.showSnackbar(
                                                    context.getString(R.string.onboarding_focus_success),
                                                )
                                            }.onFailure {
                                                snackbarState.showSnackbar(
                                                    context.getString(
                                                        R.string.onboarding_focus_failed,
                                                        it.message ?: it.javaClass.simpleName,
                                                    ),
                                                )
                                            }
                                            enablingUnlock = false
                                        }
                                    }
                                }
                            )
                        }
                        OnboardingControls(
                            currentPage = pagerState.currentPage,
                            contentMaxWidth = contentMaxWidth,
                            nextEnabled = !checking &&
                                notificationStyleWaitSeconds == 0 &&
                                (pagerState.currentPage != PRIVACY_STEP || privacyTermsChecked),
                            nextWaitSeconds = notificationStyleWaitSeconds,
                            onPrevious = { goToPage(pagerState.currentPage - 1) },
                            onNext = {
                                when (pagerState.currentPage) {
                                    STEP_COUNT - 1 -> finish()
                                    PRIVACY_STEP -> {
                                        if (privacyTermsChecked && PrivacyConsentStore.accept(context)) {
                                            onPrivacyAccepted()
                                            goToPage(ENVIRONMENT_STEP)
                                        }
                                    }
                                    ENVIRONMENT_STEP -> checkEnvironment { result ->
                                        if (result.requirementsMet) goToPage(FOCUS_UNLOCK_STEP)
                                        else activeDialog = OnboardingDialog.Environment
                                    }
                                    FOCUS_UNLOCK_STEP -> {
                                        if (focusActionTaken) goToPage(NOTIFICATION_STYLE_STEP)
                                        else activeDialog = OnboardingDialog.FocusUnlock
                                    }
                                    else -> goToPage(pagerState.currentPage + 1)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    EnvironmentDialog(
        show = activeDialog == OnboardingDialog.Environment,
        onDismiss = { activeDialog = null },
        onContinue = {
            activeDialog = null
            goToPage(FOCUS_UNLOCK_STEP)
        },
        onRetry = {
            activeDialog = null
            checkEnvironment()
        },
    )
    FocusUnlockDialog(
        show = activeDialog == OnboardingDialog.FocusUnlock,
        onDismiss = { activeDialog = null },
        onContinue = {
            activeDialog = null
            goToPage(NOTIFICATION_STYLE_STEP)
        },
    )
}

@Composable
private fun OnboardingHeader(
    currentPage: Int,
    showCloseButton: Boolean,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (currentPage != 0) {
            Text(
                text = stringResource(R.string.onboarding_app_name),
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.weight(1f))
        if (showCloseButton) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Close1.imageVector,
                    contentDescription = stringResource(R.string.onboarding_close),
                )
            }
        }
    }
}

@Composable
private fun OnboardingStepPage(
    page: Int,
    contentMaxWidth: Dp,
    checking: Boolean,
    status: OnboardingStatus?,
    defaultFocusNotification: Boolean,
    unlockAllFocus: Boolean,
    unlockFocusAuth: Boolean,
    enablingUnlock: Boolean,
    privacyTermsChecked: Boolean,
    onPrivacyTermsCheckedChange: (Boolean) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onFocusNotificationChanged: (Boolean) -> Unit,
    onOpenTutorial: () -> Unit,
    onEnableEmbedded: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(modifier = Modifier.fillMaxHeight().width(contentMaxWidth)) {
            if (page == 0 || page == STEP_COUNT - 1) {
                CenteredStep(page)
                return@Column
            }
            val step = onboardingStep(page)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StepHeading(step)
                Spacer(Modifier.height(22.dp))
                when (page) {
                    PRIVACY_STEP -> PrivacyPanel(
                        checked = privacyTermsChecked,
                        onCheckedChange = onPrivacyTermsCheckedChange,
                        onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                    )
                    ENVIRONMENT_STEP -> EnvironmentPanel(checking, status)
                    FOCUS_UNLOCK_STEP -> FocusUnlockPanel(
                        unlockAllFocus = unlockAllFocus,
                        unlockFocusAuth = unlockFocusAuth,
                        enabling = enablingUnlock,
                        onOpenTutorial = onOpenTutorial,
                        onEnableEmbedded = onEnableEmbedded,
                    )
                    NOTIFICATION_STYLE_STEP -> NotificationStylePanel(
                        defaultFocusNotification = defaultFocusNotification,
                        onChanged = onFocusNotificationChanged,
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun PrivacyPanel(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        PrivacyPolicyMessage(
            onViewPolicy = onOpenPrivacyPolicy,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                role = Role.Checkbox,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            state = if (checked) ToggleableState.On else ToggleableState.Off,
            onClick = { onCheckedChange(!checked) },
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.onboarding_privacy_agreement),
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CenteredStep(page: Int) {
    val isWelcome = page == 0
    val step = onboardingStep(page)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (isWelcome) {
            WelcomeLogo()
            Spacer(Modifier.height(28.dp))
            Text(
                text = stringResource(R.string.onboarding_app_name),
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        } else {
            Icon(
                imageVector = step.icon!!,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(80.dp),
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(step.title),
                style = MiuixTheme.textStyles.title1,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(step.subtitle!!),
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 460.dp),
            )
        }
    }
}

@Composable
private fun WelcomeLogo() {
    Image(
        painter = painterResource(R.drawable.ic_launcher),
        contentDescription = null,
        modifier = Modifier.size(116.dp),
    )
}

@Composable
private fun StepHeading(step: OnboardingStep) {
    Icon(
        imageVector = step.icon!!,
        contentDescription = null,
        tint = MiuixTheme.colorScheme.primary,
        modifier = Modifier.size(70.dp),
    )
    Spacer(Modifier.height(18.dp))
    Text(
        text = stringResource(step.title),
        style = MiuixTheme.textStyles.title1,
        textAlign = TextAlign.Center,
    )
    step.subtitle?.let {
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(it),
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 460.dp),
        )
    }
}

@Composable
private fun EnvironmentPanel(checking: Boolean, status: OnboardingStatus?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PermissionCard(
            title = R.string.onboarding_lsposed,
            passed = status?.lsposedActive,
            failure = stringResource(R.string.onboarding_lsposed_failed),
            checking = checking,
        )
        PermissionCard(
            title = R.string.onboarding_root,
            passed = status?.rootGranted,
            failure = stringResource(R.string.onboarding_root_failed),
            checking = checking,
        )
        PermissionCard(
            title = R.string.onboarding_app_list,
            passed = status?.appListGranted,
            failure = stringResource(R.string.onboarding_app_list_failed),
            checking = checking,
        )
        val protocol = status?.protocolVersion
        PermissionCard(
            title = R.string.onboarding_protocol,
            passed = protocol?.let { it >= 3 },
            failure = protocol?.let {
                stringResource(R.string.onboarding_protocol_failed, it)
            } ?: stringResource(R.string.onboarding_checking),
            checking = checking,
        )
        val sdk = status?.androidSdkVersion
        PermissionCard(
            title = R.string.onboarding_android,
            passed = sdk?.let { it >= 35 },
            failure = sdk?.let {
                stringResource(R.string.onboarding_android_failed, it)
            } ?: stringResource(R.string.onboarding_checking),
            checking = checking,
        )
    }
}

@Composable
private fun PermissionCard(title: Int, passed: Boolean?, failure: String, checking: Boolean) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            title = stringResource(title),
            summary = failure.takeIf { passed == false },
            endActions = {
                when {
                    checking || passed == null -> CircularProgressIndicator(size = 22.dp)
                    passed -> Icon(
                        imageVector = MiuixIcons.Symbol.Ok.imageVector,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                    )
                    else -> Icon(
                        imageVector = MiuixIcons.Symbol.Close1.imageVector,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun FocusUnlockPanel(
    unlockAllFocus: Boolean,
    unlockFocusAuth: Boolean,
    enabling: Boolean,
    onOpenTutorial: () -> Unit,
    onEnableEmbedded: () -> Unit,
) {
    val enabled = unlockAllFocus && unlockFocusAuth
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard(modifier = Modifier.fillMaxWidth()) {
            BasicComponent(
                title = stringResource(R.string.onboarding_focus_hyperceiler),
                summary = stringResource(R.string.onboarding_focus_hyperceiler_summary),
            )
            AppActionTextButton(
                text = stringResource(R.string.onboarding_view_tutorial),
                onClick = onOpenTutorial,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        AppCard(modifier = Modifier.fillMaxWidth()) {
            BasicComponent(
                title = stringResource(R.string.onboarding_focus_embedded),
                summary = stringResource(
                    if (enabled) R.string.onboarding_focus_embedded_enabled
                    else R.string.onboarding_focus_embedded_summary,
                ),
            )
            AppActionButton(
                onClick = onEnableEmbedded,
                enabled = !enabled && !enabling,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Text(
                    stringResource(
                        if (enabled) R.string.state_enabled
                        else R.string.onboarding_focus_enable,
                    ),
                )
            }
        }
    }
}

@Composable
private fun NotificationStylePanel(
    defaultFocusNotification: Boolean,
    onChanged: (Boolean) -> Unit,
) {
    val isLightTheme = MiuixTheme.colorScheme.background.luminance() > 0.5f
    val warningColors = if (isLightTheme) {
        CardDefaults.defaultColors(
            color = Color(0xFFFFF3D6),
            contentColor = Color(0xFF704D00),
        )
    } else {
        CardDefaults.defaultColors(
            color = Color(0xFF3A2D12),
            contentColor = Color(0xFFFFD978),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NotificationStyleCard(
            title = stringResource(R.string.focus_notification),
            assetPath = FOCUS_NOTIFICATION_ASSET,
            selected = defaultFocusNotification,
            onClick = { onChanged(true) },
        )
        NotificationStyleCard(
            title = stringResource(R.string.normal_notification),
            assetPath = NORMAL_NOTIFICATION_ASSET,
            selected = !defaultFocusNotification,
            onClick = { onChanged(false) },
        )
        AppCard(
            modifier = Modifier.fillMaxWidth(),
            colors = warningColors,
        ) {
            Text(
                text = stringResource(
                    if (defaultFocusNotification) {
                        R.string.onboarding_focus_notification_warning
                    } else {
                        R.string.onboarding_normal_notification_warning
                    },
                ),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                style = MiuixTheme.textStyles.body2,
            )
        }
    }
}

@Composable
private fun NotificationStyleCard(
    title: String,
    assetPath: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val previewShape = RoundedCornerShape(16.dp)
    val preview = remember(assetPath) {
        runCatching {
            context.assets.open(assetPath).use(BitmapFactory::decodeStream).asImageBitmap()
        }.getOrNull()
    }
    AppCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        BasicComponent(
            title = title,
            endActions = {
                RadioButton(selected = selected, onClick = onClick)
            },
        )
        preview?.let {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = it,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .border(
                            width = 1.dp,
                            color = MiuixTheme.colorScheme.dividerLine,
                            shape = previewShape,
                        )
                        .clip(previewShape)
                        .aspectRatio(it.width.toFloat() / it.height.toFloat()),
                )
            }
        }
    }
}

@Composable
private fun OnboardingControls(
    currentPage: Int,
    contentMaxWidth: Dp,
    nextEnabled: Boolean,
    nextWaitSeconds: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .width(contentMaxWidth)
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppActionButton(
                onClick = onPrevious,
                enabled = currentPage > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.onboarding_previous))
            }
            AppActionButton(
                onClick = onNext,
                enabled = nextEnabled,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(
                    if (nextWaitSeconds > 0) {
                        stringResource(R.string.onboarding_focus_wait, nextWaitSeconds)
                    } else {
                        stringResource(
                            if (currentPage == STEP_COUNT - 1) R.string.onboarding_done
                            else R.string.onboarding_next,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun EnvironmentDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
    onRetry: () -> Unit,
) {
    AppDialog(
        show = show,
        title = stringResource(R.string.onboarding_environment_title),
        onDismissRequest = onDismiss,
    ) {
        DialogBody(
            message = stringResource(R.string.onboarding_environment_dialog_message),
            leftText = stringResource(R.string.onboarding_continue),
            rightText = stringResource(R.string.retry),
            onLeft = onContinue,
            onRight = onRetry,
        )
    }
}

@Composable
private fun FocusUnlockDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    AppDialog(
        show = show,
        title = stringResource(R.string.onboarding_focus_title),
        onDismissRequest = onDismiss,
    ) {
        DialogBody(
            message = stringResource(R.string.onboarding_focus_dialog_message),
            leftText = stringResource(R.string.onboarding_continue),
            rightText = stringResource(R.string.cancel),
            onLeft = onContinue,
            onRight = onDismiss,
        )
    }
}

@Composable
private fun DialogBody(
    message: String,
    leftText: String,
    rightText: String,
    onLeft: () -> Unit,
    onRight: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = message,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppActionTextButton(
                text = leftText,
                onClick = onLeft,
                modifier = Modifier.weight(1f),
            )
            AppActionButton(
                onClick = onRight,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(rightText)
            }
        }
    }
}

private fun onboardingStep(page: Int): OnboardingStep = when (page) {
    0 -> OnboardingStep(R.string.onboarding_app_name, null, null)
    1 -> OnboardingStep(
        R.string.onboarding_privacy_title,
        null,
        MiuixIcons.Symbol.Lock.imageVector,
    )
    2 -> OnboardingStep(
        R.string.onboarding_environment_title,
        R.string.onboarding_environment_subtitle,
        MiuixIcons.Symbol.Settings.imageVector,
    )
    3 -> OnboardingStep(
        R.string.onboarding_focus_title,
        R.string.onboarding_focus_subtitle,
        MiuixIcons.Symbol.Lock.imageVector,
    )
    4 -> OnboardingStep(
        R.string.onboarding_style_title,
        R.string.onboarding_style_subtitle,
        MiuixIcons.Symbol.Help.imageVector,
    )
    else -> OnboardingStep(
        R.string.onboarding_finish_title,
        R.string.onboarding_finish_subtitle,
        MiuixIcons.Symbol.Ok.imageVector,
    )
}

private data class OnboardingStep(val title: Int, val subtitle: Int?, val icon: ImageVector?)

private const val STEP_COUNT = 6
private const val PRIVACY_STEP = 1
private const val ENVIRONMENT_STEP = 2
private const val FOCUS_UNLOCK_STEP = 3
private const val NOTIFICATION_STYLE_STEP = 4
private const val NOTIFICATION_STYLE_WAIT_SECONDS = 3
private const val KEY_ONBOARDING_COMPLETED = "pref_onboarding_completed"
private const val KEY_DEFAULT_FOCUS_NOTIFICATION = "pref_default_focus_notif"
private const val KEY_UNLOCK_ALL_FOCUS = "pref_unlock_all_focus"
private const val KEY_UNLOCK_FOCUS_AUTH = "pref_unlock_focus_auth"
private const val FOCUS_NOTIFICATION_ASSET = "images/notification1.png"
private const val NORMAL_NOTIFICATION_ASSET = "images/notification2.png"
private const val FOCUS_TUTORIAL_URL =
    "https://hyperisland.1812z.top/getting-started.html#%E7%AC%AC%E4%B8%89%E6%AD%A5-%E5%9C%A8-hyperceiler-%E4%B8%AD%E5%BC%80%E5%90%AF%E3%80%8C%E7%A7%BB%E9%99%A4%E7%84%A6%E7%82%B9%E9%80%9A%E7%9F%A5%E7%99%BD%E5%90%8D%E5%8D%95%E3%80%8D%E5%92%8C%E3%80%8C%E8%A7%A3%E9%94%81%E7%84%A6%E7%82%B9%E9%80%9A%E7%9F%A5%E7%99%BD%E5%90%8D%E5%8D%95%E9%AA%8C%E8%AF%81%E3%80%8D"
