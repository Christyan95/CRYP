package br.com.cryp.core.domain.model

import br.com.cryp.core.domain.policy.VaultFormatSpec

/**
 * Parametros do KDF Argon2id gravados no cabecalho VLT1 (56 bytes autenticados via AAD).
 * Decisao congelada ADR-002: p = 1, m = 65536 KiB (64 MiB), t = 4 (libsodium crypto_pwhash_argon2id13).
 */
data class KdfParams(
    val parallelism: Int = DEFAULT_PARALLELISM,
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
) {
    init {
        require(parallelism in VaultFormatSpec.MIN_ARGON2_PARALLELISM..VaultFormatSpec.MAX_ARGON2_PARALLELISM) {
            "Argon2id parallelism fora dos limites seguros."
        }
        require(memoryKiB in VaultFormatSpec.MIN_ARGON2_MEMORY_KIB..VaultFormatSpec.MAX_ARGON2_MEMORY_KIB) {
            "Argon2id memoryKiB fora dos limites seguros."
        }
        require(iterations in VaultFormatSpec.MIN_ARGON2_ITERATIONS..VaultFormatSpec.MAX_ARGON2_ITERATIONS) {
            "Argon2id iterations fora dos limites seguros."
        }
    }

    companion object {
        const val DEFAULT_PARALLELISM: Int = 1
        const val DEFAULT_MEMORY_KIB: Int = 65_536
        const val DEFAULT_ITERATIONS: Int = 4
    }
}

/**
 * Preferencias nao-sensiveis do usuario (RN-07 e RN-14).
 */
data class VaultPreferences(
    val inactivityTimeoutSec: Int = DEFAULT_INACTIVITY_TIMEOUT_SEC,
    val saveBeforeLock: Boolean = true,
    val clipboardCopyEnabled: Boolean = true,
) {
    init {
        require(inactivityTimeoutSec in MIN_INACTIVITY_TIMEOUT_SEC..MAX_INACTIVITY_TIMEOUT_SEC) {
            "Timeout de inatividade deve estar entre $MIN_INACTIVITY_TIMEOUT_SEC e $MAX_INACTIVITY_TIMEOUT_SEC segundos."
        }
    }

    companion object {
        const val MIN_INACTIVITY_TIMEOUT_SEC: Int = 30
        const val DEFAULT_INACTIVITY_TIMEOUT_SEC: Int = 60
        const val MAX_INACTIVITY_TIMEOUT_SEC: Int = 180
    }
}
