package br.com.cryp.core.domain.port

import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.KdfParams
import br.com.cryp.core.domain.model.Vault
import br.com.cryp.core.domain.model.VaultPreferences

/**
 * Handle opaco referenciando a chave simetrica de 256 bits em memoria nativa protegida
 * (sodium_malloc + sodium_mprotect_noaccess). Jamais materializa a chave na heap JVM.
 */
@JvmInline
value class NativeKeyHandle(val rawAddress: Long) {
    val isValid: Boolean get() = rawAddress != 0L
}

data class OpenedVaultSession(
    val keyHandle: NativeKeyHandle,
    val headerPrefix32: ByteArray,
    val vault: Vault,
) {
    fun wipeHeaderPrefix() {
        headerPrefix32.fill(0)
    }

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

data class CreatedVaultOutput(
    val keyHandle: NativeKeyHandle,
    val headerPrefix32: ByteArray,
    val encryptedVaultBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

interface VaultCryptoPort {
    /**
     * Valida estruturalmente header VLT1 + bounds pre-KDF sem derivar chave.
     */
    fun validateHeaderStructure(vaultBytes: ByteArray): Boolean

    /**
     * Deriva chave via Argon2id em memoria nativa, autentica AAD + Poly1305 e decifra o Vault.
     * OBRIGATORIO: a implementacao deve zerar [passwordUtf8] antes de retornar.
     */
    fun deriveAndOpen(passwordUtf8: ByteArray, vaultBytes: ByteArray): DomainResult<OpenedVaultSession>

    /**
     * Cria novo cofre com novo salt CSPRNG (16B) e nonce CSPRNG (24B).
     * OBRIGATORIO: a implementacao deve zerar [passwordUtf8] antes de retornar.
     */
    fun createVault(
        passwordUtf8: ByteArray,
        initialVault: Vault,
        kdfParams: KdfParams = KdfParams(),
    ): DomainResult<CreatedVaultOutput>

    /**
     * Re-cifra o cofre com o handle ativo gerando um NOVO nonce CSPRNG de 192 bits (RN-04).
     */
    fun encryptWithHandle(
        keyHandle: NativeKeyHandle,
        headerPrefix32: ByteArray,
        vault: Vault,
    ): DomainResult<ByteArray>

    /**
     * Troca completa de senha (RN-05): confirma senha atual contra a sessao ativa em tempo constante,
     * gera novo salt + novo nonce, deriva nova chave e retorna novo handle + ciphertext atomico.
     * OBRIGATORIO: zera [currentPasswordUtf8] e [newPasswordUtf8] antes de retornar.
     */
    fun rekeyVault(
        currentKeyHandle: NativeKeyHandle,
        currentPasswordUtf8: ByteArray,
        newPasswordUtf8: ByteArray,
        existingHeaderPrefix32: ByteArray,
        vault: Vault,
        newKdfParams: KdfParams = KdfParams(),
    ): DomainResult<CreatedVaultOutput>

    /**
     * Destroi chave nativa imediatamente via sodium_free() / sodium_memzero().
     */
    fun destroyHandle(keyHandle: NativeKeyHandle)
}

interface VaultStoragePort {
    fun cleanupOrphanTempFile()
    fun vaultExists(): Boolean
    fun readVaultBytes(): DomainResult<ByteArray>
    fun writeVaultAtomically(encryptedBytes: ByteArray): DomainResult<Unit>
    fun deleteVaultPermanently(): DomainResult<Unit>
}

data class ThrottleSnapshot(
    val failedAttempts: Int,
    val bootCount: Int,
    val lastElapsedMs: Long,
    val remainingPenaltyMs: Long,
) {
    companion object {
        val CLEAN = ThrottleSnapshot(
            failedAttempts = 0,
            bootCount = 0,
            lastElapsedMs = 0L,
            remainingPenaltyMs = 0L,
        )
    }
}

interface ThrottleStorePort {
    fun read(): ThrottleSnapshot
    fun write(snapshot: ThrottleSnapshot)
    fun reset()
}

interface PreferencesStorePort {
    fun read(): VaultPreferences
    fun write(preferences: VaultPreferences)
}

interface SecureClipboardPort {
    fun copySensitive(text: String, ttlSeconds: Int = 15)
    fun clearImmediately()
    fun remainingSeconds(): Int
}

interface MonotonicClockPort {
    fun elapsedRealtimeMs(): Long
    fun bootCount(): Int
    fun wallClockEpochMs(): Long
}
