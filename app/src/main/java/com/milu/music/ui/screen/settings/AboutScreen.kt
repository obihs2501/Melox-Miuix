package com.milu.music.ui.screen.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDialogActions
import com.milu.music.update.AppReleaseInfo
import com.milu.music.update.AppUpdateChecker
import com.milu.music.update.UpdateCheckResult
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.preference.SwitchPreference
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.milu.music.BuildConfig
import com.milu.music.R
import com.milu.music.ui.component.AppNameTitle
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.effect.AboutEffectBackground
import com.milu.music.ui.component.rememberBlurBackdrop
import com.milu.music.ui.component.PageCard as Card
import com.milu.music.ui.component.LocalCustomPageBackground
import top.yukonga.miuix.kmp.basic.CardDefaults
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.TopAppBar
import com.milu.music.ui.component.LocalPageSurfaceBackdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.topBarIconSize
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.milu.music.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun AboutScreen(
    bottomContentPadding: Dp,
    customBackgroundSelected: Boolean,
    onBack: () -> Unit,
    onOpenSponsor: () -> Unit,
    autoCheckUpdate: Boolean = true,
    onAutoCheckUpdateChange: (Boolean) -> Unit = {},
) {
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val scrollProgress by remember {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> {
                    val spacer = listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == "aboutHeaderSpacer" }
                    if (spacer != null && spacer.size > 0) {
                        (listState.firstVisibleItemScrollOffset.toFloat() / spacer.size)
                            .coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
            }
        }
    }

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = stringResource(R.string.settings_about_title),
                    expandable = false,
                    modifier = Modifier,
                    scrollBehavior = scrollBehavior,
                    titleColor = MiuixTheme.colorScheme.onSurface,
                    glassTitleAlpha = { ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = navigationBackIcon(),
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.topBarIconSize(),
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            AboutContent(
                padding = padding,
                listState = listState,
                scrollBehavior = scrollBehavior,
                scrollProgress = { scrollProgress },
                bottomContentPadding = bottomContentPadding,
                customBackgroundSelected = customBackgroundSelected,
                onOpenSponsor = onOpenSponsor,
                autoCheckUpdate = autoCheckUpdate,
                onAutoCheckUpdateChange = onAutoCheckUpdateChange,
            )
        }
    }
}

