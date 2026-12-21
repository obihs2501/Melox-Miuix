package com.milu.music.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.blur.textureBlurEffect
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.milu.music.model.DEFAULT_CUSTOM_BACKGROUND_CARD_BLUR_PERCENT
import com.milu.music.model.normalizeCustomBackgroundCardBlurPercent
import com.milu.music.model.normalizeCustomBackgroundCardOpacityPercent

internal data class TopBarBlurSettings(
    val blurEnabled: Boolean,
)

internal val LocalTopBarBlurSettings = compositionLocalOf<TopBarBlurSettings> {
    error("No TopBarBlurSettings provided")
}

internal val LocalBottomSheetBlurBackdrop = compositionLocalOf<LayerBackdrop?> { null }
internal val LocalRootOverlayBackdropConsumers = compositionLocalOf<MutableMap<Any, Unit>?> { null }

@Composable
internal fun Modifier.captureRootOverlayBackdrop(backdrop: LayerBackdrop?, menuActive: () -> Boolean): Modifier {
    if (backdrop == null) return this
    val consumers = LocalRootOverlayBackdropConsumers.current
    return if (consumers?.isNotEmpty() == true || menuActive()) {
        layerBackdrop(backdrop)
    } else this
}

@Composable
internal fun TrackRootOverlayBackdrop(active: Boolean) {
    val consumers = LocalRootOverlayBackdropConsumers.current ?: return
    if (active) {
        val key = remember { Any() }
        DisposableEffect(consumers, key) {
            consumers[key] = Unit
            onDispose { consumers.remove(key) }
        }
    }
}

@Composable
internal fun rememberRootOverlayDismissFinished(show: Boolean, onDismissFinished: (() -> Unit)?): () -> Unit {
    var retained by remember { mutableStateOf(false) }
    val latestShow by rememberUpdatedState(show)
    val latestCallback by rememberUpdatedState(onDismissFinished)
    if (show && !retained) SideEffect { retained = true }
    TrackRootOverlayBackdrop(show || retained)
    return remember {
        {
            if (!latestShow) retained = false
            latestCallback?.invoke()
        }
    }
}

internal val LocalPageSurfaceBackdrop = compositionLocalOf<LayerBackdrop?> { null }
internal val LocalPageCardBlurRadius = compositionLocalOf { NormalBarBlurRadius }
internal val LocalPageCardSurfaceAlpha = compositionLocalOf { NormalBarSurfaceAlpha }

internal fun pageCardSurfaceAlpha(opacityPercent: Int): Float =
    normalizeCustomBackgroundCardOpacityPercent(opacityPercent) / 100f

internal fun pageCardBlurRadius(percent: Int): Float =
    NormalBarBlurRadius * normalizeCustomBackgroundCardBlurPercent(percent) / DEFAULT_CUSTOM_BACKGROUND_CARD_BLUR_PERCENT

@Composable
internal fun rememberPageSurfaceBackdrop(): LayerBackdrop? {
    // Cards and rails use a static translucent material; sampling a full-page backdrop per
    // element is too expensive when a custom background is shown.
    return null
}

internal fun pageSurfaceBlurEnabled(
    hasBackground: Boolean,
    blurEnabled: Boolean,
    runtimeSupported: Boolean,
): Boolean = hasBackground && blurEnabled && runtimeSupported

@Composable
internal fun rememberBlurBackdrop(
    includeCustomBackground: Boolean = true,
    captureCoordinates: () -> LayoutCoordinates? = { null },
    opaqueContent: Boolean = false,
): LayerBackdrop? {
    val currentSettings = LocalTopBarBlurSettings.current
    if (!currentSettings.blurEnabled || !isRuntimeShaderSupported()) return null
    // A full-size opaque body already includes its surface in the recording.
    if (opaqueContent) return rememberLayerBackdrop()
    val surfaceColor = MiuixTheme.colorScheme.surface
    val fixedBackground = LocalFixedPageBackground.current.takeIf { includeCustomBackground }
    // Keep the underlay exclusive to the sample and record the foreground only once.
    return rememberLayerBackdrop(onDrawUnderlay = {
        if (fixedBackground != null) {
            fixedBackground.refreshSignal()
            drawFixedWallpaper(
                background = fixedBackground,
                positionInRoot = captureCoordinates()?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero,
            )
        } else {
            drawRect(surfaceColor)
        }
    })
}

@Composable
internal fun Modifier.pageTextureBlur(
    backdrop: LayerBackdrop,
    shape: Shape = RectangleShape,
    blurRadius: Float = NormalBarBlurRadius,
    surfaceAlpha: Float = NormalBarSurfaceAlpha,
): Modifier {
    val refreshSignal = LocalFixedPageBackground.current?.refreshSignal
    val colors = barBlurColors(surfaceAlpha = surfaceAlpha)
    if (refreshSignal == null) return textureBlur(backdrop, shape, blurRadius, colors = colors)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = { textureBlurEffect(blurRadiusX = blurRadius, colors = colors) },
        onDrawBehind = { refreshSignal() },
    )
}

@Composable
internal fun Modifier.refreshFixedWallpaperSample(): Modifier {
    // The fixed wallpaper now draws its bitmap directly and invalidates itself, so the whole page
    // no longer needs to redraw on every pager motion frame.
    return this
}

@Composable
internal fun LayerBackdrop?.miuixBarColor(): Color =
    topBarContainerColor(
        hasWallpaper = LocalTopBarWallpaperVisible.current,
        hasBackdrop = this != null,
        fallbackColor = MiuixTheme.colorScheme.surface,
    )

internal fun topBarContainerColor(hasWallpaper: Boolean, hasBackdrop: Boolean, fallbackColor: Color): Color =
    if (hasWallpaper || hasBackdrop) Color.Transparent else fallbackColor

@Composable
internal fun bottomSheetCardColor(): Color =
    top.yukonga.miuix.kmp.glass.GlassCardDefaults.color()

@Composable
internal fun bottomSheetDirectContentColor(): Color =
    if (LocalBottomSheetBlurBackdrop.current == null) {
        MiuixTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }

internal val LocalWideTopBackdrop = compositionLocalOf<LayerBackdrop?> { null }

internal val LocalGlassTopBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
internal fun TopBarBackdrop(
    backdrop: LayerBackdrop? = null,
    content: @Composable () -> Unit,
) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalGlassTopBackdrop provides (LocalWideTopBackdrop.current ?: backdrop),
        content = content,
    )
}

@Composable
internal fun GaussianBlurredBar(
    backdrop: LayerBackdrop?,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = if (backdrop != null) {
            Modifier.textureBlur(
                backdrop = backdrop,
                shape = RectangleShape,
                blurRadius = NormalBarBlurRadius,
                colors = barBlurColors(),
            )
        } else {
            Modifier
        },
    ) {
        content()
    }
}

@Composable
internal fun barBlurColors(
    progressive: Boolean = false,
    surfaceColor: Color = MiuixTheme.colorScheme.surface,
    surfaceAlpha: Float = if (progressive) 0.3f else NormalBarSurfaceAlpha,
): BlurColors = BlurDefaults.blurColors(
    blendColors = listOf(
        BlendColorEntry(color = surfaceColor.copy(alpha = surfaceAlpha.coerceIn(0f, 1f))),
    ),
)

internal const val NormalBarBlurRadius = 25f
private const val NormalBarSurfaceAlpha = 0.8f
