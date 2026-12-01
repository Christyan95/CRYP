package br.com.cryp.core.keyboard

import br.com.cryp.core.domain.policy.PasswordPolicy
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Buffer pre-alocado em CharArray para captura da senha mestra (ADR-004 / RN-01 / RN-02).
 *
 * GARANTIAS DE HIGIENE DE MEMORIA:
 * - Jamais converte a senha para `String` imutavel na heap JVM durante digitacao ou submit.
 * - Suporta insercao/remocao em posicao arbitraria via setas esquerda/direita (RN-11).
 * - Converte diretamente CharArray -> ByteArray UTF-8 via CharsetEncoder e zera ambos no `finally`.
 */
class SecurePasswordBuffer(
    private val capacity: Int = PasswordPolicy.MAX_MASTER_PASSWORD_LENGTH,
) {
    private val buffer = CharArray(capacity)

    var length: Int = 0
        private set

    var cursorIndex: Int = 0
        private set

    fun insert(ch: Char): Boolean {
        if (length >= capacity) return false
        for (i in length downTo cursorIndex + 1) {
            buffer[i] = buffer[i - 1]
        }
        buffer[cursorIndex] = ch
        length++
        cursorIndex++
        return true
    }

    fun backspace(): Boolean {
        if (cursorIndex <= 0 || length <= 0) return false
        val removeAt = cursorIndex - 1
        for (i in removeAt until length - 1) {
            buffer[i] = buffer[i + 1]
        }
        buffer[length - 1] = '\u0000'
        length--
        cursorIndex--
        return true
    }

    fun moveCursorLeft() {
        if (cursorIndex > 0) cursorIndex--
    }

    fun moveCursorRight() {
        if (cursorIndex < length) cursorIndex++
    }

    fun isValidLength(): Boolean = PasswordPolicy.isValidLength(length)

    fun assessStrength(): PasswordPolicy.StrengthTier = PasswordPolicy.assessStrength(buffer, length)

    fun constantTimeEquals(other: SecurePasswordBuffer): Boolean =
        PasswordPolicy.constantTimeEquals(buffer, length, other.buffer, other.length)

    /**
     * Exclusivo para o modo opcional "segurar para revelar" restrito as telas de
     * Criacao e Troca de Senha (NUNCA utilizado na tela de desbloqueio).
     */
    fun peekCharAt(index: Int): Char {
        if (index !in 0 until length) return '\u0000'
        return buffer[index]
    }

    /**
     * Codifica o CharArray atual para UTF-8 em ByteArray temporario, executa [block]
     * e zera obrigatoriamente o ByteArray ao sair (com opcao de zerar tambem o CharArray).
     */
    fun <T> withUtf8Bytes(wipeSelfAfter: Boolean = true, block: (ByteArray) -> T): T {
        val exactBytes = encodeToUtf8Bytes()
        return try {
            block(exactBytes)
        } finally {
            exactBytes.fill(0)
            if (wipeSelfAfter) {
                clear()
            }
        }
    }

    suspend fun <T> withUtf8BytesSuspend(
        wipeSelfAfter: Boolean = true,
        block: suspend (ByteArray) -> T,
    ): T {
        val exactBytes = encodeToUtf8Bytes()
        return try {
            block(exactBytes)
        } finally {
            exactBytes.fill(0)
            if (wipeSelfAfter) {
                clear()
            }
        }
    }

    private fun encodeToUtf8Bytes(): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        val charView = CharBuffer.wrap(buffer, 0, length)
        val byteBuf: ByteBuffer = encoder.encode(charView)
        val exactBytes = ByteArray(byteBuf.remaining())
        byteBuf.get(exactBytes)

        // Zera buffer interno do ByteBuffer retornado pelo CharsetEncoder se tiver backing array
        if (byteBuf.hasArray()) {
            byteBuf.array().fill(0)
        }
        return exactBytes
    }

    fun clear() {
        buffer.fill('\u0000')
        length = 0
        cursorIndex = 0
    }
}
