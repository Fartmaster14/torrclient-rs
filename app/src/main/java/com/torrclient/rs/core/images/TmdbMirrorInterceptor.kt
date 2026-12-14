package com.torrclient.rs.core.images

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Transparently falls back from `image.tmdb.org` to `imagetmdb.com` on network failure,
 * HTTP 403, or HTTP 5xx.
 */
class TmdbMirrorInterceptor(
    private val mirrorHost: String = DEFAULT_MIRROR_HOST,
    private val mirrorScheme: String = "https",
    private val mirrorPort: Int? = null,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!original.url.host.equals(TMDB_HOST, ignoreCase = true)) {
            return chain.proceed(original)
        }

        val firstResponse = try {
            chain.proceed(original)
        } catch (ioEx: IOException) {
            if (chain.call().isCanceled()) {
                throw ioEx
            }
            return retryOnMirror(chain, original, ioEx)
        }

        if (firstResponse.code == 403 || firstResponse.code >= 500) {
            firstResponse.close()
            if (chain.call().isCanceled()) {
                throw IOException("Call canceled")
            }
            return retryOnMirror(chain, original, null)
        }
        return firstResponse
    }

    private fun retryOnMirror(
        chain: Interceptor.Chain,
        original: okhttp3.Request,
        priorError: IOException?,
    ): Response {
        val urlBuilder = original.url.newBuilder()
            .scheme(mirrorScheme)
            .host(mirrorHost)
        if (mirrorPort != null) {
            urlBuilder.port(mirrorPort)
        }
        val mirrored = original.newBuilder().url(urlBuilder.build()).build()
        return try {
            chain.proceed(mirrored)
        } catch (mirrorEx: IOException) {
            if (priorError != null) {
                mirrorEx.addSuppressed(priorError)
            }
            throw mirrorEx
        }
    }

    companion object {
        const val TMDB_HOST = "image.tmdb.org"
        const val DEFAULT_MIRROR_HOST = "imagetmdb.com"
    }
}