@Composable
private fun AboutContent(
    padding: PaddingValues,
    listState: androidx.compose.foundation.lazy.LazyListState,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    scrollProgress: () -> Float,
    bottomContentPadding: Dp,
    customBackgroundSelected: Boolean,
    onOpenSponsor: () -> Unit,
    autoCheckUpdate: Boolean,
    onAutoCheckUpdateChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val density = LocalDensity.current
    val versionName = BuildConfig.VERSION_NAME.ifBlank { "1.0.0" }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var availableRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    val upToDateFmt = stringResource(R.string.about_check_update_latest)
    val checkFailedFmt = stringResource(R.string.about_check_update_failed)
    val gitBranch = BuildConfig.GIT_BRANCH
    val gitSha = BuildConfig.GIT_SHA
    val buildTime = BuildConfig.BUILD_TIME
    val buildType = BuildConfig.BUILD_TYPE
    val sourceUrl = "$DERIVED_REPO_URL/tree/$gitSha"
    var headerHeight by remember { mutableStateOf(190.dp) }
    var contentBackdropCaptureCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val customBackgroundVisible = LocalCustomPageBackground.current != null
    val effectBackdrop = if (customBackgroundVisible || customBackgroundSelected) null else {
        rememberBlurBackdrop(includeCustomBackground = false,
            captureCoordinates = { contentBackdropCaptureCoordinates })
    }
    val contentBackdrop = if (customBackgroundVisible) LocalPageSurfaceBackdrop.current else effectBackdrop
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val logoBlend = remember(isDark) {
        if (isDark) {
            listOf(
                BlendColorEntry(Color(0xE6A1A1A1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4DE6E6E6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xFF1AF500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xCC4A4A4A), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xFF4F4F4F), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xFF1AF200), BlurBlendMode.Lab),
            )
        }
    }
    val cardBlend = remember(isDark) {
        if (isDark) {
            listOf(
                BlendColorEntry(Color(0x4DA9A9A9), BlurBlendMode.Luminosity),
                BlendColorEntry(Color(0x1A9C9C9C), BlurBlendMode.PlusDarker),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0x340034F9), BlurBlendMode.Overlay),
                BlendColorEntry(Color(0xB3FFFFFF), BlurBlendMode.HardLight),
            )
        }
    }

    AboutEffectBackground(
        modifier = Modifier.fillMaxSize(),
        useCustomBackground = customBackgroundSelected,
        backgroundModifier =
            effectBackdrop?.let { Modifier.onGloballyPositioned { coordinates -> contentBackdropCaptureCoordinates = coordinates }.layerBackdrop(it) } ?: Modifier,
        alpha = { 1f - scrollProgress() },
    ) {
        AboutHeader(
            versionName = versionName,
            contentPadding = padding,
            scrollProgress = scrollProgress,
            logoBlend = logoBlend,
            backdrop = contentBackdrop,
            onHeightChanged = { height ->
                headerHeight = with(density) { height.toDp() }
            },
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = padding.adjustPadding(
                top = { it + if (customBackgroundSelected || customBackgroundVisible) 12.dp else 0.dp },
                bottom = { maxOf(it, bottomContentPadding) },
            ),
            overscrollEffect = null,
        ) {
            item(key = "aboutHeaderSpacer") {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeight + 218.dp),
                )
            }
            item(key = "aboutOptions") {
                Box {
                    Spacer(Modifier.fillParentMaxHeight())
                    val cardModifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp)
                        .then(
                            contentBackdrop?.takeUnless { customBackgroundVisible }?.let {
                                Modifier.textureBlur(
                                    backdrop = it,
                                    shape = RoundedCornerShape(16.dp),
                                    blurRadius = 60f,
                                    noiseCoefficient = BlurDefaults.NoiseCoefficient,
                                    colors = BlurDefaults.blurColors(blendColors = cardBlend),
                                )
                            } ?: Modifier,
                        )
                    val cardColors = CardDefaults.defaultColors(
                        color = if (contentBackdrop != null && !customBackgroundVisible) {
                            Color.Transparent
                        } else {
                            MiuixTheme.colorScheme.surfaceContainer
                        },
                        contentColor = MiuixTheme.colorScheme.onSurfaceContainer,
                    )
                    Column {
                        Card(modifier = cardModifier, colors = cardColors) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.about_derived_title),
                                    style = MiuixTheme.textStyles.headline2,
                                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.about_derived_summary),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                        Card(modifier = cardModifier, colors = cardColors) {
                            AboutInfoRow(
                                label = stringResource(R.string.about_version_label),
                                value = versionName,
                            )
                            AboutInfoRow(
                                label = stringResource(R.string.about_branch_label),
                                value = gitBranch,
                            )
                            AboutInfoRow(
                                label = stringResource(R.string.about_commit_label),
                                value = gitSha,
                            )
                            AboutInfoRow(
                                label = stringResource(R.string.about_build_time_label),
                                value = buildTime,
                            )
                            AboutInfoRow(
                                label = stringResource(R.string.about_build_type_label),
                                value = buildType,
                            )
                        }
                        Card(modifier = cardModifier, colors = cardColors) {
                            ArrowPreference(
                                title = stringResource(R.string.about_check_update_title),
                                summary = when {
                                    checkingUpdate -> stringResource(R.string.about_check_update_checking)
                                    updateStatusText != null -> updateStatusText
                                    else -> stringResource(R.string.about_check_update_summary, versionName)
                                },
                                onClick = {
                                    if (checkingUpdate) return@ArrowPreference
                                    checkingUpdate = true
                                    updateStatusText = null
                                    scope.launch {
                                        when (val result = AppUpdateChecker.checkLatest(versionName)) {
                                            is UpdateCheckResult.UpdateAvailable -> {
                                                updateStatusText = context.getString(
                                                    R.string.update_dialog_title,
                                                    result.release.tagName,
                                                )
                                                availableRelease = result.release
                                            }
                                            is UpdateCheckResult.UpToDate -> {
                                                val msg = upToDateFmt.format(result.currentVersion)
                                                updateStatusText = msg
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                            is UpdateCheckResult.Failed -> {
                                                val msg = checkFailedFmt.format(result.reason)
                                                updateStatusText = msg
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        checkingUpdate = false
                                    }
                                },
                            )
                            SwitchPreference(
                                title = stringResource(R.string.about_auto_check_update_title),
                                summary = stringResource(R.string.about_auto_check_update_summary),
                                checked = autoCheckUpdate,
                                onCheckedChange = onAutoCheckUpdateChange,
                            )
                        }
                        Card(modifier = cardModifier, colors = cardColors) {
                            ArrowPreference(
                                title = stringResource(R.string.about_project_title),
                                summary = sourceUrl,
                                endActions = {
                                    ArrowEndLabel(stringResource(R.string.about_github_label))
                                },
                                onClick = {
                                    uriHandler.openUri(sourceUrl)
                                },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.about_license_title),
                                summary = stringResource(R.string.about_license_summary),
                                onClick = {
                                    uriHandler.openUri(GPLV3_URL)
                                },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.about_upstream_sponsor_title),
                                onClick = onOpenSponsor,
                            )
                        }
                        Card(modifier = cardModifier, colors = cardColors) {
                            ArrowPreference(
                                title = stringResource(R.string.about_credit_inefy_title),
                                summary = stringResource(R.string.about_credit_inefy_summary),
                                endActions = {
                                    ArrowEndLabel(stringResource(R.string.about_github_label))
                                },
                                onClick = {
                                    uriHandler.openUri(UPSTREAM_BASE_URL)
                                },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.about_credit_melox_third_title),
                                summary = stringResource(R.string.about_credit_melox_third_summary),
                                endActions = {
                                    ArrowEndLabel(stringResource(R.string.about_github_label))
                                },
                                onClick = {
                                    uriHandler.openUri(MELOX_THIRD_URL)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    AppUpdateDialog(
        release = availableRelease,
        onDismiss = { availableRelease = null },
    )
}

@Composable
internal fun AppUpdateDialog(
    release: AppReleaseInfo?,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var retained by remember { mutableStateOf(release) }
    if (release != null) retained = release
    val shown = retained
    OverlayDialog(
        show = release != null,
        title = shown?.let { stringResource(R.string.update_dialog_title, it.tagName) },
        enableWindowDim = true,
        onDismissRequest = onDismiss,
        onDismissFinished = { if (release == null) retained = null },
    ) {
        if (shown != null) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (shown.notes.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = shown.notes,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                val mirrorUrl = shown.mirroredDownloadUrl
                if (mirrorUrl != null) {
                    BasicComponent(
                        title = stringResource(R.string.update_dialog_mirror_download),
                        onClick = {
                            onDismiss()
                            uriHandler.openUri(mirrorUrl)
                        },
                    )
                }
                OverlayDialogActions(
                    dismissText = stringResource(R.string.update_dialog_later),
                    confirmText = stringResource(R.string.update_dialog_download),
                    onDismiss = onDismiss,
                    onConfirm = {
                        onDismiss()
                        uriHandler.openUri(shown.preferredDownloadUrl)
                    },
                )
            }
        }
    }
}

private const val DERIVED_REPO_URL = "https://github.com/obihs2501/Melox-Miuix"
private const val UPSTREAM_BASE_URL = "https://github.com/Inefy-03/Melox/tree/fae1eb2"
private const val MELOX_THIRD_URL = "https://github.com/MeloX-Third/MeloX-Android"
private const val GPLV3_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
) {
    BasicComponent {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceContainer,
            softWrap = true,
            maxLines = Int.MAX_VALUE,
        )
    }
}

