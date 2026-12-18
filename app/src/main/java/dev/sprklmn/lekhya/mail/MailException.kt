package dev.sprklmn.lekhya.mail

/**
 * Why reading mail failed, in terms the settings screen can explain. Messages never carry the password or any
 * mail content: only the host, the folder or the server's own status text.
 */
sealed class MailException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The server rejected the user name or app password. */
    class SignInFailed(serverText: String) : MailException("Sign-in failed: $serverText")

    /** No connection: no network, unknown host, refused or timed out. */
    class Unreachable(host: String, cause: Throwable? = null) : MailException("Could not reach $host", cause)

    /** The TLS handshake failed or the certificate does not belong to the host. Nothing was sent. */
    class Untrusted(host: String, cause: Throwable? = null) :
        MailException("The certificate of $host is not trusted", cause)

    /** The folder or label does not exist or cannot be opened. */
    class FolderMissing(folder: String, serverText: String) :
        MailException("Cannot open folder \"$folder\": $serverText")

    /** The server answered something this client does not understand, or refused a command. */
    class Protocol(detail: String) : MailException("Unexpected reply from the mail server: $detail")
}
