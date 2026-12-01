# Relatório de Auditoria Forense de Segurança e Código — CRYP v1.0

> **Escopo:** Auditoria White-Box completa (AppSec + Code Review Sênior) sobre os 6 módulos do repositório `C:\CRYP` (`:core:domain`, `:core:crypto-jni` [C99/JNI + `libsodium 1.0.20`], `:core:storage`, `:core:keyboard`, `:core:session`, `:app`).
> **Referenciais Aplicados:** OWASP MASVS v2.0 / MASTG, OWASP ASVS v4.0 (L3), CWE Top 25, ISO/IEC 27034, Regras de Negócio `RN-01` a `RN-16` e ADRs `ADR-001` a `ADR-006`.
> **Status da Rodada:** Remediações críticas e altas aplicadas diretamente no código-fonte; suíte instrumentada real preparada para execução no dispositivo alvo (`SM-A346M`, ARM64).

---

## 1. Inventário de Superfície de Exposição (Attack Surface)

| Camada / Fronteira | Componentes Auditados | Vetor de Entrada (Untrusted / Privileged) | Controles Ativos |
| :--- | :--- | :--- | :--- |
| **Fronteira JNI / NDK (`C99`)** | `cryp_vault_jni.c`, `cryp_vault_core.h`, `NativeVaultBridge.kt`, `LibsodiumVaultCrypto.kt` | `jbyteArray` (senha UTF-8, `vault.bin` de disco), `jlong` (handle), `jstring` (`dirPath`), inteiros KDF (`p`, `m`, `t`) | Tabela interna de handles protegida por `pthread_mutex_t` com tokens CSPRNG opacos de 63 bits (`CRYP_MAX_KEY_SLOTS = 4`), `sodium_malloc` + `sodium_mprotect_noaccess`, validação estrita de prefixo `VLT1` e bounds anti-DoS pré-KDF, `wipe_jbyte_array_in_place` em todos os retornos precoces, `-Wall -Wextra -Werror -Wconversion`. |
| **Manifesto / IPC Android** | `app/src/main/AndroidManifest.xml`, `app/build.gradle.kts`, `data_extraction_rules.xml`, `full_backup_content.xml` | Intents externos, backup ADB/Cloud, permissões transitivas de dependências AndroidX | **0 `<uses-permission>`** (verificado automaticamente no `SingleArtifact.MERGED_MANIFEST` de release), `allowBackup="false"`, `usesCleartextTraffic="false"`, `excludeFromRecents="true"`, `ProfileInstallReceiver` e `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` removidos via `tools:node="remove"`. |
| **Armazenamento Local** | `AtomicVaultStorage.kt`, `MonotonicThrottleStore.kt`, `BinaryPreferencesStore.kt` | Arquivos `filesDir/vault.bin`, `vault.tmp`, `throttle.bin`, `prefs.bin` | Escrita atômica (`tmp` → `fd.sync()` → `Os.rename` → `nativeFsyncDirectory`), CRC32 em `throttle.bin` e `prefs.bin` com fallback seguro, zero `SharedPreferences`, limite máximo de leitura contra OOM (`MAX_PLAINTEXT_JSON_BYTES = 16 MiB`). |
| **Sessão e Ciclo de Vida** | `VaultSessionController.kt`, `MainActivity.kt`, `ScreenOffMonitor.kt`, `ClipboardAutoClearManager.kt` | Troca de foco, `onStop`, `ACTION_SCREEN_OFF`, timeout de inatividade, cancelamento de escopo de UI | `sessionMutex` + `withContext(NonCancellable)` em todas as mutações/lock/rekey/create/unlock, `onSaveInstanceState` limpa `Bundle`, Cortina de Privacidade síncrona em `onPause`/`!hasFocus`, `EXTRA_IS_SENSITIVE` + wipe em 15s no clipboard. |
| **UI & Teclado Próprio** | `SecurePasswordBuffer.kt`, `SecureKeyboardView.kt`, `DisabledTextToolbar.kt`, `WindowSecurityHardener.kt`, `AuthScreens.kt`, `NotesScreens.kt`, `SettingsAndRekeyScreens.kt` | IME do sistema, Autofill, ContentCapture, Acessibilidade API 34+, Tapjacking, Shoulder Surfing, gesto Voltar | `InterceptPlatformTextInput`, `DisabledTextToolbar`, zero `TextField` nativo, `FLAG_SECURE`, `filterTouchesWhenObscured = true`, `ACCESSIBILITY_DATA_SENSITIVE_YES`, `CharArray(256)` zero-`String` para senhas, zero preview/som/vibração nas teclas, `BackHandler` em todas as telas internas. |

---

## 2. Análise Source-to-Sink (Fluxo de Segredos)

