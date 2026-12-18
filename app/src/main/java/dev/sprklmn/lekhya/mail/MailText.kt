package dev.sprklmn.lekhya.mail

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64

/** A fetched email reduced to what the parser reads. [text] is plain text, one paragraph or table row a line. */
data class MailMessage(
    val uid: Long,
    val sender: String,
    val subject: String,
    val receivedAt: Long,
    val text: String,
)

/**
 * Reads an RFC 5322 message: headers with RFC 2047 encoded words, MIME multiparts, base64 and quoted-printable,
 * any charset Java knows. The text is the first text/plain part, or the first text/html part as text when there is
 * no plain one. Attachments are skipped. Works on a message cut short by [ImapSession.MAX_MESSAGE_BYTES].
 */
object MailText {

    fun read(mail: FetchedMail, fetchedAt: Long): MailMessage {
        // Latin-1 maps each byte to one char, so the message can be split as text and its parts decoded as bytes later.
        val message = parsePart(String(mail.raw, Charsets.ISO_8859_1))
        val texts = Texts()
        collect(message, texts, depth = 0)
        val text = texts.plain?.takeIf { it.isNotBlank() } ?: texts.html?.let(::htmlToText) ?: ""
        return MailMessage(
            uid = mail.uid,
            sender = address(decodeHeader(message.header("from").orEmpty())),
            subject = decodeHeader(message.header("subject").orEmpty()).trim(),
            receivedAt = mail.receivedAt ?: message.header("date")?.let(::parseDate) ?: fetchedAt,
            text = tidy(text),
        )
    }

    private class Part(val headers: List<Pair<String, String>>, val body: String) {
        fun header(name: String): String? = headers.firstOrNull { it.first == name }?.second
    }

    private class Texts(var plain: String? = null, var html: String? = null)

    private fun parsePart(raw: String): Part {
        val split = HEADER_END.find(raw)
        val head = if (split == null) raw else raw.substring(0, split.range.first)
        val body = if (split == null) "" else raw.substring(split.range.last + 1)
        val headers = mutableListOf<Pair<String, String>>()
        for (line in head.split(LINE_BREAK)) {
            if (line.isEmpty()) continue
            if (line[0] == ' ' || line[0] == '\t') {
                if (headers.isNotEmpty()) {
                    val (name, value) = headers.removeAt(headers.lastIndex)
                    headers += name to value + " " + line.trim()
                }
                continue
            }
            val colon = line.indexOf(':')
            if (colon > 0) headers += line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
        }
        return Part(headers, body)
    }

    private fun collect(part: Part, texts: Texts, depth: Int) {
        if (depth > MAX_DEPTH || (texts.plain != null && texts.html != null)) return
        if (part.header("content-disposition")?.trim()?.startsWith("attachment", ignoreCase = true) == true) return
        val type = ContentType.of(part.header("content-type"))
        when {
            type.mime.startsWith("multipart/") -> {
                val boundary = type.params["boundary"] ?: return
                splitMultipart(part.body, boundary).forEach { collect(parsePart(it), texts, depth + 1) }
            }
            type.mime == "message/rfc822" -> collect(parsePart(part.body), texts, depth + 1)
            type.mime == "text/plain" && texts.plain == null -> texts.plain = decodeBody(part, type)
            type.mime == "text/html" && texts.html == null -> texts.html = decodeBody(part, type)
        }
    }

    private fun splitMultipart(body: String, boundary: String): List<String> {
        val delimiter = "--$boundary"
        val parts = mutableListOf<String>()
        var current: StringBuilder? = null
        for (line in body.split('\n')) {
            val trimmed = line.trimEnd('\r', ' ', '\t')
            if (trimmed == delimiter || trimmed == "$delimiter--") {
                current?.let { parts += it.toString() }
                if (trimmed.endsWith("--") && trimmed != delimiter) return parts
                current = StringBuilder()
                continue
            }
            current?.append(line)?.append('\n')
        }
        // A message cut short keeps its last, incomplete part.
        current?.let { parts += it.toString() }
        return parts
    }

    private fun decodeBody(part: Part, type: ContentType): String {
        val bytes = when (part.header("content-transfer-encoding")?.trim()?.lowercase()) {
            "base64" -> decodeBase64(part.body)
            "quoted-printable" -> decodeQuotedPrintable(part.body, underscoreIsSpace = false)
            else -> part.body.toByteArray(Charsets.ISO_8859_1)
        }
        return decodeBytes(bytes, type.params["charset"])
    }

    private fun decodeBase64(text: String): ByteArray {
        val clean = text.substringBefore('=').filter { it in BASE64_ALPHABET }
        // Unpadded input decodes as it is; a single leftover character (a cut-off message) carries no whole byte.
        val whole = if (clean.length % 4 == 1) clean.dropLast(1) else clean
        return runCatching { Base64.getDecoder().decode(whole) }.getOrDefault(ByteArray(0))
    }

