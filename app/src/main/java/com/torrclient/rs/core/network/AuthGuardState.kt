package com.torrclient.rs.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AuthBlockStatus {
    data object None : AuthBlockStatus

    data class Unauthorized(
        val profileId: String,
        val message: String = "Требуется авторизация (401)",
    ) : AuthBlockStatus

    data class RateLimited(
        val profileId: String,
        val retryAfterSec: Long,
        val blockedUntilMs: Long,
        val message: String = "Слишком много неверных попыток входа (429)",
    ) : AuthBlockStatus
}

/**
 * Halts polling and authenticated retries on 401/429 to prevent triggering
 * TorrServer's 5-minute AuthRateLimiter IP ban.
 */
class AuthGuardState(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val _status = MutableStateFlow<AuthBlockStatus>(AuthBlockStatus.None)
    val status: StateFlow<AuthBlockStatus> = _status.asStateFlow()

    fun isBlocked(profileId: String? = null): Boolean {
        val current = _status.value
        return when (current) {
            AuthBlockStatus.None -> false
            is AuthBlockStatus.Unauthorized -> profileId == null || current.profileId == profileId
            is AuthBlockStatus.RateLimited -> {
                if (profileId != null && current.profileId != profileId) {
                    false
                } else if (nowMs() >= current.blockedUntilMs) {
                    _status.compareAndSet(current, AuthBlockStatus.None)
                    false
                } else {
                    true
                }
            }
        }
    }

    fun remainingRetrySeconds(): Long {
        val current = _status.value as? AuthBlockStatus.RateLimited ?: return 0L
        val diffMs = current.blockedUntilMs - nowMs()
        return if (diffMs <= 0L) 0L else (diffMs + 999L) / 1000L
    }

    fun onUnauthorized(profileId: String, message: String = "Неверный логин или пароль (401)") {
        _status.value = AuthBlockStatus.Unauthorized(profileId = profileId, message = message)
    }

    fun onRateLimited(profileId: String, retryAfterHeader: String?) {
        val seconds = retryAfterHeader?.trim()?.toLongOrNull()?.coerceAtLeast(1L) ?: DEFAULT_BAN_SECONDS
        _status.value = AuthBlockStatus.RateLimited(
            profileId = profileId,
            retryAfterSec = seconds,
            blockedUntilMs = nowMs() + seconds * 1_000L,
        )
    }

    fun clearIfMatches(profileId: String) {
        val current = _status.value
        val matches = when (current) {
            AuthBlockStatus.None -> false
            is AuthBlockStatus.Unauthorized -> current.profileId == profileId
            is AuthBlockStatus.RateLimited -> current.profileId == profileId
        }
        if (matches) {
            _status.compareAndSet(current, AuthBlockStatus.None)
        }
    }

    fun clearAll() {
        _status.value = AuthBlockStatus.None
    }

    companion object {
        const val DEFAULT_BAN_SECONDS = 300L
    }
}
