package br.com.cryp.core.crypto

import br.com.cryp.core.domain.model.Note
import br.com.cryp.core.domain.model.Vault
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultJsonCodecTest {

    @Test
    fun `encode and decode preserves vault schema and wipes input buffer`() {
        val original = Vault(
            schemaVersion = 1,
            updatedAtEpochMs = 1_796_051_200_000L,
            notes = listOf(
                Note(
                    id = "550e8400-e29b-41d4-a716-446655440000",
                    title = "Cartoes Banco X",
                    content = "Final 4821 - Val 08/30",
                    pinned = true,
                    createdAtEpochMs = 1_796_050_000_000L,
                    updatedAtEpochMs = 1_796_051_200_000L,
                ),
            ),
        )

        val encoded = VaultJsonCodec.encodeToUtf8Bytes(original)
        val decoded = VaultJsonCodec.decodeAndWipeUtf8Bytes(encoded)

        assertEquals(original, decoded)
        assertTrue(encoded.all { it == 0.toByte() }, "Buffer JSON de entrada deve ser zerado apos decodificacao")
    }
}
