package com.lladlam.melox.ui.miuix

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * Miuix design-system entry for the fork's core screens.
 *
 * Uses the stock Miuix light/dark palette (following the system) and leaves the
 * legacy Apple-Music-inspired theme untouched for pages that are not migrated yet.
 */
@Composable
fun MeloxMiuixTheme(content: @Composable () -> Unit) {
    val controller = remember { ThemeController(colorSchemeMode = ColorSchemeMode.System) }
    MiuixTheme(controller = controller, content = content)
}
