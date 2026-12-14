package com.torrclient.rs.core.network

import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import java.io.IOException
import java.nio.charset.StandardCharsets
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

data class ProfileRequestScope(
    val profileId: String,
    val revision: Long? = null,
)

class StaleProfileRequestException(
    val expectedProfileId: String,
    val actualProfileId: String,
    val expectedRevision: Long? = null,
    val actualRevision: Long? = null,
) : IOException(
    "Stale profile request: expected=$expectedProfileId(rev=$expectedRevision), actual=$actualProfileId(rev=$actualRevision)",
)

class AuthBlockedException(
    val profileId: String,
    val status: AuthBlockStatus,
) : IOException("Requests blocked by AuthGuardState ($status)")

/**
 * Rewrites each request onto the currently active [ServerProfile] URL, attaches Basic Auth
 * when configured (except `/echo`), and halts requests via [AuthGuardState] on 401/429.
 */
class DynamicHostInterceptor(
    private val profileProvider: ActiveProfileProvider,
    private val authGuardState: AuthGuardState,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val scope = original.tag(ProfileRequestScope::class.java)
        val snapshot = profileProvider.activeSnapshot()
        val resolved = if (snapshot != null) {
            if (scope != null &&
                (snapshot.profile.id != scope.profileId ||
                    (scope.revision != null && snapshot.revision != scope.revision))
            ) {
                throw StaleProfileRequestException(
                    expectedProfileId = scope.profileId,
                    actualProfileId = snapshot.profile.id,
                    expectedRevision = scope.revision,
                    actualRevision = snapshot.revision,
                )
            }
            ResolvedServerProfile(profile = snapshot.profile, plainPassword = snapshot.plainPassword)
        } else {
            val active = profileProvider.currentActive()
            if (scope != null && active.profile.id != scope.profileId) {
                throw StaleProfileRequestException(
                    expectedProfileId = scope.profileId,
                    actualProfileId = active.profile.id,
                    expectedRevision = scope.revision,
                )
            }
            active
        }
        val profile = resolved.profile
        val baseUrl = profile.url.toHttpUrlOrNull()
            ?: throw IOException("Invalid server URL in profile '${profile.name}': ${profile.url}")

        val isEcho = original.url.encodedPath.endsWith("/echo")
        if (!isEcho && authGuardState.isBlocked(profile.id)) {
            throw AuthBlockedException(profile.id, authGuardState.status.value)
        }

        val basePrefix = baseUrl.encodedPath.trimEnd('/')
        val reqPath = original.url.encodedPath
        val combinedPath = if (basePrefix.isEmpty()) reqPath else basePrefix + reqPath

        val targetUrl = original.url.newBuilder()
            .scheme(baseUrl.scheme)
            .host(baseUrl.host)
            .port(baseUrl.port)
            .encodedPath(combinedPath.ifEmpty { "/" })
            .build()

        val reqBuilder = original.newBuilder().url(targetUrl)
        val hasCredentials = profile.username.isNotEmpty() || resolved.plainPassword.isNotEmpty()
        if (!isEcho && hasCredentials) {
            reqBuilder.header(
                "Authorization",
                Credentials.basic(profile.username, resolved.plainPassword, StandardCharsets.UTF_8),
            )
        } else if (isEcho) {
            reqBuilder.removeHeader("Authorization")
        }

        val response = chain.proceed(reqBuilder.build())
        if (!isEcho) {
            when (response.code) {
                401 -> authGuardState.onUnauthorized(profile.id)
                429 -> authGuardState.onRateLimited(profile.id, response.header("Retry-After"))
                in 200..299 -> if (hasCredentials) authGuardState.clearIfMatches(profile.id)
            }
        }
        return response
    }
}
