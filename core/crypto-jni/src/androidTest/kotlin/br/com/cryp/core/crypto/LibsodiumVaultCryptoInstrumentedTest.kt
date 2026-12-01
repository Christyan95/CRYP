package br.com.cryp.core.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.KdfParams
import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.model.Vault
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.policy.VaultFormatSpec
import br.com.cryp.core.domain.port.NativeKeyHandle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Testes instrumentados reais executando `libcryp_vault_jni.so` + `libsodium 1.0.20`
 * diretamente no dispositivo Android (ARM64 / x86_64).
 */
@RunWith(AndroidJUnit4::class)
class LibsodiumVaultCryptoInstrumentedTest {

    private val crypto = LibsodiumVaultCrypto()

    /** Parametros minimos dentro da allowlist VLT1 para agilizar casos negativos repetitivos. */
    private val fastValidKdf = KdfParams(
        parallelism = 1,
        memoryKiB = VaultFormatSpec.MIN_ARGON2_MEMORY_KIB,
        iterations = VaultFormatSpec.MIN_ARGON2_ITERATIONS,
    )

    private fun sampleVault(): Vault = Vault(
        schemaVersion = Vault.CURRENT_SCHEMA_VERSION,
        updatedAtEpochMs = 1_796_051_200_000L,
        notes = listOf(
            Note(
                id = "note-1",
                title = "Chaves de Recuperação",
                content = "linha 1: ação & proteção\nlinha 2: 0123456789",
                pinned = true,
                createdAtEpochMs = 1_796_051_100_000L,
                updatedAtEpochMs = 1_796_051_200_000L,
            ),
        ),
    )

    @Test
    fun createAndReopenVaultWithProductionKdfParamsPreservesNotesAndWipesPassword() {
        val originalVault = sampleVault()
        val createPwd = "FraseMestraCRYP#2026!".toByteArray(Charsets.UTF_8)
        val openPwd = "FraseMestraCRYP#2026!".toByteArray(Charsets.UTF_8)

        var createHandle = NativeKeyHandle(0L)
        var openHandle = NativeKeyHandle(0L)
        try {
            val createdRes = crypto.createVault(createPwd, originalVault, KdfParams())
            assertTrue("Esperado DomainResult.Ok em createVault: $createdRes", createdRes is DomainResult.Ok)
            val created = (createdRes as DomainResult.Ok).value
            createHandle = created.keyHandle

            // 1. Senha passada para JNI deve ser zerada in-place (RN-01 / CWE-244)
            assertTrue("Buffer de senha em createVault nao foi zerado", createPwd.all { it == 0.toByte() })

            // 2. Estrutura binaria VLT1 e padding multiplo de 4096 bytes (RN-03)
            val blob = created.encryptedVaultBytes
            assertTrue(crypto.validateHeaderStructure(blob))
            assertEquals(VaultFormatSpec.MIN_VAULT_FILE_BYTES, blob.size)
            assertEquals(
                0,
                (blob.size - VaultFormatSpec.HEADER_BYTES - VaultFormatSpec.AUTH_TAG_BYTES) %
                    VaultFormatSpec.PADDING_BLOCK_BYTES,
            )
            assertEquals(65_536L, VaultFormatSpec.readUInt32BigEndian(blob, VaultFormatSpec.OFFSET_ARGON2_MEMORY_KIB))
            assertEquals(4L, VaultFormatSpec.readUInt32BigEndian(blob, VaultFormatSpec.OFFSET_ARGON2_ITERATIONS))

            // 3. Reabertura real com Argon2id + XChaCha20-Poly1305
            val openRes = crypto.deriveAndOpen(openPwd, blob)
            assertTrue("Esperado DomainResult.Ok em deriveAndOpen: $openRes", openRes is DomainResult.Ok)
            val opened = (openRes as DomainResult.Ok).value
            openHandle = opened.keyHandle

            assertTrue("Buffer de senha em deriveAndOpen nao foi zerado", openPwd.all { it == 0.toByte() })
            assertEquals(originalVault, opened.vault)
            assertArrayEquals(created.headerPrefix32, opened.headerPrefix32)
        } finally {
            crypto.destroyHandle(createHandle)
            crypto.destroyHandle(openHandle)
        }
    }

