package br.com.cryp.core.crypto

import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.KdfParams
import br.com.cryp.core.domain.model.Vault
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.policy.VaultFormatSpec
import br.com.cryp.core.domain.port.CreatedVaultOutput
import br.com.cryp.core.domain.port.NativeKeyHandle
import br.com.cryp.core.domain.port.OpenedVaultSession
import br.com.cryp.core.domain.port.VaultCryptoPort

/**
 * Implementacao de [VaultCryptoPort] respaldada por `libsodium` em C99 via JNI.
 * Garante zeroizacao de senhas e buffers intermediarios no bloco `finally`.
 */
class LibsodiumVaultCrypto : VaultCryptoPort {

    override fun validateHeaderStructure(vaultBytes: ByteArray): Boolean =
        VaultFormatSpec.validateHeaderAndSize(vaultBytes)

    override fun deriveAndOpen(
        passwordUtf8: ByteArray,
        vaultBytes: ByteArray,
    ): DomainResult<OpenedVaultSession> {
        return try {
            if (!VaultFormatSpec.validateHeaderAndSize(vaultBytes)) {
                return DomainResult.Err(VaultError.VaultCorrupted)
            }

            val nativeResult = NativeVaultBridge.nativeDeriveAndOpen(passwordUtf8, vaultBytes)
            when (nativeResult.status) {
                NativeVaultBridge.STATUS_OK -> {
                    val handle = NativeKeyHandle(nativeResult.keyHandle)
                    val prefix = nativeResult.headerPrefix32
                    val plainJson = nativeResult.jsonUtf8
                    if (!handle.isValid || prefix == null || plainJson == null) {
                        if (handle.isValid) NativeVaultBridge.nativeDestroyHandle(handle.rawAddress)
                        return DomainResult.Err(VaultError.VaultCorrupted)
                    }
                    try {
                        val vault = VaultJsonCodec.decodeAndWipeUtf8Bytes(plainJson)
                        DomainResult.Ok(
                            OpenedVaultSession(
                                keyHandle = handle,
                                headerPrefix32 = prefix,
                                vault = vault,
                            ),
                        )
                    } catch (_: Exception) {
                        NativeVaultBridge.nativeDestroyHandle(handle.rawAddress)
                        prefix.fill(0)
                        DomainResult.Err(VaultError.VaultCorrupted)
                    }
                }

                NativeVaultBridge.STATUS_ERR_AUTH_FAILED ->
                    DomainResult.Err(VaultError.WrongPasswordOrTampered)

                NativeVaultBridge.STATUS_ERR_CORRUPTED,
                NativeVaultBridge.STATUS_ERR_UNSUPPORTED_P,
                -> DomainResult.Err(VaultError.VaultCorrupted)

                else -> DomainResult.Err(VaultError.StorageIoFailure("CRYPTO_${nativeResult.status}"))
            }
        } finally {
            passwordUtf8.fill(0)
        }
    }

    override fun createVault(
        passwordUtf8: ByteArray,
        initialVault: Vault,
        kdfParams: KdfParams,
    ): DomainResult<CreatedVaultOutput> {
        val jsonBytes = VaultJsonCodec.encodeToUtf8Bytes(initialVault)
        return try {
            if (jsonBytes.size > VaultFormatSpec.MAX_PLAINTEXT_JSON_BYTES) {
                return DomainResult.Err(VaultError.PayloadLimitExceeded)
            }
            val nativeResult = NativeVaultBridge.nativeCreateVault(
                passwordUtf8 = passwordUtf8,
                jsonUtf8 = jsonBytes,
                parallelism = kdfParams.parallelism,
                memoryKiB = kdfParams.memoryKiB,
                iterations = kdfParams.iterations,
            )
            mapCreateResult(nativeResult)
        } finally {
            passwordUtf8.fill(0)
            jsonBytes.fill(0)
        }
    }