    private fun decodeQuotedPrintable(text: String, underscoreIsSpace: Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream(text.length)
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '=' && index + 1 < text.length && (text[index + 1] == '\n' || text[index + 1] == '\r') -> {
                    index += if (text.startsWith("\r\n", index + 1)) 3 else 2
                    continue
                }
                char == '=' && index + 2 < text.length && text.substring(index + 1, index + 3).isHex() -> {
                    out.write(text.substring(index + 1, index + 3).toInt(16))
                    index += 3
                    continue
                }
                char == '_' && underscoreIsSpace -> out.write(' '.code)
                else -> out.write(char.code and 0xFF)
            }
            index++
        }
        return out.toByteArray()
    }

    /** Bytes in [charset], or UTF-8 when it is missing or unknown; Latin-1 when the bytes are not valid UTF-8. */
    private fun decodeBytes(bytes: ByteArray, charset: String?): String {
        val named = charset?.trim()?.let { runCatching { Charset.forName(it) }.getOrNull() }
        if (named != null) return String(bytes, named)
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    /** A header value with its RFC 2047 encoded words decoded; raw 8-bit headers are read as UTF-8 when valid. */
    internal fun decodeHeader(latin1: String): String {
        val raw = decodeBytes(latin1.toByteArray(Charsets.ISO_8859_1), null)
        // Whitespace between two encoded words is not part of the text.
        return ENCODED_WORD.replace(raw.replace(BETWEEN_ENCODED_WORDS, "$1$2")) { match ->
            val (charset, encoding, text) = match.destructured
            val bytes = when (encoding.uppercase()) {
                "B" -> decodeBase64(text)
                else -> decodeQuotedPrintable(text, underscoreIsSpace = true)
            }
            decodeBytes(bytes, charset)
        }
    }

    /** The bare, lowercase address of a From header such as `HDFC Bank <alerts@hdfcbank.net>`. */
    internal fun address(from: String): String {
        val angle = ANGLE_ADDRESS.find(from)?.groupValues?.get(1)
        val bare = angle ?: BARE_ADDRESS.find(from)?.value ?: from
        return bare.trim().lowercase()
    }

    internal fun htmlToText(html: String): String {
        var text = html
            .replace(HTML_COMMENT, " ")
            .replace(HTML_HIDDEN, " ")
            .replace(HTML_LINE_BREAK, "\n")
            .replace(HTML_CELL_END, " ")
            .replace(HTML_TAG, "")
        text = HTML_ENTITY.replace(text) { match -> entity(match.groupValues[1]) ?: match.value }
        return text
    }

    private fun entity(name: String): String? = when {
        name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)?.let(::codePoint)
        name.startsWith("#") -> name.drop(1).toIntOrNull()?.let(::codePoint)
        else -> NAMED_ENTITIES[name]
    }

    private fun codePoint(value: Int): String? =
        if (Character.isValidCodePoint(value) && value != 0) String(Character.toChars(value)) else null

    /** One line per paragraph, spaces collapsed, no blank lines. */
    private fun tidy(text: String): String = text
        .replace(' ', ' ')
        .replace("​", "")
        .replace("‌", "")
        .replace("﻿", "")
        .split(LINE_BREAK)
        .map { it.replace(SPACES, " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    private fun parseDate(text: String): Long? = runCatching {
        ZonedDateTime.parse(text.replace(DATE_COMMENT, "").trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
    }.getOrNull()

    private fun String.isHex(): Boolean = all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private class ContentType(val mime: String, val params: Map<String, String>) {
        companion object {
            fun of(header: String?): ContentType {
                if (header.isNullOrBlank()) return ContentType("text/plain", emptyMap())
                val mime = header.substringBefore(';').trim().lowercase()
                val params = PARAMETER.findAll(header.substringAfter(';', "")).associate { match ->
                    val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                    match.groupValues[1].lowercase() to value.replace(Regex("""\\(.)"""), "$1")
                }
                return ContentType(mime, params)
            }
        }
    }

    private const val MAX_DEPTH = 8
    private val HEADER_END = Regex("""\r?\n\r?\n""")
    private val LINE_BREAK = Regex("""\r?\n""")
    private val SPACES = Regex("""[ \t\f -   　]+""")
    private val PARAMETER = Regex("""([A-Za-z0-9_.*-]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;\s]*))""")
    private val ENCODED_WORD = Regex("""=\?([^?\s]+)\?([BbQq])\?([^?\s]*)\?=""")
    private val BETWEEN_ENCODED_WORDS = Regex("""(\?=)\s+(=\?)""")
    private val ANGLE_ADDRESS = Regex("""<([^<>\s]+@[^<>\s]+)>""")
    private val BARE_ADDRESS = Regex("""[^\s<>"(),;:]+@[^\s<>"(),;:]+""")
    private val DATE_COMMENT = Regex("""\([^)]*\)""")
    private val HTML_COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val HTML_HIDDEN = Regex(
        """<(script|style|head|title)\b[^>]*>.*?</\1\s*>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val HTML_LINE_BREAK = Regex("""<(br|/p|/div|/tr|/li|/h[1-6]|/table|p|div|tr|li|table)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val HTML_CELL_END = Regex("""</t[dh]\s*>""", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("""<[^>]*>""")
    private val HTML_ENTITY = Regex("""&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z]{2,8});""")
    private val NAMED_ENTITIES = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "rsquo" to "'", "lsquo" to "'", "rdquo" to "\"", "ldquo" to "\"", "ndash" to "-", "mdash" to "-",
        "hellip" to "...", "bull" to "*", "middot" to "*", "copy" to "(c)", "reg" to "(R)", "trade" to "(TM)",
    )
    private val BASE64_ALPHABET = (('A'..'Z') + ('a'..'z') + ('0'..'9') + '+' + '/').toSet()
}
