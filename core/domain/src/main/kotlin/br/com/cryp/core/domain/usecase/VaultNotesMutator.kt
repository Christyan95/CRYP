package br.com.cryp.core.domain.usecase

import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.model.Vault
import java.util.UUID

/**
 * Operacoes essenciais puras sobre notas (RN-16): criar, editar/renomear, fixar (pin) e excluir.
 * Zero historico oculto e zero lixeira.
 */
object VaultNotesMutator {
    fun upsertNote(
        vault: Vault,
        noteId: String?,
        rawTitle: String,
        content: String,
        pinned: Boolean,
        nowEpochMs: Long,
    ): Pair<Vault, Note> {
        val sanitizedTitle = rawTitle.trim().ifEmpty { "Sem titulo" }
        val existing = noteId?.let { id -> vault.notes.firstOrNull { it.id == id } }

        val targetNote = if (existing != null) {
            existing.copy(
                title = sanitizedTitle,
                content = content,
                pinned = pinned,
                updatedAtEpochMs = nowEpochMs,
            )
        } else {
            Note(
                id = UUID.randomUUID().toString(),
                title = sanitizedTitle,
                content = content,
                pinned = pinned,
                createdAtEpochMs = nowEpochMs,
                updatedAtEpochMs = nowEpochMs,
            )
        }

        val updatedNotes = if (existing != null) {
            vault.notes.map { if (it.id == existing.id) targetNote else it }
        } else {
            vault.notes + targetNote
        }

        val updatedVault = vault.copy(
            updatedAtEpochMs = nowEpochMs,
            notes = NoteSearchEngine.sortNotes(updatedNotes),
        )
        return updatedVault to targetNote
    }

    fun togglePin(vault: Vault, noteId: String, nowEpochMs: Long): Vault {
        val updatedNotes = vault.notes.map { note ->
            if (note.id == noteId) {
                note.copy(pinned = !note.pinned, updatedAtEpochMs = nowEpochMs)
            } else {
                note
            }
        }
        return vault.copy(
            updatedAtEpochMs = nowEpochMs,
            notes = NoteSearchEngine.sortNotes(updatedNotes),
        )
    }

    fun deleteNote(vault: Vault, noteId: String, nowEpochMs: Long): Vault {
        val remaining = vault.notes.filterNot { it.id == noteId }
        return vault.copy(
            updatedAtEpochMs = nowEpochMs,
            notes = NoteSearchEngine.sortNotes(remaining),
        )
    }
}
