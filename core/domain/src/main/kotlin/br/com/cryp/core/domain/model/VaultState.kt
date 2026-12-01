package br.com.cryp.core.domain.model

/**
 * Erros tipados de dominio sem exposicao de segredos ou oraculos criptograficos.
 */
sealed interface VaultError {
    /** Mensagem unica para senha incorreta ou tag Poly1305 adulterada (sem oraculo). */
    data object WrongPasswordOrTampered : VaultError

    /** Bloqueio progressivo local ativo (RN-08). */
    data class LockoutActive(val remainingSeconds: Int) : VaultError

    /** Cabecalho VLT1, bounds pre-KDF ou tamanho multiplo de 4096 violados. */
    data object VaultCorrupted : VaultError

    /** Espaco insuficiente em flash antes de iniciar escrita atomica. */
    data object InsufficientStorage : VaultError

    /** Payload JSON excede o teto de 16 MiB. */
    data object PayloadLimitExceeded : VaultError

    /** Senha mestra inferior a 12 caracteres (RN-02). */
    data object WeakPassword : VaultError

    /** Confirmacao dupla divergente na criacao ou troca de senha. */
    data object PasswordMismatch : VaultError

    /** Operacao exige sessao desbloqueada ativa. */
    data object SessionLocked : VaultError

    /** Erro operacional de E/S com codigo opaco sem vazar caminhos/conteudo. */
    data class StorageIoFailure(val code: String) : VaultError
}

/**
 * Maquina de estados explicita do cofre e da sessao (auditoria CRITIC-7).
 */
sealed interface VaultScreenState {
    data object BootChecking : VaultScreenState
    data class Uninitialized(val error: VaultError? = null) : VaultScreenState
    data object VaultCorrupted : VaultScreenState
    data class Locked(
        val lockoutRemainingSeconds: Int = 0,
        val error: VaultError? = null,
    ) : VaultScreenState

    data object Unlocking : VaultScreenState

    data class UnlockedList(
        val items: List<NoteListItem>,
        val searchQuery: String = "",
        val clipboardCountdownSeconds: Int = 0,
        val error: VaultError? = null,
    ) : VaultScreenState

    data class ViewingNote(
        val note: Note,
        val clipboardCountdownSeconds: Int = 0,
        val error: VaultError? = null,
    ) : VaultScreenState

    data class EditingNote(
        val noteId: String?,
        val title: String,
        val content: String,
        val pinned: Boolean,
        val isDirty: Boolean,
        val error: VaultError? = null,
    ) : VaultScreenState

    data class Rekeying(
        val inProgress: Boolean = false,
        val error: VaultError? = null,
    ) : VaultScreenState

    data class Settings(
        val preferences: VaultPreferences,
        val error: VaultError? = null,
    ) : VaultScreenState

    data object Locking : VaultScreenState
}

/**
 * Resultado deterministico sem excecoes nao verificadas na fronteira de dominio.
 */
sealed interface DomainResult<out T> {
    data class Ok<T>(val value: T) : DomainResult<T>
    data class Err(val error: VaultError) : DomainResult<Nothing>
}
