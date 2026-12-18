package com.melox.player.cloud

internal const val CLOUD_SONG_PREFIX = "melox://song/"

/** A queue identifier is canonical and carries no query, fragment or credentials. */
internal fun String.cloudSongId(): Long? {
    if (!startsWith(CLOUD_SONG_PREFIX)) return null
    val value = substring(CLOUD_SONG_PREFIX.length).toLongOrNull() ?: return null
    return value.takeIf { it > 0 && this == "$CLOUD_SONG_PREFIX$it" }
}
