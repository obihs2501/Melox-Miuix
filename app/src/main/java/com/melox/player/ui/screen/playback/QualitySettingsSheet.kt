package com.melox.player.ui.screen.playback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melox.cloud.api.AudioQuality
import com.melox.player.R
import com.melox.player.ui.component.Icon
import com.melox.player.ui.component.OverlayBottomSheet
import com.melox.player.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.glass.GlassCard as Card
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun AudioQuality.shortLabelRes(): Int = when (this) {
    AudioQuality.Standard -> R.string.playback_quality_short_standard
    AudioQuality.High -> R.string.playback_quality_short_high
    AudioQuality.Lossless -> R.string.playback_quality_short_lossless
    AudioQuality.HiRes -> R.string.playback_quality_short_hires
    AudioQuality.Surround -> R.string.playback_quality_short_surround
    AudioQuality.Immersive -> R.string.playback_quality_short_immersive
    AudioQuality.Master -> R.string.playback_quality_short_master
    AudioQuality.Dolby -> R.string.playback_quality_short_dolby
}

@Composable
internal fun QualitySettingsSheet(
    show: Boolean,
    selected: AudioQuality,
    onSelect: (AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val labels = stringArrayResource(R.array.cloud_qualities)
    OverlayBottomSheet(
        show = show,
        modifier = modifier,
        title = stringResource(R.string.cloud_quality),
        enableWindowDim = true,
        onDismissRequest = onDismiss,
        progressiveBlur = true,
        scrollOffset = { scrollState.value.toFloat() },
    ) { headerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .overScrollVertical(isEnabled = { scrollState.maxValue > 0 })
                .verticalScroll(scrollState, overscrollEffect = null)
                .padding(headerPadding)
                .padding(bottom = bottomPadding + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                AudioQuality.entries.forEach { quality ->
                    val isSelected = quality == selected
                    BasicComponent(
                        title = labels.getOrElse(quality.ordinal) { quality.name },
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onSelect(quality)
                            onDismiss()
                        },
                        endActions = if (isSelected) {
                            {
                                Icon(
                                    imageVector = MiuixIcons.Symbol.Ok.toImageVector(),
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                        } else null,
                    )
                }
            }
        }
    }
}