    @Test
    fun tamperingHeaderAadCiphertextTagOrBoundsFailsSafely() {
        val createdRes = crypto.createVault(
            passwordUtf8 = "SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8),
            initialVault = sampleVault(),
            kdfParams = fastValidKdf,
        )
        assertTrue(createdRes is DomainResult.Ok)
        val created = (createdRes as DomainResult.Ok).value
        val validBlob = created.encryptedVaultBytes
        crypto.destroyHandle(created.keyHandle)

        // 1. Senha incorreta -> WrongPasswordOrTampered
        val wrongPwdRes = crypto.deriveAndOpen(
            "SenhaCompletamenteErrada".toByteArray(Charsets.UTF_8),
            validBlob.copyOf(),
        )
        assertEquals(DomainResult.Err(VaultError.WrongPasswordOrTampered), wrongPwdRes)

        // 2. Bit-flip no salt (offset 16, dentro dos 56 B de AAD) -> WrongPasswordOrTampered
        val tamperedSalt = validBlob.copyOf().apply { this[VaultFormatSpec.OFFSET_SALT] = (this[VaultFormatSpec.OFFSET_SALT].toInt() xor 0x01).toByte() }
        assertEquals(
            DomainResult.Err(VaultError.WrongPasswordOrTampered),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), tamperedSalt),
        )

        // 3. Bit-flip no nonce (offset 32, dentro dos 56 B de AAD) -> WrongPasswordOrTampered
        val tamperedNonce = validBlob.copyOf().apply { this[VaultFormatSpec.OFFSET_NONCE] = (this[VaultFormatSpec.OFFSET_NONCE].toInt() xor 0x80).toByte() }
        assertEquals(
            DomainResult.Err(VaultError.WrongPasswordOrTampered),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), tamperedNonce),
        )

        // 4. Bit-flip no ciphertext (offset 56) -> WrongPasswordOrTampered
        val tamperedCt = validBlob.copyOf().apply { this[VaultFormatSpec.OFFSET_CIPHERTEXT] = (this[VaultFormatSpec.OFFSET_CIPHERTEXT].toInt() xor 0x40).toByte() }
        assertEquals(
            DomainResult.Err(VaultError.WrongPasswordOrTampered),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), tamperedCt),
        )

        // 5. Bit-flip na tag Poly1305 (ultimo byte) -> WrongPasswordOrTampered
        val tamperedTag = validBlob.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x04).toByte() }
        assertEquals(
            DomainResult.Err(VaultError.WrongPasswordOrTampered),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), tamperedTag),
        )

        // 6. Magic adulterado -> VaultCorrupted antes do KDF
        val badMagic = validBlob.copyOf().apply { this[0] = 0x00 }
        assertEquals(
            DomainResult.Err(VaultError.VaultCorrupted),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), badMagic),
        )

        // 7. Arquivo truncado -> VaultCorrupted
        assertEquals(
            DomainResult.Err(VaultError.VaultCorrupted),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), validBlob.copyOf(100)),
        )

        // 8. DoS de memoria no cabecalho (512 MiB > 256 MiB max) -> rejeitado pre-KDF
        val dosMem = validBlob.copyOf().apply {
            val mem512MiB = 524_288
            this[8] = ((mem512MiB ushr 24) and 0xFF).toByte()
            this[9] = ((mem512MiB ushr 16) and 0xFF).toByte()
            this[10] = ((mem512MiB ushr 8) and 0xFF).toByte()
            this[11] = (mem512MiB and 0xFF).toByte()
        }
        assertEquals(
            DomainResult.Err(VaultError.VaultCorrupted),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), dosMem),
        )

        // 9. Paralelismo p = 2 rejeitado em C99 (ADR-002: libsodium p=1 estrito)
        val unsupportedP = validBlob.copyOf().apply { this[VaultFormatSpec.OFFSET_ARGON2_PARALLELISM] = 2 }
        assertEquals(
            DomainResult.Err(VaultError.VaultCorrupted),
            crypto.deriveAndOpen("SenhaTesteAdulteracao1".toByteArray(Charsets.UTF_8), unsupportedP),
        )
    }

    @Test
    fun consecutiveSavesGenerateDistinct192BitNoncesAndCorrect4096Padding() {
        val createdRes = crypto.createVault(
            passwordUtf8 = "SenhaParaTesteDeNonce1".toByteArray(Charsets.UTF_8),
            initialVault = sampleVault(),
            kdfParams = fastValidKdf,
        )
        assertTrue(createdRes is DomainResult.Ok)
        val created = (createdRes as DomainResult.Ok).value

        var reopenedHandle = NativeKeyHandle(0L)
        try {
            val save1Res = crypto.encryptWithHandle(created.keyHandle, created.headerPrefix32, sampleVault())
            assertTrue(save1Res is DomainResult.Ok)
            val save1 = (save1Res as DomainResult.Ok).value

            val largeContent = "A".repeat(4_500)
            val bigVault = sampleVault().copy(
                notes = listOf(
                    Note(
                        id = "big-note",
                        title = "Nota Acima de 4 KiB",
                        content = largeContent,
                        pinned = false,
                        createdAtEpochMs = 1_796_051_200_000L,
                        updatedAtEpochMs = 1_796_051_300_000L,
                    ),
                ),
            )
            val save2Res = crypto.encryptWithHandle(created.keyHandle, created.headerPrefix32, bigVault)
            assertTrue(save2Res is DomainResult.Ok)
            val save2 = (save2Res as DomainResult.Ok).value

            // Nonces de 24 bytes (offsets 32..55) devem diferir a cada gravacao (RN-04)
            val nonce0 = created.encryptedVaultBytes.sliceArray(32 until 56)
            val nonce1 = save1.sliceArray(32 until 56)
            val nonce2 = save2.sliceArray(32 until 56)
            assertFalse("Nonce repetido entre create e save1", nonce0.contentEquals(nonce1))
            assertFalse("Nonce repetido entre save1 e save2", nonce1.contentEquals(nonce2))

            // Bloco acima de 4096 B deve escalar exatamente para 8192 B + 56 header + 16 tag = 8264 B
            assertEquals(VaultFormatSpec.HEADER_BYTES + 8_192 + VaultFormatSpec.AUTH_TAG_BYTES, save2.size)

            val reopened = crypto.deriveAndOpen("SenhaParaTesteDeNonce1".toByteArray(Charsets.UTF_8), save2)
            assertTrue(reopened is DomainResult.Ok)
            val openedSession = (reopened as DomainResult.Ok).value
            reopenedHandle = openedSession.keyHandle
            assertEquals(largeContent, openedSession.vault.notes.single().content)
        } finally {
            crypto.destroyHandle(created.keyHandle)
            crypto.destroyHandle(reopenedHandle)
        }
    }

    @Test
    fun rekeyVaultRejectsWrongCurrentPasswordAndRotatesSaltAndKey() {
        val initialVault = sampleVault()
        val createdRes = crypto.createVault(
            passwordUtf8 = "SenhaAntigaMuitoForte1".toByteArray(Charsets.UTF_8),
            initialVault = initialVault,
            kdfParams = fastValidKdf,
        )
        assertTrue(createdRes is DomainResult.Ok)
        val created = (createdRes as DomainResult.Ok).value

        var newHandle = NativeKeyHandle(0L)
        var openedHandle = NativeKeyHandle(0L)
        try {
            // 1. Senha atual errada deve falhar e zerar ambos os buffers
            val wrongCur = "SenhaAtualIncorreta99".toByteArray(Charsets.UTF_8)
            val candidateNew = "NovaSenhaSuperSegura99".toByteArray(Charsets.UTF_8)
            val failedRekey = crypto.rekeyVault(
                currentKeyHandle = created.keyHandle,
                currentPasswordUtf8 = wrongCur,
                newPasswordUtf8 = candidateNew,
                existingHeaderPrefix32 = created.headerPrefix32,
                vault = initialVault,
                newKdfParams = fastValidKdf,
            )
            assertEquals(DomainResult.Err(VaultError.WrongPasswordOrTampered), failedRekey)
            assertTrue(wrongCur.all { it == 0.toByte() })
            assertTrue(candidateNew.all { it == 0.toByte() })

            // 2. Rekey valido renova salt (16B) e exige a nova senha na abertura
            val rekeyRes = crypto.rekeyVault(
                currentKeyHandle = created.keyHandle,
                currentPasswordUtf8 = "SenhaAntigaMuitoForte1".toByteArray(Charsets.UTF_8),
                newPasswordUtf8 = "NovaSenhaSuperSegura99".toByteArray(Charsets.UTF_8),
                existingHeaderPrefix32 = created.headerPrefix32,
                vault = initialVault,
                newKdfParams = fastValidKdf,
            )
            assertTrue("Esperado rekey Ok: $rekeyRes", rekeyRes is DomainResult.Ok)
            val rekeyed = (rekeyRes as DomainResult.Ok).value
            newHandle = rekeyed.keyHandle

            val oldSalt = created.headerPrefix32.sliceArray(16 until 32)
            val newSalt = rekeyed.headerPrefix32.sliceArray(16 until 32)
            assertFalse("Salt deve ser renovado no rekey (RN-05)", oldSalt.contentEquals(newSalt))

            // Senha antiga nao abre mais o novo cofre
            val openWithOld = crypto.deriveAndOpen(
                "SenhaAntigaMuitoForte1".toByteArray(Charsets.UTF_8),
                rekeyed.encryptedVaultBytes,
            )
            assertEquals(DomainResult.Err(VaultError.WrongPasswordOrTampered), openWithOld)

            // Nova senha abre perfeitamente com os dados intactos
            val openWithNew = crypto.deriveAndOpen(
                "NovaSenhaSuperSegura99".toByteArray(Charsets.UTF_8),
                rekeyed.encryptedVaultBytes,
            )
            assertTrue(openWithNew is DomainResult.Ok)
            val opened = (openWithNew as DomainResult.Ok).value
            openedHandle = opened.keyHandle
            assertEquals(initialVault, opened.vault)
        } finally {
            crypto.destroyHandle(created.keyHandle)
            crypto.destroyHandle(newHandle)
            crypto.destroyHandle(openedHandle)
        }
    }

    @Test
    fun nativeHandleTableBlocksDoubleDestroyUseAfterDestroyAndForgedTokens() {
        val createdRes = crypto.createVault(
            passwordUtf8 = "SenhaTesteHandleSafe12".toByteArray(Charsets.UTF_8),
            initialVault = sampleVault(),
            kdfParams = fastValidKdf,
        )
        assertTrue(createdRes is DomainResult.Ok)
        val created = (createdRes as DomainResult.Ok).value

        // Destruicao dupla deve ser 100% idempotente (imune a CWE-415)
        crypto.destroyHandle(created.keyHandle)
        crypto.destroyHandle(created.keyHandle)

        // Uso apos destruicao deve retornar erro limpo sem SIGSEGV (imune a CWE-416)
        val afterDestroy = crypto.encryptWithHandle(created.keyHandle, created.headerPrefix32, sampleVault())
        assertTrue("Esperado Err apos destroyHandle", afterDestroy is DomainResult.Err)

        // Tokens forjados ou negativos devem ser rejeitados sem tocar memoria
        val forgedHandle = NativeKeyHandle(0x123456789ABCL)
        val forgedResult = crypto.encryptWithHandle(forgedHandle, created.headerPrefix32, sampleVault())
        assertTrue("Esperado Err para token forjado", forgedResult is DomainResult.Err)
        crypto.destroyHandle(forgedHandle)
        crypto.destroyHandle(NativeKeyHandle(-42L))
    }

    @Test
    fun nativeFsyncDirectorySucceedsOnRealAppFilesDirAndFailsOnMissingPath() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(
            NativeVaultBridge.STATUS_OK,
            NativeVaultBridge.nativeFsyncDirectory(context.filesDir.absolutePath),
        )
        assertEquals(
            NativeVaultBridge.STATUS_ERR_FSYNC_FAILED,
            NativeVaultBridge.nativeFsyncDirectory("/nonexistent/cryp/path/dir"),
        )
    }
}
