package br.com.cryp.core.crypto

/**
 * Retorno JNI estruturado para `nativeDeriveAndOpen`.
 * Mantido em `consumer-rules.pro` sob R8 full mode.
 */
class NativeOpenPayload(
    val status: Int,
    val keyHandle: Long,
    val headerPrefix32: ByteArray?,
    val jsonUtf8: ByteArray?,
)

/**
 * Retorno JNI estruturado para `nativeCreateVault` e `nativeRekeyVault`.
 */
class NativeCreatePayload(
    val status: Int,
    val keyHandle: Long,
    val headerPrefix32: ByteArray?,
    val encryptedVaultBytes: ByteArray?,
)

/**
 * Ponte JNI 1:1 com `core/crypto-jni/src/main/cpp/cryp_vault_jni.c`.
 * Nenhum metodo pode ter assinatura renomeada sem atualizar o codigo C99.
 */
object NativeVaultBridge {
    const val STATUS_OK: Int = 0
    const val STATUS_ERR_INIT: Int = -1
    const val STATUS_ERR_CORRUPTED: Int = -2
    const val STATUS_ERR_AUTH_FAILED: Int = -3
    const val STATUS_ERR_PAYLOAD_LIMIT: Int = -4
    const val STATUS_ERR_INVALID_HANDLE: Int = -5
    const val STATUS_ERR_OOM: Int = -6
    const val STATUS_ERR_UNSUPPORTED_P: Int = -7
    const val STATUS_ERR_FSYNC_FAILED: Int = -8

    init {
        System.loadLibrary("cryp_vault_jni")
    }

    external fun nativeDeriveAndOpen(
        passwordUtf8: ByteArray,
        vaultBytes: ByteArray,
    ): NativeOpenPayload

    external fun nativeCreateVault(
        passwordUtf8: ByteArray,
        jsonUtf8: ByteArray,
        parallelism: Int,
        memoryKiB: Int,
        iterations: Int,
    ): NativeCreatePayload

    external fun nativeEncryptWithHandle(
        keyHandle: Long,
        headerPrefix32: ByteArray,
        jsonUtf8: ByteArray,
    ): ByteArray?

    external fun nativeRekeyVault(
        currentKeyHandle: Long,
        currentPasswordUtf8: ByteArray,
        newPasswordUtf8: ByteArray,
        existingHeaderPrefix32: ByteArray,
        jsonUtf8: ByteArray,
        newParallelism: Int,
        newMemoryKiB: Int,
        newIterations: Int,
    ): NativeCreatePayload

    external fun nativeDestroyHandle(keyHandle: Long)

    external fun nativeFsyncDirectory(dirPath: String): Int
}
