package com.milu.music.ui.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.ContentScale
import com.milu.music.ui.LocalFloatingNavigationRailInset
import com.milu.music.ui.LocalOriginalNavigationRailInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.milu.music.R
import com.milu.music.ui.navigation.LocalWindowBackDispatcherOwner
import top.yukonga.miuix.kmp.upstream.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.upstream.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.upstream.glass.rememberGlassSearchBarAlpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.milu.music.data.repository.CustomBackgroundRepository
import com.milu.music.data.repository.LoadedCustomBackground
import com.milu.music.model.AppSettings
import com.milu.music.model.normalizeCustomBackgroundBlurPercent
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal val LocalAlphabetIndexBottomPadding = compositionLocalOf { 0.dp }
internal val LocalMiniPlayerBottomPadding = compositionLocalOf { 0.dp }
internal val LocalAlphabetIndexTopBarHeight = compositionLocalOf<MutableIntState?> { null }
internal val LocalPageAlphabetIndexPadding = compositionLocalOf<PaddingValues> { PaddingValues() }

internal val LocalCustomPageBackground = compositionLocalOf<ImageBitmap?> { null }
internal val LocalCustomBackgroundDimAlpha = compositionLocalOf { 0f }
internal val LocalCustomBackgroundBlurRadius = compositionLocalOf { 0f }
internal val LocalTopBarWallpaperVisible = compositionLocalOf { false }
internal val LocalRootPageWallpaperFixed = compositionLocalOf { false }
internal val LocalFixedPageBackground = compositionLocalOf<FixedPageBackground?> { null }

internal class FixedPageBackground(
    val backdrop: LayerBackdrop,
    val image: ImageBitmap,
    val dimAlpha: Float,
    val surfaceColor: Color,
    val rootSizeState: MutableState<IntSize>,
    refreshSignal: () -> Float,
) {
    var motionPosition by mutableStateOf(IntOffset.Zero)
    val refreshSignal: () -> Float = {
        refreshSignal() + motionPosition.x + motionPosition.y
    }
}

/**
 * Draws the wallpaper directly from its (already blurred) bitmap, aligned to the root window and
 * offset by [positionInRoot] so it stays stationary while the containing page moves. This avoids
 * sampling a full-screen backdrop layer on every frame, which made custom backgrounds lag.
 */
internal fun DrawScope.drawFixedWallpaper(
    background: FixedPageBackground,
    positionInRoot: Offset = Offset.Zero,
) {
    drawRect(background.surfaceColor)
    val rootSize = background.rootSizeState.value
    val image = background.image
    if (rootSize.width <= 0 || rootSize.height <= 0 || image.width <= 0 || image.height <= 0) return
    val scale = maxOf(rootSize.width.toFloat() / image.width, rootSize.height.toFloat() / image.height)
    val srcWidth = (rootSize.width / scale).roundToInt().coerceIn(1, image.width)
    val srcHeight = (rootSize.height / scale).roundToInt().coerceIn(1, image.height)
    val dstOffset = IntOffset(
        (-positionInRoot.x).roundToInt(),
        (-positionInRoot.y).roundToInt(),
    )
    drawImage(
        image = image,
        srcOffset = IntOffset((image.width - srcWidth) / 2, (image.height - srcHeight) / 2),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = dstOffset,
        dstSize = rootSize,
        filterQuality = FilterQuality.Low,
    )
    if (background.dimAlpha > 0f) {
        drawRect(
            color = Color.Black.copy(alpha = background.dimAlpha.coerceIn(0f, 1f)),
            topLeft = Offset(dstOffset.x.toFloat(), dstOffset.y.toFloat()),
            size = Size(rootSize.width.toFloat(), rootSize.height.toFloat()),
        )
    }
}

@Composable
internal fun Modifier.trackFixedWallpaperMotion(): Modifier {
    val background = LocalFixedPageBackground.current ?: return this
    return onLayoutRectChanged(throttleMillis = 0, debounceMillis = 0) {
        background.motionPosition = it.positionInRoot
    }
}

