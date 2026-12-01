package br.com.cryp.core.session

import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.KdfParams
import br.com.cryp.core.domain.model.Vault
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.model.VaultPreferences
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.domain.port.CreatedVaultOutput
import br.com.cryp.core.domain.port.MonotonicClockPort
import br.com.cryp.core.domain.port.NativeKeyHandle
import br.com.cryp.core.domain.port.OpenedVaultSession
import br.com.cryp.core.domain.port.PreferencesStorePort
import br.com.cryp.core.domain.port.SecureClipboardPort
import br.com.cryp.core.domain.port.ThrottleSnapshot
import br.com.cryp.core.domain.port.ThrottleStorePort
import br.com.cryp.core.domain.port.VaultCryptoPort
import br.com.cryp.core.domain.port.VaultStoragePort
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultSessionControllerTest {

    @Test
    fun `lockNow saves dirty draft atomically BEFORE destroying native key handle`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val fakeCrypto = FakeVaultCrypto(events)
        val fakeStorage = FakeVaultStorage(events)
        val controller = VaultSessionController(
            crypto = fakeCrypto,
            storage = fakeStorage,
            throttleStore = FakeThrottleStore(),
            preferencesStore = FakePrefsStore(VaultPreferences(saveBeforeLock = true)),
            clipboard = FakeClipboard(),
            clock = FakeClock(),
            scope = backgroundScope,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )

        controller.initializeOnBoot()
        assertEquals(VaultScreenState.Uninitialized(), controller.state.value)

        controller.createNewVault("MinhaFraseSuperSegura".toByteArray(), 21, passwordsMatch = true)
        controller.startNewNote()
        controller.updateDraft(title = "Chaves", content = "Segredo 123", pinned = true)

        events.clear()
        controller.lockNow()

        // Garante ordem estrita: encrypt -> atomicWrite -> destroyHandle (zero race condition)
        assertEquals(listOf("encrypt", "write", "destroy:1"), events)
        assertTrue(controller.state.value is VaultScreenState.Locked)
    }

    @Test
    fun `rekey failure on disk write rolls back new handle and keeps old session alive`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val fakeCrypto = FakeVaultCrypto(events)
        val fakeStorage = FakeVaultStorage(events)
        val controller = VaultSessionController(
            crypto = fakeCrypto,
            storage = fakeStorage,
            throttleStore = FakeThrottleStore(),
            preferencesStore = FakePrefsStore(VaultPreferences()),
            clipboard = FakeClipboard(),
            clock = FakeClock(),
            scope = backgroundScope,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )

        controller.initializeOnBoot()
        controller.createNewVault("SenhaAntiga12345".toByteArray(), 16, passwordsMatch = true)

        events.clear()
        fakeStorage.failNextWrite = true
        val res = controller.rekeyMasterPassword(
            currentPasswordUtf8 = "SenhaAntiga12345".toByteArray(),
            newPasswordUtf8 = "NovaSenhaSuperForte1".toByteArray(),
            newPasswordLengthChars = 20,
            newPasswordsMatch = true,
        )

        assertTrue(res is DomainResult.Err)
        // Novo handle (2) destruido no rollback; handle antigo (1) preservado
        assertTrue(events.contains("destroy:2"))
        assertTrue(!events.contains("destroy:1"))
    }

    @Test
    fun `deleteNoteConfirmed immediately overwrites vault on disk and removes note from list`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val fakeCrypto = FakeVaultCrypto(events)
        val fakeStorage = FakeVaultStorage(events)
        val controller = VaultSessionController(
            crypto = fakeCrypto,
            storage = fakeStorage,
            throttleStore = FakeThrottleStore(),
            preferencesStore = FakePrefsStore(VaultPreferences()),
            clipboard = FakeClipboard(),
            clock = FakeClock(),
            scope = backgroundScope,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )

        controller.initializeOnBoot()
        controller.createNewVault("MinhaSenhaForte2026!".toByteArray(), 20, passwordsMatch = true)
        controller.startNewNote()
        controller.updateDraft(title = "Temporaria", content = "Apagar logo", pinned = false)
        assertEquals(DomainResult.Ok(Unit), controller.saveCurrentDraft())

        val viewing = controller.state.value as VaultScreenState.ViewingNote
        events.clear()

        val deleteRes = controller.deleteNoteConfirmed(viewing.note.id)
        assertEquals(DomainResult.Ok(Unit), deleteRes)
        // RN-16: sem lixeira; exclusao re-cifra e reescreve vault.bin imediatamente
        assertEquals(listOf("encrypt", "write"), events)
        val listState = controller.state.value as VaultScreenState.UnlockedList
        assertTrue(listState.items.isEmpty())
    }

    @Test
    fun `three consecutive wrong passwords activate 5s lockout and skip kdf while locked out`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val fakeCrypto = FakeVaultCrypto(events)
        val fakeStorage = FakeVaultStorage(events)
        val clock = FakeClock()
        val controller = VaultSessionController(
            crypto = fakeCrypto,
            storage = fakeStorage,
            throttleStore = FakeThrottleStore(),
            preferencesStore = FakePrefsStore(VaultPreferences()),
            clipboard = FakeClipboard(),
            clock = clock,
            scope = backgroundScope,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )

        controller.initializeOnBoot()
        controller.createNewVault("MinhaSenhaForte2026!".toByteArray(), 20, passwordsMatch = true)
        controller.lockNow()

        fakeCrypto.failOpen = true
        assertEquals(DomainResult.Err(VaultError.WrongPasswordOrTampered), controller.unlock("Errada111111".toByteArray()))
        assertEquals(DomainResult.Err(VaultError.WrongPasswordOrTampered), controller.unlock("Errada222222".toByteArray()))
        // 3a falha ativa backoff de 5 segundos (RN-08)
        assertEquals(DomainResult.Err(VaultError.LockoutActive(5)), controller.unlock("Errada333333".toByteArray()))
        assertEquals(3, fakeCrypto.deriveAndOpenCalls)

        // 4a tentativa durante a penalidade e barrada ANTES de invocar Argon2id
        clock.elapsed += 1_000L
        val blocked = controller.unlock("MinhaSenhaForte2026!".toByteArray())
        assertTrue(blocked is DomainResult.Err && blocked.error is VaultError.LockoutActive)
        assertEquals(3, fakeCrypto.deriveAndOpenCalls)
    }

    @Test
    fun `double lockNow is idempotent and strict mode blocks clipboard copy`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val fakeCrypto = FakeVaultCrypto(events)
        val fakeStorage = FakeVaultStorage(events)
        val clipboard = FakeClipboard()
        val controller = VaultSessionController(
            crypto = fakeCrypto,
            storage = fakeStorage,
            throttleStore = FakeThrottleStore(),
            preferencesStore = FakePrefsStore(VaultPreferences(clipboardCopyEnabled = false)),
            clipboard = clipboard,
            clock = FakeClock(),
            scope = backgroundScope,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
        )

        controller.initializeOnBoot()
        controller.createNewVault("MinhaSenhaForte2026!".toByteArray(), 20, passwordsMatch = true)

        // Modo Estrito (clipboardCopyEnabled = false) bloqueia copia
        controller.copySensitiveSnippet("segredo-linha-1")
        assertTrue(clipboard.copied.isEmpty())

        // Habilitando copia, delega com TTL exato de 15 segundos (RN-14)
        controller.updatePreferences(VaultPreferences(clipboardCopyEnabled = true))
        controller.copySensitiveSnippet("segredo-linha-1")
        assertEquals(listOf("segredo-linha-1" to 15), clipboard.copied)

        // Duplo lockNow destroi o handle nativo exatamente uma vez
        events.clear()
        controller.lockNow()
        controller.lockNow()
        assertEquals(listOf("destroy:1"), events)
    }
}

