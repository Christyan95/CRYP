package br.com.cryp.core.keyboard

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private object KeyboardPalette {
    val DeckBg = Color(0xFF07090D)
    val KeyBg = Color(0xFF131720)
    val ActionKeyBg = Color(0xFF1B212E)
    val KeyBorder = Color(0xFF252D3C)
    val ActionBorder = Color(0xFF333D50)
    val KeyText = Color(0xFFF1F5F9)
    val ActionText = Color(0xFFC8D2E0)
    val AccentDot = Color(0xFF6B788E)
    val SubmitText = Color(0xFF050608)

    val ChromeTopLine = Brush.horizontalGradient(
        colors = listOf(
            Color(0xFF343D4F),
            Color(0xFFD5DCE6),
            Color(0xFFF4F7FB),
            Color(0xFF8B97AB),
            Color(0xFF343D4F),
        ),
    )

    val ChromeSubmitBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFFEAF0F7),
            Color(0xFFBFC9D8),
            Color(0xFFDDE4EE),
            Color(0xFF8E9AAF),
        ),
    )

    val SharpKeyShape = RoundedCornerShape(2.dp)
}

/**
 * Teclado proprio mecanico fosco Obsidian & Brushed Chrome (RN-10 / RN-11):
 * - Zero IME do sistema, zero dicionario preditivo, zero som, zero vibracao identificavel.
 * - Zero pre-visualizacao ampliada e zero ripple/destaque visual ao tocar (`indication = null`).
 * - Teclas ergonomicas de 48dp, micro-ponto indicando acentos PT-BR por toque longo,
 *   e `DEL` com exclusao continua ao segurar.
 */
