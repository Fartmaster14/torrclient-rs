package com.torrclient.rs.core.network

import com.torrclient.rs.core.profiles.ActiveProfileProvider
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class UntrustedServerCertificateException(
    val sha256Pin: String,
    val subject: String,
    cause: Throwable,
) : CertificateException("Untrusted server certificate ($subject, SHA-256: $sha256Pin)", cause)

/**
 * Per-profile opt-in TOFU / SHA-256 certificate pinning TrustManager for `--ssl` servers.
 * Never trusts arbitrary certificates without an explicit matching `certPinSha256` on the profile.
 */
class TlsTrustManager(
    private val profileProvider: ActiveProfileProvider,
    private val systemTrustManager: X509TrustManager = defaultSystemTrustManager(),
) : X509TrustManager {

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        systemTrustManager.checkClientTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (chain.isNullOrEmpty()) {
            throw CertificateException("Empty server certificate chain")
        }
        try {
            systemTrustManager.checkServerTrusted(chain, authType)
        } catch (sysEx: CertificateException) {
            val leaf = chain[0]
            val leafHex = sha256Hex(leaf)
            val expectedHex = normalizePin(profileProvider.currentActive().profile.certPinSha256)
            if (expectedHex.isNotEmpty() && expectedHex == leafHex) {
                return
            }
            throw UntrustedServerCertificateException(
                sha256Pin = formatFingerprint(leafHex),
                subject = leaf.subjectX500Principal.name,
                cause = sysEx,
            )
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = systemTrustManager.acceptedIssuers

    fun createSslSocketFactory(): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf(this), SecureRandom())
        return ctx.socketFactory
    }

    fun hostnameVerifier(
        defaultVerifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
    ): HostnameVerifier = HostnameVerifier { hostname, session: SSLSession ->
        if (defaultVerifier.verify(hostname, session)) {
            return@HostnameVerifier true
        }
        val expectedHex = normalizePin(profileProvider.currentActive().profile.certPinSha256)
        if (expectedHex.isEmpty()) return@HostnameVerifier false
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
            ?: return@HostnameVerifier false
        sha256Hex(leaf) == expectedHex
    }

    companion object {
        fun defaultSystemTrustManager(): X509TrustManager {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        }

        fun normalizePin(pin: String): String =
            pin.replace(":", "").replace(" ", "").trim().lowercase()

        fun sha256Hex(cert: X509Certificate): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun formatFingerprint(hex: String): String =
            hex.uppercase().chunked(2).joinToString(":")
    }
}