@Composable
internal fun FixedPageBackgroundHost(
    modifier: Modifier = Modifier,
    refreshSignal: () -> Float,
    opaqueContent: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val parentBackground = LocalFixedPageBackground.current
    val image = LocalCustomPageBackground.current
    val dimAlpha = LocalCustomBackgroundDimAlpha.current
    val surfaceColor = MiuixTheme.colorScheme.surface
    val currentRefreshSignal by rememberUpdatedState(refreshSignal)
    val backdrop = parentBackground?.backdrop ?: rememberLayerBackdrop()
    val rootSizeState = parentBackground?.rootSizeState ?: remember { mutableStateOf(IntSize.Zero) }
    val fixedBackground = if (image != null) {
        remember(backdrop, parentBackground, image, dimAlpha, surfaceColor, rootSizeState) {
            FixedPageBackground(
                backdrop = backdrop,
                image = image,
                dimAlpha = dimAlpha,
                surfaceColor = surfaceColor,
                rootSizeState = rootSizeState,
            ) {
                currentRefreshSignal() + (parentBackground?.refreshSignal?.invoke() ?: 0f)
            }
        }
    } else null
    // Keep the pager mounted when an image is selected, removed or still decoding.
    Box(
        if (parentBackground == null) {
            modifier.onSizeChanged { rootSizeState.value = it }
        } else modifier,
    ) {
        if (parentBackground == null && (image != null || !opaqueContent)) {
            PageWallpaper(image, dimAlpha, fixedWallpaper = null, modifier = Modifier.matchParentSize())
        }
        if (image != null && parentBackground != null) {
            // Fill exposed pager edges even when an intervening navigation host is opaque.
            Box(Modifier.matchParentSize().fixedWallpaperRegion(parentBackground))
        }
        CompositionLocalProvider(LocalFixedPageBackground provides fixedBackground) {
            content()
        }
    }
}

@Composable
private fun Modifier.fixedWallpaperRegion(background: FixedPageBackground): Modifier {
    var positionInRoot by remember { mutableStateOf(IntOffset.Zero) }
    return onLayoutRectChanged(throttleMillis = 0, debounceMillis = 0) {
        positionInRoot = it.positionInRoot
    }.drawWithCache {
        onDrawBehind {
            // Read inside this drawing layer so pager motion invalidates the draw.
            background.refreshSignal()
            drawFixedWallpaper(
                background = background,
                positionInRoot = Offset(positionInRoot.x.toFloat(), positionInRoot.y.toFloat()),
            )
        }
    }
}

@Composable
internal fun rememberCustomPageBackground(
    settings: AppSettings,
    prepared: LoadedCustomBackground?,
    blurPercentOverride: Int? = null,
): ImageBitmap? {
    if (!settings.customBackgroundEnabled) return null
    val id = settings.customBackgroundId ?: return null
    // Always blur the bitmap once on the CPU; a per-frame runtime shader over the full screen is
    // far too expensive and made pages with a custom background lag.
    val percent = normalizeCustomBackgroundBlurPercent(blurPercentOverride ?: settings.customBackgroundBlurPercent)
    val preparedImage = remember(prepared?.rendered) { prepared?.rendered?.asImageBitmap() }
    // A prepared startup image is usable immediately, without another composition cycle.
    if (prepared?.id == id && prepared.blurPercent == percent) return preparedImage
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { CustomBackgroundRepository(context) }
    return produceState<ImageBitmap?>(preparedImage, prepared, percent, id) {
        if (prepared == null) {
            value = null
        } else if (prepared.id == id) {
            value = if (prepared.blurPercent == percent) {
                preparedImage
            } else {
                repository.blurImage(prepared.source, percent)?.asImageBitmap()
            }
        }
    }.value
}

internal fun customWallpaperBlurRadius(percent: Int): Float {
    val strength = normalizeCustomBackgroundBlurPercent(percent) / 100f
    // Preserve the old slider's gradual low end and stronger upper range.
    return 100f * strength * (1f + 7f * strength * strength) / 8f
}

@Composable
internal fun Modifier.customPageBackground(): Modifier {
    val background = LocalFixedPageBackground.current ?: return this
    return fixedWallpaperRegion(background)
}

@Composable
internal fun rootPageContainerColor(): Color {
    val surface = MiuixTheme.colorScheme.surface
    if (LocalCustomPageBackground.current != null) return Color.Transparent
    // The root body paints opaque surfaces inside the overlay capture.
    return if (surface.alpha == 1f) Color.Unspecified else surface
}

