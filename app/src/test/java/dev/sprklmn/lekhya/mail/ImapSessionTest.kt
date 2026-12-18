package dev.sprklmn.lekhya.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

/** Runs [ImapSession] against replies written out in advance. Tags are A1, A2, ... in the order commands are sent. */
class ImapSessionTest {

    private class Fake(replies: String) {
        val sent = ByteArrayOutputStream()
        var closed = false
        val session = ImapSession(
            ByteArrayInputStream(replies.replace("\n", "\r\n").toByteArray(Charsets.UTF_8)),
            sent,
            { closed = true },
            "imap.example.com",
        )
        val commands: List<String> get() = sent.toString(Charsets.UTF_8.name()).split("\r\n").filter { it.isNotEmpty() }
    }

    @Test
    fun greetingMustBeOk() {
        Fake("* OK IMAP ready\n").session.greet()
        Fake("* PREAUTH welcome\n").session.greet()
        assertThrows(MailException.Protocol::class.java) { Fake("* BYE go away\n").session.greet() }
        assertThrows(MailException.Protocol::class.java) { Fake("garbage\n").session.greet() }
    }

    @Test
    fun loginQuotesTheCredentials() {
        val fake = Fake("A1 OK signed in\n")
        fake.session.login("me@example.com", "pa\"ss\\word")
        assertEquals(listOf("A1 LOGIN \"me@example.com\" \"pa\\\"ss\\\\word\""), fake.commands)
    }

    @Test
    fun aPasswordWithNonAsciiCharactersTravelsAsALiteral() {
        val fake = Fake("+ go ahead\nA1 OK signed in\n")
        fake.session.login("me@example.com", "pa\u00E9ss")
        val wire = fake.sent.toString(Charsets.UTF_8.name())
        assertEquals("A1 LOGIN \"me@example.com\" {6}\r\npa\u00E9ss\r\n", wire)
    }

    @Test
    fun aRejectedLoginIsSignInFailedAndNeverEchoesThePassword() {
        val fake = Fake("A1 NO [AUTHENTICATIONFAILED] Invalid credentials (Failure)\n")
        val error = assertThrows(MailException.SignInFailed::class.java) { fake.session.login("me@example.com", "secret-pw") }
        assertTrue(error.message!!.contains("Invalid credentials"))
        assertFalse(error.message!!.contains("secret-pw"))
    }

    @Test
    fun listsFoldersAndSkipsUnselectableOnes() {
        val fake = Fake(
            """
            * LIST (\HasNoChildren) "/" INBOX
            * LIST (\Noselect \HasChildren) "/" "[Gmail]"
            * LIST (\HasNoChildren \All) "/" "[Gmail]/All Mail"
            * LIST (\HasNoChildren) "/" "Bank &- Cards"
            * LIST (\HasNoChildren) "/" {5}
            Money
            A1 OK done
            """.trimIndent() + "\n",
        )
        val folders = fake.session.folders()
        assertEquals(listOf("INBOX", "[Gmail]/All Mail", "Bank & Cards", "Money"), folders.map { it.name })
        assertEquals(listOf("[Gmail]/All Mail"), folders.filter { it.isAllMail }.map { it.name })
        assertEquals("A1 LIST \"\" \"*\"", fake.commands.single())
    }

    @Test
    fun opensAFolderReadOnlyAndReadsItsValidity() {
        val fake = Fake("* 42 EXISTS\n* OK [UIDVALIDITY 3857529045] UIDs valid\nA1 OK [READ-ONLY] EXAMINE completed\n")
        val folder = fake.session.open("Bank & Cards")
        assertEquals(OpenFolder(3857529045L, 42), folder)
        assertEquals("A1 EXAMINE \"Bank &- Cards\"", fake.commands.single())
    }

    @Test
    fun aMissingFolderIsFolderMissing() {
        val fake = Fake("A1 NO [NONEXISTENT] Unknown Mailbox\n")
        val error = assertThrows(MailException.FolderMissing::class.java) { fake.session.open("Nope") }
        assertTrue(error.message!!.contains("Nope"))
    }

    @Test
    fun aFolderWithoutUidValidityIsAProtocolError() {
        val fake = Fake("* 1 EXISTS\nA1 OK done\n")
        assertThrows(MailException.Protocol::class.java) { fake.session.open("INBOX") }
    }

    private val since = LocalDate.of(2026, 12, 1)

    @Test
    fun searchAsksTheServerToFilterBySenderAndDate() {
        val fake = Fake("* SEARCH 12 15 9\nA1 OK done\n")
        val uids = fake.session.search(MailQuery(afterUid = 8, since = since, senders = listOf("@hdfcbank.net")))
        assertEquals(listOf(9L, 12L, 15L), uids)
        assertEquals(listOf("A1 UID SEARCH UID 9:* SINCE 1-Dec-2026 FROM \"@hdfcbank.net\""), fake.commands)
    }

    @Test
    fun severalSendersAreCombinedWithPrefixOr() {
        val fake = Fake("* SEARCH\nA1 OK done\n")
        fake.session.search(MailQuery(0, since, listOf("a@x.com", "b@y.com", "c@z.com")))
        assertEquals(
            "A1 UID SEARCH UID 1:* SINCE 1-Dec-2026 OR OR FROM \"a@x.com\" FROM \"b@y.com\" FROM \"c@z.com\"",
            fake.commands.single(),
        )
    }

    @Test
    fun noSendersMeansNoFromCriterion() {
        val fake = Fake("* SEARCH 4\nA1 OK done\n")
        assertEquals(listOf(4L), fake.session.search(MailQuery(3, since, emptyList())))
        assertEquals("A1 UID SEARCH UID 4:* SINCE 1-Dec-2026", fake.commands.single())
    }

