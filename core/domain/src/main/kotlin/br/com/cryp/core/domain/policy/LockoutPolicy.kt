package br.com.cryp.core.domain.policy

import br.com.cryp.core.domain.port.ThrottleSnapshot

/**
 * Politica de atraso progressivo local (RN-08) imune a mudanca de relogio e reboot.
 * A partir da 3a falha consecutiva: 5s, 15s, 30s, 60s, 120s (teto em 120s).
 * Sem autodestruicao automatica por padrao.
 */
object LockoutPolicy {
    private val PENALTY_SCHEDULE_MS: LongArray = longArrayOf(
        5_000L,   // 3a tentativa incorreta
        15_000L,  // 4a tentativa incorreta
        30_000L,  // 5a tentativa incorreta
        60_000L,  // 6a tentativa incorreta
        120_000L, // 7a+ tentativas incorretas
    )

    const val FREE_ATTEMPTS_BEFORE_LOCKOUT: Int = 2

    data class Evaluation(
        val remainingPenaltyMs: Long,
        val updatedSnapshot: ThrottleSnapshot,
    ) {
        val isLockedOut: Boolean get() = remainingPenaltyMs > 0L
        val remainingSecondsCeil: Int
            get() = if (remainingPenaltyMs <= 0L) 0 else ((remainingPenaltyMs + 999L) / 1000L).toInt()
    }

    /**
     * Calcula a penalidade restante comparando relogio monotonico e BOOT_COUNT:
     * - Mesmo boot e relogio avancou: desconta delta real de `elapsedRealtime`.
     * - Reboot detectado (`bootCount` mudou ou `nowElapsedMs < lastElapsedMs`):
     *   preserva `failedAttempts` e reinicia o cronometro da penalidade pendente
     *   a partir de `nowElapsedMs` (evita travar por dias nem zerar tentativas).
     */
    fun evaluate(
        current: ThrottleSnapshot,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): Evaluation {
        if (current.remainingPenaltyMs <= 0L) {
            return Evaluation(
                remainingPenaltyMs = 0L,
                updatedSnapshot = current.copy(
                    bootCount = currentBootCount,
                    lastElapsedMs = nowElapsedMs,
                ),
            )
        }

        val sameBoot = current.bootCount == currentBootCount && nowElapsedMs >= current.lastElapsedMs
        val newRemaining = if (sameBoot) {
            val elapsedDelta = nowElapsedMs - current.lastElapsedMs
            maxOf(0L, current.remainingPenaltyMs - elapsedDelta)
        } else {
            // Reboot ou regressao de clock: reinicia janela da penalidade atual sem perder contagem
            current.remainingPenaltyMs
        }

        return Evaluation(
            remainingPenaltyMs = newRemaining,
            updatedSnapshot = current.copy(
                bootCount = currentBootCount,
                lastElapsedMs = nowElapsedMs,
                remainingPenaltyMs = newRemaining,
            ),
        )
    }

    fun recordFailure(
        current: ThrottleSnapshot,
        nowElapsedMs: Long,
        currentBootCount: Int,
    ): ThrottleSnapshot {
        val nextAttempts = minOf(current.failedAttempts + 1, 255)
        val penaltyMs = penaltyForAttempts(nextAttempts)
        return ThrottleSnapshot(
            failedAttempts = nextAttempts,
            bootCount = currentBootCount,
            lastElapsedMs = nowElapsedMs,
            remainingPenaltyMs = penaltyMs,
        )
    }

    fun penaltyForAttempts(failedAttempts: Int): Long {
        if (failedAttempts <= FREE_ATTEMPTS_BEFORE_LOCKOUT) return 0L
        val index = (failedAttempts - FREE_ATTEMPTS_BEFORE_LOCKOUT - 1)
            .coerceIn(0, PENALTY_SCHEDULE_MS.lastIndex)
        return PENALTY_SCHEDULE_MS[index]
    }
}
