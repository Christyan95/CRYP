package br.com.cryp.core.crypto

import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.model.Vault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@Serializable
internal data class VaultJsonDto(
    @SerialName("schema_version")
    val schemaVersion: Int,
    @SerialName("updated_at")
    val updatedAt: Long,
    @SerialName("notes")
    val notes: List<NoteJsonDto>,
)

@Serializable
internal data class NoteJsonDto(
    @SerialName("id")
    val id: String,
    @SerialName("title")
    val title: String,
    @SerialName("content")
    val content: String,
    @SerialName("pinned")
    val pinned: Boolean,
    @SerialName("created_at")
    val createdAt: Long,
    @SerialName("updated_at")
    val updatedAt: Long,
)

private class ZeroizingByteArrayOutputStream : ByteArrayOutputStream(4096) {
    fun wipeInternalBuffer() {
        buf.fill(0)
        count = 0
    }
}

/**
 * Serializacao JSON via stream direto sobre ByteArray, evitando criar uma super-String
 * contendo todas as notas em texto claro na heap da JVM (CRITIC-7 Achado #8).
 */
@OptIn(ExperimentalSerializationApi::class)
object VaultJsonCodec {
    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        explicitNulls = false
    }

    fun encodeToUtf8Bytes(vault: Vault): ByteArray {
        val dto = VaultJsonDto(
            schemaVersion = vault.schemaVersion,
            updatedAt = vault.updatedAtEpochMs,
            notes = vault.notes.map { note ->
                NoteJsonDto(
                    id = note.id,
                    title = note.title,
                    content = note.content,
                    pinned = note.pinned,
                    createdAt = note.createdAtEpochMs,
                    updatedAt = note.updatedAtEpochMs,
                )
            },
        )
        val out = ZeroizingByteArrayOutputStream()
        return try {
            json.encodeToStream(dto, out)
            out.toByteArray()
        } finally {
            out.wipeInternalBuffer()
        }
    }

    /**
     * Decodifica diretamente de [jsonUtf8] via stream e zera o buffer de entrada no finally.
     */
    fun decodeAndWipeUtf8Bytes(jsonUtf8: ByteArray): Vault {
        return try {
            val dto = ByteArrayInputStream(jsonUtf8).use { stream ->
                json.decodeFromStream<VaultJsonDto>(stream)
            }
            require(dto.schemaVersion == Vault.CURRENT_SCHEMA_VERSION) {
                "Versao de schema JSON nao suportada: ${dto.schemaVersion}"
            }
            Vault(
                schemaVersion = dto.schemaVersion,
                updatedAtEpochMs = dto.updatedAt,
                notes = dto.notes.map { n ->
                    Note(
                        id = n.id,
                        title = n.title,
                        content = n.content,
                        pinned = n.pinned,
                        createdAtEpochMs = n.createdAt,
                        updatedAtEpochMs = n.updatedAt,
                    )
                },
            )
        } finally {
            jsonUtf8.fill(0)
        }
    }
}
