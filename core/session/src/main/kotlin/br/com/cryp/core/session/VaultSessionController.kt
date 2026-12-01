package br.com.cryp.core.session

import br.com.cryp.core.domain.model.DomainResult
import br.com.cryp.core.domain.model.KdfParams
import br.com.cryp.core.domain.model.Vault
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.model.VaultPreferences
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.domain.policy.LockoutPolicy
import br.com.cryp.core.domain.policy.PasswordPolicy
import br.com.cryp.core.domain.port.MonotonicClockPort
import br.com.cryp.core.domain.port.OpenedVaultSession
import br.com.cryp.core.domain.port.PreferencesStorePort
import br.com.cryp.core.domain.port.SecureClipboardPort
import br.com.cryp.core.domain.port.ThrottleStorePort
import br.com.cryp.core.domain.port.VaultCryptoPort
import br.com.cryp.core.domain.port.VaultStoragePort
import br.com.cryp.core.domain.usecase.NoteSearchEngine
import br.com.cryp.core.domain.usecase.VaultNotesMutator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Controlador central da sessao do cofre com exclusao mutua (`sessionMutex`).
 *
 * INVARIANTES GARANTIDAS:
 * 1. Nenhuma operacao `save()` concorre com `lock()` (elimina race condition Use-After-Zeroize).
 * 2. Se houver rascunho sujo ao trancar (onStop/SCREEN_OFF/timeout) e `saveBeforeLock == true`,
 *    executa gravacao atomica ANTES de chamar `crypto.destroyHandle()` (RN-06 + RN-07).
 * 3. Toda exclusao confirmada em 2 passos sobrescreve `vault.bin` imediatamente (RN-16).
 * 4. Troca de senha (RN-05) preserva o handle antigo caso a escrita atomica em disco falhe.
 */
