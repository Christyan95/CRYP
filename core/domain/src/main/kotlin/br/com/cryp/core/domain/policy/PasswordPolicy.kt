package br.com.cryp.core.domain.policy

/**
 * Politica de senha mestra (RN-02): minimo obrigatorio de 12 caracteres,
 * comparacao constant-time sobre CharArray (zero-String) e estimativa local de forca.
 */
object PasswordPolicy {
    const val MIN_MASTER_PASSWORD_LENGTH: Int = 12
    const val MAX_MASTER_PASSWORD_LENGTH: Int = 256

    enum class StrengthTier {
        TOO_SHORT,
        ACCEPTABLE,
        STRONG,
        EXCELLENT,
    }

    fun isValidLength(length: Int): Boolean =
        length in MIN_MASTER_PASSWORD_LENGTH..MAX_MASTER_PASSWORD_LENGTH

    /**
     * Comparacao em tempo constante entre dois slices de CharArray (sem criar String).
     */
    fun constantTimeEquals(
        first: CharArray,
        firstLen: Int,
        second: CharArray,
        secondLen: Int,
    ): Boolean {
        val maxLen = maxOf(firstLen, secondLen)
        var diff = firstLen xor secondLen
        for (i in 0 until maxLen) {
            val a = if (i < firstLen) first[i].code else 0
            val b = if (i < secondLen) second[i].code else 0
            diff = diff or (a xor b)
        }
        return diff == 0
    }

    /**
     * Avalia forca da frase-senha offline inspecionando apenas o CharArray ativo.
     */
    fun assessStrength(chars: CharArray, length: Int): StrengthTier {
        if (length < MIN_MASTER_PASSWORD_LENGTH) return StrengthTier.TOO_SHORT

        var hasLower = false
        var hasUpper = false
        var hasDigit = false
        var hasSymbol = false

        for (i in 0 until length) {
            val c = chars[i]
            when {
                c.isLowerCase() -> hasLower = true
                c.isUpperCase() -> hasUpper = true
                c.isDigit() -> hasDigit = true
                else -> hasSymbol = true
            }
        }

        val classes = listOf(hasLower, hasUpper, hasDigit, hasSymbol).count { it }
        return when {
            length >= 20 && classes >= 2 -> StrengthTier.EXCELLENT
            length >= 16 && classes >= 3 -> StrengthTier.EXCELLENT
            length >= 14 && classes >= 2 -> StrengthTier.STRONG
            else -> StrengthTier.ACCEPTABLE
        }
    }
}
