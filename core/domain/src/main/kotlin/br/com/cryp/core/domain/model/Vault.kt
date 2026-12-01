package br.com.cryp.core.domain.model

/**
 * Entidade de nota simples em texto puro (RN-15 / RN-16).
 * Mantida exclusivamente em RAM enquanto a sessao esta desbloqueada.
 */
data class Note(
    val id: String,
    val title: String,
    val content: String,
    val pinned: Boolean,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

/**
 * Visao segura para listagem (RN-15): expoe apenas titulo e metadados minimos,
 * impedindo exibicao acidental de trechos do conteudo na lista principal ou na busca.
 */
data class NoteListItem(
    val id: String,
    val title: String,
    val pinned: Boolean,
    val updatedAtEpochMs: Long,
) {
    companion object {
        fun from(note: Note): NoteListItem = NoteListItem(
            id = note.id,
            title = note.title,
            pinned = note.pinned,
            updatedAtEpochMs = note.updatedAtEpochMs,
        )
    }
}

/**
 * Payload logico interno do cofre (schema_version = 1).
 * Zero historico oculto e zero lixeira (RN-16).
 */
data class Vault(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val updatedAtEpochMs: Long,
    val notes: List<Note>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        fun empty(nowEpochMs: Long): Vault = Vault(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            updatedAtEpochMs = nowEpochMs,
            notes = emptyList(),
        )
    }
}