    @Test
    fun searchDropsTheNewestMessageWhenItIsNotNewerThanTheCursor() {
        // "UID 11:*" always matches the last message, even when its UID is 10.
        val fake = Fake("* SEARCH 10\nA1 OK done\n")
        assertEquals(emptyList<Long>(), fake.session.search(MailQuery(10, since, listOf("a@x.com"))))
    }

    @Test
    fun aNonAsciiSenderDeclaresUtf8() {
        val fake = Fake("+ ready\n* SEARCH\nA1 OK done\n")
        fake.session.search(MailQuery(0, since, listOf("b\u00E4nk@example.com")))
        assertTrue(fake.sent.toString(Charsets.UTF_8.name()).startsWith("A1 UID SEARCH CHARSET UTF-8 UID 1:*"))
    }

    private fun fetchReply(uid: Long, date: String, body: String): String =
        "* ${uid + 100} FETCH (UID $uid INTERNALDATE \"$date\" BODY[]<0> {${body.replace("\n", "\r\n").toByteArray().size}}\n$body)\n"

    @Test
    fun fetchReturnsBodiesWithTheirUidAndArrivalTime() {
        val fake = Fake(
            fetchReply(7, " 5-Dec-2026 10:30:00 +0530", "Subject: one\n\nfirst") +
                fetchReply(9, "17-Dec-2026 23:59:59 +0000", "Subject: two\n\nsecond") +
                "A1 OK done\n",
        )
        val mails = fake.session.fetch(listOf(7, 9)).toList()
        assertEquals(listOf(7L, 9L), mails.map { it.uid })
        assertEquals("Subject: one\r\n\r\nfirst", mails[0].raw.toString(Charsets.UTF_8))
        assertEquals(java.time.Instant.parse("2026-12-05T05:00:00Z").toEpochMilli(), mails[0].receivedAt)
        assertEquals(java.time.Instant.parse("2026-12-17T23:59:59Z").toEpochMilli(), mails[1].receivedAt)
        assertEquals(
            "A1 UID FETCH 7,9 (UID INTERNALDATE BODY.PEEK[]<0.${ImapSession.MAX_MESSAGE_BYTES}>)",
            fake.commands.single(),
        )
    }

    @Test
    fun fetchNeverUsesAFlagChangingCommand() {
        val fake = Fake(fetchReply(1, "1-Dec-2026 00:00:00 +0000", "x") + "A1 OK done\n")
        fake.session.fetch(listOf(1)).toList()
        val sent = fake.sent.toString(Charsets.UTF_8.name())
        assertTrue(sent.contains("BODY.PEEK"))
        assertFalse(sent.contains("STORE"))
        assertFalse(sent.contains("EXPUNGE"))
        assertFalse(sent.contains("COPY"))
        assertFalse(sent.contains("SELECT"))
    }

    @Test
    fun fetchSkipsUidsTheServerDidNotAskFor() {
        val fake = Fake(fetchReply(99, "1-Dec-2026 00:00:00 +0000", "stray") + "A1 OK done\n")
        assertEquals(emptyList<Long>(), fake.session.fetch(listOf(7)).toList().map { it.uid })
    }

    @Test
    fun fetchWorksInBatches() {
        val uids = (1L..120L).toList()
        val replies = StringBuilder()
        listOf(1..50, 51..100, 101..120).forEachIndexed { index, range ->
            range.forEach { replies.append(fetchReply(it.toLong(), "1-Dec-2026 00:00:00 +0000", "m$it")) }
            replies.append("A${index + 1} OK done\n")
        }
        val fake = Fake(replies.toString())
        assertEquals(uids, fake.session.fetch(uids).map { it.uid }.toList())
        assertEquals(3, fake.commands.size)
        assertTrue(fake.commands[2].startsWith("A3 UID FETCH 101,102"))
    }

    @Test
    fun aMessageWithoutAnInternalDateHasNoArrivalTime() {
        val fake = Fake("* 1 FETCH (UID 3 BODY[]<0> {1}\nx)\nA1 OK done\n")
        assertNull(fake.session.fetch(listOf(3)).single().receivedAt)
    }

    @Test
    fun aFailedCommandIsAProtocolErrorWithTheServerText() {
        val fake = Fake("A1 BAD Command syntax error\n")
        val error = assertThrows(MailException.Protocol::class.java) { fake.session.folders() }
        assertTrue(error.message!!.contains("syntax error"))
    }

    @Test
    fun aByeInTheMiddleOfACommandStopsIt() {
        val fake = Fake("* BYE Server shutting down\n")
        assertThrows(MailException.Protocol::class.java) { fake.session.folders() }
    }

    @Test
    fun aDroppedConnectionIsReportedAsUnreachableWithTheHost() {
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("connection reset")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("connection reset")
        }
        val session = ImapSession(broken, ByteArrayOutputStream(), {}, "imap.example.com")
        val error = assertThrows(MailException.Unreachable::class.java) { session.folders() }
        assertTrue(error.message!!.contains("imap.example.com"))
    }

    @Test
    fun logoutIsQuietAndCloseReleasesTheConnection() {
        val fake = Fake("* BYE bye\nA1 OK logged out\n")
        fake.session.logout()
        fake.session.close()
        assertTrue(fake.closed)
        assertEquals("A1 LOGOUT", fake.commands.single())
    }

    @Test
    fun hostNamesAreChecked() {
        for (host in listOf("imap.gmail.com", "mail.example.co.in", "a-b.example.org")) assertTrue(host, MailServer.isValidHost(host))
        for (host in listOf("", "localhost", "192.168.0.1", "-bad.example.com", "exa mple.com", "imap.example.com:993", "a..b.com", "imap.example.com/x")) {
            assertFalse(host, MailServer.isValidHost(host))
        }
    }
}
