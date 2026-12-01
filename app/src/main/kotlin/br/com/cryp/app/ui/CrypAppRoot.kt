package br.com.cryp.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalTextToolbar
import br.com.cryp.app.security.DisabledTextToolbar
import br.com.cryp.app.ui.screens.BusyScreen
import br.com.cryp.app.ui.screens.CorruptedVaultScreen
import br.com.cryp.app.ui.screens.EditNoteScreen
import br.com.cryp.app.ui.screens.NotesListScreen
import br.com.cryp.app.ui.screens.OnboardingCreateVaultScreen
import br.com.cryp.app.ui.screens.PrivacyVeilOverlay
import br.com.cryp.app.ui.screens.ReadOnlyNoteScreen
import br.com.cryp.app.ui.screens.RekeyScreen
import br.com.cryp.app.ui.screens.SettingsScreen
import br.com.cryp.app.ui.screens.UnlockScreen
import br.com.cryp.app.ui.theme.CrypTokens
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.session.VaultSessionController
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.StateFlow

/**
 * Raiz da interface Compose do CRYP (Obsidian & Brushed Chrome):
 * - Intercepta e bloqueia 100% das sessoes de IME do sistema operacional (RN-10).
 * - Desabilita o menu de contexto do Android via [DisabledTextToolbar] (RN-14).
 * - Mantem `rootScope` acima do roteamento de estados para nunca cancelar KDF/save em transicoes.
 * - Aplica Cortina de Privacidade instantanea quando [privacyVeilVisible] esta ativo (RN-06).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CrypAppRoot(
    controller: VaultSessionController,
    clipboardCountdown: StateFlow<Int>,
    privacyVeilVisible: Boolean,
) {
    val state by controller.state.collectAsState()
    val prefs by controller.preferences.collectAsState()
    val clipSeconds by clipboardCountdown.collectAsState()
    val rootScope = rememberCoroutineScope()

    CompositionLocalProvider(LocalTextToolbar provides DisabledTextToolbar) {
        InterceptPlatformTextInput(
            interceptor = { _, _ -> awaitCancellation() },
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = CrypTokens.ObsidianVoid,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding(),
                    ) {
                        when (val s = state) {
                            VaultScreenState.BootChecking,
                            VaultScreenState.Unlocking,
                            VaultScreenState.Locking,
                            -> BusyScreen(
                                label = when (s) {
                                    VaultScreenState.Unlocking -> "Abrindo..."
                                    VaultScreenState.Locking -> "Trancando..."
                                    else -> ""
                                },
                            )

                            is VaultScreenState.Uninitialized ->
                                OnboardingCreateVaultScreen(
                                    state = s,
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            VaultScreenState.VaultCorrupted ->
                                CorruptedVaultScreen(
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            is VaultScreenState.Locked ->
                                UnlockScreen(
                                    state = s,
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            is VaultScreenState.UnlockedList ->
                                NotesListScreen(
                                    state = s,
                                    clipboardCountdown = clipSeconds,
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            is VaultScreenState.ViewingNote ->
                                ReadOnlyNoteScreen(
                                    state = s,
                                    preferences = prefs,
                                    clipboardCountdown = clipSeconds,
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            is VaultScreenState.EditingNote ->
                                EditNoteScreen(
                                    state = s,
                                    controller = controller,
                                    actionScope = rootScope,
                                )

                            is VaultScreenState.Rekeying ->
                                if (s.inProgress) {
                                    BusyScreen(label = "Re-cifrando cofre com nova senha...")
                                } else {
                                    RekeyScreen(
                                        state = s,
                                        controller = controller,
                                        actionScope = rootScope,
                                    )
                                }

                            is VaultScreenState.Settings ->
                                SettingsScreen(
                                    state = s,
                                    controller = controller,
                                    actionScope = rootScope,
                                )
                        }
                    }

                    if (privacyVeilVisible) {
                        PrivacyVeilOverlay()
                    }
                }
            }
        }
    }
}
