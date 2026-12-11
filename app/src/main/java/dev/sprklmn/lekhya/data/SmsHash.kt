package dev.sprklmn.lekhya.data

import dev.sprklmn.lekhya.parser.RawSms
import java.security.MessageDigest

/**
 * Duplicate rule 1's fallback key: a hash of sender + body + minute. Live messages have no inbox `_id`,
 * so this is how a rescan recognises a message the live receiver already stored. The minute comes from
 * [RawSms.dateSent], which the inbox and the receiver report identically.
 *
 * The hash is also the lasting identity of a message: user choices such as [ExclusionEntity] are keyed by it
 * and a re-parse carries it over. Never change how it is computed; every stored choice would lose its message.
 * `SmsHashTest` pins the output.
 */
object SmsHash {
    fun of(sms: RawSms): String {
        val minute = sms.dateSent / 60_000L
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${sms.sender.trim()}\n${sms.body}\n$minute".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