    override fun encryptWithHandle(
        keyHandle: NativeKeyHandle,
        headerPrefix32: ByteArray,
        vault: Vault,
    ): DomainResult<ByteArray> {
        if (!keyHandle.isValid) return DomainResult.Err(VaultError.SessionLocked)
        val jsonBytes = VaultJsonCodec.encodeToUtf8Bytes(vault)
        return try {
            if (jsonBytes.size > VaultFormatSpec.MAX_PLAINTEXT_JSON_BYTES) {
                return DomainResult.Err(VaultError.PayloadLimitExceeded)
            }
            val encrypted = NativeVaultBridge.nativeEncryptWithHandle(
                keyHandle = keyHandle.rawAddress,
                headerPrefix32 = headerPrefix32,
                jsonUtf8 = jsonBytes,
            )
            if (encrypted == null) {
                DomainResult.Err(VaultError.StorageIoFailure("ENCRYPT_FAILED"))
            } else {
                DomainResult.Ok(encrypted)
            }
        } finally {
            jsonBytes.fill(0)
        }
    }

    override fun rekeyVault(
        currentKeyHandle: NativeKeyHandle,
        currentPasswordUtf8: ByteArray,
        newPasswordUtf8: ByteArray,
        existingHeaderPrefix32: ByteArray,
        vault: Vault,
        newKdfParams: KdfParams,
    ): DomainResult<CreatedVaultOutput> {
        if (!currentKeyHandle.isValid) {
            currentPasswordUtf8.fill(0)
            newPasswordUtf8.fill(0)
            return DomainResult.Err(VaultError.SessionLocked)
        }
        val jsonBytes = VaultJsonCodec.encodeToUtf8Bytes(vault)
        return try {
            if (jsonBytes.size > VaultFormatSpec.MAX_PLAINTEXT_JSON_BYTES) {
                return DomainResult.Err(VaultError.PayloadLimitExceeded)
            }
            val nativeResult = NativeVaultBridge.nativeRekeyVault(
                currentKeyHandle = currentKeyHandle.rawAddress,
                currentPasswordUtf8 = currentPasswordUtf8,
                newPasswordUtf8 = newPasswordUtf8,
                existingHeaderPrefix32 = existingHeaderPrefix32,
                jsonUtf8 = jsonBytes,
                newParallelism = newKdfParams.parallelism,
                newMemoryKiB = newKdfParams.memoryKiB,
                newIterations = newKdfParams.iterations,
            )
            mapCreateResult(nativeResult)
        } finally {
            currentPasswordUtf8.fill(0)
            newPasswordUtf8.fill(0)
            jsonBytes.fill(0)
        }
    }

    override fun destroyHandle(keyHandle: NativeKeyHandle) {
        if (keyHandle.isValid) {
            NativeVaultBridge.nativeDestroyHandle(keyHandle.rawAddress)
        }
    }

    private fun mapCreateResult(nativeResult: NativeCreatePayload): DomainResult<CreatedVaultOutput> {
        return when (nativeResult.status) {
            NativeVaultBridge.STATUS_OK -> {
                val handle = NativeKeyHandle(nativeResult.keyHandle)
                val prefix = nativeResult.headerPrefix32
                val bytes = nativeResult.encryptedVaultBytes
                if (!handle.isValid || prefix == null || bytes == null) {
                    if (handle.isValid) NativeVaultBridge.nativeDestroyHandle(handle.rawAddress)
                    DomainResult.Err(VaultError.StorageIoFailure("CREATE_INCOMPLETE"))
                } else {
                    DomainResult.Ok(
                        CreatedVaultOutput(
                            keyHandle = handle,
                            headerPrefix32 = prefix,
                            encryptedVaultBytes = bytes,
                        ),
                    )
                }
            }

            NativeVaultBridge.STATUS_ERR_AUTH_FAILED ->
                DomainResult.Err(VaultError.WrongPasswordOrTampered)

            NativeVaultBridge.STATUS_ERR_PAYLOAD_LIMIT ->
                DomainResult.Err(VaultError.PayloadLimitExceeded)

            else -> DomainResult.Err(VaultError.StorageIoFailure("CRYPTO_${nativeResult.status}"))
        }
    }
}
