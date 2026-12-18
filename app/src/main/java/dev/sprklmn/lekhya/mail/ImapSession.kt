package dev.sprklmn.lekhya.mail

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A folder on the server. [name] is decoded for display; [ImapSession.open] takes it as it is. */
data class MailFolder(val name: String, val attributes: Set<String>) {
    /** Gmail's "All Mail" and other servers' archive of every message (RFC 6154 `\All`). */
    val isAllMail: Boolean get() = attributes.any { it.equals("\\All", ignoreCase = true) }
}

/** An opened folder. A changed [uidValidity] means every stored UID of the folder is void. */
data class OpenFolder(val uidValidity: Long, val messageCount: Int)

/**
 * Which messages to look for: UIDs from [afterUid] up, received on or after [since], and, when [senders] is not empty,
 * whose From contains one of them (an address or a domain such as `@hdfcbank.net`). The server does the matching, so
 * no unrelated message is ever downloaded.
 */
data class MailQuery(val afterUid: Long, val since: LocalDate, val senders: List<String>)

/** A message as the server stored it: its bytes, cut at [ImapSession.MAX_MESSAGE_BYTES], and when it arrived. */
class FetchedMail(val uid: Long, val receivedAt: Long?, val raw: ByteArray)

/**
 * A read-only IMAP4rev1 client (RFC 3501): signs in, opens a folder with EXAMINE, searches and fetches with PEEK, so
 * no flag on the server ever changes. Blocking; call it from an IO thread. Opened by [MailServer.connect].
 */
