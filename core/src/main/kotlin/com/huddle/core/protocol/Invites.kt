package com.huddle.core.protocol

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Room codes avoid 0/O, 1/I/L so they survive being read aloud or copied off a board. */
object RoomCode {
    const val LENGTH = 6
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun generate(): String = randomFrom(LENGTH)

    fun generateRoomId(): String = randomFrom(8)

    fun normalize(input: String): String = input.uppercase().filter { it in ALPHABET }.take(LENGTH)

    fun isValid(code: String): Boolean = code.length == LENGTH && code.all { it in ALPHABET }

    fun isValidRoomId(id: String): Boolean = id.length == 8 && id.all { it in ALPHABET }

    private fun randomFrom(length: Int) =
        String(CharArray(length) { ALPHABET[random.nextInt(ALPHABET.length)] })
}

object Secrets {
    private val random = SecureRandom()

    fun newToken(): String = ByteArray(24).also(random::nextBytes).toHex()

    /**
     * Ties a shared secret to one specific Nearby connection. Both ends see the same raw
     * authentication token, so a proof captured on one connection is useless on another.
     */
    fun proof(secret: String, side: String, connectionToken: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        mac.update(side.toByteArray(Charsets.UTF_8))
        mac.update(0)
        return mac.doFinal(connectionToken)
    }

    fun matches(expected: ByteArray, actual: ByteArray): Boolean = MessageDigest.isEqual(expected, actual)

    const val SIDE_STUDENT = "student"
    const val SIDE_HOST = "host"
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/**
 * What the host broadcasts. The code itself is never broadcast. The one-byte hint lets a student
 * who typed a code find the likely room, and the host still checks the full code after connecting.
 */
data class RoomAdvert(val roomId: String, val hint: String, val roomName: String, val hostName: String) {

    fun encode(): ByteArray = listOf(
        PREFIX,
        roomId,
        hint,
        roomName.clean().truncateUtf8(ROOM_BYTES),
        hostName.clean().truncateUtf8(HOST_BYTES),
    ).joinToString(SEPARATOR).toByteArray(Charsets.UTF_8)

    fun couldMatch(code: String): Boolean = hint == hintFor(roomId, code)

    companion object {
        private const val PREFIX = "H1"
        private const val SEPARATOR = "|"
        private const val ROOM_BYTES = 64
        private const val HOST_BYTES = 40

        fun of(roomId: String, code: String, roomName: String, hostName: String) =
            RoomAdvert(roomId, hintFor(roomId, code), roomName, hostName)

        fun parse(bytes: ByteArray): RoomAdvert? {
            val parts = String(bytes, Charsets.UTF_8).split(SEPARATOR)
            if (parts.size != 5 || parts[0] != PREFIX || !RoomCode.isValidRoomId(parts[1])) return null
            if (parts[2].length != 2 || parts[3].isBlank()) return null
            return RoomAdvert(parts[1], parts[2], parts[3], parts[4])
        }

        private fun hintFor(roomId: String, code: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("huddle-hint:$roomId:$code".toByteArray(Charsets.UTF_8))
                .copyOf(1)
                .toHex()

        private fun String.clean() = replace(SEPARATOR, " ").trim()
    }
}

/** Cuts to a byte budget without splitting a character. Matters for Urdu, Arabic and emoji names. */
fun String.truncateUtf8(maxBytes: Int): String {
    val out = StringBuilder()
    var used = 0
    var i = 0
    while (i < length) {
        val codePoint = codePointAt(i)
        val chars = String(Character.toChars(codePoint))
        val size = chars.toByteArray(Charsets.UTF_8).size
        if (used + size > maxBytes) break
        out.append(chars)
        used += size
        i += chars.length
    }
    return out.toString()
}

/** Contents of the QR code. Purely local: the link is never opened on the web. */
data class QrInvite(val roomId: String, val code: String, val roomName: String) {
    fun encode(): String =
        "huddle://join?v=1&r=$roomId&c=$code&n=" + URLEncoder.encode(roomName, "UTF-8")

    companion object {
        fun parse(text: String): QrInvite? {
            if (!text.startsWith("huddle://join?")) return null
            val query = text.substringAfter('?').split('&').associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
            val roomId = query["r"].orEmpty()
            val code = query["c"].orEmpty()
            if (query["v"] != "1" || !RoomCode.isValidRoomId(roomId) || !RoomCode.isValid(code)) return null
            val name = try {
                URLDecoder.decode(query["n"].orEmpty(), "UTF-8")
            } catch (e: IllegalArgumentException) {
                return null
            }
            return QrInvite(roomId, code, name.take(60))
        }
    }
}