@Composable
fun SecureKeyboardView(
    sink: SecureKeyboardSink,
    allowNewLine: Boolean,
    submitLabel: String,
    modifier: Modifier = Modifier,
) {
    val currentSink by rememberUpdatedState(sink)
    var layer by remember { mutableStateOf(KeyboardLayer.ALPHA) }
    var shiftMode by remember { mutableStateOf(ShiftMode.OFF) }
    var activeAccents by remember { mutableStateOf<List<Char>>(emptyList()) }

    val uppercase = layer == KeyboardLayer.ALPHA && shiftMode != ShiftMode.OFF
    val rows = remember(layer, uppercase) { PtBrKeyboardLayout.rowsFor(layer, uppercase) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(KeyboardPalette.DeckBg),
    ) {
        // Filete metalico superior 1dp separando o teclado da tela
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KeyboardPalette.ChromeTopLine),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Faixa discreta de variantes acentuadas PT-BR (toque longo)
            if (activeAccents.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KeyboardPalette.SharpKeyShape)
                        .background(Color(0xFF0E121A))
                        .border(1.dp, KeyboardPalette.ActionBorder, KeyboardPalette.SharpKeyShape)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    activeAccents.forEach { accented ->
                        StealthKeyButton(
                            label = accented.toString(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                currentSink.onChar(accented)
                                activeAccents = emptyList()
                                if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                            },
                        )
                    }
                    StealthKeyButton(
                        label = "×",
                        modifier = Modifier.weight(0.75f),
                        isAction = true,
                        onClick = { activeAccents = emptyList() },
                    )
                }
            }

            // Linha 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                rows[0].forEach { key ->
                    StealthKeyButton(
                        label = key.primary.toString(),
                        hasAccents = key.longPressVariants.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            activeAccents = emptyList()
                            currentSink.onChar(key.primary)
                            if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                        },
                        onLongClick = if (key.longPressVariants.isNotEmpty()) {
                            { activeAccents = key.longPressVariants }
                        } else {
                            null
                        },
                    )
                }
            }

            // Linha 2
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (layer == KeyboardLayer.ALPHA) 12.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                rows[1].forEach { key ->
                    StealthKeyButton(
                        label = key.primary.toString(),
                        hasAccents = key.longPressVariants.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            activeAccents = emptyList()
                            currentSink.onChar(key.primary)
                            if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                        },
                        onLongClick = if (key.longPressVariants.isNotEmpty()) {
                            { activeAccents = key.longPressVariants }
                        } else {
                            null
                        },
                    )
                }
            }

            // Linha 3 (Shift/Camada + Teclas + DEL continuo)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val leftLabel = when (layer) {
                    KeyboardLayer.ALPHA -> when (shiftMode) {
                        ShiftMode.OFF -> "shf"
                        ShiftMode.ONCE -> "SHF"
                        ShiftMode.CAPS_LOCK -> "CAP"
                    }

                    KeyboardLayer.NUM_SYMBOLS -> "=\\<"
                    KeyboardLayer.EXTRA_SYMBOLS -> "123"
                }

                StealthKeyButton(
                    label = leftLabel,
                    modifier = Modifier.weight(1.45f),
                    isAction = true,
                    activeHighlight = layer == KeyboardLayer.ALPHA && shiftMode != ShiftMode.OFF,
                    onClick = {
                        activeAccents = emptyList()
                        when (layer) {
                            KeyboardLayer.ALPHA -> {
                                shiftMode = when (shiftMode) {
                                    ShiftMode.OFF -> ShiftMode.ONCE
                                    ShiftMode.ONCE -> ShiftMode.CAPS_LOCK
                                    ShiftMode.CAPS_LOCK -> ShiftMode.OFF
                                }
                            }

                            KeyboardLayer.NUM_SYMBOLS -> layer = KeyboardLayer.EXTRA_SYMBOLS
                            KeyboardLayer.EXTRA_SYMBOLS -> layer = KeyboardLayer.NUM_SYMBOLS
                        }
                    },
                )

                rows[2].forEach { key ->
                    StealthKeyButton(
                        label = key.primary.toString(),
                        hasAccents = key.longPressVariants.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            activeAccents = emptyList()
                            currentSink.onChar(key.primary)
                            if (shiftMode == ShiftMode.ONCE) shiftMode = ShiftMode.OFF
                        },
                        onLongClick = if (key.longPressVariants.isNotEmpty()) {
                            { activeAccents = key.longPressVariants }
                        } else {
                            null
                        },
                    )
                }

                StealthRepeatBackspaceButton(
                    modifier = Modifier.weight(1.45f),
                    onBackspace = {
                        activeAccents = emptyList()
                        currentSink.onBackspace()
                    },
                )
            }

            // Linha 4 (Camada, Setas <- / ->, Espaco, Enter, Submit Cromado)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                StealthKeyButton(
                    label = if (layer == KeyboardLayer.ALPHA) "123" else "ABC",
                    modifier = Modifier.weight(1.3f),
                    isAction = true,
                    onClick = {
                        activeAccents = emptyList()
                        layer = if (layer == KeyboardLayer.ALPHA) KeyboardLayer.NUM_SYMBOLS else KeyboardLayer.ALPHA
                    },
                )

                StealthKeyButton(
                    label = "←",
                    modifier = Modifier.weight(0.95f),
                    isAction = true,
                    onClick = { currentSink.onCursorLeft() },
                )

                StealthKeyButton(
                    label = "→",
                    modifier = Modifier.weight(0.95f),
                    isAction = true,
                    onClick = { currentSink.onCursorRight() },
                )

                StealthKeyButton(
                    label = "ESPACO",
                    modifier = Modifier.weight(2.55f),
                    onClick = {
                        activeAccents = emptyList()
                        currentSink.onChar(' ')
                    },
                )

                if (allowNewLine) {
                    StealthKeyButton(
                        label = "↵",
                        modifier = Modifier.weight(1.0f),
                        isAction = true,
                        onClick = {
                            activeAccents = emptyList()
                            currentSink.onNewLine()
                        },
                    )
                }

                ChromeSubmitKeyButton(
                    label = submitLabel,
                    modifier = Modifier.weight(1.55f),
                    onClick = {
                        activeAccents = emptyList()
                        currentSink.onSubmit()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StealthKeyButton(
    label: String,
    modifier: Modifier = Modifier,
    isAction: Boolean = false,
    hasAccents: Boolean = false,
    activeHighlight: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bgColor = if (isAction) KeyboardPalette.ActionKeyBg else KeyboardPalette.KeyBg
    val borderColor = when {
        activeHighlight -> Color(0xFFD5DCE6)
        isAction -> KeyboardPalette.ActionBorder
        else -> KeyboardPalette.KeyBorder
    }

    Box(
        modifier = modifier
            .height(48.dp)
            .clip(KeyboardPalette.SharpKeyShape)
            .background(bgColor)
            .border(1.dp, borderColor, KeyboardPalette.SharpKeyShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null, // RN-11: zero destaque ou preview visual ao pressionar
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (hasAccents) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .size(2.5.dp)
                    .background(KeyboardPalette.AccentDot),
            )
        }
        Text(
            text = label,
            fontSize = if (label.length > 2) 11.sp else 17.sp,
            fontFamily = if (label.length > 2) FontFamily.Monospace else FontFamily.SansSerif,
            fontWeight = if (isAction) FontWeight.SemiBold else FontWeight.Medium,
            letterSpacing = if (label.length > 2) 0.6.sp else 0.sp,
            color = if (isAction) KeyboardPalette.ActionText else KeyboardPalette.KeyText,
            maxLines = 1,
        )
    }
}

/**
 * Tecla DEL com repeticao continua ao manter pressionada (sem ripple / preview — RN-11).
 */
@Composable
private fun StealthRepeatBackspaceButton(
    modifier: Modifier = Modifier,
    onBackspace: () -> Unit,
) {
    val latestOnBackspace by rememberUpdatedState(onBackspace)
    val scope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .height(48.dp)
            .clip(KeyboardPalette.SharpKeyShape)
            .background(KeyboardPalette.ActionKeyBg)
            .border(1.dp, KeyboardPalette.ActionBorder, KeyboardPalette.SharpKeyShape)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        latestOnBackspace()
                        val repeatJob = scope.launch {
                            delay(380L)
                            while (true) {
                                latestOnBackspace()
                                delay(55L)
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            repeatJob.cancel()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "DEL",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
            color = KeyboardPalette.ActionText,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChromeSubmitKeyButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(KeyboardPalette.SharpKeyShape)
            .background(KeyboardPalette.ChromeSubmitBrush)
            .border(1.dp, Color(0xFFF4F7FB), KeyboardPalette.SharpKeyShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null, // RN-11: sem feedback visual de clique identificavel
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = KeyboardPalette.SubmitText,
            maxLines = 1,
        )
    }
}
