#ifndef CRYP_VAULT_CORE_H
#define CRYP_VAULT_CORE_H

#include <stdint.h>
#include <stddef.h>

/* Formato binario VLT1 - espelhado 1:1 com VaultFormatSpec.kt */
#define CRYP_MAGIC_0 ((uint8_t)0x56) /* 'V' */
#define CRYP_MAGIC_1 ((uint8_t)0x4C) /* 'L' */
#define CRYP_MAGIC_2 ((uint8_t)0x54) /* 'T' */
#define CRYP_MAGIC_3 ((uint8_t)0x31) /* '1' */

#define CRYP_FORMAT_VERSION_V1       ((uint8_t)0x01)
#define CRYP_KDF_ALG_ARGON2ID        ((uint8_t)0x01)
#define CRYP_AEAD_ALG_XCHACHA20_POLY ((uint8_t)0x01)

#define CRYP_HEADER_PREFIX_BYTES 32U /* magic..salt */
#define CRYP_HEADER_BYTES        56U /* AAD completo (magic..nonce) */
#define CRYP_SALT_BYTES          16U
#define CRYP_NONCE_BYTES         24U
#define CRYP_AUTH_TAG_BYTES      16U
#define CRYP_KEY_BYTES           32U
#define CRYP_LEN_PREFIX_BYTES     4U
#define CRYP_PADDING_BLOCK_BYTES 4096U

#define CRYP_MIN_VAULT_BYTES (CRYP_HEADER_BYTES + CRYP_PADDING_BLOCK_BYTES + CRYP_AUTH_TAG_BYTES)
#define CRYP_MAX_PLAINTEXT_JSON_BYTES (16U * 1024U * 1024U) /* 16 MiB */
#define CRYP_MAX_PASSWORD_UTF8_BYTES  1024U                 /* 256 chars UTF-8 max = 1024 bytes */
#define CRYP_MAX_KEY_SLOTS            4U                    /* Sessao ativa + rekey + margem */

/* Bounds pre-KDF anti-DoS (ADR-002) */
#define CRYP_MIN_ARGON2_P 1U
#define CRYP_MAX_ARGON2_P 4U
#define CRYP_MIN_ARGON2_MEM_KIB 32768U   /* 32 MiB */
#define CRYP_MAX_ARGON2_MEM_KIB 262144U  /* 256 MiB */
#define CRYP_MIN_ARGON2_T 2U
#define CRYP_MAX_ARGON2_T 10U

/* Codigos de status retornados para Kotlin (zero vazamento de detalhes internos) */
#define CRYP_OK                  0
#define CRYP_ERR_INIT           -1
#define CRYP_ERR_CORRUPTED      -2
#define CRYP_ERR_AUTH_FAILED    -3
#define CRYP_ERR_PAYLOAD_LIMIT  -4
#define CRYP_ERR_INVALID_HANDLE -5
#define CRYP_ERR_OOM            -6
#define CRYP_ERR_UNSUPPORTED_P  -7
#define CRYP_ERR_FSYNC_FAILED   -8

#define CRYP_KEY_SLOT_MAGIC UINT64_C(0x435259505F4B4559)

typedef struct {
    uint64_t magic;
    uint8_t key[CRYP_KEY_BYTES];
} cryp_key_slot_t;

#endif /* CRYP_VAULT_CORE_H */
