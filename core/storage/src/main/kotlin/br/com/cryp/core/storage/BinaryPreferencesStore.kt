package br.com.cryp.core.storage

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.system.Os
import br.com.cryp.core.domain.model.VaultPreferences
import br.com.cryp.core.domain.port.MonotonicClockPort
import br.com.cryp.core.domain.port.PreferencesStorePort
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Armazenamento compacto binario (`filesDir/prefs.bin`, 16 bytes com CRC32) apenas para
 * preferencias nao-sensiveis (RN-07 / RN-14), evitando SharedPreferences XML.
 */
class BinaryPreferencesStore(
    private val filesDir: File,
    private val fsyncDirectory: (File) -> Boolean,
) : PreferencesStorePort {

    private val file: File get() = File(filesDir, FILE_NAME)
    private val tmpFile: File get() = File(filesDir, "$FILE_NAME.tmp")

    override fun read(): VaultPreferences {
        if (!file.exists() || file.length() != RECORD_BYTES.toLong()) {
            return VaultPreferences()
        }
        return try {
            val raw = file.readBytes()
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            val version = buf.get().toInt() and 0xFF
            val flags = buf.get().toInt() and 0xFF
            val timeoutSec = buf.short.toInt() and 0xFFFF
            buf.int // reserved
            val storedCrc = buf.int.toLong() and 0xFFFFFFFFL
            val crc = CRC32().apply { update(raw, 0, CRC_OFFSET) }.value

            if (version != FORMAT_VERSION || crc != storedCrc) {
                VaultPreferences()
            } else {
                VaultPreferences(
                    inactivityTimeoutSec = timeoutSec.coerceIn(
                        VaultPreferences.MIN_INACTIVITY_TIMEOUT_SEC,
                        VaultPreferences.MAX_INACTIVITY_TIMEOUT_SEC,
                    ),
                    saveBeforeLock = (flags and FLAG_SAVE_BEFORE_LOCK) != 0,
                    clipboardCopyEnabled = (flags and FLAG_CLIPBOARD_ENABLED) != 0,
                )
            }
        } catch (_: Exception) {
            VaultPreferences()
        }
    }

    override fun write(preferences: VaultPreferences) {
        val buf = ByteBuffer.allocate(RECORD_BYTES).order(ByteOrder.BIG_ENDIAN)
        var flags = 0
        if (preferences.saveBeforeLock) flags = flags or FLAG_SAVE_BEFORE_LOCK
        if (preferences.clipboardCopyEnabled) flags = flags or FLAG_CLIPBOARD_ENABLED

        buf.put(FORMAT_VERSION.toByte())
        buf.put(flags.toByte())
        buf.putShort(preferences.inactivityTimeoutSec.toShort())
        buf.putInt(0)

        val array = buf.array()
        val crc = CRC32().apply { update(array, 0, CRC_OFFSET) }.value.toInt()
        buf.putInt(crc)
        buf.putInt(0)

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

    companion object {
        private const val FILE_NAME: String = "prefs.bin"
        private const val FORMAT_VERSION: Int = 1
        private const val RECORD_BYTES: Int = 16
        private const val CRC_OFFSET: Int = 8
        private const val FLAG_SAVE_BEFORE_LOCK: Int = 0x01
        private const val FLAG_CLIPBOARD_ENABLED: Int = 0x02
    }
}

/**
 * Relogio monotonico do Android imune a alteracoes manuais de data/hora (RN-08),
 * combinado com `Settings.Global.BOOT_COUNT` para detectar reboots com seguranca.
 */
class AndroidMonotonicClock(
    private val context: Context,
) : MonotonicClockPort {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()

    override fun bootCount(): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    override fun wallClockEpochMs(): Long = System.currentTimeMillis()
}
