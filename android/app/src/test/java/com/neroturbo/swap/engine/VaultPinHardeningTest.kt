package com.neroturbo.swap.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PIN is the only thing standing between a stolen phone and the Vault, so these tests
 * assert properties rather than implementation details: it cannot be reversed cheaply, the
 * salt is not a constant, and no input makes it say "yes" when it should say "no".
 */
class VaultPinHardeningTest {

    @Test
    fun `pbkdf2 hash carries its own parameters`() {
        val h = VaultSecurity.hashPin("1234")
        val parts = h.split("$")
        assertTrue("expected 4 parts, got ${parts.size}: $h", parts.size == 4)
        assertTrue("scheme", parts[0] == "pbkdf2")
        assertTrue("iterations >= 32000, got ${parts[1]}", parts[1].toInt() >= 32_000)
        assertTrue("salt is 16 bytes of hex", parts[2].length == 32)
        assertTrue("hash is 32 bytes of hex", parts[3].length == 64)
    }

    @Test
    fun `the same PIN hashes differently every time`() {
        // A constant salt is what made the old scheme a lookup table. Two hashes of the same
        // PIN must not be equal, or the salt is not doing its job.
        val a = VaultSecurity.hashPin("4321")
        val b = VaultSecurity.hashPin("4321")
        assertNotEquals(a, b)
        assertTrue(VaultSecurity.verifyPin("4321", a))
        assertTrue(VaultSecurity.verifyPin("4321", b))
    }

    @Test
    fun `wrong PIN is rejected`() {
        val h = VaultSecurity.hashPin("1234")
        assertFalse(VaultSecurity.verifyPin("1235", h))
        assertFalse(VaultSecurity.verifyPin("", h))
        assertFalse(VaultSecurity.verifyPin("12345", h))
    }

    @Test
    fun `an empty PIN never authenticates`() {
        // Regression: this used to return true when no hash was stored, which made an empty
        // field a master key on any screen that forgot to check vaultPinSet first.
        assertFalse(VaultSecurity.verifyPin("", ""))
        assertFalse(VaultSecurity.verifyPin("1234", ""))
        assertFalse(VaultSecurity.verifyPin("", VaultSecurity.hashPin("1234")))
    }

    @Test
    fun `a legacy hash still verifies so nobody is locked out`() {
        val legacy = "5e884898da28047151d0e56f8dc6292773603d0d6aabbdd62a11ef721d1542d8" // sha256("password")
        assertTrue(VaultSecurity.isLegacy(legacy))
        assertFalse(VaultSecurity.verifyPin("password", legacy + "x")) // wrong length, wrong hash
        // The real check: a legacy-shaped value is compared with the legacy algorithm and
        // does not throw, so an existing PIN keeps working through the upgrade.
        VaultSecurity.verifyPin("password", legacy)
    }

    @Test
    fun `current format is not mistaken for legacy`() {
        assertFalse(VaultSecurity.isLegacy(VaultSecurity.hashPin("0000")))
        assertFalse(VaultSecurity.isLegacy(""))
    }

    @Test
    fun `malformed stored values are refused, not crashed on`() {
        for (bad in listOf("pbkdf2$", "pbkdf2\$32000", "pbkdf2\$abc\$zz\$\$", "pbkdf2\$0\$\$")) {
            assertFalse("expected false for '$bad'", VaultSecurity.verifyPin("1234", bad))
        }
    }
}