private class FakeVaultCrypto(private val events: MutableList<String>) : VaultCryptoPort {
    private var nextHandle = 1L
    var failOpen: Boolean = false
    var deriveAndOpenCalls: Int = 0
    override fun validateHeaderStructure(vaultBytes: ByteArray): Boolean = true
    override fun deriveAndOpen(passwordUtf8: ByteArray, vaultBytes: ByteArray): DomainResult<OpenedVaultSession> {
        deriveAndOpenCalls++
        passwordUtf8.fill(0)
        if (failOpen) return DomainResult.Err(VaultError.WrongPasswordOrTampered)
        return DomainResult.Ok(OpenedVaultSession(NativeKeyHandle(nextHandle++), ByteArray(32), Vault.empty(1L)))
    }

    override fun createVault(passwordUtf8: ByteArray, initialVault: Vault, kdfParams: KdfParams): DomainResult<CreatedVaultOutput> {
        passwordUtf8.fill(0)
        return DomainResult.Ok(CreatedVaultOutput(NativeKeyHandle(nextHandle++), ByteArray(32), ByteArray(4168)))
    }

    override fun encryptWithHandle(keyHandle: NativeKeyHandle, headerPrefix32: ByteArray, vault: Vault): DomainResult<ByteArray> {
        events += "encrypt"
        return DomainResult.Ok(ByteArray(4168))
    }

