package br.com.cryp.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.cryp.app.ui.components.CrypChromeEmblem
import br.com.cryp.app.ui.components.CrypErrorStrip
import br.com.cryp.app.ui.components.CrypIcons
import br.com.cryp.app.ui.components.ObsidianActionButton
import br.com.cryp.app.ui.theme.CrypTokens
import br.com.cryp.core.domain.model.VaultError
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.domain.policy.PasswordPolicy
import br.com.cryp.core.keyboard.SecureKeyboardSink
import br.com.cryp.core.keyboard.SecureKeyboardView
import br.com.cryp.core.keyboard.SecurePasswordBuffer
import br.com.cryp.core.session.VaultSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun BusyScreen(label: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CrypTokens.ObsidianVoid),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(horizontal = 40.dp),
        ) {
            CrypChromeEmblem(size = 58.dp)
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth(0.45f)
                    .height(2.dp),
                color = CrypTokens.ChromeSpecular,
                trackColor = CrypTokens.HairlineMuted,
            )
            if (label.isNotEmpty()) {
                Text(
                    text = label,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 1.0.sp,
                    color = CrypTokens.TextTitanium,
                )
            }
        }
    }
}

@Composable
fun PrivacyVeilOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CrypTokens.ObsidianVoid),
        contentAlignment = Alignment.Center,
    ) {
        CrypChromeEmblem(size = 68.dp)
    }
}

/**
 * Primeira abertura (RN-02): layout direto e minimalista — icone sem fundo,
 * 2 campos de senha em CharArray (com icone de olho inline para segurar e conferir)
 * e barra fina de forca, sem excesso de textos.
 */
@Composable
fun OnboardingCreateVaultScreen(
    state: VaultScreenState.Uninitialized,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    val primaryBuffer = remember { SecurePasswordBuffer() }
    val confirmBuffer = remember { SecurePasswordBuffer() }
    var activeField by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var revealHeld by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            primaryBuffer.clear()
            confirmBuffer.clear()
        }
    }

    val submitCreation: () -> Unit = {
        if (!primaryBuffer.isValidLength()) {
            localError = "Mínimo de 12 caracteres."
        } else if (!primaryBuffer.constantTimeEquals(confirmBuffer)) {
            localError = "As senhas não coincidem."
        } else {
            val len = primaryBuffer.length
            actionScope.launch {
                primaryBuffer.withUtf8BytesSuspend(wipeSelfAfter = true) { utf8 ->
                    confirmBuffer.clear()
                    controller.createNewVault(utf8, len, passwordsMatch = true)
                }
            }
        }
    }

    val currentBuffer = if (activeField == 0) primaryBuffer else confirmBuffer
    val sink = remember(activeField) {
        object : SecureKeyboardSink {
            override fun onChar(ch: Char) {
                currentBuffer.insert(ch); localError = null; tick++
            }

            override fun onBackspace() {
                currentBuffer.backspace(); localError = null; tick++
            }

            override fun onNewLine() = onSubmit()
            override fun onCursorLeft() {
                currentBuffer.moveCursorLeft(); tick++
            }

            override fun onCursorRight() {
                currentBuffer.moveCursorRight(); tick++
            }

            override fun onSubmit() {
                if (activeField == 0) activeField = 1 else submitCreation()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CrypChromeEmblem(size = 56.dp)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "CRYP",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                letterSpacing = 6.sp,
                color = CrypTokens.ChromeSpecular,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Mín. 12 caracteres • Sem recuperação",
                fontSize = 12.sp,
                color = CrypTokens.TextMuted,
            )

            Spacer(modifier = Modifier.height(26.dp))

            val strength = remember(tick) { primaryBuffer.assessStrength() }
            val primaryLen = remember(tick) { primaryBuffer.length }

            TerminalPasswordSlot(
                placeholder = "Nova senha",
                buffer = primaryBuffer,
                tick = tick,
                isFocused = activeField == 0,
                revealCharByChar = revealHeld,
                onClick = { activeField = 0 },
                onRevealHoldChanged = { revealHeld = it },
            )

            Spacer(modifier = Modifier.height(6.dp))
            PasswordStrengthBar(tier = strength, charCount = primaryLen)

            Spacer(modifier = Modifier.height(14.dp))

            TerminalPasswordSlot(
                placeholder = "Confirmar senha",
                buffer = confirmBuffer,
                tick = tick,
                isFocused = activeField == 1,
                revealCharByChar = revealHeld,
                onClick = { activeField = 1 },
            )

            val displayError = localError ?: state.error?.let { formatVaultError(it) }
            if (displayError != null) {
                Spacer(modifier = Modifier.height(12.dp))
                CrypErrorStrip(message = displayError)
            }
        }

        SecureKeyboardView(
            sink = sink,
            allowNewLine = false,
            submitLabel = if (activeField == 0) "PROX" else "CRIAR",
        )
    }
}