class VaultSessionController(
    private val crypto: VaultCryptoPort,
    private val storage: VaultStoragePort,
    private val throttleStore: ThrottleStorePort,
    private val preferencesStore: PreferencesStorePort,
    private val clipboard: SecureClipboardPort,
    private val clock: MonotonicClockPort,
    private val scope: CoroutineScope,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val sessionMutex = Mutex()

    private val _state = MutableStateFlow<VaultScreenState>(VaultScreenState.BootChecking)
    val state: StateFlow<VaultScreenState> = _state.asStateFlow()

    private val _preferences = MutableStateFlow(VaultPreferences())
    val preferences: StateFlow<VaultPreferences> = _preferences.asStateFlow()

    private var activeSession: OpenedVaultSession? = null
    private var inactivityJob: Job? = null
    private var lockoutTickerJob: Job? = null
    private var lastInteractionElapsedMs: Long = 0L

    suspend fun initializeOnBoot() = sessionMutex.withLock {
        withContext(ioDispatcher) {
            storage.cleanupOrphanTempFile()
            _preferences.value = preferencesStore.read()
        }

        val exists = withContext(ioDispatcher) { storage.vaultExists() }
        if (!exists) {
            _state.value = VaultScreenState.Uninitialized()
            return@withLock
        }

        val headerValid = withContext(ioDispatcher) {
            when (val read = storage.readVaultBytes()) {
                is DomainResult.Ok -> crypto.validateHeaderStructure(read.value)
                is DomainResult.Err -> false
            }
        }

        if (!headerValid) {
            _state.value = VaultScreenState.VaultCorrupted
            return@withLock
        }

        enterLockedStateLocked(error = null)
    }

    /**
     * Cria um cofre novo (RN-02). Os bytes [passwordUtf8] sao sempre zerados no finally.
     */
    suspend fun createNewVault(
        passwordUtf8: ByteArray,
        passwordLengthChars: Int,
        passwordsMatch: Boolean,
    ): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            try {
                if (!PasswordPolicy.isValidLength(passwordLengthChars)) {
                    _state.value = VaultScreenState.Uninitialized(error = VaultError.WeakPassword)
                    return@withLock DomainResult.Err(VaultError.WeakPassword)
                }
                if (!passwordsMatch) {
                    _state.value = VaultScreenState.Uninitialized(error = VaultError.PasswordMismatch)
                    return@withLock DomainResult.Err(VaultError.PasswordMismatch)
                }

                _state.value = VaultScreenState.Unlocking
                val initialVault = Vault.empty(clock.wallClockEpochMs())

                val created = withContext(computeDispatcher) {
                    crypto.createVault(passwordUtf8, initialVault, KdfParams())
                }
                when (created) {
                    is DomainResult.Err -> {
                        _state.value = VaultScreenState.Uninitialized(error = created.error)
                        created
                    }

                    is DomainResult.Ok -> {
                        val output = created.value
                        val written = withContext(ioDispatcher) {
                            storage.writeVaultAtomically(output.encryptedVaultBytes)
                        }
                        output.encryptedVaultBytes.fill(0)

                        when (written) {
                            is DomainResult.Err -> {
                                crypto.destroyHandle(output.keyHandle)
                                output.headerPrefix32.fill(0)
                                _state.value = VaultScreenState.Uninitialized(error = written.error)
                                written
                            }

                            is DomainResult.Ok -> {
                                withContext(ioDispatcher) { throttleStore.reset() }
                                activeSession = OpenedVaultSession(
                                    keyHandle = output.keyHandle,
                                    headerPrefix32 = output.headerPrefix32,
                                    vault = initialVault,
                                )
                                onUserInteractionInternal()
                                _state.value = VaultScreenState.UnlockedList(
                                    items = emptyList(),
                                    clipboardCountdownSeconds = clipboard.remainingSeconds(),
                                )
                                DomainResult.Ok(Unit)
                            }
                        }
                    }
                }
            } finally {
                passwordUtf8.fill(0)
            }
        }
    }

    /**
     * Tenta abrir o cofre via decifragem autenticada (RN-01 + RN-08).
     */
    suspend fun unlock(passwordUtf8: ByteArray): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            try {
                val nowElapsed = clock.elapsedRealtimeMs()
                val bootCount = clock.bootCount()
                val currentThrottle = withContext(ioDispatcher) { throttleStore.read() }
                val eval = LockoutPolicy.evaluate(currentThrottle, nowElapsed, bootCount)
                withContext(ioDispatcher) { throttleStore.write(eval.updatedSnapshot) }

                if (eval.isLockedOut) {
                    val secs = eval.remainingSecondsCeil
                    val err = VaultError.LockoutActive(secs)
                    _state.value = VaultScreenState.Locked(lockoutRemainingSeconds = secs, error = err)
                    startLockoutTicker()
                    return@withLock DomainResult.Err(err)
                }

                _state.value = VaultScreenState.Unlocking
                val vaultBytesResult = withContext(ioDispatcher) { storage.readVaultBytes() }
                if (vaultBytesResult is DomainResult.Err) {
                    enterLockedStateLocked(vaultBytesResult.error)
                    return@withLock vaultBytesResult
                }

                val rawVaultBytes = (vaultBytesResult as DomainResult.Ok).value
                val openResult = withContext(computeDispatcher) {
                    crypto.deriveAndOpen(passwordUtf8, rawVaultBytes)
                }

                when (openResult) {
                    is DomainResult.Ok -> {
                        withContext(ioDispatcher) { throttleStore.reset() }
                        lockoutTickerJob?.cancel()
                        activeSession = openResult.value
                        onUserInteractionInternal()
                        val items = NoteSearchEngine.search(openResult.value.vault.notes, "")
                        _state.value = VaultScreenState.UnlockedList(
                            items = items,
                            clipboardCountdownSeconds = clipboard.remainingSeconds(),
                        )
                        DomainResult.Ok(Unit)
                    }

                    is DomainResult.Err -> {
                        if (openResult.error == VaultError.VaultCorrupted) {
                            _state.value = VaultScreenState.VaultCorrupted
                            return@withLock openResult
                        }
                        val updated = LockoutPolicy.recordFailure(
                            eval.updatedSnapshot,
                            clock.elapsedRealtimeMs(),
                            clock.bootCount(),
                        )
                        withContext(ioDispatcher) { throttleStore.write(updated) }
                        val nextEval = LockoutPolicy.evaluate(updated, clock.elapsedRealtimeMs(), clock.bootCount())
                        val secs = nextEval.remainingSecondsCeil
                        val err = if (secs > 0) VaultError.LockoutActive(secs) else VaultError.WrongPasswordOrTampered
                        _state.value = VaultScreenState.Locked(lockoutRemainingSeconds = secs, error = err)
                        if (secs > 0) startLockoutTicker()
                        DomainResult.Err(err)
                    }
                }
            } finally {
                passwordUtf8.fill(0)
            }
        }
    }

    fun registerUserInteraction() {
        if (activeSession != null) {
            onUserInteractionInternal()
        }
    }

    suspend fun updateSearchQuery(query: String) = sessionMutex.withLock {
        val session = activeSession ?: return@withLock
        onUserInteractionInternal()
        val items = NoteSearchEngine.search(session.vault.notes, query)
        _state.value = VaultScreenState.UnlockedList(
            items = items,
            searchQuery = query,
            clipboardCountdownSeconds = clipboard.remainingSeconds(),
        )
    }

    suspend fun openNoteReadOnly(noteId: String) = sessionMutex.withLock {
        val session = activeSession ?: return@withLock
        onUserInteractionInternal()
        val note = session.vault.notes.firstOrNull { it.id == noteId } ?: return@withLock
        _state.value = VaultScreenState.ViewingNote(
            note = note,
            clipboardCountdownSeconds = clipboard.remainingSeconds(),
        )
    }

    suspend fun backToList() = sessionMutex.withLock {
        val session = activeSession ?: return@withLock
        onUserInteractionInternal()
        _state.value = VaultScreenState.UnlockedList(
            items = NoteSearchEngine.search(session.vault.notes, ""),
            searchQuery = "",
            clipboardCountdownSeconds = clipboard.remainingSeconds(),
        )
    }

    suspend fun startNewNote() = sessionMutex.withLock {
        if (activeSession == null) return@withLock
        onUserInteractionInternal()
        _state.value = VaultScreenState.EditingNote(
            noteId = null,
            title = "",
            content = "",
            pinned = false,
            isDirty = false,
        )
    }

    suspend fun startEditCurrentNote() = sessionMutex.withLock {
        val viewing = _state.value as? VaultScreenState.ViewingNote ?: return@withLock
        if (activeSession == null) return@withLock
        onUserInteractionInternal()
        val note = viewing.note
        _state.value = VaultScreenState.EditingNote(
            noteId = note.id,
            title = note.title,
            content = note.content,
            pinned = note.pinned,
            isDirty = false,
        )
    }

    suspend fun updateDraft(title: String, content: String, pinned: Boolean) = sessionMutex.withLock {
        val editing = _state.value as? VaultScreenState.EditingNote ?: return@withLock
        if (activeSession == null) return@withLock
        onUserInteractionInternal()
        _state.value = editing.copy(
            title = title,
            content = content,
            pinned = pinned,
            isDirty = true,
            error = null,
        )
    }

    suspend fun saveCurrentDraft(): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            val session = activeSession ?: return@withLock DomainResult.Err(VaultError.SessionLocked)
            val editing = _state.value as? VaultScreenState.EditingNote ?: return@withLock DomainResult.Ok(Unit)
            onUserInteractionInternal()

            val (updatedVault, savedNote) = VaultNotesMutator.upsertNote(
                vault = session.vault,
                noteId = editing.noteId,
                rawTitle = editing.title,
                content = editing.content,
                pinned = editing.pinned,
                nowEpochMs = clock.wallClockEpochMs(),
            )

            val persisted = persistVaultLocked(session, updatedVault)
            when (persisted) {
                is DomainResult.Ok -> {
                    activeSession = session.copy(vault = updatedVault)
                    _state.value = VaultScreenState.ViewingNote(
                        note = savedNote,
                        clipboardCountdownSeconds = clipboard.remainingSeconds(),
                    )
                    DomainResult.Ok(Unit)
                }

                is DomainResult.Err -> {
                    _state.value = editing.copy(error = persisted.error)
                    persisted
                }
            }
        }
    }

    suspend fun togglePin(noteId: String): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            val session = activeSession ?: return@withLock DomainResult.Err(VaultError.SessionLocked)
            onUserInteractionInternal()
            val updatedVault = VaultNotesMutator.togglePin(session.vault, noteId, clock.wallClockEpochMs())
            val persisted = persistVaultLocked(session, updatedVault)
            if (persisted is DomainResult.Ok) {
                activeSession = session.copy(vault = updatedVault)
                val current = _state.value
                if (current is VaultScreenState.ViewingNote && current.note.id == noteId) {
                    val refreshed = updatedVault.notes.firstOrNull { it.id == noteId }
                    if (refreshed != null) {
                        _state.value = current.copy(note = refreshed, error = null)
                    }
                } else if (current is VaultScreenState.UnlockedList) {
                    _state.value = current.copy(
                        items = NoteSearchEngine.search(updatedVault.notes, current.searchQuery),
                        error = null,
                    )
                }
            }
            persisted
        }
    }

    /**
     * Exclusao apos confirmacao em 2 passos (RN-16): sobrescreve vault.bin imediatamente em disco.
     */
    suspend fun deleteNoteConfirmed(noteId: String): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            val session = activeSession ?: return@withLock DomainResult.Err(VaultError.SessionLocked)
            onUserInteractionInternal()
            val updatedVault = VaultNotesMutator.deleteNote(session.vault, noteId, clock.wallClockEpochMs())
            val persisted = persistVaultLocked(session, updatedVault)
            if (persisted is DomainResult.Ok) {
                activeSession = session.copy(vault = updatedVault)
                _state.value = VaultScreenState.UnlockedList(
                    items = NoteSearchEngine.search(updatedVault.notes, ""),
                    searchQuery = "",
                    clipboardCountdownSeconds = clipboard.remainingSeconds(),
                )
            }
            persisted
        }
    }

    suspend fun openRekeyScreen() = sessionMutex.withLock {
        if (activeSession == null) return@withLock
        onUserInteractionInternal()
        _state.value = VaultScreenState.Rekeying(inProgress = false)
    }

    /**
     * Troca completa da senha mestra (RN-05): confirma senha atual, renova salt + nonce,
     * regrava atomicamente e so destroi handle antigo apos confirmacao em disco.
     */
    suspend fun rekeyMasterPassword(
        currentPasswordUtf8: ByteArray,
        newPasswordUtf8: ByteArray,
        newPasswordLengthChars: Int,
        newPasswordsMatch: Boolean,
    ): DomainResult<Unit> = withContext(NonCancellable) {
        sessionMutex.withLock {
            try {
                val session = activeSession ?: return@withLock DomainResult.Err(VaultError.SessionLocked)
                if (!PasswordPolicy.isValidLength(newPasswordLengthChars)) {
                    _state.value = VaultScreenState.Rekeying(error = VaultError.WeakPassword)
                    return@withLock DomainResult.Err(VaultError.WeakPassword)
                }
                if (!newPasswordsMatch) {
                    _state.value = VaultScreenState.Rekeying(error = VaultError.PasswordMismatch)
                    return@withLock DomainResult.Err(VaultError.PasswordMismatch)
                }

                _state.value = VaultScreenState.Rekeying(inProgress = true)
                val rekeyed = withContext(computeDispatcher) {
                    crypto.rekeyVault(
                        currentKeyHandle = session.keyHandle,
                        currentPasswordUtf8 = currentPasswordUtf8,
                        newPasswordUtf8 = newPasswordUtf8,
                        existingHeaderPrefix32 = session.headerPrefix32,
                        vault = session.vault,
                        newKdfParams = KdfParams(),
                    )
                }

                when (rekeyed) {
                    is DomainResult.Err -> {
                        _state.value = VaultScreenState.Rekeying(inProgress = false, error = rekeyed.error)
                        rekeyed
                    }

                    is DomainResult.Ok -> {
                        val output = rekeyed.value
                        val written = withContext(ioDispatcher) {
                            storage.writeVaultAtomically(output.encryptedVaultBytes)
                        }
                        output.encryptedVaultBytes.fill(0)

                        when (written) {
                            is DomainResult.Err -> {
                                // Rollback limpo: destroi novo handle e preserva sessao atual intacta
                                crypto.destroyHandle(output.keyHandle)
                                output.headerPrefix32.fill(0)
                                _state.value = VaultScreenState.Rekeying(inProgress = false, error = written.error)
                                written
                            }

                            is DomainResult.Ok -> {
                                // Novo vault.bin garantido no flash -> destroi chave antiga com seguranca
                                val oldHandle = session.keyHandle
                                session.wipeHeaderPrefix()
                                crypto.destroyHandle(oldHandle)

                                activeSession = OpenedVaultSession(
                                    keyHandle = output.keyHandle,
                                    headerPrefix32 = output.headerPrefix32,
                                    vault = session.vault,
                                )
                                onUserInteractionInternal()
                                _state.value = VaultScreenState.UnlockedList(
                                    items = NoteSearchEngine.search(session.vault.notes, ""),
                                    clipboardCountdownSeconds = clipboard.remainingSeconds(),
                                )
                                DomainResult.Ok(Unit)
                            }
                        }
                    }
                }
            } finally {
                currentPasswordUtf8.fill(0)
                newPasswordUtf8.fill(0)
            }
        }
    }

    suspend fun openSettings() = sessionMutex.withLock {
        if (activeSession == null) return@withLock
        onUserInteractionInternal()
        _state.value = VaultScreenState.Settings(_preferences.value)
    }

    suspend fun updatePreferences(newPrefs: VaultPreferences) = sessionMutex.withLock {
        if (activeSession == null) return@withLock
        withContext(ioDispatcher) { preferencesStore.write(newPrefs) }
        _preferences.value = newPrefs
        onUserInteractionInternal()
        _state.value = VaultScreenState.Settings(newPrefs)
    }

    fun copySensitiveSnippet(text: String) {
        if (activeSession == null) return
        if (!_preferences.value.clipboardCopyEnabled) return
        onUserInteractionInternal()
        clipboard.copySensitive(text, ttlSeconds = 15)
    }

    fun clearClipboardNow() {
        clipboard.clearImmediately()
    }

    /**
     * Reset destrutivo em 2 passos exclusivo para estado `VAULT_CORRUPTED`.
     */
    suspend fun resetCorruptedVaultConfirmed(): DomainResult<Unit> = sessionMutex.withLock {
        if (_state.value != VaultScreenState.VaultCorrupted) {
            return@withLock DomainResult.Err(VaultError.SessionLocked)
        }
        val deleted = withContext(ioDispatcher) {
            throttleStore.reset()
            storage.deleteVaultPermanently()
        }
        if (deleted is DomainResult.Ok) {
            _state.value = VaultScreenState.Uninitialized()
        }
        deleted
    }

    /**
     * Bloqueio deterministico e atomico (RN-06 + RN-07):
     * - Serializado por `sessionMutex` contra qualquer operacao em andamento.
     * - Se houver edicao nao salva e `saveBeforeLock == true`, grava atomicamente ANTES de zerar a chave!
     * - Destroi chave nativa via `sodium_free()`, limpa estado e retorna a `Locked`.
     */
    suspend fun lockNow() = withContext(NonCancellable) {
        sessionMutex.withLock {
            inactivityJob?.cancel()
            inactivityJob = null

            val session = activeSession
            if (session == null) {
                val current = _state.value
                if (current !is VaultScreenState.Uninitialized && current !is VaultScreenState.VaultCorrupted) {
                    enterLockedStateLocked(error = null)
                }
                return@withLock
            }

            val currentState = _state.value
            _state.value = VaultScreenState.Locking

            if (currentState is VaultScreenState.EditingNote &&
                currentState.isDirty &&
                _preferences.value.saveBeforeLock
            ) {
                val (updatedVault, _) = VaultNotesMutator.upsertNote(
                    vault = session.vault,
                    noteId = currentState.noteId,
                    rawTitle = currentState.title,
                    content = currentState.content,
                    pinned = currentState.pinned,
                    nowEpochMs = clock.wallClockEpochMs(),
                )
                persistVaultLocked(session, updatedVault)
            }

            // Zeroizacao deterministica da chave nativa e limpeza completa da sessao em RAM
            crypto.destroyHandle(session.keyHandle)
            session.wipeHeaderPrefix()
            activeSession = null

            enterLockedStateLocked(error = null)
        }
    }

    private suspend fun persistVaultLocked(
        session: OpenedVaultSession,
        updatedVault: Vault,
    ): DomainResult<Unit> {
        val encrypted = withContext(computeDispatcher) {
            crypto.encryptWithHandle(session.keyHandle, session.headerPrefix32, updatedVault)
        }
        return when (encrypted) {
            is DomainResult.Err -> encrypted
            is DomainResult.Ok -> {
                val payload = encrypted.value
                try {
                    withContext(ioDispatcher) { storage.writeVaultAtomically(payload) }
                } finally {
                    payload.fill(0)
                }
            }
        }
    }

    private suspend fun enterLockedStateLocked(error: VaultError?) {
        val snap = withContext(ioDispatcher) { throttleStore.read() }
        val eval = LockoutPolicy.evaluate(snap, clock.elapsedRealtimeMs(), clock.bootCount())
        val secs = eval.remainingSecondsCeil
        _state.value = VaultScreenState.Locked(
            lockoutRemainingSeconds = secs,
            error = error ?: if (secs > 0) VaultError.LockoutActive(secs) else null,
        )
        if (secs > 0) startLockoutTicker()
    }

    private fun onUserInteractionInternal() {
        lastInteractionElapsedMs = clock.elapsedRealtimeMs()
        inactivityJob?.cancel()
        val timeoutMs = _preferences.value.inactivityTimeoutSec * 1_000L
        inactivityJob = scope.launch {
            while (true) {
                val elapsed = clock.elapsedRealtimeMs() - lastInteractionElapsedMs
                val remaining = timeoutMs - elapsed
                if (remaining <= 0L) {
                    lockNow()
                    break
                }
                delay(minOf(remaining, 1_000L))
            }
        }
    }

    private fun startLockoutTicker() {
        lockoutTickerJob?.cancel()
        lockoutTickerJob = scope.launch {
            while (true) {
                delay(1_000L)
                val shouldContinue = sessionMutex.withLock {
                    val locked = _state.value as? VaultScreenState.Locked ?: return@withLock false
                    if (locked.lockoutRemainingSeconds <= 0) return@withLock false
                    val snap = withContext(ioDispatcher) { throttleStore.read() }
                    val eval = LockoutPolicy.evaluate(snap, clock.elapsedRealtimeMs(), clock.bootCount())
                    val secs = eval.remainingSecondsCeil
                    _state.value = locked.copy(
                        lockoutRemainingSeconds = secs,
                        error = if (secs > 0) VaultError.LockoutActive(secs) else null,
                    )
                    secs > 0
                }
                if (!shouldContinue) break
            }
        }
    }
}
