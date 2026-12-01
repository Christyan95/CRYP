#define _POSIX_C_SOURCE 200809L

#include "cryp_vault_core.h"

#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <pthread.h>
#include <sodium.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static pthread_once_t g_sodium_once = PTHREAD_ONCE_INIT;
static int g_sodium_ready = 0;

/*
 * Tabela interna de handles protegida por mutex (Auditoria White-Box CWE-415 / CWE-416):
 * - Nenhum ponteiro bruto de memoria nativa cruza a fronteira JNI.
 * - Kotlin recebe apenas um token CSPRNG opaco positivo de 63 bits (`jlong > 0`).
 * - Qualquer chamada com token invalido, expirado ou duplicado (double-free) e rejeitada com seguranca.
 */
typedef struct {
    jlong token;
    cryp_key_slot_t *slot;
} cryp_handle_entry_t;

static pthread_mutex_t g_handle_table_mutex = PTHREAD_MUTEX_INITIALIZER;
static cryp_handle_entry_t g_handle_table[CRYP_MAX_KEY_SLOTS];

static void cryp_init_sodium_internal(void) {
    if (sodium_init() >= 0) {
        g_sodium_ready = 1;
    }
}

static int ensure_sodium_initialized(void) {
    pthread_once(&g_sodium_once, cryp_init_sodium_internal);
    return g_sodium_ready ? CRYP_OK : CRYP_ERR_INIT;
}

static uint32_t read_u32_be(const uint8_t *buf) {
    return ((uint32_t)buf[0] << 24) |
           ((uint32_t)buf[1] << 16) |
           ((uint32_t)buf[2] << 8)  |
           ((uint32_t)buf[3]);
}

static void write_u32_be(uint8_t *buf, uint32_t value) {
    buf[0] = (uint8_t)((value >> 24) & 0xFFU);
    buf[1] = (uint8_t)((value >> 16) & 0xFFU);
    buf[2] = (uint8_t)((value >> 8)  & 0xFFU);
    buf[3] = (uint8_t)(value & 0xFFU);
}

static size_t compute_padded_size(size_t json_len) {
    size_t required = CRYP_LEN_PREFIX_BYTES + json_len;
    size_t blocks = (required + CRYP_PADDING_BLOCK_BYTES - 1U) / CRYP_PADDING_BLOCK_BYTES;
    if (blocks < 1U) {
        blocks = 1U;
    }
    return blocks * CRYP_PADDING_BLOCK_BYTES;
}

static void wipe_jbyte_array_in_place(JNIEnv *env, jbyteArray arr) {
    if (arr == NULL) return;
    jsize len = (*env)->GetArrayLength(env, arr);
    if (len <= 0) return;
    jbyte *ptr = (*env)->GetByteArrayElements(env, arr, NULL);
    if (ptr != NULL) {
        sodium_memzero(ptr, (size_t)len);
        (*env)->ReleaseByteArrayElements(env, arr, ptr, 0);
    }
}

static int validate_vlt1_header_prefix(
    const uint8_t *prefix,
    uint8_t *out_p,
    uint32_t *out_mem_kib,
    uint32_t *out_iters
) {
    if (prefix == NULL) {
        return CRYP_ERR_CORRUPTED;
    }
    if (prefix[0] != CRYP_MAGIC_0 || prefix[1] != CRYP_MAGIC_1 ||
        prefix[2] != CRYP_MAGIC_2 || prefix[3] != CRYP_MAGIC_3) {
        return CRYP_ERR_CORRUPTED;
    }
    if (prefix[4] != CRYP_FORMAT_VERSION_V1 ||
        prefix[5] != CRYP_KDF_ALG_ARGON2ID ||
        prefix[6] != CRYP_AEAD_ALG_XCHACHA20_POLY) {
        return CRYP_ERR_CORRUPTED;
    }

    uint8_t p = prefix[7];
    uint32_t mem_kib = read_u32_be(prefix + 8);
    uint32_t iters = read_u32_be(prefix + 12);

    if (p < CRYP_MIN_ARGON2_P || p > CRYP_MAX_ARGON2_P ||
        mem_kib < CRYP_MIN_ARGON2_MEM_KIB || mem_kib > CRYP_MAX_ARGON2_MEM_KIB ||
        iters < CRYP_MIN_ARGON2_T || iters > CRYP_MAX_ARGON2_T) {
        return CRYP_ERR_CORRUPTED;
    }

    /* ADR-002: libsodium crypto_pwhash_argon2id13 opera estritamente com lanes (p) = 1 */
    if (p != 1U) {
        return CRYP_ERR_UNSUPPORTED_P;
    }

    if (out_p != NULL) *out_p = p;
    if (out_mem_kib != NULL) *out_mem_kib = mem_kib;
    if (out_iters != NULL) *out_iters = iters;
    return CRYP_OK;
}

