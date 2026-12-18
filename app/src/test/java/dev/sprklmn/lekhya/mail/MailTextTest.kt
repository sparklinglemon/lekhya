package dev.sprklmn.lekhya.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MailTextTest {

    private fun read(raw: String, receivedAt: Long? = 1_000L, fetchedAt: Long = 2_000L): MailMessage =
        MailText.read(FetchedMail(5, receivedAt, raw.replace("\n", "\r\n").toByteArray(Charsets.ISO_8859_1)), fetchedAt)

    private fun utf8(text: String) = String(text.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)

    @Test
    fun readsASimplePlainMessage() {
        val mail = read(
            """
            From: HDFC Bank <alerts@hdfcbank.net>
            Subject: Rs.250.00 debited
            Content-Type: text/plain; charset=us-ascii

            Dear Customer,
            Rs.250.00 is debited from a/c XX1234.
            """.trimIndent(),
        )
        assertEquals(5L, mail.uid)
        assertEquals("alerts@hdfcbank.net", mail.sender)
        assertEquals("Rs.250.00 debited", mail.subject)
        assertEquals("Dear Customer,\nRs.250.00 is debited from a/c XX1234.", mail.text)
    }

    @Test
    fun aMessageWithoutContentTypeIsPlainText() {
        assertEquals("hello", read("From: a@b.com\nSubject: s\n\nhello").text)
    }

    @Test
    fun senderIsTheBareLowercaseAddress() {
        assertEquals("alerts@bank.com", read("From: \"Bank, Alerts\" <Alerts@Bank.com>\n\nx").sender)
        assertEquals("alerts@bank.com", read("From: alerts@bank.com\n\nx").sender)
        assertEquals("alerts@bank.com", read("From: alerts@bank.com (Bank)\n\nx").sender)
    }

    @Test
    fun decodesEncodedWordsInHeaders() {
        val mail = read("From: =?UTF-8?B?QmFuayDigJMgQWxlcnRz?= <a@b.com>\nSubject: =?UTF-8?Q?=E2=82=B9500_debited?=\n\nx")
        assertEquals("\u20B9500 debited", mail.subject)
    }

    @Test
    fun joinsAdjacentEncodedWordsWithoutTheSpaceBetweenThem() {
        val mail = read("Subject: =?UTF-8?Q?Pay?= =?UTF-8?Q?ment?= done\n\nx")
        assertEquals("Payment done", mail.subject)
    }

    @Test
    fun unfoldsLongHeaders() {
        val mail = read("Subject: Rs.100 spent\n on card\n\twith bank\nFrom: a@b.com\n\nx")
        assertEquals("Rs.100 spent on card with bank", mail.subject)
    }

    @Test
    fun readsARawUtf8Header() {
        val mail = read("Subject: ${utf8("\u20B9250 spent")}\n\nx")
        assertEquals("\u20B9250 spent", mail.subject)
    }

    @Test
    fun decodesQuotedPrintableBody() {
        val mail = read(
            """
            Content-Type: text/plain; charset=UTF-8
            Content-Transfer-Encoding: quoted-printable

            Paid =E2=82=B9500 to Shop =
            Name on card.
            Soft=20space
            """.trimIndent(),
        )
        assertEquals("Paid \u20B9500 to Shop Name on card.\nSoft space", mail.text)
    }

    @Test
    fun decodesBase64Body() {
        val encoded = Base64.getMimeEncoder(76, "\n".toByteArray()).encodeToString("Debited \u20B9120\nBalance 10".toByteArray())
        val mail = read("Content-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: base64\n\n$encoded")
        assertEquals("Debited \u20B9120\nBalance 10", mail.text)
    }

    @Test
    fun base64WithPaddingKeepsItsLastBytes() {
        for (text in listOf("a", "ab", "abc", "abcd", "Rs.1")) {
            val encoded = Base64.getEncoder().encodeToString(text.toByteArray())
            assertEquals(text, read("Content-Transfer-Encoding: base64\n\n$encoded").text)
        }
    }

    @Test
    fun readsOtherCharsets() {
        val latin1 = "caf=E9 =80"
        assertEquals("caf\u00E9 \u0080", read("Content-Type: text/plain; charset=iso-8859-1\nContent-Transfer-Encoding: quoted-printable\n\n$latin1").text)
        assertEquals("caf\u00E9 \u20AC", read("Content-Type: text/plain; charset=windows-1252\nContent-Transfer-Encoding: quoted-printable\n\n$latin1").text)
    }

    @Test
    fun anUnknownCharsetFallsBackToUtf8ThenLatin1() {
        assertEquals("\u20B9", read("Content-Type: text/plain; charset=x-nonsense\nContent-Transfer-Encoding: quoted-printable\n\n=E2=82=B9").text)
        assertEquals("caf\u00E9", read("Content-Type: text/plain\nContent-Transfer-Encoding: quoted-printable\n\ncaf=E9").text)
    }

    @Test
    fun prefersThePlainPartOfAMultipartAlternative() {
        val mail = read(
            """
            Content-Type: multipart/alternative; boundary="BOUND"

            --BOUND
            Content-Type: text/plain; charset=utf-8

            plain version
            --BOUND
            Content-Type: text/html; charset=utf-8

            <p>html version</p>
            --BOUND--
            """.trimIndent(),
        )
        assertEquals("plain version", mail.text)
    }

    @Test
    fun usesHtmlWhenThereIsNoPlainPart() {
        val mail = read(
            """
            Content-Type: text/html; charset=utf-8

            <html><head><title>Hidden</title><style>p{color:red}</style></head>
            <body><p>Dear&nbsp;Customer</p>
            <table><tr><td>Amount</td><td>Rs.&#8377;99 &amp; more</td></tr>
            <tr><td>Merchant</td><td>Caf&eacute; &#x41;</td></tr></table>
            <script>alert(1)</script><!-- note --></body></html>
            """.trimIndent(),
        )
        assertEquals("Dear Customer\nAmount Rs.\u20B999 & more\nMerchant Caf&eacute; A", mail.text)
        assertFalse(mail.text.contains("Hidden"))
        assertFalse(mail.text.contains("alert"))
    }

    @Test
    fun findsTheTextInsideNestedMultiparts() {
        val mail = read(
            """
            Content-Type: multipart/mixed; boundary=outer

            --outer
            Content-Type: multipart/alternative; boundary=inner

            --inner
            Content-Type: text/plain

            nested text
            --inner--
            --outer
            Content-Type: application/pdf; name=s.pdf
            Content-Disposition: attachment; filename=s.pdf
            Content-Transfer-Encoding: base64

            JVBERi0xLjQ=
            --outer--
            """.trimIndent(),
        )
        assertEquals("nested text", mail.text)
    }

    @Test
    fun skipsAttachmentsEvenWhenTheyAreText() {
        val mail = read(
            """
            Content-Type: multipart/mixed; boundary=b

            --b
            Content-Type: text/plain

            the body
            --b
            Content-Type: text/plain; name=log.txt
            Content-Disposition: attachment; filename=log.txt

            attached text
            --b--
            """.trimIndent(),
        )
        assertEquals("the body", mail.text)
    }

    @Test
    fun readsAForwardedMessage() {
        val mail = read(
            """
            Content-Type: message/rfc822

            From: alerts@bank.com
            Subject: inner
            Content-Type: text/plain

            inner body
            """.trimIndent(),
        )
        assertEquals("inner body", mail.text)
    }

    @Test
    fun aMessageCutShortStillGivesItsText() {
        val mail = read(
            """
            Content-Type: multipart/mixed; boundary=b

            --b
            Content-Type: text/plain

            Rs.75 debited at the start
            --b
            Content-Type: application/pdf
            Content-Transfer-Encoding: base64

            JVBERi0xLjQKJcfsj6IKNSAwIG9iago8PC9MZW5ndGggNiAwIFIvRmlsdGVyIC9GbGF0ZURlY29kZT4+
            """.trimIndent(),
        )
        assertEquals("Rs.75 debited at the start", mail.text)
    }

    @Test
    fun aBodyWithNoPartsIsEmpty() {
        assertEquals("", read("Content-Type: multipart/mixed\n\nno boundary here").text)
        assertEquals("", read("Subject: only a header").text)
    }

    @Test
    fun cleansWhitespaceAndInvisibleCharacters() {
        val mail = read("Content-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: quoted-printable\n\n  a \u0009  b  \n\n\n=C2=A0c=E2=80=8Bd=EF=BB=BF\n")
        assertEquals("a b\nc d".replace("c d", "cd"), mail.text)
    }

    @Test
    fun arrivalTimeComesFromTheServerThenTheDateHeaderThenTheFetchTime() {
        val dated = "Date: Thu, 17 Dec 2026 10:30:00 +0530 (IST)\n\nx"
        assertEquals(1_000L, read(dated, receivedAt = 1_000L).receivedAt)
        assertEquals(java.time.Instant.parse("2026-12-17T05:00:00Z").toEpochMilli(), read(dated, receivedAt = null).receivedAt)
        assertEquals(2_000L, read("Date: not a date\n\nx", receivedAt = null).receivedAt)
        assertEquals(2_000L, read("Subject: s\n\nx", receivedAt = null).receivedAt)
    }

    @Test
    fun hostileInputDoesNotCrash() {
        val deep = (1..40).joinToString("") { "Content-Type: multipart/mixed; boundary=b$it\n\n--b$it\n" }
        assertEquals("", read(deep).text)
        assertTrue(read("From: <<>>\nSubject: =?UTF-8?B?!!!?=\n\n=ZZ =\n").text.isNotEmpty())
        assertEquals("", read("").text)
    }
}