@Composable
private fun ArrowEndLabel(text: String) {
    Text(
        text = text,
        fontSize = MiuixTheme.textStyles.body2.fontSize,
        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}

@Composable
private fun AboutHeader(
    versionName: String,
    contentPadding: PaddingValues,
    scrollProgress: () -> Float,
    logoBlend: List<BlendColorEntry>,
    backdrop: LayerBackdrop?,
    onHeightChanged: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
                top = contentPadding.calculateTopPadding() + 92.dp,
                end = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
            )
            .onSizeChanged { onHeightChanged(it.height) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .requiredSize(112.dp)
                .graphicsLayer {
                    val iconProgress = ((scrollProgress() - 0.35f) / 0.15f).coerceIn(0f, 1f)
                    alpha = 1f - iconProgress
                    scaleX = 1f - iconProgress * 0.05f
                    scaleY = 1f - iconProgress * 0.05f
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_monochrome),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.requiredSize(200.dp)
                    .aboutHeaderBlur(
                        backdrop = backdrop,
                        cornerRadius = 24.dp,
                        blurRadius = 200f,
                        logoBlend = logoBlend,
                    ),
            )
        }

        AppNameTitle(
            modifier = Modifier
                .padding(top = 12.dp, bottom = 5.dp)
                .graphicsLayer {
                    val nameProgress = ((scrollProgress() - 0.20f) / 0.15f).coerceIn(0f, 1f)
                    alpha = 1f - nameProgress
                    scaleX = 1f - nameProgress * 0.05f
                    scaleY = 1f - nameProgress * 0.05f
                }
                .aboutHeaderBlur(
                    backdrop = backdrop,
                    cornerRadius = 16.dp,
                    blurRadius = 150f,
                    logoBlend = logoBlend,
                ),
        )

        Text(
            text = stringResource(R.string.about_version, versionName),
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val versionProgress = ((scrollProgress() - 0.05f) / 0.15f).coerceIn(0f, 1f)
                    alpha = 1f - versionProgress
                    scaleX = 1f - versionProgress * 0.05f
                    scaleY = 1f - versionProgress * 0.05f
                },
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
    }
}

private fun Modifier.aboutHeaderBlur(
    backdrop: LayerBackdrop?,
    cornerRadius: androidx.compose.ui.unit.Dp,
    blurRadius: Float,
    logoBlend: List<BlendColorEntry>,
): Modifier = if (backdrop == null) {
    this
} else {
    textureBlur(
        backdrop = backdrop,
        shape = RoundedCornerShape(cornerRadius),
        blurRadius = blurRadius,
        noiseCoefficient = BlurDefaults.NoiseCoefficient,
        colors = BlurColors(blendColors = logoBlend),
        contentBlendMode = BlendMode.DstIn,
    )
}