static int validate_vlt1_header_and_size(
    const uint8_t *vault,
    size_t vault_len,
    uint8_t *out_p,
    uint32_t *out_mem_kib,
    uint32_t *out_iters
) {
    if (vault == NULL || vault_len < CRYP_MIN_VAULT_BYTES) {
        return CRYP_ERR_CORRUPTED;
    }

    size_t ciphertext_len = vault_len - CRYP_HEADER_BYTES - CRYP_AUTH_TAG_BYTES;
    if (ciphertext_len == 0U || (ciphertext_len % CRYP_PADDING_BLOCK_BYTES) != 0U) {
        return CRYP_ERR_CORRUPTED;
    }
    if (ciphertext_len > compute_padded_size(CRYP_MAX_PLAINTEXT_JSON_BYTES)) {
        return CRYP_ERR_CORRUPTED;
    }

    return validate_vlt1_header_prefix(vault, out_p, out_mem_kib, out_iters);
}

static cryp_key_slot_t *allocate_key_slot(void) {
    cryp_key_slot_t *slot = (cryp_key_slot_t *)sodium_malloc(sizeof(cryp_key_slot_t));
    if (slot != NULL) {
        slot->magic = CRYP_KEY_SLOT_MAGIC;
    }
    return slot;
}

static void destroy_key_slot_raw(cryp_key_slot_t *slot) {
    if (slot == NULL) {
        return;
    }
    (void)sodium_mprotect_readwrite(slot);
    slot->magic = 0U;
    sodium_memzero(slot->key, CRYP_KEY_BYTES);
    sodium_free(slot);
}

static jlong generate_unique_handle_token_locked(void) {
    for (;;) {
        uint64_t raw = 0ULL;
        randombytes_buf(&raw, sizeof(raw));
        jlong candidate = (jlong)(raw & UINT64_C(0x7FFFFFFFFFFFFFFF));
        if (candidate <= 0) {
            continue;
        }
        int collision = 0;
        for (size_t i = 0; i < CRYP_MAX_KEY_SLOTS; i++) {
            if (g_handle_table[i].slot != NULL && g_handle_table[i].token == candidate) {
                collision = 1;
                break;
            }
        }
        if (!collision) {
            return candidate;
        }
    }
}

/* Registra slot ja protegido com mprotect_noaccess na tabela e devolve token opaco (> 0) ou 0 se cheia. */
static jlong register_key_slot(cryp_key_slot_t *slot) {
    if (slot == NULL) {
        return 0;
    }
    pthread_mutex_lock(&g_handle_table_mutex);
    jlong assigned = 0;
    for (size_t i = 0; i < CRYP_MAX_KEY_SLOTS; i++) {
        if (g_handle_table[i].slot == NULL) {
            assigned = generate_unique_handle_token_locked();
            g_handle_table[i].token = assigned;
            g_handle_table[i].slot = slot;
            break;
        }
    }
    pthread_mutex_unlock(&g_handle_table_mutex);
    return assigned;
}

/* Busca slot por token mantendo g_handle_table_mutex travado (chamador DEVE dar unlock). */
static cryp_key_slot_t *find_slot_by_token_locked(jlong token) {
    if (token <= 0) {
        return NULL;
    }
    for (size_t i = 0; i < CRYP_MAX_KEY_SLOTS; i++) {
        if (g_handle_table[i].slot != NULL && g_handle_table[i].token == token) {
            return g_handle_table[i].slot;
        }
    }
    return NULL;
}

/* Remove e destroi slot por token de forma 100% idempotente (imune a double-free e token forjado). */
static void unregister_and_destroy_handle(jlong token) {
    if (token <= 0) {
        return;
    }
    cryp_key_slot_t *to_free = NULL;
    pthread_mutex_lock(&g_handle_table_mutex);
    for (size_t i = 0; i < CRYP_MAX_KEY_SLOTS; i++) {
        if (g_handle_table[i].slot != NULL && g_handle_table[i].token == token) {
            to_free = g_handle_table[i].slot;
            g_handle_table[i].slot = NULL;
            g_handle_table[i].token = 0;
            break;
        }
    }
    pthread_mutex_unlock(&g_handle_table_mutex);
    destroy_key_slot_raw(to_free);
}

static int derive_key_into_buffer(
    uint8_t *out_key,
    const uint8_t *pwd,
    size_t pwd_len,
    const uint8_t *salt16,
    uint32_t mem_kib,
    uint32_t iters
) {
    size_t memlimit = (size_t)mem_kib * 1024U;
    unsigned long long opslimit = (unsigned long long)iters;
    int rc = crypto_pwhash(
        out_key,
        CRYP_KEY_BYTES,
        (const char *)pwd,
        (unsigned long long)pwd_len,
        salt16,
        opslimit,
        memlimit,
        crypto_pwhash_ALG_ARGON2ID13
    );
    return (rc == 0) ? CRYP_OK : CRYP_ERR_OOM;
}