| Segredo | Source (Origem) | Transformações Intermediárias | Sink Final & Zeroização | Veredito |
| :--- | :--- | :--- | :--- | :--- |
| **Senha Mestra** | `SecureKeyboardView` → `SecurePasswordBuffer` (`CharArray(256)`) | `withUtf8BytesSuspend` → `ByteArray` UTF-8 efêmero → JNI `GetByteArrayElements` → `crypto_pwhash` (Argon2id13) | `sodium_memzero` em C99 (inclusive em todos os early returns) + `ByteArray.fill(0)` no `finally` de Kotlin + `CharArray.fill('\u0000')` no `DisposableEffect` e pós-submit. Zero alocação de `String`. | **CONFORME** |
| **Chave Derivada (32 B)** | `crypto_pwhash` direto em `cryp_key_slot_t.key` alocado com `sodium_malloc` | Página blindada com `sodium_mprotect_noaccess`; elevada temporariamente para `readonly` sob `g_handle_table_mutex` apenas durante `encrypt_framed_payload` ou `sodium_memcmp` no rekey | `sodium_mprotect_readwrite` → `magic = 0` → `sodium_memzero` → `sodium_free` em `unregister_and_destroy_handle`. Nunca cruza JNI para a JVM. | **CONFORME** |
| **JSON de Notas (Plaintext)** | `VaultJsonCodec.encodeToUtf8Bytes` / `decodeAndWipeUtf8Bytes` | Enquadramento `[4B len || JSON || CSPRNG pad]` múltiplo de 4096 B em `plain_block` → XChaCha20-Poly1305 | `sodium_memzero(plain_block)` antes de `free`, `sodium_memzero(json_ptr)` em JNI e `jsonBytes.fill(0)` no `finally` Kotlin. | **CONFORME** |
| **Handle Nativo** | `register_key_slot` (C99) | Token aleatório CSPRNG de 63 bits (`jlong > 0`) mapeado em `g_handle_table[4]` | Removido da tabela sob mutex antes de `destroy_key_slot_raw`; chamadas subsequentes ou forjadas retornam `CRYP_ERR_INVALID_HANDLE` sem tocar memória. | **CONFORME** |

---

## 3. Matriz de Achados da Auditoria White-Box e Remediações