/**
 * Tela de Desbloqueio (RN-01 / RN-08 / RN-09): minimalismo absoluto —
 * apenas icone cromado sem fundo, titulo CRYP, campo de senha e teclado proprio.
 */
@Composable
fun UnlockScreen(
    state: VaultScreenState.Locked,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    val buffer = remember { SecurePasswordBuffer() }
    var tick by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) {
        onDispose { buffer.clear() }
    }

    val lockedOut = state.lockoutRemainingSeconds > 0
    val attemptUnlock: () -> Unit = {
        if (!lockedOut && buffer.length > 0) {
            actionScope.launch {
                buffer.withUtf8BytesSuspend(wipeSelfAfter = true) { utf8 ->
                    controller.unlock(utf8)
                }
            }
        }
    }

    val sink = remember(lockedOut) {
        object : SecureKeyboardSink {
            override fun onChar(ch: Char) {
                if (lockedOut) return
                buffer.insert(ch); tick++
            }

            override fun onBackspace() {
                if (lockedOut) return
                buffer.backspace(); tick++
            }

            override fun onNewLine() = attemptUnlock()
            override fun onCursorLeft() {
                buffer.moveCursorLeft(); tick++
            }

            override fun onCursorRight() {
                buffer.moveCursorRight(); tick++
            }

            override fun onSubmit() = attemptUnlock()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CrypChromeEmblem(size = 66.dp)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "CRYP",
                fontFamily = FontFamily.Monospace,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 7.sp,
                color = CrypTokens.ChromeSpecular,
            )

            Spacer(modifier = Modifier.height(30.dp))

            TerminalPasswordSlot(
                placeholder = "Senha",
                buffer = buffer,
                tick = tick,
                isFocused = !lockedOut,
                revealCharByChar = false, // Jamais revela senha na tela de desbloqueio
                onClick = {},
            )

            if (lockedOut) {
                Spacer(modifier = Modifier.height(12.dp))
                CrypErrorStrip(
                    message = "Aguarde ${state.lockoutRemainingSeconds}s para tentar novamente.",
                )
            } else {
                state.error?.let { err ->
                    Spacer(modifier = Modifier.height(12.dp))
                    CrypErrorStrip(message = formatVaultError(err))
                }
            }
        }

        SecureKeyboardView(
            sink = sink,
            allowNewLine = false,
            submitLabel = "ABRIR",
        )
    }
}

@Composable
fun CorruptedVaultScreen(
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    var step by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = CrypIcons.Shield,
            contentDescription = null,
            tint = CrypTokens.CrimsonDanger,
            modifier = Modifier.size(44.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "COFRE CORROMPIDO",
            fontFamily = FontFamily.Monospace,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            color = CrypTokens.CrimsonDanger,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "vault.bin falhou na verificação de integridade e não foi sobrescrito.",
            color = CrypTokens.TextTitanium,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(24.dp))
        ObsidianActionButton(
            text = if (step == 0) "Apagar e Recomeçar" else "Confirmar Reset Definitivo",
            icon = CrypIcons.Trash,
            danger = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (step == 0) {
                    step = 1
                } else {
                    actionScope.launch { controller.resetCorruptedVaultConfirmed() }
                }
            },
        )
    }
}