static int encrypt_framed_payload(
    const uint8_t *key32,
    const uint8_t *header_prefix32,
    const uint8_t *json_utf8,
    size_t json_len,
    uint8_t **out_vault,
    size_t *out_vault_len
) {
    if (json_len < 2U || json_len > CRYP_MAX_PLAINTEXT_JSON_BYTES) {
        return CRYP_ERR_PAYLOAD_LIMIT;
    }

    size_t padded_len = compute_padded_size(json_len);
    size_t total_len = CRYP_HEADER_BYTES + padded_len + CRYP_AUTH_TAG_BYTES;

    uint8_t *plain_block = (uint8_t *)malloc(padded_len);
    uint8_t *vault_out = (uint8_t *)malloc(total_len);
    if (plain_block == NULL || vault_out == NULL) {
        free(plain_block);
        free(vault_out);
        return CRYP_ERR_OOM;
    }

    /* Enquadramento: [len_4B_BE || JSON_UTF8 || random_padding] */
    write_u32_be(plain_block, (uint32_t)json_len);
    memcpy(plain_block + CRYP_LEN_PREFIX_BYTES, json_utf8, json_len);
    size_t pad_offset = CRYP_LEN_PREFIX_BYTES + json_len;
    if (padded_len > pad_offset) {
        randombytes_buf(plain_block + pad_offset, padded_len - pad_offset);
    }

    /* Cabecalho 56B (AAD): prefixo 32B (magic..salt) + novo nonce CSPRNG 24B */
    memcpy(vault_out, header_prefix32, CRYP_HEADER_PREFIX_BYTES);
    randombytes_buf(vault_out + CRYP_HEADER_PREFIX_BYTES, CRYP_NONCE_BYTES);

    unsigned long long ct_written = 0ULL;
    int enc_rc = crypto_aead_xchacha20poly1305_ietf_encrypt(
        vault_out + CRYP_HEADER_BYTES,
        &ct_written,
        plain_block,
        (unsigned long long)padded_len,
        vault_out,
        (unsigned long long)CRYP_HEADER_BYTES,
        NULL,
        vault_out + CRYP_HEADER_PREFIX_BYTES,
        key32
    );

    sodium_memzero(plain_block, padded_len);
    free(plain_block);

    if (enc_rc != 0 || ct_written != (unsigned long long)(padded_len + CRYP_AUTH_TAG_BYTES)) {
        sodium_memzero(vault_out, total_len);
        free(vault_out);
        return CRYP_ERR_INIT;
    }

    *out_vault = vault_out;
    *out_vault_len = total_len;
    return CRYP_OK;
}

static jobject build_open_payload(
    JNIEnv *env,
    jint status,
    jlong handle_token,
    const uint8_t *header_prefix32,
    const uint8_t *json_bytes,
    size_t json_len
) {
    jclass cls = (*env)->FindClass(env, "br/com/cryp/core/crypto/NativeOpenPayload");
    if (cls == NULL) return NULL;
    jmethodID ctor = (*env)->GetMethodID(env, cls, "<init>", "(IJ[B[B)V");
    if (ctor == NULL) return NULL;

    jbyteArray j_prefix = NULL;
    jbyteArray j_json = NULL;
    if (status == CRYP_OK && header_prefix32 != NULL && json_bytes != NULL) {
        j_prefix = (*env)->NewByteArray(env, (jsize)CRYP_HEADER_PREFIX_BYTES);
        j_json = (*env)->NewByteArray(env, (jsize)json_len);
        if (j_prefix == NULL || j_json == NULL) {
            return NULL;
        }
        (*env)->SetByteArrayRegion(env, j_prefix, 0, (jsize)CRYP_HEADER_PREFIX_BYTES, (const jbyte *)header_prefix32);
        (*env)->SetByteArrayRegion(env, j_json, 0, (jsize)json_len, (const jbyte *)json_bytes);
    }

    return (*env)->NewObject(env, cls, ctor, status, handle_token, j_prefix, j_json);
}

static jobject build_create_payload(
    JNIEnv *env,
    jint status,
    jlong handle_token,
    const uint8_t *header_prefix32,
    const uint8_t *vault_bytes,
    size_t vault_len
) {
    jclass cls = (*env)->FindClass(env, "br/com/cryp/core/crypto/NativeCreatePayload");
    if (cls == NULL) return NULL;
    jmethodID ctor = (*env)->GetMethodID(env, cls, "<init>", "(IJ[B[B)V");
    if (ctor == NULL) return NULL;

    jbyteArray j_prefix = NULL;
    jbyteArray j_vault = NULL;
    if (status == CRYP_OK && header_prefix32 != NULL && vault_bytes != NULL) {
        j_prefix = (*env)->NewByteArray(env, (jsize)CRYP_HEADER_PREFIX_BYTES);
        j_vault = (*env)->NewByteArray(env, (jsize)vault_len);
        if (j_prefix == NULL || j_vault == NULL) {
            return NULL;
        }
        (*env)->SetByteArrayRegion(env, j_prefix, 0, (jsize)CRYP_HEADER_PREFIX_BYTES, (const jbyte *)header_prefix32);
        (*env)->SetByteArrayRegion(env, j_vault, 0, (jsize)vault_len, (const jbyte *)vault_bytes);
    }

    return (*env)->NewObject(env, cls, ctor, status, handle_token, j_prefix, j_vault);
}

