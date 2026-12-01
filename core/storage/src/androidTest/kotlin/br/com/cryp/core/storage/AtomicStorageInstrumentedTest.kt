package br.com.cryp.core.storage

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.model.VaultPreferences
import br.com.cryp.core.domain.policy.VaultFormatSpec
import br.com.cryp.core.domain.port.ThrottleSnapshot
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Testes instrumentados reais de persistencia atomica (`Os.rename` + `fd.sync`),
 * integridade CRC32 (`throttle.bin` / `prefs.bin`) e relogio monotonico Android.
 */
@RunWith(AndroidJUnit4::class)
class AtomicStorageInstrumentedTest {

    private lateinit var testDir: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        testDir = File(context.filesDir, "cryp_storage_test_${System.nanoTime()}").apply {
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        testDir.deleteRecursively()
    }

    @Test
    fun atomicVaultStorageWritesReadsCleansOrphanTmpAndDeletesPermanently() {
        var fsyncCalls = 0
        val storage = AtomicVaultStorage(testDir) { dir ->
            fsyncCalls++
            dir.exists() && dir.isDirectory
        }

        assertFalse(storage.vaultExists())

        val payload1 = ByteArray(VaultFormatSpec.MIN_VAULT_FILE_BYTES) { idx -> (idx % 251).toByte() }
        val write1 = storage.writeVaultAtomically(payload1)
        assertEquals(DomainResult.Ok(Unit), write1)
        assertEquals(1, fsyncCalls)
        assertTrue(storage.vaultExists())
        assertFalse("vault.tmp nao pode restar apos Os.rename", File(testDir, AtomicVaultStorage.TEMP_FILE_NAME).exists())

        val read1 = storage.readVaultBytes()
        assertTrue(read1 is DomainResult.Ok)
        assertArrayEquals(payload1, (read1 as DomainResult.Ok).value)

        // Sobrescrita atomica com novo payload maior
        val payload2 = ByteArray(VaultFormatSpec.MIN_VAULT_FILE_BYTES + 4096) { idx -> ((idx * 7) % 251).toByte() }
        assertEquals(DomainResult.Ok(Unit), storage.writeVaultAtomically(payload2))
        val read2 = storage.readVaultBytes()
        assertTrue(read2 is DomainResult.Ok)
        assertArrayEquals(payload2, (read2 as DomainResult.Ok).value)

        // Limpeza de arquivo orfao vault.tmp preserva vault.bin intacto
        val orphan = File(testDir, AtomicVaultStorage.TEMP_FILE_NAME).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(orphan.exists())
        storage.cleanupOrphanTempFile()
        assertFalse(orphan.exists())
        assertTrue(storage.vaultExists())

        // Exclusao permanente remove vault.bin e chama fsync do diretorio
        assertEquals(DomainResult.Ok(Unit), storage.deleteVaultPermanently())
        assertFalse(storage.vaultExists())
    }

    @Test
    fun atomicVaultStorageReportsErrorWhenDirectoryFsyncFails() {
        val storage = AtomicVaultStorage(testDir) { false }
        val payload = ByteArray(VaultFormatSpec.MIN_VAULT_FILE_BYTES) { 0x5A }
        val result = storage.writeVaultAtomically(payload)
        assertEquals(DomainResult.Err(VaultError.StorageIoFailure("DIR_FSYNC_FAILED")), result)
    }

    @Test
    fun monotonicThrottleStoreRoundTripsDetectsCrcCorruptionAndResets() {
        val store = MonotonicThrottleStore(testDir) { true }
        assertEquals(ThrottleSnapshot.CLEAN, store.read())

        val expected = ThrottleSnapshot(
            failedAttempts = 4,
            bootCount = 12,
            lastElapsedMs = 987_654_321L,
            remainingPenaltyMs = 15_000L,
        )
        store.write(expected)
        assertEquals(expected, store.read())

        // Adulteracao de 1 byte em throttle.bin deve invalidar CRC32 e cair para CLEAN
        val throttleFile = File(testDir, "throttle.bin")
        val corrupted = throttleFile.readBytes().apply { this[1] = (this[1].toInt() xor 0xFF).toByte() }
        throttleFile.writeBytes(corrupted)
        assertEquals(ThrottleSnapshot.CLEAN, store.read())

        store.write(expected)
        store.reset()
        assertFalse(throttleFile.exists())
        assertEquals(ThrottleSnapshot.CLEAN, store.read())
    }

    @Test
    fun binaryPreferencesStoreRoundTripsAndDetectsCrcCorruption() {
        val store = BinaryPreferencesStore(testDir) { true }
        assertEquals(VaultPreferences(), store.read())

        val custom = VaultPreferences(
            inactivityTimeoutSec = 120,
            saveBeforeLock = false,
            clipboardCopyEnabled = false,
        )
        store.write(custom)
        assertEquals(custom, store.read())

        // Adulteracao de 1 byte em prefs.bin deve invalidar CRC32 e restaurar defaults seguros
        val prefsFile = File(testDir, "prefs.bin")
        val corrupted = prefsFile.readBytes().apply { this[2] = (this[2].toInt() xor 0x0F).toByte() }
        prefsFile.writeBytes(corrupted)
        assertEquals(VaultPreferences(), store.read())
    }

    @Test
    fun androidMonotonicClockReturnsValidDeviceCounters() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clock = AndroidMonotonicClock(context)
        assertTrue("elapsedRealtime deve ser positivo", clock.elapsedRealtimeMs() > 0L)
        assertTrue("bootCount deve ser nao-negativo", clock.bootCount() >= 0)
        assertTrue("wallClock deve ser plausivel", clock.wallClockEpochMs() > 1_700_000_000_000L)
    }
}
