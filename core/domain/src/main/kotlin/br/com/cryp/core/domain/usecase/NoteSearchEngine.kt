package br.com.cryp.core.domain.usecase

import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.model.NoteListItem
import java.text.Normalizer

/**
 * Busca estritamente em memoria por titulo ou conteudo (RN-16),
 * retornando apenas `NoteListItem` (somente titulos, zero preview - RN-15).
 */
object NoteSearchEngine {
    private val COMBINING_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun search(notes: List<Note>, rawQuery: String): List<NoteListItem> {
        val sorted = sortNotes(notes)
        val normalizedQuery = normalizeForSearch(rawQuery)
        if (normalizedQuery.isEmpty()) {
            return sorted.map(NoteListItem::from)
        }

        return sorted
            .asSequence()
            .filter { note ->
                normalizeForSearch(note.title).contains(normalizedQuery) ||
                    normalizeForSearch(note.content).contains(normalizedQuery)
            }
            .map(NoteListItem::from)
            .toList()
    }

    fun sortNotes(notes: List<Note>): List<Note> =
        notes.sortedWith(
            compareByDescending<Note> { it.pinned }
                .thenByDescending { it.updatedAtEpochMs }
                .thenBy { it.title.lowercase() },
        )

    private fun normalizeForSearch(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(decomposed, "").lowercase()
    }
}