JNIEXPORT jobject JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeDeriveAndOpen(
    JNIEnv *env,
    jobject thiz,
    jbyteArray j_password_utf8,
    jbyteArray j_vault_bytes
) {
    (void)thiz;
    if (ensure_sodium_initialized() != CRYP_OK) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        return build_open_payload(env, CRYP_ERR_INIT, 0, NULL, NULL, 0);
    }

    if (j_password_utf8 == NULL || j_vault_bytes == NULL) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        return build_open_payload(env, CRYP_ERR_CORRUPTED, 0, NULL, NULL, 0);
    }

    jsize pwd_len = (*env)->GetArrayLength(env, j_password_utf8);
    jsize vault_len = (*env)->GetArrayLength(env, j_vault_bytes);
    if (pwd_len <= 0 || (size_t)pwd_len > CRYP_MAX_PASSWORD_UTF8_BYTES || vault_len <= 0) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        return build_open_payload(env, CRYP_ERR_CORRUPTED, 0, NULL, NULL, 0);
    }

    jbyte *pwd_ptr = (*env)->GetByteArrayElements(env, j_password_utf8, NULL);
    jbyte *vault_ptr = (*env)->GetByteArrayElements(env, j_vault_bytes, NULL);
    if (pwd_ptr == NULL || vault_ptr == NULL) {
        if (pwd_ptr != NULL) {
            sodium_memzero(pwd_ptr, (size_t)pwd_len);
            (*env)->ReleaseByteArrayElements(env, j_password_utf8, pwd_ptr, 0);
        }
        if (vault_ptr != NULL) {
            (*env)->ReleaseByteArrayElements(env, j_vault_bytes, vault_ptr, JNI_ABORT);
        }
        return build_open_payload(env, CRYP_ERR_OOM, 0, NULL, NULL, 0);
    }

    const uint8_t *vault_u8 = (const uint8_t *)vault_ptr;
    uint32_t mem_kib = 0;
    uint32_t iters = 0;
    int status = validate_vlt1_header_and_size(vault_u8, (size_t)vault_len, NULL, &mem_kib, &iters);

    cryp_key_slot_t *slot = NULL;
    uint8_t *plain_block = NULL;
    size_t padded_len = 0;
    jlong handle_token = 0;
    jobject result = NULL;

    if (status == CRYP_OK) {
        slot = allocate_key_slot();
        if (slot == NULL) {
            status = CRYP_ERR_OOM;
        }
    }

    if (status == CRYP_OK) {
        status = derive_key_into_buffer(
            slot->key,
            (const uint8_t *)pwd_ptr,
            (size_t)pwd_len,
            vault_u8 + 16,
            mem_kib,
            iters
        );
    }

    /* Zera senha imediatamente apos o KDF (mesmo em caso de erro) */
    sodium_memzero(pwd_ptr, (size_t)pwd_len);
    (*env)->ReleaseByteArrayElements(env, j_password_utf8, pwd_ptr, 0);

    if (status == CRYP_OK) {
        padded_len = (size_t)vault_len - CRYP_HEADER_BYTES - CRYP_AUTH_TAG_BYTES;
        plain_block = (uint8_t *)malloc(padded_len);
        if (plain_block == NULL) {
            status = CRYP_ERR_OOM;
        }
    }

    if (status == CRYP_OK) {
        unsigned long long dec_len = 0ULL;
        int dec_rc = crypto_aead_xchacha20poly1305_ietf_decrypt(
            plain_block,
            &dec_len,
            NULL,
            vault_u8 + CRYP_HEADER_BYTES,
            (unsigned long long)(padded_len + CRYP_AUTH_TAG_BYTES),
            vault_u8,
            (unsigned long long)CRYP_HEADER_BYTES,
            vault_u8 + CRYP_HEADER_PREFIX_BYTES,
            slot->key
        );

        if (dec_rc != 0 || dec_len != (unsigned long long)padded_len) {
            status = CRYP_ERR_AUTH_FAILED;
        } else {
            uint32_t json_len = read_u32_be(plain_block);
            if (json_len < 2U ||
                json_len > CRYP_MAX_PLAINTEXT_JSON_BYTES ||
                (size_t)json_len > (padded_len - CRYP_LEN_PREFIX_BYTES)) {
                status = CRYP_ERR_CORRUPTED;
            } else {
                /* Protege pagina de memoria da chave em repouso (ADR-003) */
                (void)sodium_mprotect_noaccess(slot);
                handle_token = register_key_slot(slot);
                if (handle_token <= 0) {
                    status = CRYP_ERR_OOM;
                } else {
                    slot = NULL; /* Propriedade transferida para g_handle_table */
                    result = build_open_payload(
                        env,
                        CRYP_OK,
                        handle_token,
                        vault_u8,
                        plain_block + CRYP_LEN_PREFIX_BYTES,
                        (size_t)json_len
                    );
                    if (result == NULL) {
                        status = CRYP_ERR_OOM;
                    }
                }
            }
        }
    }

    if (plain_block != NULL) {
        sodium_memzero(plain_block, padded_len);
        free(plain_block);
    }

    (*env)->ReleaseByteArrayElements(env, j_vault_bytes, vault_ptr, JNI_ABORT);

    if (status != CRYP_OK) {
        if (handle_token > 0) {
            unregister_and_destroy_handle(handle_token);
        }
        destroy_key_slot_raw(slot);
        return build_open_payload(env, status, 0, NULL, NULL, 0);
    }

    return result;
}