/**
 * Slot de senha limpo (CharArray zero-String) com icone opcional inline de "segurar para revelar"
 * restrito exclusivamente as telas de Criacao e Troca de Senha.
 */
@Composable
fun TerminalPasswordSlot(
    placeholder: String,
    buffer: SecurePasswordBuffer,
    tick: Int,
    isFocused: Boolean,
    revealCharByChar: Boolean,
    onClick: () -> Unit,
    onRevealHoldChanged: ((Boolean) -> Unit)? = null,
) {
    val len = remember(tick) { buffer.length }
    val cursor = remember(tick) { buffer.cursorIndex }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(CrypTokens.SharpShape)
            .background(CrypTokens.CarbonSurface)
            .then(
                if (isFocused) {
                    Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                } else {
                    Modifier.border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                },
            )
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = if (onRevealHoldChanged != null) 6.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (len == 0) {
                if (isFocused) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(18.dp)
                            .background(CrypTokens.ChromeSpecular),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = placeholder,
                    fontSize = 13.sp,
                    color = CrypTokens.TextMuted,
                )
            } else {
                val windowStart = maxOf(0, len - 22)
                if (windowStart > 0) {
                    Text("…", color = CrypTokens.TextMuted, fontFamily = FontFamily.Monospace)
                }
                for (i in windowStart until len) {
                    if (isFocused && i == cursor) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(18.dp)
                                .background(CrypTokens.ChromeSpecular),
                        )
                    }
                    if (revealCharByChar) {
                        Text(
                            text = buffer.peekCharAt(i).toString(),
                            fontSize = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = CrypTokens.ChromeSpecular,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(CrypTokens.ChromeBright),
                        )
                    }
                }
                if (isFocused && cursor == len) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(18.dp)
                            .background(CrypTokens.ChromeSpecular),
                    )
                }
            }
        }

        if (onRevealHoldChanged != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                onRevealHoldChanged(true)
                                tryAwaitRelease()
                                onRevealHoldChanged(false)
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = CrypIcons.Eye,
                    contentDescription = "Segurar para conferir",
                    tint = if (revealCharByChar) CrypTokens.ChromeSpecular else CrypTokens.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun PasswordStrengthBar(
    tier: PasswordPolicy.StrengthTier,
    charCount: Int,
) {
    val (activeSegments, barColor) = when (tier) {
        PasswordPolicy.StrengthTier.TOO_SHORT -> 1 to CrypTokens.CrimsonDanger
        PasswordPolicy.StrengthTier.ACCEPTABLE -> 2 to CrypTokens.AmberWarn
        PasswordPolicy.StrengthTier.STRONG -> 3 to CrypTokens.ChromeBright
        PasswordPolicy.StrengthTier.EXCELLENT -> 4 to CrypTokens.EmeraldSeal
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (seg in 1..4) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(2.5.dp)
                    .background(
                        if (charCount > 0 && seg <= activeSegments) barColor else CrypTokens.HairlineMuted,
                    ),
            )
        }
    }
}

fun formatVaultError(error: VaultError): String = when (error) {
    VaultError.WrongPasswordOrTampered -> "Senha incorreta."
    is VaultError.LockoutActive -> "Aguarde ${error.remainingSeconds}s para tentar novamente."
    VaultError.VaultCorrupted -> "Cofre corrompido."
    VaultError.InsufficientStorage -> "Espaço insuficiente no dispositivo."
    VaultError.PayloadLimitExceeded -> "Limite de tamanho excedido."
    VaultError.WeakPassword -> "Mínimo de 12 caracteres."
    VaultError.PasswordMismatch -> "As senhas não coincidem."
    VaultError.SessionLocked -> "Sessão trancada."
    is VaultError.StorageIoFailure -> "Erro de armazenamento (${error.code})."
}
