package com.milu.music.ui

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavKey

internal const val HOME_TAB_INDEX = 0
internal const val SONGS_TAB_INDEX = 1
internal const val LIBRARY_TAB_INDEX = 2
internal const val SETTINGS_TAB_INDEX = 3
internal const val ROOT_TAB_COUNT = 4

internal fun rootPagerUserScrollEnabled(
    selectedPage: Int,
    homeRecommendationGestureActive: Boolean,
): Boolean = selectedPage != HOME_TAB_INDEX ||
    !homeRecommendationGestureActive

internal fun shouldTriggerTabSwitchHaptic(
    enabled: Boolean,
    selectedPage: Int,
    targetPage: Int,
): Boolean = enabled && selectedPage != targetPage

@Serializable
internal enum class AppRoute {
    ROOT,
    SCAN_SETTINGS,
    MUSIC_STATISTICS,
    LISTENING_STATISTICS,
    PLAYBACK_BEHAVIOR,
    AUDIO_OUTPUT,
    EQUALIZER,
    THEME_SETTINGS,
    INTERFACE_STYLE, // Saved routes from older versions redirect to Theme Settings.
    MAIN_BACKGROUND,
    LYRICS_SETTINGS,
    LYRICS_INTERFACE,
    ABOUT,
    BACKUP, // Keep the saved route readable while the backup screen is unavailable.
    ALBUM_DETAIL,
    ARTIST_DETAIL,
    FOLDER_DETAIL,
    INTERNAL_STORAGE,
    PLAYLISTS,
    ALBUMS,
    ARTISTS,
    FOLDERS,
    PLAYLIST_DETAIL,
    BLOCKED_FOLDERS,
    HIDDEN_SONGS,
    SPONSOR,
    CLOUD,
    LX_SOURCES,
    CLOUD_PHONE,
    CLOUD_QR,
    CLOUD_WEB,
    CLOUD_ALBUM_DETAIL,
    CLOUD_ARTIST_DETAIL,
    CLOUD_HOME_LIST,
    ASMR_WORK_DETAIL,
    ASMR_ALIST_DIR,
    ASMR_SCRIPT_VIEWER,
}

internal val AppRoute.isCloudLogin: Boolean
    get() = this == AppRoute.CLOUD_PHONE || this == AppRoute.CLOUD_QR || this == AppRoute.CLOUD_WEB

// Normalize legacy saved state before it can enter the visible stack.
internal fun AppRoute.restoredRoute(): AppRoute = when (this) {
    AppRoute.BACKUP, AppRoute.SCAN_SETTINGS, AppRoute.MUSIC_STATISTICS,
    AppRoute.BLOCKED_FOLDERS, AppRoute.HIDDEN_SONGS, AppRoute.INTERNAL_STORAGE,
    AppRoute.ALBUMS, AppRoute.ARTISTS, AppRoute.FOLDERS,
    AppRoute.ALBUM_DETAIL, AppRoute.ARTIST_DETAIL, AppRoute.FOLDER_DETAIL,
    AppRoute.SPONSOR -> AppRoute.ROOT
    AppRoute.INTERFACE_STYLE -> AppRoute.THEME_SETTINGS
    else -> this
}

@Serializable
internal data class AppNavDestination(
    val route: AppRoute,
    val contentKey: String? = null,
    val depth: Int,
) : NavKey

// Keep miuix-nav identity tied to the stack slot so a return can swap the displayed
// detail object without changing a pop into a forward replacement transition.
internal fun AppNavDestination.entryContentKey(): String =
    "melox:${route.name}:$depth"

internal fun selectedSidebarShortcut(
    destinations: List<AppNavDestination>,
    sidebarRoutes: List<AppRoute>,
): Int? = destinations.asReversed()
    .firstNotNullOfOrNull { destination -> sidebarRoutes.indexOf(destination.route).takeIf { it >= 0 } }

internal fun sidebarShortcutPrimaryPage(route: AppRoute?): Int? = when (route) {
    AppRoute.PLAYLISTS -> HOME_TAB_INDEX
    else -> null
}

internal fun synchronizeAppNavBackStack(
    backStack: NavBackStack,
    destinations: List<AppNavDestination>,
) {
    var sharedCount = 0
    while (sharedCount < backStack.size && sharedCount < destinations.size) {
        val current = backStack[sharedCount] as? AppNavDestination ?: break
        val target = destinations[sharedCount]
        if (current.entryContentKey() != target.entryContentKey()) break
        if (current != target) backStack[sharedCount] = target
        sharedCount += 1
    }
    while (backStack.size > sharedCount) backStack.removeAt(backStack.lastIndex)
    for (index in sharedCount until destinations.size) backStack.add(destinations[index])
}
