package br.com.cryp.core.domain

import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.policy.LockoutPolicy
import br.com.cryp.core.domain.policy.PasswordPolicy
import br.com.cryp.core.domain.policy.VaultFormatSpec
import br.com.cryp.core.domain.port.ThrottleSnapshot
import br.com.cryp.core.domain.usecase.NoteSearchEngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DomainPoliciesTest {

    @Test
    fun `padding formula aligns len_4B plus payload to exact 4096 multiples`() {
        assertEquals(4096, VaultFormatSpec.computePaddedPlaintextSize(2))
        assertEquals(4096, VaultFormatSpec.computePaddedPlaintextSize(4092))
        assertEquals(8192, VaultFormatSpec.computePaddedPlaintextSize(4093))
        assertEquals(8192, VaultFormatSpec.computePaddedPlaintextSize(8188))
        assertEquals(12288, VaultFormatSpec.computePaddedPlaintextSize(8189))
    }

    @Test
    fun `header validation rejects DoS memory and invalid alignment pre-KDF`() {
        val valid = ByteArray(VaultFormatSpec.MIN_VAULT_FILE_BYTES)
        valid[0] = 0x56; valid[1] = 0x4C; valid[2] = 0x54; valid[3] = 0x31 // VLT1
        valid[4] = 0x01 // version
        valid[5] = 0x01 // Argon2id
        valid[6] = 0x01 // XChaCha20-Poly1305
        valid[7] = 0x01 // p = 1
        // m = 65536 (0x00010000)
        valid[8] = 0x00; valid[9] = 0x01; valid[10] = 0x00; valid[11] = 0x00
        // t = 4
        valid[12] = 0x00; valid[13] = 0x00; valid[14] = 0x00; valid[15] = 0x04

        assertTrue(VaultFormatSpec.validateHeaderAndSize(valid))

        // Adultera memoria para valor absurdo (DoS OOM)
        val dosHeader = valid.copyOf()
        dosHeader[8] = 0xFF.toByte(); dosHeader[9] = 0xFF.toByte()
        assertFalse(VaultFormatSpec.validateHeaderAndSize(dosHeader))

        // Arquivo truncado (nao multiplo de 4096)
        assertFalse(VaultFormatSpec.validateHeaderAndSize(valid.copyOf(valid.size - 1)))
    }

    @Test
    fun `password policy enforces 12 chars minimum and constant-time equality`() {
        assertFalse(PasswordPolicy.isValidLength(11))
        assertTrue(PasswordPolicy.isValidLength(12))

        val a = "Frase-Segura#2026".toCharArray()
        val b = "Frase-Segura#2026".toCharArray()
        val c = "Frase-Segura#2027".toCharArray()
        assertTrue(PasswordPolicy.constantTimeEquals(a, a.size, b, b.size))
        assertFalse(PasswordPolicy.constantTimeEquals(a, a.size, c, c.size))
    }

    @Test
    fun `lockout policy escalates on 3rd failure and handles reboot safely via BOOT_COUNT`() {
        var snap = ThrottleSnapshot.CLEAN
        snap = LockoutPolicy.recordFailure(snap, nowElapsedMs = 1_000L, currentBootCount = 5)
        assertEquals(0L, snap.remainingPenaltyMs)
        snap = LockoutPolicy.recordFailure(snap, nowElapsedMs = 2_000L, currentBootCount = 5)
        assertEquals(0L, snap.remainingPenaltyMs)
        snap = LockoutPolicy.recordFailure(snap, nowElapsedMs = 3_000L, currentBootCount = 5)
        assertEquals(5_000L, snap.remainingPenaltyMs)

        // Reboot detectado: bootCount mudou e elapsedRealtime zerou para 500ms
        // Nao trava por dias nem apaga falhas: mantem os 5s pendentes a partir de 500ms
        val afterReboot = LockoutPolicy.evaluate(snap, nowElapsedMs = 500L, currentBootCount = 6)
        assertTrue(afterReboot.isLockedOut)
        assertEquals(5_000L, afterReboot.remainingPenaltyMs)
        assertEquals(3, afterReboot.updatedSnapshot.failedAttempts)

        // 5s apos o reboot, libera
        val unlocked = LockoutPolicy.evaluate(afterReboot.updatedSnapshot, nowElapsedMs = 5_600L, currentBootCount = 6)
        assertFalse(unlocked.isLockedOut)
    }

    @Test
    fun `search finds notes by content with accents ignored and returns titles only`() {
        val notes = listOf(
            Note("1", "Cartões Banco", "Código recuperação: 9981", pinned = true, 100L, 200L),
            Note("2", "Notas Gerais", "Lembrar de renovar passaporte", pinned = false, 100L, 300L),
        )

        val result = NoteSearchEngine.search(notes, "recuperacao")
        assertEquals(1, result.size)
        assertEquals("Cartões Banco", result.first().title)
    }
}
