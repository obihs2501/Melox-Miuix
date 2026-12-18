package com.melox.player.cloud

import com.melox.cloud.api.CloudAccountState
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.CloudMusicRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal data class LikeKey(val revision: Long, val id: Long)

/** Both MediaSession and screen actions enter on the main thread. */
internal class CloudLikes(
    private val accounts: StateFlow<CloudAccountState>,
    private val music: CloudMusicRepository,
    private val scope: CoroutineScope,
    private val onFailure: (Long, Boolean) -> Unit,
    private val clock: () -> Long = System::nanoTime,
) {
    private val pending = MutableStateFlow<Map<LikeKey, Boolean>>(emptyMap())
    private var last: Pair<LikeKey, Long>? = null

    val changes = combine(accounts, music.likedIds, music.likesRevision, pending) { _, _, _, _ -> Unit }

    fun liked(id: Long): Boolean {
        val account = accounts.value
        if (account.active == null || music.likesRevision.value != account.revision) return false
        return pending.value[LikeKey(account.revision, id)] ?: (id in music.likedIds.value)
    }

    fun toggle(id: Long) {
        val account = accounts.value
        if (account.active == null) {
            onFailure(id, true)
            return
        }
        val key = LikeKey(account.revision, id)
        val now = clock()
        if (key in pending.value || last?.let { it.first == key && now - it.second < 400_000_000L } == true) return
        last = key to now
        val ready = music.likesRevision.value == key.revision
        val desired = !liked(id)
        pending.value = pending.value + (key to desired)
        scope.launch {
            try {
                if (!ready) {
                    music.refreshLikes()
                    if (accounts.value.revision != key.revision) return@launch
                    // A tap on an empty heart while loading must never remove an existing like.
                    if (id in music.likedIds.value) return@launch
                }
                music.setLiked(id, desired, key.revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (accounts.value.revision == key.revision) {
                    onFailure(id, (failure as? CloudException)?.error == CloudError.LoginExpired)
                }
            } finally {
                pending.value = pending.value - key
            }
        }
    }
}
