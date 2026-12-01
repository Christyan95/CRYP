package br.com.cryp.core.storage

import android.system.Os
import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.policy.VaultFormatSpec
import br.com.cryp.core.domain.port.VaultStoragePort
import java.io.File
import java.io.FileOutputStream

/**
 * Persistencia atomica sem residuos no Internal Storage privado (`filesDir/vault.bin` - RN-04 / ADR-005).
 * Sequencia obrigatoria: checar espaco -> escrever `vault.tmp` -> `fd.sync()` -> `Os.rename` -> `fsync(filesDir)`.
 */
class AtomicVaultStorage(
    private val filesDir: File,
    private val fsyncDirectory: (File) -> Boolean,
) : VaultStoragePort {

    private val vaultFile: File get() = File(filesDir, VAULT_FILE_NAME)
    private val tempFile: File get() = File(filesDir, TEMP_FILE_NAME)

    override fun cleanupOrphanTempFile() {
        val orphan = tempFile
        if (orphan.exists()) {
            orphan.delete()
        }
    }

    override fun vaultExists(): Boolean = vaultFile.exists() && vaultFile.isFile

    override fun readVaultBytes(): DomainResult<ByteArray> {
        val target = vaultFile
        if (!target.exists() || !target.isFile) {
            return DomainResult.Err(VaultError.StorageIoFailure("VAULT_MISSING"))
        }
        val maxAllowedFile = VaultFormatSpec.HEADER_BYTES +
            VaultFormatSpec.computePaddedPlaintextSize(VaultFormatSpec.MAX_PLAINTEXT_JSON_BYTES) +
            VaultFormatSpec.AUTH_TAG_BYTES
        if (target.length() > maxAllowedFile.toLong()) {
            return DomainResult.Err(VaultError.VaultCorrupted)
        }
        return try {
            DomainResult.Ok(target.readBytes())
        } catch (_: Exception) {
            DomainResult.Err(VaultError.StorageIoFailure("READ_FAILED"))
        }
    }

    override fun writeVaultAtomically(encryptedBytes: ByteArray): DomainResult<Unit> {
        val requiredMargin = encryptedBytes.size.toLong() * 2L + MIN_FREE_SPACE_MARGIN_BYTES
        if (filesDir.usableSpace < requiredMargin) {
            return DomainResult.Err(VaultError.InsufficientStorage)
        }

        val tmp = tempFile
        val dest = vaultFile
        return try {
            if (tmp.exists()) {
                tmp.delete()
            }
            FileOutputStream(tmp).use { fos ->
                fos.write(encryptedBytes)
                fos.flush()
                fos.fd.sync()
            }

            Os.rename(tmp.absolutePath, dest.absolutePath)

            val dirSynced = fsyncDirectory(filesDir)
            if (!dirSynced) {
                return DomainResult.Err(VaultError.StorageIoFailure("DIR_FSYNC_FAILED"))
            }

            DomainResult.Ok(Unit)
        } catch (_: Exception) {
            if (tmp.exists()) {
                tmp.delete()
            }
            DomainResult.Err(VaultError.StorageIoFailure("ATOMIC_WRITE_FAILED"))
        }
    }

    override fun deleteVaultPermanently(): DomainResult<Unit> {
        return try {
            if (tempFile.exists()) tempFile.delete()
            if (vaultFile.exists() && !vaultFile.delete()) {
                return DomainResult.Err(VaultError.StorageIoFailure("DELETE_FAILED"))
            }
            fsyncDirectory(filesDir)
            DomainResult.Ok(Unit)
        } catch (_: Exception) {
            DomainResult.Err(VaultError.StorageIoFailure("DELETE_EXCEPTION"))
        }
    }

    companion object {
        const val VAULT_FILE_NAME: String = "vault.bin"
        const val TEMP_FILE_NAME: String = "vault.tmp"
        private const val MIN_FREE_SPACE_MARGIN_BYTES: Long = 65_536L
    }
}