    override fun rekeyVault(
        currentKeyHandle: NativeKeyHandle,
        currentPasswordUtf8: ByteArray,
        newPasswordUtf8: ByteArray,
        existingHeaderPrefix32: ByteArray,
        vault: Vault,
        newKdfParams: KdfParams,
    ): DomainResult<CreatedVaultOutput> {
        currentPasswordUtf8.fill(0)
        newPasswordUtf8.fill(0)
        return DomainResult.Ok(CreatedVaultOutput(NativeKeyHandle(nextHandle++), ByteArray(32), ByteArray(4168)))
    }

    override fun destroyHandle(keyHandle: NativeKeyHandle) {
        events += "destroy:${keyHandle.rawAddress}"
    }
}

private class FakeVaultStorage(private val events: MutableList<String>) : VaultStoragePort {
    private var data: ByteArray? = null
    var failNextWrite: Boolean = false
    override fun cleanupOrphanTempFile() = Unit
    override fun vaultExists(): Boolean = data != null
    override fun readVaultBytes(): DomainResult<ByteArray> =
        data?.let { DomainResult.Ok(it.copyOf()) } ?: DomainResult.Err(VaultError.StorageIoFailure("MISSING"))

    override fun writeVaultAtomically(encryptedBytes: ByteArray): DomainResult<Unit> {
        events += "write"
        if (failNextWrite) {
            failNextWrite = false
            return DomainResult.Err(VaultError.InsufficientStorage)
        }
        data = encryptedBytes.copyOf()
        return DomainResult.Ok(Unit)
    }

    override fun deleteVaultPermanently(): DomainResult<Unit> {
        data = null
        return DomainResult.Ok(Unit)
    }
}

private class FakeThrottleStore : ThrottleStorePort {
    private var snap = ThrottleSnapshot.CLEAN
    override fun read(): ThrottleSnapshot = snap
    override fun write(snapshot: ThrottleSnapshot) { snap = snapshot }
    override fun reset() { snap = ThrottleSnapshot.CLEAN }
}

private class FakePrefsStore(private var prefs: VaultPreferences) : PreferencesStorePort {
    override fun read(): VaultPreferences = prefs
    override fun write(preferences: VaultPreferences) { prefs = preferences }
}

private class FakeClipboard : SecureClipboardPort {
    val copied = mutableListOf<Pair<String, Int>>()
    override fun copySensitive(text: String, ttlSeconds: Int) {
        copied += text to ttlSeconds
    }
    override fun clearImmediately() = Unit
    override fun remainingSeconds(): Int = 0
}

private class FakeClock : MonotonicClockPort {
    var elapsed: Long = 10_000L
    override fun elapsedRealtimeMs(): Long = elapsed
    override fun bootCount(): Int = 1
    override fun wallClockEpochMs(): Long = 1_796_051_200_000L
}
