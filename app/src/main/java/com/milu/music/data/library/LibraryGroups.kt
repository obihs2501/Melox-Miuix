package com.milu.music.data.library

import com.milu.music.model.MusicTrack
import java.util.Locale

data class ArtistGroup(
    val key: String,
    val name: String?,
    val tracks: List<MusicTrack>,
    val albumCount: Int,
) {
    val coverTrack: MusicTrack?
        get() = tracks.firstOrNull()
}

internal fun albumGroupKey(
    album: String?,
    albumArtist: String?,
): String = "${album.normalizedGroupValue()}\u0000${albumArtist.normalizedGroupValue()}"

internal fun artistGroupKey(artist: String?): String = artist.normalizedGroupValue()

internal fun displayArtistName(artist: String?): String? =
    splitArtistNames(artist).takeIf { it.isNotEmpty() }?.joinToString(" / ")

private val ArtistNameSeparatorRegex = Regex("""[，,、/&]+""")
private val WhitespaceRegex = Regex("""\s+""")

internal fun splitArtistNames(artist: String?): List<String> = artist
    ?.split(ArtistNameSeparatorRegex)
    ?.map { it.trim().replace(WhitespaceRegex, " ") }
    ?.filter(String::isNotEmpty)
    ?.distinctBy { it.normalizedGroupValue() }
    .orEmpty()

private fun String?.normalizedGroupValue(): String = this
    ?.trim()
    ?.replace(WhitespaceRegex, " ")
    ?.lowercase(Locale.ROOT)
    .orEmpty()
