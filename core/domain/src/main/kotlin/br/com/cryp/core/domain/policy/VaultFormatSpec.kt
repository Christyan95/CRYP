package br.com.cryp.core.domain.policy

/**
 * Especificacao canonica do formato binario VLT1 (`vault.bin`) e limites pre-KDF anti-DoS.
 * Deve permanecer 100% espelhada com `core/crypto-jni/src/main/cpp/cryp_vault_core.h`.
 */
object VaultFormatSpec {
    val MAGIC_BYTES: ByteArray = byteArrayOf(0x56, 0x4C, 0x54, 0x31) // "VLT1"

    const val OFFSET_MAGIC: Int = 0
    const val OFFSET_FORMAT_VERSION: Int = 4
    const val OFFSET_KDF_ALG: Int = 5
    const val OFFSET_AEAD_ALG: Int = 6
    const val OFFSET_ARGON2_PARALLELISM: Int = 7
    const val OFFSET_ARGON2_MEMORY_KIB: Int = 8
    const val OFFSET_ARGON2_ITERATIONS: Int = 12
    const val OFFSET_SALT: Int = 16
    const val OFFSET_NONCE: Int = 32
    const val OFFSET_CIPHERTEXT: Int = 56

    const val FORMAT_VERSION_V1: Int = 0x01
    const val KDF_ALG_ARGON2ID: Int = 0x01
    const val AEAD_ALG_XCHACHA20_POLY1305: Int = 0x01

    const val SALT_BYTES: Int = 16
    const val NONCE_BYTES: Int = 24
    const val HEADER_PREFIX_BYTES: Int = 32 // magic..salt
    const val HEADER_BYTES: Int = 56        // AAD completo (magic..nonce)
    const val AUTH_TAG_BYTES: Int = 16
    const val LENGTH_PREFIX_BYTES: Int = 4
    const val PADDING_BLOCK_BYTES: Int = 4096

    const val MIN_VAULT_FILE_BYTES: Int = HEADER_BYTES + PADDING_BLOCK_BYTES + AUTH_TAG_BYTES // 4168
    const val MAX_PLAINTEXT_JSON_BYTES: Int = 16 * 1024 * 1024 // 16 MiB

    // Allowlist de bounds pre-KDF contra DoS / OOM por cabecalho adulterado
    const val MIN_ARGON2_PARALLELISM: Int = 1
    const val MAX_ARGON2_PARALLELISM: Int = 4
    const val MIN_ARGON2_MEMORY_KIB: Int = 32_768   // 32 MiB
    const val MAX_ARGON2_MEMORY_KIB: Int = 262_144  // 256 MiB
    const val MIN_ARGON2_ITERATIONS: Int = 2
    const val MAX_ARGON2_ITERATIONS: Int = 10

    /**
     * Calcula o tamanho exato do bloco plano enquadrado `[len_4B + JSON_UTF8 + padding]`:
     * P = max(4096, ceil((4 + N) / 4096) * 4096).
     */
    fun computePaddedPlaintextSize(jsonUtf8Length: Int): Int {
        require(jsonUtf8Length in 2..MAX_PLAINTEXT_JSON_BYTES) {
            "Tamanho de payload JSON fora dos limites seguros: $jsonUtf8Length"
        }
        val required = LENGTH_PREFIX_BYTES + jsonUtf8Length
        val blocks = (required + PADDING_BLOCK_BYTES - 1) / PADDING_BLOCK_BYTES
        return maxOf(1, blocks) * PADDING_BLOCK_BYTES
    }

    /**
     * Valida magic, versao, algoritmos, bounds pre-KDF e alinhamento a 4096 bytes
     * ANTES de acionar o Argon2id ou alocar buffers grandes.
     */
    fun validateHeaderAndSize(vaultBytes: ByteArray): Boolean {
        if (vaultBytes.size < MIN_VAULT_FILE_BYTES) return false

        val ciphertextSize = vaultBytes.size - HEADER_BYTES - AUTH_TAG_BYTES
        if (ciphertextSize <= 0 || ciphertextSize % PADDING_BLOCK_BYTES != 0) return false
        if (ciphertextSize > computePaddedPlaintextSize(MAX_PLAINTEXT_JSON_BYTES)) return false

        for (i in 0 until 4) {
            if (vaultBytes[OFFSET_MAGIC + i] != MAGIC_BYTES[i]) return false
        }

        val version = vaultBytes[OFFSET_FORMAT_VERSION].toInt() and 0xFF
        val kdfAlg = vaultBytes[OFFSET_KDF_ALG].toInt() and 0xFF
        val aeadAlg = vaultBytes[OFFSET_AEAD_ALG].toInt() and 0xFF
        val parallelism = vaultBytes[OFFSET_ARGON2_PARALLELISM].toInt() and 0xFF

        if (version != FORMAT_VERSION_V1) return false
        if (kdfAlg != KDF_ALG_ARGON2ID) return false
        if (aeadAlg != AEAD_ALG_XCHACHA20_POLY1305) return false
        if (parallelism !in MIN_ARGON2_PARALLELISM..MAX_ARGON2_PARALLELISM) return false

        val memoryKiB = readUInt32BigEndian(vaultBytes, OFFSET_ARGON2_MEMORY_KIB)
        val iterations = readUInt32BigEndian(vaultBytes, OFFSET_ARGON2_ITERATIONS)

        if (memoryKiB < MIN_ARGON2_MEMORY_KIB.toLong() || memoryKiB > MAX_ARGON2_MEMORY_KIB.toLong()) return false
        if (iterations < MIN_ARGON2_ITERATIONS.toLong() || iterations > MAX_ARGON2_ITERATIONS.toLong()) return false

        return true
    }

    fun readUInt32BigEndian(bytes: ByteArray, offset: Int): Long {
        val b0 = (bytes[offset].toLong() and 0xFFL) shl 24
        val b1 = (bytes[offset + 1].toLong() and 0xFFL) shl 16
        val b2 = (bytes[offset + 2].toLong() and 0xFFL) shl 8
        val b3 = bytes[offset + 3].toLong() and 0xFFL
        return b0 or b1 or b2 or b3
    }
}
