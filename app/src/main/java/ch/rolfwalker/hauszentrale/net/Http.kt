package ch.rolfwalker.hauszentrale.net

import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Shared client for public services (weather, updates). */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    /** Internet addresses must be https; a debug build may also talk to a test server on the emulator's host. */
    fun safe(url: String) = url.startsWith("https://") || (ch.rolfwalker.hauszentrale.BuildConfig.DEBUG && url.startsWith("http://10.0.2.2"))

    const val USER_AGENT = "Hauszentrale-Android"

    /**
     * Client for a server in the home network. With [pinned] the certificate must have exactly this SHA-256 fingerprint
     * (self-signed Proxmox, Synology with a certificate for another name); without, the system trust store decides.
     * [probe] accepts any certificate and only records it, for the "trust this certificate?" question.
     */
    fun lan(pinned: String?, probe: Boolean = false, timeoutSeconds: Long = 12): Pair<OkHttpClient, PinningTrust> {
        val trust = PinningTrust(pinned, probe)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val b = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .sslSocketFactory(ssl.socketFactory, trust)
        if (pinned != null || probe) b.hostnameVerifier { _, _ -> true }
        return b.build() to trust
    }
}

class PinningTrust(pinned: String?, private val probe: Boolean) : X509TrustManager {
    private val pinned = pinned?.let(::normalize)
    @Volatile var observed: String? = null
        private set

    private val system: X509TrustManager by lazy {
        val f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        f.init(null as KeyStore?)
        f.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val fp = chain.firstOrNull()?.let { fingerprint(it) }
        observed = fp
        when {
            probe -> {}
            pinned != null -> if (fp == null || normalize(fp) != pinned) throw CertificateException("Zertifikat hat sich geändert")
            else -> system.checkServerTrusted(chain, authType)
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()

    companion object {
        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

        fun normalize(fp: String) = fp.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
    }
}
