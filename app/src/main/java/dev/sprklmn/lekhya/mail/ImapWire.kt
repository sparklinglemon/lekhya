package dev.sprklmn.lekhya.mail

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Base64

/** One server response line. Literals are cut out into [literals]; [text] keeps their `{n}` markers in place. */
internal class ImapLine(val text: String, val literals: List<ByteArray>)

/** Reads server responses, bounded so a broken or hostile server cannot exhaust memory. */
internal class ImapReader(private val input: InputStream) {

    fun read(): ImapLine {
        val text = StringBuilder()
        val literals = mutableListOf<ByteArray>()
        var total = 0L
        while (true) {
            val line = readLine()
            text.append(line)
            val size = LITERAL_MARKER.find(line)?.groupValues?.get(1)?.toLongOrNull()
                ?: return ImapLine(text.toString(), literals)
            total += size
            if (size > MAX_LITERAL_BYTES || total > MAX_LITERAL_BYTES) {
                throw MailException.Protocol("a reply of $size bytes is too large")
            }
            literals += readExactly(size.toInt())
        }
    }

    private fun readLine(): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte == -1) throw MailException.Protocol("the server closed the connection")
            if (byte == '\n'.code) break
            if (bytes.size() >= MAX_LINE_BYTES) throw MailException.Protocol("a reply line is too long")
            bytes.write(byte)
        }
        return bytes.toString(Charsets.UTF_8.name()).removeSuffix("\r")
    }

    private fun readExactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var read = 0
        while (read < size) {
            val count = input.read(bytes, read, size - read)
            if (count == -1) throw MailException.Protocol("the server closed the connection")
            read += count
        }
        return bytes
    }

    private companion object {
        val LITERAL_MARKER = Regex("""\{(\d{1,10})\}$""")
        const val MAX_LINE_BYTES = 1 shl 20
        const val MAX_LITERAL_BYTES = 4L shl 20
    }
}

/** A command argument: [Atom] is sent as it is, [Text] as a quoted string or, when it cannot be quoted, a literal. */
internal sealed interface ImapArg {
    data class Atom(val value: String) : ImapArg
    data class Text(val value: String) : ImapArg {
        val quotable: Boolean get() = value.length <= 1000 && value.all { it in ' '..'~' }
        fun quoted(): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

/** IMAP's modified UTF-7 for mailbox names (RFC 3501, section 5.1.3). */
internal object MailboxName {

    fun encode(name: String): String {
        val out = StringBuilder()
        val pending = StringBuilder()
        fun flush() {
            if (pending.isEmpty()) return
            val bytes = pending.toString().toByteArray(Charsets.UTF_16BE)
            out.append('&').append(ENCODER.encodeToString(bytes).replace('/', ',')).append('-')
            pending.clear()
        }
        for (char in name) {
            if (char in ' '..'~') {
                flush()
                out.append(if (char == '&') "&-" else char.toString())
            } else {
                pending.append(char)
            }
        }
        flush()
        return out.toString()
    }

    fun decode(name: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < name.length) {
            val char = name[index]
            if (char != '&') {
                out.append(char)
                index++
                continue
            }
            val end = name.indexOf('-', index + 1)
            if (end == -1) return name
            val run = name.substring(index + 1, end)
            if (run.isEmpty()) {
                out.append('&')
            } else {
                val bytes = runCatching { DECODER.decode(run.replace(',', '/')) }.getOrNull() ?: return name
                out.append(String(bytes, Charsets.UTF_16BE))
            }
            index = end + 1
        }
        return out.toString()
    }

    private val ENCODER = Base64.getEncoder().withoutPadding()
    private val DECODER = Base64.getDecoder()
}
