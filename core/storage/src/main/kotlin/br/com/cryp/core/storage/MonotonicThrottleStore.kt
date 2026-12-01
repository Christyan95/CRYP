package br.com.cryp.core.storage

import android.system.Os
import br.com.cryp.core.domain.port.ThrottleSnapshot
import br.com.cryp.core.domain.port.ThrottleStorePort
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Persistencia binaria de 32 bytes (`filesDir/throttle.bin`) para RN-08 (ADR-005).
 * Protegida por CRC32 interno; nao armazena nenhum dado pessoal ou texto de senha.
 */
class MonotonicThrottleStore(
    private val filesDir: File,
    private val fsyncDirectory: (File) -> Boolean,
) : ThrottleStorePort {

    private val file: File get() = File(filesDir, FILE_NAME)
    private val tmpFile: File get() = File(filesDir, "$FILE_NAME.tmp")

    override fun read(): ThrottleSnapshot {
        val target = file
        if (!target.exists() || target.length() != RECORD_BYTES.toLong()) {
            return ThrottleSnapshot.CLEAN
        }
        return try {
            val raw = target.readBytes()
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val version = buf.get().toInt() and 0xFF
            val attempts = buf.get().toInt() and 0xFF
            buf.short // reserved
            val bootCount = buf.int
            val lastElapsedMs = buf.long
            val remainingPenaltyMs = buf.long
            val storedCrc = buf.int.toLong() and 0xFFFFFFFFL

            val crc = CRC32().apply { update(raw, 0, CRC_OFFSET) }.value
            if (version != FORMAT_VERSION || crc != storedCrc) {
                ThrottleSnapshot.CLEAN
            } else {
                ThrottleSnapshot(
                    failedAttempts = attempts,
                    bootCount = bootCount,
                    lastElapsedMs = lastElapsedMs,
                    remainingPenaltyMs = remainingPenaltyMs,
                )
            }
        } catch (_: Exception) {
            ThrottleSnapshot.CLEAN
        }
    }

    override fun write(snapshot: ThrottleSnapshot) {
        val buf = ByteBuffer.allocate(RECORD_BYTES).order(ByteOrder.BIG_ENDIAN)
        buf.put(FORMAT_VERSION.toByte())
        buf.put(snapshot.failedAttempts.coerceIn(0, 255).toByte())
        buf.putShort(0)
        buf.putInt(snapshot.bootCount)
        buf.putLong(snapshot.lastElapsedMs)
        buf.putLong(snapshot.remainingPenaltyMs.coerceAtLeast(0L))

        val array = buf.array()
        val crc = CRC32().apply { update(array, 0, CRC_OFFSET) }.value.toInt()
        buf.putInt(crc)
        buf.putInt(0) // pad

        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(array)
                fos.flush()
                fos.fd.sync()
            }
            Os.rename(tmpFile.absolutePath, file.absolutePath)
            fsyncDirectory(filesDir)
        } catch (_: Exception) {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    override fun reset() {
        if (tmpFile.exists()) tmpFile.delete()
        if (file.exists()) {
            file.delete()
            fsyncDirectory(filesDir)
        }
    }

    companion object {
        private const val FILE_NAME: String = "throttle.bin"
        private const val FORMAT_VERSION: Int = 1
        private const val RECORD_BYTES: Int = 32
        private const val CRC_OFFSET: Int = 24
    }
}
