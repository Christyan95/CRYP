package br.com.cryp.core.keyboard

/**
 * Definicao das 3 camadas do teclado proprio blindado PT-BR (RN-10 / RN-11):
 * - Camada 1: Alfabetica QWERTY com Shift/Caps
 * - Camada 2: Numeros e simbolos comuns de senha
 * - Camada 3: Simbolos estendidos
 * - Acentos PT-BR (Unicode NFC pre-compostos) acessiveis por toque longo nas letras base.
 */
enum class KeyboardLayer {
    ALPHA,
    NUM_SYMBOLS,
    EXTRA_SYMBOLS,
}

enum class ShiftMode {
    OFF,
    ONCE,
    CAPS_LOCK,
}

data class KeySpec(
    val primary: Char,
    val longPressVariants: List<Char> = emptyList(),
)

interface SecureKeyboardSink {
    fun onChar(ch: Char)
    fun onBackspace()
    fun onNewLine()
    fun onCursorLeft()
    fun onCursorRight()
    fun onSubmit()
}

object PtBrKeyboardLayout {
    // Todos os acentos sao codepoints Unicode NFC pre-compostos (prevencao de divergencia NFD/NFC)
    private val LOWER_ACCENTS: Map<Char, List<Char>> = mapOf(
        'a' to listOf('\u00E1', '\u00E0', '\u00E2', '\u00E3'), // á à â ã
        'e' to listOf('\u00E9', '\u00EA'),                     // é ê
        'i' to listOf('\u00ED'),                               // í
        'o' to listOf('\u00F3', '\u00F4', '\u00F5'),           // ó ô õ
        'u' to listOf('\u00FA'),                               // ú
        'c' to listOf('\u00E7'),                               // ç
        'n' to listOf('\u00F1'),                               // ñ
    )

    private val UPPER_ACCENTS: Map<Char, List<Char>> = mapOf(
        'A' to listOf('\u00C1', '\u00C0', '\u00C2', '\u00C3'), // Á À Â Ã
        'E' to listOf('\u00C9', '\u00CA'),                     // É Ê
        'I' to listOf('\u00CD'),                               // Í
        'O' to listOf('\u00D3', '\u00D4', '\u00D5'),           // Ó Ô Õ
        'U' to listOf('\u00DA'),                               // Ú
        'C' to listOf('\u00C7'),                               // Ç
        'N' to listOf('\u00D1'),                               // Ñ
    )

    private val ALPHA_ROW_1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
    private val ALPHA_ROW_2 = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
    private val ALPHA_ROW_3 = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')

    private val NUM_ROW_1 = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0')
    private val NUM_ROW_2 = listOf('@', '#', '$', '%', '&', '-', '+', '(', ')', '/')
    private val NUM_ROW_3 = listOf('*', '"', '\'', ':', ';', '!', '?')

    private val EXTRA_ROW_1 = listOf('~', '`', '|', '\\', '^', '=', '{', '}', '[', ']')
    private val EXTRA_ROW_2 = listOf('_', '<', '>', '€', '£', '§', '°', 'º', 'ª', '´')
    private val EXTRA_ROW_3 = listOf(',', '.', '!', '?', '/', '\\', '|')

    fun rowsFor(layer: KeyboardLayer, uppercase: Boolean): List<List<KeySpec>> = when (layer) {
        KeyboardLayer.ALPHA -> listOf(
            ALPHA_ROW_1.map { alphaKey(it, uppercase) },
            ALPHA_ROW_2.map { alphaKey(it, uppercase) },
            ALPHA_ROW_3.map { alphaKey(it, uppercase) },
        )

        KeyboardLayer.NUM_SYMBOLS -> listOf(
            NUM_ROW_1.map { KeySpec(it) },
            NUM_ROW_2.map { KeySpec(it) },
            NUM_ROW_3.map { KeySpec(it) },
        )

        KeyboardLayer.EXTRA_SYMBOLS -> listOf(
            EXTRA_ROW_1.map { KeySpec(it) },
            EXTRA_ROW_2.map { KeySpec(it) },
            EXTRA_ROW_3.map { KeySpec(it) },
        )
    }

    private fun alphaKey(lower: Char, uppercase: Boolean): KeySpec {
        val ch = if (uppercase) lower.uppercaseChar() else lower
        val accents = if (uppercase) UPPER_ACCENTS[ch] else LOWER_ACCENTS[ch]
        return KeySpec(primary = ch, longPressVariants = accents.orEmpty())
    }
}