class ImapSession internal constructor(
    input: InputStream,
    private val output: OutputStream,
    private val connection: Closeable,
    private val host: String,
) : Closeable {

    private val reader = ImapReader(BufferedInputStream(input))
    private var nextTag = 1

    internal fun greet() = io {
        val greeting = reader.read().text
        when {
            greeting.startsWith("* OK") || greeting.startsWith("* PREAUTH") -> Unit
            else -> throw MailException.Protocol(greeting.take(200))
        }
    }

    fun login(user: String, password: String) {
        try {
            exchange(ImapArg.Atom("LOGIN"), ImapArg.Text(user), ImapArg.Text(password))
        } catch (failed: CommandFailed) {
            throw MailException.SignInFailed(failed.serverText)
        }
    }

    fun folders(): List<MailFolder> =
        run(ImapArg.Atom("LIST"), ImapArg.Text(""), ImapArg.Text("*")).mapNotNull(::parseListLine)
            .filterNot { folder -> folder.attributes.any { it.equals("\\Noselect", ignoreCase = true) } }

    fun open(folder: String): OpenFolder {
        val lines = try {
            exchange(ImapArg.Atom("EXAMINE"), ImapArg.Text(MailboxName.encode(folder)))
        } catch (failed: CommandFailed) {
            throw MailException.FolderMissing(folder, failed.serverText)
        }
        val validity = lines.firstNotNullOfOrNull { UID_VALIDITY.find(it.text)?.groupValues?.get(1)?.toLongOrNull() }
            ?: throw MailException.Protocol("no UIDVALIDITY for \"$folder\"")
        val count = lines.firstNotNullOfOrNull { EXISTS.find(it.text)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
        return OpenFolder(validity, count)
    }

    /** UIDs of the open folder's messages that match [query], oldest first. */
    fun search(query: MailQuery): List<Long> {
        val args = mutableListOf<ImapArg>(ImapArg.Atom("UID"), ImapArg.Atom("SEARCH"))
        if (query.senders.any { sender -> !sender.all { it in ' '..'~' } }) {
            args += listOf(ImapArg.Atom("CHARSET"), ImapArg.Atom("UTF-8"))
        }
        args += listOf(ImapArg.Atom("UID"), ImapArg.Atom("${query.afterUid + 1}:*"))
        args += listOf(ImapArg.Atom("SINCE"), ImapArg.Atom(SEARCH_DATE.format(query.since)))
        repeat(query.senders.size - 1) { args += ImapArg.Atom("OR") }
        query.senders.forEach { args += listOf(ImapArg.Atom("FROM"), ImapArg.Text(it)) }
        return run(*args.toTypedArray())
            .filter { it.text.startsWith("* SEARCH") }
            .flatMap { line -> line.text.removePrefix("* SEARCH").trim().split(' ').mapNotNull { it.toLongOrNull() } }
            // "n:*" always includes the newest message, even when its UID is below n.
            .filter { it > query.afterUid }
            .distinct()
            .sorted()
    }

    /** The messages with these UIDs in the open folder, in batches. A UID deleted meanwhile is left out. */
    fun fetch(uids: List<Long>): Sequence<FetchedMail> = uids.asSequence().chunked(FETCH_BATCH).flatMap { batch ->
        run(
            ImapArg.Atom("UID"),
            ImapArg.Atom("FETCH"),
            ImapArg.Atom(batch.joinToString(",")),
            ImapArg.Atom("(UID INTERNALDATE BODY.PEEK[]<0.$MAX_MESSAGE_BYTES>)"),
        ).mapNotNull(::parseFetchLine).filter { it.uid in batch }.sortedBy { it.uid }
    }

    fun logout() {
        runCatching { run(ImapArg.Atom("LOGOUT")) }
    }

    override fun close() {
        runCatching { connection.close() }
    }

    /** Sends one command and returns its untagged replies. A NO or BAD reply is a [MailException.Protocol]. */
    private fun run(vararg args: ImapArg): List<ImapLine> = try {
        exchange(*args)
    } catch (failed: CommandFailed) {
        throw MailException.Protocol(failed.serverText)
    }

    /** Sends one command and returns its untagged replies. A NO or BAD reply throws [CommandFailed]. */
    private fun exchange(vararg args: ImapArg): List<ImapLine> = io {
        val tag = "A${nextTag++}"
        send(tag, args.toList())
        awaitCompletion(tag)
    }

    private fun awaitCompletion(tag: String): List<ImapLine> {
        val untagged = mutableListOf<ImapLine>()
        while (true) {
            val line = reader.read()
            if (line.text.startsWith("$tag ")) {
                val status = line.text.removePrefix("$tag ")
                if (status.startsWith("OK", ignoreCase = true)) return untagged
                throw CommandFailed(status.substringAfter(' ').take(200))
            }
            if (line.text.startsWith("* BYE")) throw MailException.Protocol(line.text.take(200))
            untagged += line
        }
    }

    private fun send(tag: String, args: List<ImapArg>) {
        val prefix = StringBuilder(tag)
        for (arg in args) {
            prefix.append(' ')
            when (arg) {
                is ImapArg.Atom -> prefix.append(arg.value)
                is ImapArg.Text -> if (arg.quotable) {
                    prefix.append(arg.quoted())
                } else {
                    val bytes = arg.value.toByteArray(Charsets.UTF_8)
                    prefix.append('{').append(bytes.size).append("}\r\n")
                    output.write(prefix.toString().toByteArray(Charsets.UTF_8))
                    output.flush()
                    awaitContinuation(tag)
                    output.write(bytes)
                    prefix.clear()
                }
            }
        }
        prefix.append("\r\n")
        output.write(prefix.toString().toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun awaitContinuation(tag: String) {
        while (true) {
            val line = reader.read().text
            if (line.startsWith("+")) return
            if (line.startsWith("$tag ")) throw CommandFailed(line.removePrefix("$tag ").substringAfter(' ').take(200))
        }
    }

    private fun parseListLine(line: ImapLine): MailFolder? {
        val match = LIST_LINE.matchEntire(line.text) ?: return null
        val attributes = match.groupValues[1].split(' ').filter { it.isNotBlank() }.toSet()
        val raw = match.groupValues[2].trim()
        val name = when {
            raw.startsWith("\"") -> unquote(raw)
            raw.startsWith("{") -> line.literals.lastOrNull()?.toString(Charsets.UTF_8) ?: return null
            else -> raw
        }
        return MailFolder(MailboxName.decode(name), attributes)
    }

    private fun parseFetchLine(line: ImapLine): FetchedMail? {
        if (!FETCH_LINE.containsMatchIn(line.text)) return null
        val uid = FETCH_UID.find(line.text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val body = line.literals.firstOrNull() ?: return null
        val received = FETCH_DATE.find(line.text)?.groupValues?.get(1)?.let(::parseInternalDate)
        return FetchedMail(uid, received, body)
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        throw MailException.Unreachable(host, error)
    }

    private class CommandFailed(val serverText: String) : Exception(serverText)

    companion object {
        /** A bank alert is a few kilobytes; a statement with its PDF is cut here, keeping the text that comes first. */
        const val MAX_MESSAGE_BYTES = 256 * 1024
        private const val FETCH_BATCH = 50

        private val UID_VALIDITY = Regex("""\[UIDVALIDITY (\d+)]""", RegexOption.IGNORE_CASE)
        private val EXISTS = Regex("""^\* (\d+) EXISTS""", RegexOption.IGNORE_CASE)
        private val LIST_LINE = Regex("""^\* LIST \(([^)]*)\) (?:NIL|"(?:[^"\\]|\\.)*") (.+)$""", RegexOption.IGNORE_CASE)
        private val FETCH_LINE = Regex("""^\* \d+ FETCH \(""", RegexOption.IGNORE_CASE)
        private val FETCH_UID = Regex("""[( ]UID (\d+)""", RegexOption.IGNORE_CASE)
        private val FETCH_DATE = Regex("""INTERNALDATE "([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SEARCH_DATE = DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)
        private val INTERNAL_DATE = DateTimeFormatter.ofPattern("d-MMM-yyyy HH:mm:ss Z", Locale.ENGLISH)

        internal fun parseInternalDate(text: String): Long? =
            runCatching { ZonedDateTime.parse(text.trim(), INTERNAL_DATE).toInstant().toEpochMilli() }.getOrNull()

        private fun unquote(quoted: String): String =
            quoted.removeSurrounding("\"").replace(Regex("""\\(.)"""), "$1")
    }
}
