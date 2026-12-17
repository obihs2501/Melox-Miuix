package com.lladlam.melox.ui.miuix

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

// The sheet and the mini player live in different inset containers. Capture both
// in root coordinates so rotation, keyboard and navigation bars move the origin.
@Stable
internal class PlayerSheetMotion {
    private var source by mutableStateOf(Rect.Zero)
    private val travel get() = source.center.y.coerceAtLeast(1f)
    private val animation = Animatable(0f)
    private var tracking by mutableStateOf<Float?>(null)
    private var releaseSpeed = 0f
    private var settleId by mutableIntStateOf(0)
    val progress: Float get() = (tracking ?: animation.value).coerceIn(0f, 1f)
    private val inMotion by derivedStateOf { progress > 0f }

    @Composable
    fun display(open: Boolean): Boolean {
        LaunchedEffect(open, settleId) {
            val velocity = releaseSpeed
            releaseSpeed = 0f
            tracking?.let { animation.snapTo(it) }
            tracking = null
            animation.animateTo(if (open) 1f else 0f, spring(1f, 360f, .001f), initialVelocity = velocity)
        }
        return open || inMotion
    }

    fun drag(delta: Float) {
        tracking = (progress - delta / travel).coerceIn(0f, 1f)
    }

    fun release(velocity: Float): Boolean {
        releaseSpeed = -velocity / travel
        settleId++
        return progress + releaseSpeed * .15f >= .5f
    }

    fun updateBounds(bounds: Rect) {
        if (!bounds.isEmpty) source = bounds
    }

    fun miniBar(): Modifier = Modifier.onGloballyPositioned { updateBounds(it.boundsInRoot()) }
        .graphicsLayer { alpha = (1f - progress / .30f).coerceIn(0f, 1f) }

    fun container(): Modifier = Modifier.graphicsLayer {
        val p = progress
        val start = source
        alpha = (p / .20f).coerceIn(0f, 1f)
        clip = p < 1f && !start.isEmpty
        if (clip) shape = SheetClip(start, p)
    }

    fun content(): Modifier = Modifier.graphicsLayer {
        val p = progress
        val fade = ((p - .10f) / .50f).coerceIn(0f, 1f)
        alpha = fade * fade * fade
        translationY = source.top * (1f - p)
        scaleX = .88f + .12f * p
        scaleY = scaleX
    }
}

private data class SheetClip(val bar: Rect, val fraction: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val bounds = lerp(bar, Rect(0f, 0f, size.width, size.height), fraction)
        return Outline.Rounded(RoundRect(bounds, CornerRadius(bar.height * .5f * (1f - fraction))))
    }
}
