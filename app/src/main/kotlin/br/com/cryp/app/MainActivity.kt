package br.com.cryp.app

import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import br.com.cryp.app.security.WindowSecurityHardener
import br.com.cryp.app.ui.CrypAppRoot
import br.com.cryp.app.ui.theme.CrypTheme
import br.com.cryp.core.session.ScreenOffMonitor
import br.com.cryp.core.session.VaultSessionController
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Activity unica do CRYP com blindagem rigorosa de ciclo de vida:
 * - `FLAG_SECURE` + `filterTouchesWhenObscured` + anti-Autofill/ContentCapture/Accessibility (RN-13).
 * - `onPause` / perda de foco ativa imediatamente a Cortina de Privacidade (< 1 frame).
 * - `onStop` e `ACTION_SCREEN_OFF` disparam bloqueio atomico deterministico sob Mutex (RN-06 + RN-07).
 * - `onSaveInstanceState` nao grava nenhum dado do cofre no Bundle IPC do sistema.
 */
class MainActivity : ComponentActivity() {

    private lateinit var controller: VaultSessionController
    private lateinit var screenOffMonitor: ScreenOffMonitor

    private var privacyVeilVisible by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        WindowSecurityHardener.applyToWindow(this)
        super.onCreate(savedInstanceState)

        val app = application as CrypApplication
        controller = app.sessionController

        screenOffMonitor = ScreenOffMonitor(this) {
            privacyVeilVisible = true
            runBlocking { controller.lockNow() }
        }
        screenOffMonitor.start()

        setContent {
            CrypTheme {
                CrypAppRoot(
                    controller = controller,
                    clipboardCountdown = app.clipboardManager.countdownSeconds,
                    privacyVeilVisible = privacyVeilVisible,
                )
            }
        }

        WindowSecurityHardener.applyToRootView(window.decorView)

        lifecycleScope.launch {
            controller.initializeOnBoot()
        }
    }

    override fun onResume() {
        super.onResume()
        privacyVeilVisible = false
    }

    override fun onPause() {
        privacyVeilVisible = true
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        privacyVeilVisible = !hasFocus
    }

    override fun onStop() {
        privacyVeilVisible = true
        // Flush atomico se dirty + sodium_free() sob VaultSessionMutex (< 40ms) antes de perder processo
        runBlocking { controller.lockNow() }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Nao persiste nenhum dado sensivel no Bundle do system_server (CRITIC-7 Achado #8)
        outState.clear()
        super.onSaveInstanceState(Bundle())
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null) {
            controller.registerUserInteraction()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        screenOffMonitor.stop()
        if (isFinishing) {
            runBlocking { controller.lockNow() }
        }
        super.onDestroy()
    }
}
