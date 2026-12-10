package moe.shizuku.manager.utils

import java.security.SecureRandom

object Token {

    private const val UPPERCASE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWERCASE = "abcdefghijklmnopqrstuvwxyz"
    private const val DIGITS = "0123456789"
    private const val CHARS = UPPERCASE + LOWERCASE + DIGITS
    private const val DEFAULT_TOKEN_LENGTH = 24

    private val random = SecureRandom()

    @JvmStatic
    @JvmOverloads
    fun generateToken(length: Int = DEFAULT_TOKEN_LENGTH): String {
        require(length >= 0) { "length must be non-negative: $length" }
        return buildString(length) {
            repeat(length) {
                append(CHARS[random.nextInt(CHARS.length)])
            }
        }
    }
}
