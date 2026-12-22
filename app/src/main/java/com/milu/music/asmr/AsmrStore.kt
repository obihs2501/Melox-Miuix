package com.milu.music.asmr

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local storage and runtime track registry for the ASMR.one independent space.
 * Stores mirror preference, optional account token, favorite works, recent works,
 * per-track resume positions, and resolved track metadata so playback snapshots survive restarts.
 */
internal class AsmrStore(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.filesDir, "asmr_space").apply { mkdirs() }
    private val prefs = appContext.getSharedPreferences("asmr_space_prefs", Context.MODE_PRIVATE)
    private val favoritesFile = File(dir, "favorites.json")
    private val recentFile = File(dir, "recent.json")
    private val tracksFile = File(dir, "tracks.json")
    private val resumeFile = File(dir, "resume.json")
    private val alistTracksFile = File(dir, "alist_tracks.json")
    private val alistFavDirsFile = File(dir, "alist_fav_dirs.json")

    private val trackRegistry = ConcurrentHashMap<String, AsmrTrackRecord>()
    private val alistTrackRegistry = ConcurrentHashMap<String, AlistTrackRecord>()
    private val alistDirCovers = ConcurrentHashMap<String, String>()
    private val resumeMap = ConcurrentHashMap<String, AsmrResumeEntry>()

    private val _mirrorUrl = MutableStateFlow(
        prefs.getString(KEY_MIRROR, AsmrApiClient.DEFAULT_MIRROR)
            ?.takeIf { it.isNotBlank() }
            ?: AsmrApiClient.DEFAULT_MIRROR,
    )
    val mirrorUrl: StateFlow<String> = _mirrorUrl.asStateFlow()

    private val _alistMirrorUrl = MutableStateFlow(
        prefs.getString(KEY_ALIST_MIRROR, AlistApiClient.DEFAULT_MIRROR)
            ?.takeIf { it.isNotBlank() }
            ?: AlistApiClient.DEFAULT_MIRROR,
    )
    val alistMirrorUrl: StateFlow<String> = _alistMirrorUrl.asStateFlow()

    private val _alistSortOption = MutableStateFlow(
        AlistSortOption.entries.firstOrNull { it.name == prefs.getString(KEY_ALIST_SORT, null) }
            ?: AlistSortOption.MODIFIED_DESC,
    )
    val alistSortOption: StateFlow<AlistSortOption> = _alistSortOption.asStateFlow()

    private val _account = MutableStateFlow(loadAccount())
    val account: StateFlow<AsmrAccount?> = _account.asStateFlow()

    private val _favorites = MutableStateFlow(loadWorks(favoritesFile))
    val favorites: StateFlow<List<AsmrWork>> = _favorites.asStateFlow()

    private val _alistFavoriteDirs = MutableStateFlow(loadAlistFavDirs())
    val alistFavoriteDirs: StateFlow<List<AlistFavoriteDir>> = _alistFavoriteDirs.asStateFlow()

    private val _recentWorks = MutableStateFlow(loadWorks(recentFile))
    val recentWorks: StateFlow<List<AsmrWork>> = _recentWorks.asStateFlow()

    private val _resumeEntries = MutableStateFlow<List<AsmrResumeEntry>>(emptyList())
    val resumeEntries: StateFlow<List<AsmrResumeEntry>> = _resumeEntries.asStateFlow()

    init {
        loadTrackRegistry()
        loadAlistTrackRegistry()
        loadResumeMap()
    }

    fun setMirrorUrl(url: String) {
        val clean = url.trim().removeSuffix("/")
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        prefs.edit().putString(KEY_MIRROR, clean).apply()
        _mirrorUrl.value = clean
    }

    fun setAlistMirrorUrl(url: String) {
        val clean = url.trim().removeSuffix("/")
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        prefs.edit().putString(KEY_ALIST_MIRROR, clean).apply()
        _alistMirrorUrl.value = clean
    }

    fun setAlistSortOption(option: AlistSortOption) {
        prefs.edit().putString(KEY_ALIST_SORT, option.name).apply()
        _alistSortOption.value = option
    }

    fun isAlistFavorite(path: String): Boolean {
        val normalized = AlistApiClient.normalizePath(path)
        return _alistFavoriteDirs.value.any { it.path == normalized }
    }

    fun toggleAlistFavorite(name: String, path: String, coverUrl: String = ""): Boolean {
        val normalized = AlistApiClient.normalizePath(path)
        val current = _alistFavoriteDirs.value
        val exists = current.any { it.path == normalized }
        val updated = if (exists) {
            current.filterNot { it.path == normalized }
        } else {
            listOf(AlistFavoriteDir(name = name.ifBlank { normalized.substringAfterLast('/') }, path = normalized, coverUrl = coverUrl)) +
                current.filterNot { it.path == normalized }
        }
        _alistFavoriteDirs.value = updated
        saveAlistFavDirs(updated)
        return !exists
    }

    fun registerAlistTracks(records: List<AlistTrackRecord>) {
        if (records.isEmpty()) return
        for (rec in records) {
            alistTrackRegistry[rec.contentUri] = rec
        }
        if (alistTrackRegistry.size > MAX_TRACK_REGISTRY) {
            val keys = alistTrackRegistry.keys.take(alistTrackRegistry.size - MAX_TRACK_REGISTRY)
            keys.forEach { alistTrackRegistry.remove(it) }
        }
        saveAlistTrackRegistry()
    }

    fun updateAlistTrackSubtitle(contentUri: String, subtitlePath: String?, subtitleSign: String, subtitleTitle: String?) {
        val existing = alistTrackRegistry[contentUri] ?: return
        alistTrackRegistry[contentUri] = existing.copy(
            subtitlePath = subtitlePath,
            subtitleSign = subtitleSign,
            subtitleTitle = subtitleTitle,
        )
        saveAlistTrackRegistry()
    }

    fun alistTrackRecord(contentUri: String): AlistTrackRecord? = alistTrackRegistry[contentUri]

    fun rememberAlistDirCover(dirPath: String, coverUrl: String) {
        val cleanUrl = coverUrl.trim()
        if (cleanUrl.isEmpty()) return
        alistDirCovers[AlistApiClient.normalizePath(dirPath)] = cleanUrl
    }

    fun findInheritedAlistCover(path: String): String? {
        var cursor = AlistApiClient.normalizePath(path)
        repeat(5) {
            alistDirCovers[cursor]?.takeIf { it.isNotBlank() }?.let { return it }
            if (cursor == "/") return null
            cursor = AlistApiClient.parentPathOf(cursor)
        }
        return null
    }

    fun resolveDisplayMeta(contentUri: String): Pair<String, String> {
        alistTrackRegistry[contentUri]?.let { rec ->
            val primary = rec.album.ifBlank { rec.title }
            val secondary = rec.artist.ifBlank { rec.title }
            return primary to secondary
        }
        trackRegistry[contentUri]?.let { rec ->
            val primary = rec.album.ifBlank { rec.title }
            val secondary = rec.artist.ifBlank { rec.title }
            return primary to secondary
        }
        contentUri.alistTrackPath()?.let { path ->
            val file = path.substringAfterLast('/')
            val parent = AlistApiClient.parentPathOf(path).substringAfterLast('/')
            return parent.ifBlank { file } to file
        }
        contentUri.asmrTrackRef()?.let { ref ->
            val rj = if (ref.workId >= 1_000_000L) "RJ%08d".format(ref.workId) else "RJ%06d".format(ref.workId)
            return rj to "ASMR"
        }
        return "ASMR" to ""
    }

    fun setAccount(account: AsmrAccount?) {
        if (account == null) {
            prefs.edit().remove(KEY_ACCOUNT_USER).remove(KEY_ACCOUNT_TOKEN).apply()
        } else {
            prefs.edit()
                .putString(KEY_ACCOUNT_USER, account.username)
                .putString(KEY_ACCOUNT_TOKEN, account.token)
                .apply()
        }
        _account.value = account
    }

    fun isFavorite(workId: Long): Boolean = _favorites.value.any { it.id == workId }

    fun toggleFavorite(work: AsmrWork): Boolean {
        val current = _favorites.value
        val exists = current.any { it.id == work.id }
        val updated = if (exists) {
            current.filterNot { it.id == work.id }
        } else {
            listOf(work) + current.filterNot { it.id == work.id }
        }
        _favorites.value = updated
        saveWorks(favoritesFile, updated)
        return !exists
    }

    fun recordRecentWork(work: AsmrWork) {
        val updated = (listOf(work) + _recentWorks.value.filterNot { it.id == work.id })
            .take(MAX_RECENT_WORKS)
        _recentWorks.value = updated
        saveWorks(recentFile, updated)
    }

    fun registerTracks(records: List<AsmrTrackRecord>) {
        if (records.isEmpty()) return
        for (record in records) {
            trackRegistry[record.contentUri] = record
        }
        if (trackRegistry.size > MAX_TRACK_REGISTRY) {
            val overflow = trackRegistry.size - MAX_TRACK_REGISTRY
            val keys = trackRegistry.keys.take(overflow)
            keys.forEach { trackRegistry.remove(it) }
        }
        saveTrackRegistry()
    }

    fun updateTrackSubtitle(contentUri: String, subtitleUrl: String?, subtitleTitle: String?) {
        val existing = trackRegistry[contentUri] ?: return
        trackRegistry[contentUri] = existing.copy(
            subtitleUrl = subtitleUrl,
            subtitleTitle = subtitleTitle,
        )
        saveTrackRegistry()
    }

    fun trackRecord(contentUri: String): AsmrTrackRecord? = trackRegistry[contentUri]

    fun resolveStreamUrl(contentUri: String): String? {
        trackRegistry[contentUri]?.streamUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val ref = contentUri.asmrTrackRef() ?: return null
        val base = _mirrorUrl.value.removeSuffix("/")
        return "$base/api/media/stream/${ref.hash}"
    }

    fun resolveCoverUrl(contentUri: String): String? {
        alistTrackRegistry[contentUri]?.coverUrl?.takeIf { it.isNotBlank() }?.let { return it }
        contentUri.alistTrackPath()?.let { path ->
            findInheritedAlistCover(AlistApiClient.parentPathOf(path))?.let { return it }
            extractRjWorkId(path)?.let { rjId ->
                val base = _mirrorUrl.value.removeSuffix("/")
                return "$base/api/cover/$rjId.jpg?type=main"
            }
        }
        trackRegistry[contentUri]?.coverUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val ref = contentUri.asmrTrackRef() ?: return null
        val base = _mirrorUrl.value.removeSuffix("/")
        return "$base/api/cover/${ref.workId}.jpg?type=main"
    }

    fun resolveSubtitleUrl(contentUri: String): String? =
        trackRegistry[contentUri]?.subtitleUrl?.takeIf { it.isNotBlank() }

    fun resumePositionMs(contentUri: String): Long {
        val entry = resumeMap[contentUri] ?: return 0L
        if (entry.durationMs > 0L && entry.positionMs >= entry.durationMs - RESUME_END_MARGIN_MS) {
            return 0L
        }
        return entry.positionMs.coerceAtLeast(0L)
    }

    fun recordResumePosition(contentUri: String, title: String, positionMs: Long, durationMs: Long) {
        val workId = contentUri.asmrTrackRef()?.workId
            ?: if (contentUri.alistTrackPath() != null) 0L else return
        if (positionMs < MIN_RESUME_SAVE_MS) return
        val normalizedPos = if (durationMs > 0L && positionMs >= durationMs - RESUME_END_MARGIN_MS) {
            0L
        } else {
            positionMs
        }
        val entry = AsmrResumeEntry(
            contentUri = contentUri,
            workId = workId,
            trackTitle = title,
            positionMs = normalizedPos,
            durationMs = durationMs.coerceAtLeast(0L),
            updatedAtMs = System.currentTimeMillis(),
        )
        resumeMap[contentUri] = entry
        val sorted = resumeMap.values.sortedByDescending { it.updatedAtMs }.take(MAX_RESUME_ENTRIES)
        if (resumeMap.size > MAX_RESUME_ENTRIES) {
            val keep = sorted.mapTo(HashSet()) { it.contentUri }
            resumeMap.keys.filter { it !in keep }.forEach { resumeMap.remove(it) }
        }
        _resumeEntries.value = sorted
        saveResumeMap(sorted)
    }

    private fun loadAccount(): AsmrAccount? {
        val user = prefs.getString(KEY_ACCOUNT_USER, null)?.trim().orEmpty()
        val token = prefs.getString(KEY_ACCOUNT_TOKEN, null)?.trim().orEmpty()
        return if (user.isNotEmpty() && token.isNotEmpty()) AsmrAccount(user, token) else null
    }

    private fun loadWorks(file: File): List<AsmrWork> = runCatching {
        if (!file.isFile) return emptyList()
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", -1L)
                if (id <= 0L) continue
                val vas = o.optJSONArray("vas")?.let { v ->
                    (0 until v.length()).mapNotNull { idx -> v.optString(idx).takeIf { it.isNotBlank() } }
                }.orEmpty()
                val tags = o.optJSONArray("tags")?.let { t ->
                    (0 until t.length()).mapNotNull { idx ->
                        val item = t.optJSONObject(idx) ?: return@mapNotNull null
                        val name = item.optString("name")
                        if (name.isBlank()) null else AsmrTag(item.optLong("id", -1L), name)
                    }
                }.orEmpty()
                add(
                    AsmrWork(
                        id = id,
                        title = o.optString("title"),
                        circleName = o.optString("circleName"),
                        vas = vas,
                        tags = tags,
                        coverUrl = o.optString("coverUrl"),
                        hasSubtitle = o.optBoolean("hasSubtitle", false),
                        durationSeconds = o.optLong("durationSeconds", 0L),
                        release = o.optString("release"),
                        rating = o.optDouble("rating", 0.0),
                        dlCount = o.optInt("dlCount", 0),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun saveWorks(file: File, works: List<AsmrWork>) {
        runCatching {
            val arr = JSONArray()
            for (work in works) {
                val vasArr = JSONArray().apply { work.vas.forEach(::put) }
                val tagsArr = JSONArray().apply {
                    work.tags.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
                }
                arr.put(
                    JSONObject()
                        .put("id", work.id)
                        .put("title", work.title)
                        .put("circleName", work.circleName)
                        .put("vas", vasArr)
                        .put("tags", tagsArr)
                        .put("coverUrl", work.coverUrl)
                        .put("hasSubtitle", work.hasSubtitle)
                        .put("durationSeconds", work.durationSeconds)
                        .put("release", work.release)
                        .put("rating", work.rating)
                        .put("dlCount", work.dlCount),
                )
            }
            writeAtomically(file, arr.toString())
        }.onFailure { Log.w(TAG, "Failed to save ${file.name}", it) }
    }

    private fun loadTrackRegistry() {
        runCatching {
            if (!tracksFile.isFile) return
            val arr = JSONArray(tracksFile.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val workId = o.optLong("workId", -1L)
                val hash = o.optString("hash")
                val streamUrl = o.optString("streamUrl")
                if (workId <= 0L || hash.isBlank() || streamUrl.isBlank()) continue
                val rec = AsmrTrackRecord(
                    workId = workId,
                    hash = hash,
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    coverUrl = o.optString("coverUrl"),
                    streamUrl = streamUrl,
                    subtitleUrl = o.optString("subtitleUrl").takeIf { it.isNotBlank() },
                    subtitleTitle = o.optString("subtitleTitle").takeIf { it.isNotBlank() },
                    durationMs = o.optLong("durationMs", 0L),
                )
                trackRegistry[rec.contentUri] = rec
            }
        }
    }

    private fun saveTrackRegistry() {
        runCatching {
            val arr = JSONArray()
            for (rec in trackRegistry.values) {
                arr.put(
                    JSONObject()
                        .put("workId", rec.workId)
                        .put("hash", rec.hash)
                        .put("title", rec.title)
                        .put("artist", rec.artist)
                        .put("album", rec.album)
                        .put("coverUrl", rec.coverUrl)
                        .put("streamUrl", rec.streamUrl)
                        .put("subtitleUrl", rec.subtitleUrl.orEmpty())
                        .put("subtitleTitle", rec.subtitleTitle.orEmpty())
                        .put("durationMs", rec.durationMs),
                )
            }
            writeAtomically(tracksFile, arr.toString())
        }.onFailure { Log.w(TAG, "Failed to save track registry", it) }
    }

    private fun loadResumeMap() {
        runCatching {
            if (!resumeFile.isFile) return
            val arr = JSONArray(resumeFile.readText(Charsets.UTF_8))
            val list = ArrayList<AsmrResumeEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uri = o.optString("uri")
                if (uri.isBlank()) continue
                val entry = AsmrResumeEntry(
                    contentUri = uri,
                    workId = o.optLong("workId", 0L),
                    trackTitle = o.optString("trackTitle"),
                    positionMs = o.optLong("positionMs", 0L),
                    durationMs = o.optLong("durationMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L),
                )
                resumeMap[uri] = entry
                list.add(entry)
            }
            _resumeEntries.value = list.sortedByDescending { it.updatedAtMs }
        }
    }

    private fun saveResumeMap(entries: List<AsmrResumeEntry>) {
        runCatching {
            val arr = JSONArray()
            for (entry in entries) {
                arr.put(
                    JSONObject()
                        .put("uri", entry.contentUri)
                        .put("workId", entry.workId)
                        .put("trackTitle", entry.trackTitle)
                        .put("positionMs", entry.positionMs)
                        .put("durationMs", entry.durationMs)
                        .put("updatedAtMs", entry.updatedAtMs),
                )
            }
            writeAtomically(resumeFile, arr.toString())
        }.onFailure { Log.w(TAG, "Failed to save resume map", it) }
    }

    private fun writeAtomically(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun loadAlistFavDirs(): List<AlistFavoriteDir> = runCatching {
        if (!alistFavDirsFile.isFile) return emptyList()
        val arr = JSONArray(alistFavDirsFile.readText(Charsets.UTF_8))
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path").trim()
                if (path.isEmpty()) continue
                add(
                    AlistFavoriteDir(
                        name = o.optString("name").ifBlank { path.substringAfterLast('/') },
                        path = path,
                        coverUrl = o.optString("coverUrl"),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun saveAlistFavDirs(dirs: List<AlistFavoriteDir>) {
        runCatching {
            val arr = JSONArray()
            for (d in dirs) {
                arr.put(
                    JSONObject()
                        .put("name", d.name)
                        .put("path", d.path)
                        .put("coverUrl", d.coverUrl),
                )
            }
            writeAtomically(alistFavDirsFile, arr.toString())
        }.onFailure { Log.w(TAG, "Failed to save alist fav dirs", it) }
    }

    private fun loadAlistTrackRegistry() {
        runCatching {
            if (!alistTracksFile.isFile) return
            val arr = JSONArray(alistTracksFile.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path").trim()
                if (path.isEmpty()) continue
                val rec = AlistTrackRecord(
                    path = path,
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    coverUrl = o.optString("coverUrl"),
                    rawUrl = o.optString("rawUrl"),
                    sign = o.optString("sign"),
                    subtitlePath = o.optString("subtitlePath").takeIf { it.isNotBlank() },
                    subtitleSign = o.optString("subtitleSign"),
                    subtitleTitle = o.optString("subtitleTitle").takeIf { it.isNotBlank() },
                    durationMs = o.optLong("durationMs", 0L),
                )
                alistTrackRegistry[rec.contentUri] = rec
            }
        }
    }

    private fun saveAlistTrackRegistry() {
        runCatching {
            val arr = JSONArray()
            for (rec in alistTrackRegistry.values) {
                arr.put(
                    JSONObject()
                        .put("path", rec.path)
                        .put("title", rec.title)
                        .put("artist", rec.artist)
                        .put("album", rec.album)
                        .put("coverUrl", rec.coverUrl)
                        .put("rawUrl", rec.rawUrl)
                        .put("sign", rec.sign)
                        .put("subtitlePath", rec.subtitlePath.orEmpty())
                        .put("subtitleSign", rec.subtitleSign)
                        .put("subtitleTitle", rec.subtitleTitle.orEmpty())
                        .put("durationMs", rec.durationMs),
                )
            }
            writeAtomically(alistTracksFile, arr.toString())
        }.onFailure { Log.w(TAG, "Failed to save alist tracks", it) }
    }

    private companion object {
        const val TAG = "AsmrStore"
        const val KEY_MIRROR = "mirror_url"
        const val KEY_ALIST_MIRROR = "alist_mirror_url"
        const val KEY_ALIST_SORT = "alist_sort_option"
        const val KEY_ACCOUNT_USER = "account_user"
        const val KEY_ACCOUNT_TOKEN = "account_token"
        const val MAX_RECENT_WORKS = 80
        const val MAX_TRACK_REGISTRY = 400
        const val MAX_RESUME_ENTRIES = 120
        const val MIN_RESUME_SAVE_MS = 5_000L
        const val RESUME_END_MARGIN_MS = 10_000L
    }
}