JNIEXPORT jobject JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeCreateVault(
    JNIEnv *env,
    jobject thiz,
    jbyteArray j_password_utf8,
    jbyteArray j_json_utf8,
    jint parallelism,
    jint memory_kib,
    jint iterations
) {
    (void)thiz;
    if (ensure_sodium_initialized() != CRYP_OK) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_INIT, 0, NULL, NULL, 0);
    }
    if (j_password_utf8 == NULL || j_json_utf8 == NULL) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_CORRUPTED, 0, NULL, NULL, 0);
    }
    if (parallelism != 1 ||
        memory_kib < (jint)CRYP_MIN_ARGON2_MEM_KIB || memory_kib > (jint)CRYP_MAX_ARGON2_MEM_KIB ||
        iterations < (jint)CRYP_MIN_ARGON2_T || iterations > (jint)CRYP_MAX_ARGON2_T) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_UNSUPPORTED_P, 0, NULL, NULL, 0);
    }

    jsize pwd_len = (*env)->GetArrayLength(env, j_password_utf8);
    jsize json_len = (*env)->GetArrayLength(env, j_json_utf8);
    if (pwd_len <= 0 || (size_t)pwd_len > CRYP_MAX_PASSWORD_UTF8_BYTES ||
        json_len < 2 || (size_t)json_len > CRYP_MAX_PLAINTEXT_JSON_BYTES) {
        wipe_jbyte_array_in_place(env, j_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_PAYLOAD_LIMIT, 0, NULL, NULL, 0);
    }

    jbyte *pwd_ptr = (*env)->GetByteArrayElements(env, j_password_utf8, NULL);
    jbyte *json_ptr = (*env)->GetByteArrayElements(env, j_json_utf8, NULL);
    if (pwd_ptr == NULL || json_ptr == NULL) {
        if (pwd_ptr != NULL) {
            sodium_memzero(pwd_ptr, (size_t)pwd_len);
            (*env)->ReleaseByteArrayElements(env, j_password_utf8, pwd_ptr, 0);
        }
        if (json_ptr != NULL) {
            sodium_memzero(json_ptr, (size_t)json_len);
            (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0);
        }
        return build_create_payload(env, CRYP_ERR_OOM, 0, NULL, NULL, 0);
    }

    uint8_t header_prefix[CRYP_HEADER_PREFIX_BYTES];
    header_prefix[0] = CRYP_MAGIC_0;
    header_prefix[1] = CRYP_MAGIC_1;
    header_prefix[2] = CRYP_MAGIC_2;
    header_prefix[3] = CRYP_MAGIC_3;
    header_prefix[4] = CRYP_FORMAT_VERSION_V1;
    header_prefix[5] = CRYP_KDF_ALG_ARGON2ID;
    header_prefix[6] = CRYP_AEAD_ALG_XCHACHA20_POLY;
    header_prefix[7] = (uint8_t)parallelism;
    write_u32_be(header_prefix + 8, (uint32_t)memory_kib);
    write_u32_be(header_prefix + 12, (uint32_t)iterations);
    randombytes_buf(header_prefix + 16, CRYP_SALT_BYTES);

    cryp_key_slot_t *slot = allocate_key_slot();
    int status = (slot != NULL) ? CRYP_OK : CRYP_ERR_OOM;

    if (status == CRYP_OK) {
        status = derive_key_into_buffer(
            slot->key,
            (const uint8_t *)pwd_ptr,
            (size_t)pwd_len,
            header_prefix + 16,
            (uint32_t)memory_kib,
            (uint32_t)iterations
        );
    }

    sodium_memzero(pwd_ptr, (size_t)pwd_len);
    (*env)->ReleaseByteArrayElements(env, j_password_utf8, pwd_ptr, 0);

    uint8_t *vault_out = NULL;
    size_t vault_out_len = 0;
    if (status == CRYP_OK) {
        status = encrypt_framed_payload(
            slot->key,
            header_prefix,
            (const uint8_t *)json_ptr,
            (size_t)json_len,
            &vault_out,
            &vault_out_len
        );
    }

    sodium_memzero(json_ptr, (size_t)json_len);
    (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0);

    jlong handle_token = 0;
    jobject result = NULL;
    if (status == CRYP_OK) {
        (void)sodium_mprotect_noaccess(slot);
        handle_token = register_key_slot(slot);
        if (handle_token <= 0) {
            status = CRYP_ERR_OOM;
        } else {
            slot = NULL; /* Propriedade transferida para g_handle_table */
            result = build_create_payload(
                env,
                CRYP_OK,
                handle_token,
                header_prefix,
                vault_out,
                vault_out_len
            );
            if (result == NULL) {
                status = CRYP_ERR_OOM;
            }
        }
    }

    if (vault_out != NULL) {
        free(vault_out);
    }

    if (status != CRYP_OK) {
        if (handle_token > 0) {
            unregister_and_destroy_handle(handle_token);
        }
        destroy_key_slot_raw(slot);
        return build_create_payload(env, status, 0, NULL, NULL, 0);
    }

    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeEncryptWithHandle(
    JNIEnv *env,
    jobject thiz,
    jlong j_handle,
    jbyteArray j_header_prefix32,
    jbyteArray j_json_utf8
) {
    (void)thiz;
    if (ensure_sodium_initialized() != CRYP_OK || j_handle <= 0 ||
        j_header_prefix32 == NULL || j_json_utf8 == NULL) {
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return NULL;
    }

    if ((*env)->GetArrayLength(env, j_header_prefix32) != (jsize)CRYP_HEADER_PREFIX_BYTES) {
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return NULL;
    }

    jsize json_len = (*env)->GetArrayLength(env, j_json_utf8);
    if (json_len < 2 || (size_t)json_len > CRYP_MAX_PLAINTEXT_JSON_BYTES) {
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return NULL;
    }

    jbyte *prefix_ptr = (*env)->GetByteArrayElements(env, j_header_prefix32, NULL);
    jbyte *json_ptr = (*env)->GetByteArrayElements(env, j_json_utf8, NULL);
    if (prefix_ptr == NULL || json_ptr == NULL) {
        if (prefix_ptr != NULL) (*env)->ReleaseByteArrayElements(env, j_header_prefix32, prefix_ptr, JNI_ABORT);
        if (json_ptr != NULL) {
            sodium_memzero(json_ptr, (size_t)json_len);
            (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0);
        }
        return NULL;
    }

    int header_ok = validate_vlt1_header_prefix((const uint8_t *)prefix_ptr, NULL, NULL, NULL);
    uint8_t *vault_out = NULL;
    size_t vault_out_len = 0;
    int status = header_ok;

    if (status == CRYP_OK) {
        pthread_mutex_lock(&g_handle_table_mutex);
        cryp_key_slot_t *slot = find_slot_by_token_locked(j_handle);
        if (slot == NULL || sodium_mprotect_readonly(slot) != 0) {
            status = CRYP_ERR_INVALID_HANDLE;
        } else if (slot->magic != CRYP_KEY_SLOT_MAGIC) {
            (void)sodium_mprotect_noaccess(slot);
            status = CRYP_ERR_INVALID_HANDLE;
        } else {
            status = encrypt_framed_payload(
                slot->key,
                (const uint8_t *)prefix_ptr,
                (const uint8_t *)json_ptr,
                (size_t)json_len,
                &vault_out,
                &vault_out_len
            );
            (void)sodium_mprotect_noaccess(slot);
        }
        pthread_mutex_unlock(&g_handle_table_mutex);
    }

    (*env)->ReleaseByteArrayElements(env, j_header_prefix32, prefix_ptr, JNI_ABORT);
    sodium_memzero(json_ptr, (size_t)json_len);
    (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0);

    if (status != CRYP_OK || vault_out == NULL) {
        free(vault_out);
        return NULL;
    }

    jbyteArray j_out = (*env)->NewByteArray(env, (jsize)vault_out_len);
    if (j_out != NULL) {
        (*env)->SetByteArrayRegion(env, j_out, 0, (jsize)vault_out_len, (const jbyte *)vault_out);
    }
    free(vault_out);
    return j_out;
}

