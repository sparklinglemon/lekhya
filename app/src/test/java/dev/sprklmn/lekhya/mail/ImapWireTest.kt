package dev.sprklmn.lekhya.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class ImapWireTest {

    private fun reader(text: String) = ImapReader(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))

    @Test
    fun readsOneLineWithoutItsLineBreak() {
        val line = reader("* OK ready\r\nnext\r\n").read()
        assertEquals("* OK ready", line.text)
        assertEquals(0, line.literals.size)
    }

    @Test
    fun cutsALiteralOutAndKeepsReadingTheLine() {
        val line = reader("* 1 FETCH (UID 7 BODY[] {5}\r\nhello UID 8)\r\nA1 OK done\r\n").read()
        assertEquals("* 1 FETCH (UID 7 BODY[] {5} UID 8)", line.text)
        assertEquals(listOf("hello"), line.literals.map { it.toString(Charsets.UTF_8) })
    }

    @Test
    fun aLiteralMayContainLineBreaksAndBraces() {
        val body = "a\r\nb {3}\r\nc"
        val line = reader("* 1 FETCH (BODY[] {${body.length}}\r\n$body)\r\n").read()
        assertEquals(body, line.literals.single().toString(Charsets.UTF_8))
        assertEquals("* 1 FETCH (BODY[] {${body.length}})", line.text)
    }

    @Test
    fun readsMultipleLiteralsInOneResponse() {
        val line = reader("* LIST () \"/\" {3}\r\nabc {2}\r\nde\r\n").read()
        assertEquals(listOf("abc", "de"), line.literals.map { it.toString(Charsets.UTF_8) })
    }

    @Test
    fun refusesAnOversizedLiteral() {
        val error = assertThrows(MailException.Protocol::class.java) { reader("* 1 FETCH {99999999}\r\n").read() }
        assertEquals(true, error.message!!.contains("too large"))
    }

    @Test
    fun refusesALineThatNeverEnds() {
        val endless = "x".repeat((1 shl 20) + 10)
        assertThrows(MailException.Protocol::class.java) { reader(endless).read() }
    }

    @Test
    fun aClosedConnectionIsAProtocolError() {
        assertThrows(MailException.Protocol::class.java) { reader("* OK partial").read() }
        assertThrows(MailException.Protocol::class.java) { reader("* 1 FETCH {10}\r\nshort").read() }
    }

    @Test
    fun mailboxNamesUseModifiedUtf7() {
        assertEquals("INBOX", MailboxName.encode("INBOX"))
        assertEquals("Sent &- Draft", MailboxName.encode("Sent & Draft"))
        assertEquals("&AOk-t&AOk-", MailboxName.encode("\u00E9t\u00E9"))
        assertEquals("&ZeVnLIqe-", MailboxName.encode("\u65E5\u672C\u8A9E"))
    }

    @Test
    fun mailboxNamesRoundTrip() {
        for (name in listOf("INBOX", "[Gmail]/All Mail", "Bank & Cards", "\u00E9t\u00E9", "\u65E5\u672C\u8A9E/\u00E9", "\uD83D\uDCB0 Money")) {
            assertEquals(name, MailboxName.decode(MailboxName.encode(name)))
        }
    }

    @Test
    fun decodingMalformedNamesKeepsTheOriginal() {
        assertEquals("a&b", MailboxName.decode("a&b"))
        assertEquals("&!!!-", MailboxName.decode("&!!!-"))
    }
}
