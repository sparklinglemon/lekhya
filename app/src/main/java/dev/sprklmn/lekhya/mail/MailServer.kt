package dev.sprklmn.lekhya.mail

import java.io.IOException
import java.net.InetSocketAddress
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** A mail provider the settings screen offers. Others work through a custom host. */
enum class MailProvider(val host: String, val label: String) {
    GMAIL("imap.gmail.com", "Gmail"),
    YAHOO("imap.mail.yahoo.com", "Yahoo Mail"),
}

/**
 * The one place Lekhya opens a network connection: implicit TLS to an IMAP server on port 993. There is no
 * plaintext or STARTTLS fallback. The certificate must chain to a system authority (res/xml/network_security_config)
 * and match the host before the user name or password is sent.
 */
object MailServer {
    const val PORT = 993
    private const val CONNECT_TIMEOUT_MILLIS = 20_000
    private const val READ_TIMEOUT_MILLIS = 60_000
    private val HOST_NAME = Regex("""^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$""")

    /** A DNS name such as imap.example.com. IP addresses are refused: a certificate rarely names one. */
    fun isValidHost(host: String): Boolean = HOST_NAME.matches(host)

    /** Connects, checks the certificate and reads the greeting. Blocking; call it from an IO thread. */
    fun connect(host: String): ImapSession {
        require(isValidHost(host)) { "Not a host name: $host" }
        val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
        try {
            socket.sslParameters = socket.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
                serverNames = listOf(SNIHostName(host))
            }
            socket.soTimeout = READ_TIMEOUT_MILLIS
            socket.connect(InetSocketAddress(host, PORT), CONNECT_TIMEOUT_MILLIS)
            try {
                socket.startHandshake()
            } catch (error: SSLException) {
                throw MailException.Untrusted(host, error)
            }
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, socket.session)) {
                throw MailException.Untrusted(host)
            }
            return ImapSession(socket.inputStream, socket.outputStream, socket, host).also { it.greet() }
        } catch (error: IOException) {
            socket.close()
            throw MailException.Unreachable(host, error)
        } catch (error: Throwable) {
            socket.close()
            throw error
        }
    }
}
