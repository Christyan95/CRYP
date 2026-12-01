package br.com.cryp.app

import android.app.Application
import br.com.cryp.core.crypto.LibsodiumVaultCrypto
import br.com.cryp.core.crypto.NativeVaultBridge
import br.com.cryp.core.session.ClipboardAutoClearManager
import br.com.cryp.core.session.VaultSessionController
import br.com.cryp.core.storage.AndroidMonotonicClock
import br.com.cryp.core.storage.AtomicVaultStorage
import br.com.cryp.core.storage.BinaryPreferencesStore
import br.com.cryp.core.storage.MonotonicThrottleStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Container manual de dependencias (zero frameworks pesados de DI / KSP / reflexao).
 * Mantem o `ClipboardAutoClearManager` e o `VaultSessionController` no escopo do processo.
 */
class CrypApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var clipboardManager: ClipboardAutoClearManager
        private set

    lateinit var sessionController: VaultSessionController
        private set

    override fun onCreate() {
        super.onCreate()

        val dirFsync: (java.io.File) -> Boolean = { dir ->
            NativeVaultBridge.nativeFsyncDirectory(dir.absolutePath) == NativeVaultBridge.STATUS_OK
        }

        val crypto = LibsodiumVaultCrypto()
        val storage = AtomicVaultStorage(filesDir, dirFsync)
        val throttleStore = MonotonicThrottleStore(filesDir, dirFsync)
        val preferencesStore = BinaryPreferencesStore(filesDir, dirFsync)
        val clock = AndroidMonotonicClock(this)

        clipboardManager = ClipboardAutoClearManager(this, appScope)
        sessionController = VaultSessionController(
            crypto = crypto,
            storage = storage,
            throttleStore = throttleStore,
            preferencesStore = preferencesStore,
            clipboard = clipboardManager,
            clock = clock,
            scope = appScope,
        )
    }
}
