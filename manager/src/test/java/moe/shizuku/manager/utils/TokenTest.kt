package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenTest {

    @Test
    fun `default token has 24 alphanumeric characters`() {
        val token = Token.generateToken()
        assertEquals(24, token.length)
        assertTrue(token.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' })
    }

    @Test
    fun `custom length token respects requested length and charset`() {
        val token = Token.generateToken(64)
        assertEquals(64, token.length)
        assertTrue(token.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' })
    }

    @Test
    fun `zero length returns empty string`() {
        assertEquals("", Token.generateToken(0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative length throws IllegalArgumentException`() {
        Token.generateToken(-1)
    }

    @Test
    fun `generated tokens are unique across repeated calls`() {
        val tokens = (1..32).map { Token.generateToken() }.toSet()
        assertEquals(32, tokens.size)
    }
}
