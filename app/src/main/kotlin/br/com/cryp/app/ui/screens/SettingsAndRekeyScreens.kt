package br.com.cryp.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.cryp.app.ui.components.ChromeHairlineDivider
import br.com.cryp.app.ui.components.ChromeIconButton
import br.com.cryp.app.ui.components.ChromePrimaryButton
import br.com.cryp.app.ui.components.CrypErrorStrip
import br.com.cryp.app.ui.components.CrypIcons
import br.com.cryp.app.ui.theme.CrypTokens
import br.com.cryp.core.domain.model.VaultScreenState
import br.com.cryp.core.keyboard.SecureKeyboardSink
import br.com.cryp.core.keyboard.SecureKeyboardView
import br.com.cryp.core.keyboard.SecurePasswordBuffer
import br.com.cryp.core.session.VaultSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Troca completa de senha mestra (RN-05): confirma senha atual, renova salt + nonce,
 * regrava atomicamente `vault.bin` com rollback seguro em caso de erro de disco.
 */
@Composable
fun RekeyScreen(
    state: VaultScreenState.Rekeying,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    val currentBuf = remember { SecurePasswordBuffer() }
    val newBuf = remember { SecurePasswordBuffer() }
    val confirmBuf = remember { SecurePasswordBuffer() }
    var activeField by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var revealNewHeld by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            currentBuf.clear()
            newBuf.clear()
            confirmBuf.clear()
        }
    }

    BackHandler(enabled = !state.inProgress) {
        actionScope.launch { controller.backToList() }
    }

    val submitRekey: () -> Unit = {
        val newLen = newBuf.length
        val matches = newBuf.constantTimeEquals(confirmBuf)
        actionScope.launch {
            currentBuf.withUtf8BytesSuspend(wipeSelfAfter = true) { curUtf8 ->
                newBuf.withUtf8BytesSuspend(wipeSelfAfter = true) { newUtf8 ->
                    confirmBuf.clear()
                    controller.rekeyMasterPassword(curUtf8, newUtf8, newLen, matches)
                }
            }
        }
    }

    val targetBuf = when (activeField) {
        0 -> currentBuf
        1 -> newBuf
        else -> confirmBuf
    }

    val sink = remember(activeField) {
        object : SecureKeyboardSink {
            override fun onChar(ch: Char) {
                targetBuf.insert(ch); tick++
            }

            override fun onBackspace() {
                targetBuf.backspace(); tick++
            }

            override fun onNewLine() = onSubmit()
            override fun onCursorLeft() {
                targetBuf.moveCursorLeft(); tick++
            }

            override fun onCursorRight() {
                targetBuf.moveCursorRight(); tick++
            }

            override fun onSubmit() {
                if (activeField < 2) activeField++ else submitRekey()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChromeIconButton(
                icon = CrypIcons.Back,
                contentDescription = "Cancelar",
                onClick = { actionScope.launch { controller.backToList() } },
            )
            Column {
                Text(
                    text = "ROTACIONAR SENHA MESTRA",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    letterSpacing = 1.2.sp,
                    color = CrypTokens.ChromeSpecular,
                )
                Text(
                    text = "NOVO SALT 128B + NOVO NONCE 192B (RN-05)",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = CrypTokens.TextTitanium,
                )
            }
        }

        ChromeHairlineDivider(metallic = true)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TerminalPasswordSlot("Senha atual", currentBuf, tick, activeField == 0, revealCharByChar = false, onClick = { activeField = 0 })
            TerminalPasswordSlot(
                placeholder = "Nova senha (mín. 12)",
                buffer = newBuf,
                tick = tick,
                isFocused = activeField == 1,
                revealCharByChar = revealNewHeld,
                onClick = { activeField = 1 },
                onRevealHoldChanged = { revealNewHeld = it },
            )
            TerminalPasswordSlot("Confirmar nova senha", confirmBuf, tick, activeField == 2, revealCharByChar = revealNewHeld, onClick = { activeField = 2 })

            state.error?.let { err ->
                CrypErrorStrip(message = formatVaultError(err))
            }

            ChromePrimaryButton(
                text = if (state.inProgress) "Re-cifrando..." else "Re-cifrar Cofre",
                icon = CrypIcons.Key,
                onClick = submitRekey,
                enabled = !state.inProgress,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SecureKeyboardView(
            sink = sink,
            allowNewLine = false,
            submitLabel = if (activeField < 2) "PROX" else "TROCAR",
        )
    }
}

/**
 * Configuracoes de seguranca com seletor segmentado cromado e painel "Blindagem Ativa".
 */
@Composable
fun SettingsScreen(
    state: VaultScreenState.Settings,
    controller: VaultSessionController,
    actionScope: CoroutineScope,
) {
    val prefs = state.preferences

    BackHandler {
        actionScope.launch { controller.backToList() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ChromeIconButton(
                icon = CrypIcons.Back,
                contentDescription = "Voltar",
                onClick = { actionScope.launch { controller.backToList() } },
            )
            Column {
                Text(
                    text = "CONFIGURACOES",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    letterSpacing = 1.6.sp,
                    color = CrypTokens.ChromeSpecular,
                )
                Text(
                    text = "POLITICAS DE SESSAO E BLINDAGEM",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = CrypTokens.TextTitanium,
                )
            }
        }

        ChromeHairlineDivider(metallic = true)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Seletor segmentado de timeout (RN-07)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CrypTokens.SharpShape)
                    .background(CrypTokens.CarbonSurface)
                    .border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "TIMEOUT POR INATIVIDADE (RN-07)",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 1.0.sp,
                    color = CrypTokens.ChromeBright,
                )
                Text(
                    text = "Bloqueia automaticamente e zera a chave em memoria nativa apos o tempo sem toque.",
                    fontSize = 12.sp,
                    color = CrypTokens.TextTitanium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(30, 60, 120, 180).forEach { sec ->
                        val selected = prefs.inactivityTimeoutSec == sec
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(CrypTokens.SharpShape)
                                .background(
                                    brush = if (selected) CrypTokens.ChromeButtonBrush else CrypTokens.ChromeSubtleSurfaceBrush,
                                )
                                .border(
                                    1.dp,
                                    if (selected) CrypTokens.ChromeSpecular else CrypTokens.HairlineStrong,
                                    CrypTokens.SharpShape,
                                )
                                .clickable {
                                    actionScope.launch {
                                        controller.updatePreferences(prefs.copy(inactivityTimeoutSec = sec))
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${sec}S",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (selected) CrypTokens.ObsidianVoid else CrypTokens.TextPlatinum,
                            )
                        }
                    }
                }
            }

            SettingsToggleCard(
                title = "SALVAR ANTES DE TRANCAR",
                description = "Se houver edicao aberta no bloqueio por timeout ou segundo plano, grava atomicamente antes de zerar a memoria.",
                checked = prefs.saveBeforeLock,
                onCheckedChange = { enabled ->
                    actionScope.launch {
                        controller.updatePreferences(prefs.copy(saveBeforeLock = enabled))
                    }
                },
            )

            SettingsToggleCard(
                title = "COPIA PARA AREA DE TRANSFERENCIA (15S)",
                description = "Permite copiar linhas individuais com EXTRA_IS_SENSITIVE e limpeza automatica em 15s. Desative para Modo Estrito.",
                checked = prefs.clipboardCopyEnabled,
                onCheckedChange = { enabled ->
                    actionScope.launch {
                        controller.updatePreferences(prefs.copy(clipboardCopyEnabled = enabled))
                    }
                },
            )

            // Painel informativo "Blindagem Ativa"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CrypTokens.SharpShape)
                    .background(CrypTokens.CarbonSurface)
                    .border(1.dp, CrypTokens.HairlineStrong, CrypTokens.SharpShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(CrypTokens.EmeraldSeal),
                    )
                    Text(
                        text = "BLINDAGEM ATIVA // VLT1",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp,
                        color = CrypTokens.ChromeSpecular,
                    )
                }
                ChromeHairlineDivider()
                SpecLine("KDF", "Argon2id (64 MiB • t=4 • p=1)")
                SpecLine("AEAD", "XChaCha20-Poly1305 • AAD 56 B")
                SpecLine("PADDING", "Multiplo de 4.096 bytes (CSPRNG)")
                SpecLine("MEMORIA CHAVE", "sodium_malloc + mprotect_noaccess")
                SpecLine("PERMISSOES SO", "0 (Air-Gapped • Zero Rede)")
            }
        }
    }
}

@Composable
private fun SettingsToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CrypTokens.SharpShape)
            .background(CrypTokens.CarbonSurface)
            .border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                color = CrypTokens.ChromeBright,
            )
            Text(
                text = description,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = CrypTokens.TextTitanium,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CrypTokens.ObsidianVoid,
                checkedTrackColor = CrypTokens.ChromeBright,
                uncheckedThumbColor = CrypTokens.TextTitanium,
                uncheckedTrackColor = CrypTokens.GunmetalSurface,
                uncheckedBorderColor = CrypTokens.HairlineStrong,
            ),
        )
    }
}

@Composable
private fun SpecLine(key: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = key,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = CrypTokens.TextMuted,
        )
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = CrypTokens.ChromeBright,
        )
    }
}
