package moe.shizuku.manager.stealth

import moe.shizuku.manager.R
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageNameValidationTest {

    @Test
    fun `blank and valid package names return null`() {
        assertNull(validatePackageName(""))
        assertNull(validatePackageName("   "))
        assertNull(validatePackageName("com.example.app"))
        assertNull(validatePackageName("moe.shizuku.privileged.api.abc12"))
        assertNull("a.b1".validatePackageName())
    }

    @Test
    fun `invalid characters return stealth_error_invalid_characters`() {
        assertEquals(R.string.stealth_error_invalid_characters, validatePackageName("com.example_app"))
        assertEquals(R.string.stealth_error_invalid_characters, validatePackageName("com.example-app"))
        assertEquals(R.string.stealth_error_invalid_characters, validatePackageName("com.example app"))
        assertEquals(R.string.stealth_error_invalid_characters, validatePackageName(".com.example"))
        assertEquals(R.string.stealth_error_invalid_characters, validatePackageName("com..example"))
    }

    @Test
    fun `segment starting with digit returns stealth_error_segment_starts_with_number`() {
        assertEquals(R.string.stealth_error_segment_starts_with_number, validatePackageName("1com.example"))
        assertEquals(R.string.stealth_error_segment_starts_with_number, validatePackageName("com.1example"))
    }

    @Test
    fun `single segment returns stealth_error_needs_two_segments`() {
        assertEquals(R.string.stealth_error_needs_two_segments, validatePackageName("single"))
        assertEquals(R.string.stealth_error_needs_two_segments, validatePackageName("shizuku"))
    }

    @Test
    fun `trailing period returns stealth_error_ends_with_period`() {
        assertEquals(R.string.stealth_error_ends_with_period, validatePackageName("com.example."))
    }

    @Test
    fun `appendRandomSuffix generates valid package name with 5-char suffix`() {
        val generated = appendRandomSuffix()
        assertTrue(generated.startsWith("$ORIGINAL_PACKAGE_NAME."))
        val suffix = generated.removePrefix("$ORIGINAL_PACKAGE_NAME.")
        assertEquals(5, suffix.length)
        assertTrue(suffix.first() in 'a'..'z')
        assertTrue(suffix.all { it in 'a'..'z' || it in '0'..'9' })
        assertNull(validatePackageName(generated))

        val custom = "com.example.shizuku".appendRandomSuffix()
        assertTrue(custom.startsWith("com.example.shizuku."))
        assertNull(validatePackageName(custom))
    }
}
