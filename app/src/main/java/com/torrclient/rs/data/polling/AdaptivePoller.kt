package com.torrclient.rs.data.polling

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.torrclient.rs.core.network.AuthBlockedException
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.ProfileRequestScope
import com.torrclient.rs.core.network.StaleProfileRequestException
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.core.profiles.ActiveProfileSnapshot
import com.torrclient.rs.data.repository.TorrentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * Polls `POST /torrents` (`list`) every 1.5–3s strictly while UI is RESUMED
 * and [AuthGuardState] is unblocked.
 */
class AdaptivePoller(
    private val repository: TorrentRepository,
    private val authGuardState: AuthGuardState,
    private val profileSnapshots: Flow<ActiveProfileSnapshot>? = null,
    private val activeIntervalMs: Long = ACTIVE_INTERVAL_MS,
    private val idleIntervalMs: Long = IDLE_INTERVAL_MS,
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
) {
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    suspend fun bindToLifecycle(lifecycleOwner: LifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            pollOnAuthStatus()
        }
    }

    suspend fun pollWhile(isResumed: StateFlow<Boolean>) {
        isResumed.collectLatest { resumed ->
            if (resumed) {
                pollOnAuthStatus()
            }
        }
    }

    private suspend fun pollOnAuthStatus() {
        val snapshots = profileSnapshots
        if (snapshots == null) {
            authGuardState.status.collectLatest { status ->
                handleStatus(status = status, requestScope = null)
            }
            return
        }
        combine(
            snapshots.filter { it.isLoaded },
            authGuardState.status,
        ) { snapshot, status ->
            snapshot to status
        }.collectLatest { (snapshot, status) ->
            _lastError.value = null
            handleStatus(
                status = status,
                requestScope = ProfileRequestScope(snapshot.profile.id, snapshot.revision),
            )
        }
    }

    private suspend fun handleStatus(
        status: AuthBlockStatus,
        requestScope: ProfileRequestScope?,
    ) {
        when (status) {
            AuthBlockStatus.None -> runLoop(requestScope)
            is AuthBlockStatus.RateLimited -> {
                val waitSec = authGuardState.remainingRetrySeconds()
                if (waitSec > 0L) {
                    sleepMs(waitSec * 1_000L)
                }
                if (!authGuardState.isBlocked()) {
                    runLoop(requestScope)
                }
            }
            is AuthBlockStatus.Unauthorized -> Unit
        }
    }

    internal suspend fun runLoop(requestScope: ProfileRequestScope? = null) {
        var firstIteration = true
        while (coroutineContext.isActive && !authGuardState.isBlocked()) {
            val interval = try {
                val list = repository.refreshTorrents(requestScope)
                if (firstIteration) {
                    firstIteration = false
                    try {
                        repository.refreshViewed(requestScope = requestScope)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: StaleProfileRequestException) {
                        break
                    } catch (_: Throwable) {
                    }
                }
                _lastError.value = null
                val hasActive = list.any { it.stat in TorrentStat.GETTING_INFO..TorrentStat.WORKING }
                if (hasActive) activeIntervalMs else idleIntervalMs
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: StaleProfileRequestException) {
                break
            } catch (_: AuthBlockedException) {
                break
            } catch (t: Throwable) {
                _lastError.value = t.message ?: "Ошибка опроса сервера"
                if (authGuardState.isBlocked()) break
                idleIntervalMs
            }
            if (authGuardState.isBlocked()) break
            sleepMs(interval)
        }
    }

    companion object {
        const val ACTIVE_INTERVAL_MS = 1_500L
        const val IDLE_INTERVAL_MS = 3_000L
        const val PRELOAD_INTERVAL_MS = 600L
    }
}