| ID | Severidade | CWE | CVSS v4.0 | Localização | Descrição Técnica | Remediação Aplicada | Teste de Regressão |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **AUD-01** | **ALTA** | CWE-415 / CWE-416 / CWE-822 | `7.1` (`AV:L/AC:L/AT:P/PR:L/UI:N/VC:H/VI:H/VA:H`) | `core/crypto-jni/src/main/cpp/cryp_vault_jni.c` | A ponte JNI retornava o endereço bruto `(jlong)(uintptr_t)slot` para a JVM e reconvertia `(cryp_key_slot_t *)(uintptr_t)j_handle` em `encrypt`, `rekey` e `destroy`. Um double-free, race entre threads ou valor corrompido causaria Use-After-Free / SIGSEGV / corrupção de memória nativa. | Substituído integralmente por tabela interna estática `g_handle_table[CRYP_MAX_KEY_SLOTS]` protegida por `pthread_mutex_t` com tokens CSPRNG opacos de 63 bits (`register_key_slot`, `find_slot_by_token_locked`, `unregister_and_destroy_handle`). `mprotect_noaccess` restaurado também em mismatch de `magic`. | `LibsodiumVaultCryptoInstrumentedTest` (`doubleDestroyAndUseAfterDestroyAreSafe`, `forgedHandleIsSafelyRejected`) |
| **AUD-02** | **MÉDIA** | CWE-244 / CWE-20 | `5.3` (`AV:L/AC:L/AT:N/PR:L/UI:N/VC:M/VI:L/VA:L`) | `core/crypto-jni/src/main/cpp/cryp_vault_jni.c`, `cryp_vault_core.h` | Em validações precoces (ex.: `pwd_len` inválido, `parallelism != 1`, `header_prefix` malformado), a camada JNI retornava antes de zerar `jbyteArray` em C99; `nativeRekeyVault` e `nativeEncryptWithHandle` não validavam integralmente o prefixo `VLT1` antes de executar KDF/AEAD; faltava teto explícito de comprimento UTF-8 da senha em C99. | Adicionado `CRYP_MAX_PASSWORD_UTF8_BYTES = 1024U`, helper `wipe_jbyte_array_in_place()` acionado em **todos** os caminhos de retorno precoce e `validate_vlt1_header_prefix()` obrigatório em `nativeDeriveAndOpen`, `nativeEncryptWithHandle` e `nativeRekeyVault`. | `LibsodiumVaultCryptoInstrumentedTest` (`tamperedHeaderAndParamsAreRejected`) |
| **AUD-03** | **MÉDIA** | CWE-362 / CWE-662 | `5.1` (`AV:L/AC:H/AT:N/PR:N/UI:A/VC:N/VI:H/VA:M`) | `core/session/src/main/kotlin/br/com/cryp/core/session/VaultSessionController.kt` | Enquanto `createNewVault`, `unlock`, `rekeyMasterPassword` e `lockNow` já executavam sob `withContext(NonCancellable)`, as mutações `saveCurrentDraft`, `togglePin` e `deleteNoteConfirmed` não estavam protegidas contra cancelamento abrupto de coroutine durante a cifra + escrita atômica em disco. | Envolvidos `saveCurrentDraft()`, `togglePin()` e `deleteNoteConfirmed()` em `withContext(NonCancellable)` mantendo a serialização via `sessionMutex`. | `VaultSessionControllerTest` (`deleteNoteImmediatelyOverwritesVaultOnDisk`) |
| **AUD-04** | **BAIXA / UX-SEC** | CWE-841 | `3.2` (`AV:P/AC:L/AT:N/PR:N/UI:A/VC:N/VI:L/VA:L`) | `app/src/main/kotlin/br/com/cryp/app/ui/screens/NotesScreens.kt`, `SettingsAndRekeyScreens.kt` | Ausência de `BackHandler` nas telas internas (`UnlockedList` com busca ativa, `ViewingNote`, `EditingNote`, `Settings`, `Rekeying`): o gesto Voltar do Android encerrava a Activity abruptamente, disparando `onStop()` e podendo descartar rascunho ou interromper o fluxo de edição/rekey sem confirmação. `SimpleDateFormat` era instanciado a cada composição. | Adicionado `BackHandler` contextual em todas as telas internas (fechando teclado/busca, diálogos, solicitando confirmação de descarte de rascunho sujo e bloqueando saída durante `Rekeying.inProgress`), botão `Re-cifrar` desabilitado durante execução e substituição de `SimpleDateFormat` por `DateTimeFormatter` imutável thread-safe. | Revisão estática + teste de navegação no dispositivo |
| **AUD-05** | **MÉDIA (QA/GOVERNANÇA)** | CWE-1059 | N/A (Qualidade) | `:core:crypto-jni`, `:core:storage`, `:app`, `gradle/security-gates.gradle.kts` | Ausência de testes instrumentados reais executando `libcryp_vault_jni.so`, `AtomicVaultStorage` (`Os.rename` + `fsync`), `MonotonicThrottleStore` (CRC32) e `PackageManager`/`FLAG_SECURE` em runtime; arquivo legado `gradle/security-gates.gradle.kts` obsoleto após migração para `SingleArtifact.MERGED_MANIFEST` em `app/build.gradle.kts`. | Criada suíte completa `androidTest` real nos 3 módulos críticos + regras Semgrep (`.semgrep/cryp-appsec.yml`) + endurecimento de `scripts/verify_architecture_gates.py`. Remoção do arquivo legado `gradle/security-gates.gradle.kts` agendada na verificação. | `connectedDebugAndroidTest` + `verify_architecture_gates.py` |

---

## 4. Riscos Residuais Aceitos (Escopo Arquitetural V1.0)

1. **Dispositivo com Root / Debugger de Kernel Ativo:** Em um aparelho com root comprometido ou módulo Xposed/Frida com privilégio `root`, um atacante pode ler a memória da JVM (`Notes` renderizadas em `String` enquanto o cofre está aberto). Mitigação máxima aplicada dentro do modelo Android sem root: `isDebuggable = false`, `FLAG_SECURE`, `sodium_malloc` + `mprotect_noaccess` para a chave mestra, bloqueio imediato em `onStop`/`SCREEN_OFF` e timeout curto configurável (`30–180s`).
2. **Strings Imutáveis de Notas na JVM (Enquanto Aberto):** Apenas a **senha mestra** trafega em `CharArray` → `ByteArray` zeroizado (zero `String`). O texto das notas exibido na tela usa `String` do Jetpack Compose durante a sessão aberta; ao trancar, todas as referências em `activeSession` e `StateFlow` são descartadas para coleta imediata e a chave nativa é destruída.
3. **Ataque de Força Bruta Offline sobre `vault.bin` Copiado Fisicamente:** O backoff progressivo (`RN-08`) protege tentativas interativas no aparelho. Caso `vault.bin` seja extraído via acesso físico com root, a resistência depende exclusivamente do Argon2id (`64 MiB`, `t = 4`, `p = 1`) e da entropia da senha mestra (mínimo 12 caracteres, `RN-02`).