@Composable
private fun PageWallpaper(
    image: ImageBitmap?,
    dimAlpha: Float,
    fixedWallpaper: FixedPageBackground?,
    modifier: Modifier = Modifier,
) {
    val surfaceColor = MiuixTheme.colorScheme.surface
    Box(modifier.background(surfaceColor)
        .then(fixedWallpaper?.let { Modifier.fixedWallpaperRegion(it) } ?: Modifier)) {
        if (image != null && fixedWallpaper == null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (dimAlpha > 0f) Box(Modifier.matchParentSize()
                .background(Color.Black.copy(alpha = dimAlpha.coerceIn(0f, 1f))))
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun PageScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    hasAlphabetIndex: Boolean = false,
    content: @Composable (PaddingValues) -> Unit,
) {
    val indexTopBarHeight = remember(hasAlphabetIndex) {
        if (hasAlphabetIndex) mutableIntStateOf(0) else null
    }
    val indexBottomPadding = LocalAlphabetIndexBottomPadding.current
    val floatingRailInset = LocalFloatingNavigationRailInset.current
    val originalRailInsets = LocalOriginalNavigationRailInsets.current
    val landscapeNavigation = com.milu.music.ui.LocalLandscapeNavigation.current
    val blurSettings = LocalTopBarBlurSettings.current
    val effectsActive = blurSettings.blurEnabled && isRuntimeShaderSupported()
    val topBackdrop = if (effectsActive) rememberLayerBackdrop() else null
    val scrollContent = remember { TopBarScrollContent() }
    val searchPage = remember { GlassSearchPage() }
    val searchExpanded = searchPage.isExpanded
    val searchAlpha = rememberGlassSearchBarAlpha(searchExpanded)
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val image = LocalCustomPageBackground.current
    val dimAlpha = LocalCustomBackgroundDimAlpha.current
    val surfaceColor = MiuixTheme.colorScheme.surface
    val fixedWallpaper = LocalFixedPageBackground.current.takeIf { LocalRootPageWallpaperFixed.current }
    // Cards use a static translucent material instead of sampling an offscreen page layer.
    val surfaceBackdrop: LayerBackdrop? = null
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)
    val statusBarSpace = WindowInsets.statusBarsIgnoringVisibility.only(WindowInsetsSides.Top)
    val searchTopInsets = safeInsets.only(WindowInsetsSides.Top)
    val searchTopPadding = landscapeNavigation?.searchTopPadding ?: { 0.dp }
    val searchStartInset = WindowInsets(
        left = if (layoutDirection == LayoutDirection.Ltr) floatingRailInset else 0.dp,
        right = if (layoutDirection == LayoutDirection.Rtl) floatingRailInset else 0.dp,
    )
    val railOverlayInsets = landscapeNavigation?.overlayInsets ?: originalRailInsets
    val originalRailPadding = originalRailInsets?.asPaddingValues()
    val searchHorizontalInsets = safeInsets.only(WindowInsetsSides.Horizontal)
        .add(railOverlayInsets ?: searchStartInset)
    Box(modifier = modifier.onGloballyPositioned { scrollContent.bounds = it.boundsInRoot() }) {
        CompositionLocalProvider(LocalPageSurfaceBackdrop provides surfaceBackdrop, LocalGlassSearchPage provides searchPage, LocalTopBarScrollContent provides scrollContent) {
            Scaffold(
                modifier = Modifier.fillMaxSize()
                    .graphicsLayer { alpha = searchAlpha.value }
                    .then(if (searchExpanded || searchPage.transitionActive) Modifier.clearAndSetSemantics { } else Modifier),
                // PageWallpaper fills the body, including insets, before the top bar samples it.
                containerColor = if (surfaceColor.alpha == 1f) Color.Unspecified else surfaceColor,
                contentWindowInsets = safeInsets.union(statusBarSpace),
                topBar = {
                    CompositionLocalProvider(
                        LocalTopBarWallpaperVisible provides (image != null),
                        LocalWideTopBackdrop provides topBackdrop,
                        LocalAlphabetIndexTopBarHeight provides indexTopBarHeight,
                    ) {
                        Box(
                            if (originalRailPadding != null) Modifier.padding(originalRailPadding) else Modifier,
                        ) {
                            topBar()
                        }
                    }
                },
            ) { padding ->
                val railPadding = railOverlayInsets?.asPaddingValues()
                val pagePadding = remember(padding, railPadding, floatingRailInset, layoutDirection) {
                    padding.adjustPadding(start = {
                        it + floatingRailInset + (railPadding?.calculateStartPadding(layoutDirection) ?: 0.dp)
                    })
                }
                val indexPadding = remember(padding, density, indexTopBarHeight, indexBottomPadding) {
                    object : PaddingValues {
                        override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
                            if (layoutDirection == LayoutDirection.Rtl) padding.calculateLeftPadding(layoutDirection) else 0.dp

                        override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
                            if (layoutDirection == LayoutDirection.Ltr) padding.calculateRightPadding(layoutDirection) else 0.dp

                        override fun calculateTopPadding(): Dp =
                            indexTopBarHeight?.intValue?.takeIf { it > 0 }?.let { with(density) { it.toDp() } }
                                ?: padding.calculateTopPadding()

                        override fun calculateBottomPadding(): Dp = indexBottomPadding
                    }
                }
                Box(Modifier.fillMaxSize().then(topBackdrop?.let { Modifier.layerBackdrop(it) } ?: Modifier)) {
                    // Root pages draw the stationary window image; secondary pages crop locally.
                    PageWallpaper(image, dimAlpha, fixedWallpaper, Modifier.matchParentSize())
                    CompositionLocalProvider(LocalPageAlphabetIndexPadding provides indexPadding) {
                        content(pagePadding)
                    }
                }
            }
            searchPage.session?.let { session ->
                val searchScrollContent = remember { TopBarScrollContent() }
                val searchSafeTopPadding = searchTopInsets.asPaddingValues()
                val searchSafePadding = safeInsets.asPaddingValues()
                val miniPlayerBottomPadding = LocalMiniPlayerBottomPadding.current
                val searchResultPadding = remember(searchSafeTopPadding, searchSafePadding, searchTopPadding, miniPlayerBottomPadding) {
                    object : PaddingValues {
                        override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = 0.dp

                        override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = 0.dp

                        override fun calculateTopPadding(): Dp =
                            searchSafeTopPadding.calculateTopPadding() + searchTopPadding() +
                                GlassSearchOverlayDefaults.BarHeight +
                                GlassSearchOverlayDefaults.VerticalPadding * 2

                        override fun calculateBottomPadding(): Dp =
                            maxOf(searchSafePadding.calculateBottomPadding(), miniPlayerBottomPadding) + 24.dp
                    }
                }
                val searchWallpaperBackdrop: LayerBackdrop? = null
                val searchWallpaper: (@Composable BoxScope.() -> Unit)? = if (image != null) {
                    {
                        PageWallpaper(image, dimAlpha, fixedWallpaper, Modifier.matchParentSize())
                    }
                } else null
                val backOwner = LocalWindowBackDispatcherOwner.current ?: LocalNavigationEventDispatcherOwner.current
                DisposableEffect(searchPage) {
                    onDispose {
                        searchPage.transitionActive = false
                    }
                }
                val backOwnerLocals = if (backOwner != null) {
                    arrayOf(LocalNavigationEventDispatcherOwner provides backOwner)
                } else emptyArray()
                CompositionLocalProvider(*backOwnerLocals) {
                    GlassSearchOverlay(
                        expanded = session.expanded.value,
                        scrollMaterialThreshold = 0.dp,
                        onDismissRequest = session.onDismiss.value,
                        label = session.label.value,
                        horizontalInsetsModifier = Modifier.windowInsetsPadding(searchHorizontalInsets),
                        topInsets = searchTopInsets,
                        searchTopPadding = searchTopPadding,
                        scrollOffset = { searchScrollContent.distance ?: 0f },
                        blurEnabled = effectsActive,
                        searchIcon = glassSearchIcon,
                        closeIcon = glassCloseIcon,
                        queryState = session.queryState.value,
                        pageActive = session.pageActive.value,
                        requestFocusOnExpand = session.focused.value,
                        onFocusedChange = session.onFocusedChange.value,
                        onActiveChange = { searchPage.transitionActive = it },
                        clearContentDescription = stringResource(R.string.search_clear),
                        cancelContentDescription = stringResource(R.string.search_cancel),
                        background = searchWallpaper,
                    ) { draft ->
                        val exiting = if (searchExpanded) Modifier else Modifier.clearAndSetSemantics { }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                    }
                                }
                            }
                        Box(
                            Modifier.fillMaxSize().then(exiting)
                                .windowInsetsPadding(searchHorizontalInsets)
                                .onGloballyPositioned { searchScrollContent.bounds = it.boundsInRoot() },
                        ) {
                            CompositionLocalProvider(
                                LocalPageSurfaceBackdrop provides searchWallpaperBackdrop,
                                LocalTopBarScrollContent provides searchScrollContent,
                                LocalGlassSearchPage provides null,
                                LocalGlassSearchQuery provides draft,
                            ) {
                                content(searchResultPadding)
                            }
                        }
                    }
                }
            }
        }
    }
}