JNIEXPORT jobject JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeRekeyVault(
    JNIEnv *env,
    jobject thiz,
    jlong j_current_handle,
    jbyteArray j_current_password_utf8,
    jbyteArray j_new_password_utf8,
    jbyteArray j_existing_header_prefix32,
    jbyteArray j_json_utf8,
    jint new_parallelism,
    jint new_memory_kib,
    jint new_iterations
) {
    (void)thiz;
    if (ensure_sodium_initialized() != CRYP_OK || j_current_handle <= 0 ||
        j_current_password_utf8 == NULL || j_new_password_utf8 == NULL ||
        j_existing_header_prefix32 == NULL || j_json_utf8 == NULL) {
        wipe_jbyte_array_in_place(env, j_current_password_utf8);
        wipe_jbyte_array_in_place(env, j_new_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_INVALID_HANDLE, 0, NULL, NULL, 0);
    }

    if ((*env)->GetArrayLength(env, j_existing_header_prefix32) != (jsize)CRYP_HEADER_PREFIX_BYTES) {
        wipe_jbyte_array_in_place(env, j_current_password_utf8);
        wipe_jbyte_array_in_place(env, j_new_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_CORRUPTED, 0, NULL, NULL, 0);
    }

    if (new_parallelism != 1 ||
        new_memory_kib < (jint)CRYP_MIN_ARGON2_MEM_KIB || new_memory_kib > (jint)CRYP_MAX_ARGON2_MEM_KIB ||
        new_iterations < (jint)CRYP_MIN_ARGON2_T || new_iterations > (jint)CRYP_MAX_ARGON2_T) {
        wipe_jbyte_array_in_place(env, j_current_password_utf8);
        wipe_jbyte_array_in_place(env, j_new_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_UNSUPPORTED_P, 0, NULL, NULL, 0);
    }

    jsize cur_pwd_len = (*env)->GetArrayLength(env, j_current_password_utf8);
    jsize new_pwd_len = (*env)->GetArrayLength(env, j_new_password_utf8);
    jsize json_len = (*env)->GetArrayLength(env, j_json_utf8);
    if (cur_pwd_len <= 0 || (size_t)cur_pwd_len > CRYP_MAX_PASSWORD_UTF8_BYTES ||
        new_pwd_len <= 0 || (size_t)new_pwd_len > CRYP_MAX_PASSWORD_UTF8_BYTES ||
        json_len < 2 || (size_t)json_len > CRYP_MAX_PLAINTEXT_JSON_BYTES) {
        wipe_jbyte_array_in_place(env, j_current_password_utf8);
        wipe_jbyte_array_in_place(env, j_new_password_utf8);
        wipe_jbyte_array_in_place(env, j_json_utf8);
        return build_create_payload(env, CRYP_ERR_PAYLOAD_LIMIT, 0, NULL, NULL, 0);
    }

    jbyte *cur_pwd = (*env)->GetByteArrayElements(env, j_current_password_utf8, NULL);
    jbyte *new_pwd = (*env)->GetByteArrayElements(env, j_new_password_utf8, NULL);
    jbyte *old_prefix = (*env)->GetByteArrayElements(env, j_existing_header_prefix32, NULL);
    jbyte *json_ptr = (*env)->GetByteArrayElements(env, j_json_utf8, NULL);
    if (cur_pwd == NULL || new_pwd == NULL || old_prefix == NULL || json_ptr == NULL) {
        if (cur_pwd) { sodium_memzero(cur_pwd, (size_t)cur_pwd_len); (*env)->ReleaseByteArrayElements(env, j_current_password_utf8, cur_pwd, 0); }
        if (new_pwd) { sodium_memzero(new_pwd, (size_t)new_pwd_len); (*env)->ReleaseByteArrayElements(env, j_new_password_utf8, new_pwd, 0); }
        if (old_prefix) (*env)->ReleaseByteArrayElements(env, j_existing_header_prefix32, old_prefix, JNI_ABORT);
        if (json_ptr) { sodium_memzero(json_ptr, (size_t)json_len); (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0); }
        return build_create_payload(env, CRYP_ERR_OOM, 0, NULL, NULL, 0);
    }

    /* 1. Valida prefixo atual completo e deriva chave candidata fora do mutex */
    uint8_t verify_key[CRYP_KEY_BYTES];
    const uint8_t *old_prefix_u8 = (const uint8_t *)old_prefix;
    uint32_t old_mem_kib = 0;
    uint32_t old_iters = 0;

    int status = validate_vlt1_header_prefix(old_prefix_u8, NULL, &old_mem_kib, &old_iters);
    if (status == CRYP_OK) {
        status = derive_key_into_buffer(
            verify_key,
            (const uint8_t *)cur_pwd,
            (size_t)cur_pwd_len,
            old_prefix_u8 + 16,
            old_mem_kib,
            old_iters
        );
    }
    sodium_memzero(cur_pwd, (size_t)cur_pwd_len);
    (*env)->ReleaseByteArrayElements(env, j_current_password_utf8, cur_pwd, 0);
    (*env)->ReleaseByteArrayElements(env, j_existing_header_prefix32, old_prefix, JNI_ABORT);

    if (status == CRYP_OK) {
        pthread_mutex_lock(&g_handle_table_mutex);
        cryp_key_slot_t *current_slot = find_slot_by_token_locked(j_current_handle);
        if (current_slot == NULL || sodium_mprotect_readonly(current_slot) != 0) {
            status = CRYP_ERR_INVALID_HANDLE;
        } else if (current_slot->magic != CRYP_KEY_SLOT_MAGIC) {
            (void)sodium_mprotect_noaccess(current_slot);
            status = CRYP_ERR_INVALID_HANDLE;
        } else {
            if (sodium_memcmp(verify_key, current_slot->key, CRYP_KEY_BYTES) != 0) {
                status = CRYP_ERR_AUTH_FAILED;
            }
            (void)sodium_mprotect_noaccess(current_slot);
        }
        pthread_mutex_unlock(&g_handle_table_mutex);
    }
    sodium_memzero(verify_key, CRYP_KEY_BYTES);

    /* 2. Deriva nova chave com NOVO salt (16B) e cifra com NOVO nonce (24B) */
    uint8_t new_header_prefix[CRYP_HEADER_PREFIX_BYTES];
    cryp_key_slot_t *new_slot = NULL;
    uint8_t *vault_out = NULL;
    size_t vault_out_len = 0;

    if (status == CRYP_OK) {
        new_header_prefix[0] = CRYP_MAGIC_0;
        new_header_prefix[1] = CRYP_MAGIC_1;
        new_header_prefix[2] = CRYP_MAGIC_2;
        new_header_prefix[3] = CRYP_MAGIC_3;
        new_header_prefix[4] = CRYP_FORMAT_VERSION_V1;
        new_header_prefix[5] = CRYP_KDF_ALG_ARGON2ID;
        new_header_prefix[6] = CRYP_AEAD_ALG_XCHACHA20_POLY;
        new_header_prefix[7] = (uint8_t)new_parallelism;
        write_u32_be(new_header_prefix + 8, (uint32_t)new_memory_kib);
        write_u32_be(new_header_prefix + 12, (uint32_t)new_iterations);
        randombytes_buf(new_header_prefix + 16, CRYP_SALT_BYTES);

        new_slot = allocate_key_slot();
        if (new_slot == NULL) {
            status = CRYP_ERR_OOM;
        } else {
            status = derive_key_into_buffer(
                new_slot->key,
                (const uint8_t *)new_pwd,
                (size_t)new_pwd_len,
                new_header_prefix + 16,
                (uint32_t)new_memory_kib,
                (uint32_t)new_iterations
            );
        }
    }

    sodium_memzero(new_pwd, (size_t)new_pwd_len);
    (*env)->ReleaseByteArrayElements(env, j_new_password_utf8, new_pwd, 0);

    if (status == CRYP_OK) {
        status = encrypt_framed_payload(
            new_slot->key,
            new_header_prefix,
            (const uint8_t *)json_ptr,
            (size_t)json_len,
            &vault_out,
            &vault_out_len
        );
    }

    sodium_memzero(json_ptr, (size_t)json_len);
    (*env)->ReleaseByteArrayElements(env, j_json_utf8, json_ptr, 0);

    jlong new_handle_token = 0;
    jobject result = NULL;
    if (status == CRYP_OK) {
        (void)sodium_mprotect_noaccess(new_slot);
        new_handle_token = register_key_slot(new_slot);
        if (new_handle_token <= 0) {
            status = CRYP_ERR_OOM;
        } else {
            new_slot = NULL; /* Propriedade transferida para g_handle_table */
            result = build_create_payload(
                env,
                CRYP_OK,
                new_handle_token,
                new_header_prefix,
                vault_out,
                vault_out_len
            );
            if (result == NULL) {
                status = CRYP_ERR_OOM;
            }
        }
    }

    if (vault_out != NULL) {
        free(vault_out);
    }

    if (status != CRYP_OK) {
        if (new_handle_token > 0) {
            unregister_and_destroy_handle(new_handle_token);
        }
        destroy_key_slot_raw(new_slot);
        return build_create_payload(env, status, 0, NULL, NULL, 0);
    }

    return result;
}

JNIEXPORT void JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeDestroyHandle(
    JNIEnv *env,
    jobject thiz,
    jlong j_handle
) {
    (void)env;
    (void)thiz;
    unregister_and_destroy_handle(j_handle);
}

JNIEXPORT jint JNICALL
Java_br_com_cryp_core_crypto_NativeVaultBridge_nativeFsyncDirectory(
    JNIEnv *env,
    jobject thiz,
    jstring j_dir_path
) {
    (void)thiz;
    if (j_dir_path == NULL) {
        return CRYP_ERR_FSYNC_FAILED;
    }

    const char *dir_path = (*env)->GetStringUTFChars(env, j_dir_path, NULL);
    if (dir_path == NULL) {
        return CRYP_ERR_OOM;
    }

    int fd = open(dir_path, O_RDONLY | O_DIRECTORY);
    (*env)->ReleaseStringUTFChars(env, j_dir_path, dir_path);
    if (fd < 0) {
        return CRYP_ERR_FSYNC_FAILED;
    }

    int rc = fsync(fd);
    int close_rc = close(fd);
    return (rc == 0 && close_rc == 0) ? CRYP_OK : CRYP_ERR_FSYNC_FAILED;
}