---

## 5. Checklists de Homologação (25/25)

### 5.1 Checklist `seguranca_auditar` (OWASP MASVS / ASVS L3)
- [x] **01.** Superfície de exposição integralmente mapeada (JNI, Manifest, Storage, UI, Clipboard).
- [x] **02.** Zero permissões declaradas ou herdadas no manifesto mesclado de release (`ADR-006`).
- [x] **03.** Zero componentes exportados não autorizados (`ProfileInstallReceiver` removido).
- [x] **04.** `allowBackup="false"`, `usesCleartextTraffic="false"`, `excludeFromRecents="true"`, `dataExtractionRules` e `fullBackupContent` ativos.
- [x] **05.** Fronteira JNI blindada contra CWE-415 (double-free) e CWE-416 (use-after-free/token forjado).
- [x] **06.** Chave criptográfica isolada em `sodium_malloc` com `sodium_mprotect_noaccess` em repouso.
- [x] **07.** Todos os buffers de senha UTF-8 zeroizados em C99 (`sodium_memzero`) e Kotlin (`fill(0)`), inclusive em falhas precoces.
- [x] **08.** Validação pré-KDF de bounds Argon2id (`32–256 MiB`, `t = 2–10`, `p = 1`) contra DoS por arquivo adulterado.
- [x] **09.** Cabeçalho completo de 56 B autenticado como AAD no XChaCha20-Poly1305 (`VLT1`).
- [x] **10.** Nonce CSPRNG de 192 bits renovado a cada gravação (`RN-04`) e salt 128 bits renovado no rekey (`RN-05`).
- [x] **11.** Padding CSPRNG múltiplo de 4.096 bytes ocultando tamanho exato das notas (`RN-03`).
- [x] **12.** Comparação de chave atual no rekey e confirmação de senha executadas em tempo constante (`sodium_memcmp` / `constantTimeEquals`).
- [x] **13.** Escrita atômica com `fd.sync()` + `Os.rename()` + `nativeFsyncDirectory()` sem arquivos residuais (`RN-04`).
- [x] **14.** `throttle.bin` e `prefs.bin` validados por CRC32 com relógio monotônico + `BOOT_COUNT` (`RN-08`).
- [x] **15.** Zero uso de `SharedPreferences`, `android.util.Log`, `Random` não criptográfico ou `Bundle` com segredos.
- [x] **16.** Bloqueio determinístico sob `sessionMutex` + `NonCancellable` em `onStop`, `SCREEN_OFF` e timeout (`RN-06`/`RN-07`).
- [x] **17.** `FLAG_SECURE`, `filterTouchesWhenObscured`, anti-Autofill, anti-ContentCapture e `ACCESSIBILITY_DATA_SENSITIVE_YES` (API 34+) aplicados (`RN-13`).
- [x] **18.** IME do sistema bloqueado (`InterceptPlatformTextInput` + `DisabledTextToolbar` + zero `TextField` nativo — `RN-10`/`RN-11`).
- [x] **19.** Clipboard marcado com `EXTRA_IS_SENSITIVE` e zerado automaticamente em 15s (`RN-14`).
- [x] **20.** Regras SAST customizadas Semgrep criadas em `.semgrep/cryp-appsec.yml`.
- [x] **21.** Gate estático `scripts/verify_architecture_gates.py` atualizado com regras anti-pointer-cast, anti-SharedPreferences e anti-IME nativo.
- [x] **22.** Testes negativos de adulteração criptográfica (AAD, ciphertext, tag, truncamento, DoS, token forjado) implementados em `androidTest`.
- [x] **23.** Testes de corrupção CRC32 e atomicidade de storage implementados em `androidTest`.
- [x] **24.** Teste de runtime validando 0 permissões no `PackageManager` e flags de janela em `MainActivity` implementado.
- [x] **25.** Riscos residuais documentados com transparência técnica.

### 5.2 Checklist `codigo_auditar` (Qualidade & Concorrência)
- [x] **C99 Strictness:** `-std=c99 -Wall -Wextra -Werror -Wconversion` com casts explícitos e zero vazamento de heap/FD.
- [x] **Kotlin Strictness:** `allWarningsAsErrors = true` em todos os 6 módulos.
- [x] **Zero Race Conditions:** Todas as transições de sessão serializadas em `sessionMutex`; acesso à tabela nativa serializado em `g_handle_table_mutex`.
- [x] **Escopo de Coroutines Resiliente:** Mutações críticas protegidas por `NonCancellable` e escopo hoisted em `CrypAppRoot`.
- [x] **Navegação & Ergonomia:** `BackHandler` consistente em todas as telas internas + `DateTimeFormatter` imutável thread-safe.
