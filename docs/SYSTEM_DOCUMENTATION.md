# Documentação Completa do Sistema — CRYP v1.0

> **Status:** Pronto para Release V1.0 (Auditado White-Box + Testado em Hardware Real ARM64) | **Plataforma:** Android Nativo (`minSdk 29` / Android 10 → `targetSdk 35` / Android 15, validado até API 36.1) | **Arquitetura:** Clean/Hexagonal 6 Módulos Gradle + JNI/C99 (`libsodium 1.0.20`) | **Permissões SO:** `0` (Air-Gapped)

### Portal de Documentação Viva
* **Visão Rápida de Repositório:** [../README.md](../README.md)
* **Blueprint Arquitetural Mestre & ADRs:** [ARCHITECTURE_BLUEPRINT.md](ARCHITECTURE_BLUEPRINT.md)
* **Dossiê de Segurança, Privacidade & STRIDE/LINDDUN:** [SECURITY_HARDENING_DOSSIER.md](SECURITY_HARDENING_DOSSIER.md)
* **Relatório de Auditoria Forense White-Box & AppSec:** [SECURITY_AUDIT_REPORT.md](SECURITY_AUDIT_REPORT.md)
* **Runbook de Release, Assinatura, Keystore & CI/CD:** [RELEASE_AND_OPERATIONS_RUNBOOK.md](RELEASE_AND_OPERATIONS_RUNBOOK.md)
* **Política de Segurança & Verificação do APK:** [../SECURITY.md](../SECURITY.md)

---

## 🟢 PARTE I: VISÃO EXECUTIVA E DE PRODUTO (NEGÓCIOS & GESTÃO)

### 1. Propósito do Sistema e Problema Resolvido
* **Dor Operacional Eliminada:** Aplicativos comuns de notas sincronizam conteúdo com servidores em nuvem, mantêm backups automáticos no sistema operacional, confiam no teclado do fabricante/terceiros (que aprende palavras e guarda histórico) e deixam fragmentos de segredos em cache, área de transferência ou telas recentes.
* **Proposta de Valor:** O **CRYP** é um cofre de notas estritamente offline e sem permissões de rede ou armazenamento externo. Todo o conteúdo existe em disco exclusivamente dentro de um único arquivo cifrado (`vault.bin`). A autenticação ocorre somente pela capacidade matemática de decifrar esse arquivo — não existe senha salva, hash verificador, recuperação em nuvem ou biometria de atalho na V1.0.
* **Identidade Visual ("Obsidian & Brushed Chrome"):** Interface minimalista de alto contraste em preto absoluto (`#000000`) com acentos em cromo escovado, geometria cirúrgica (`2–4 dp`) e emblema vetorial puro ([assets/cryp_icon.svg](assets/cryp_icon.svg)).
* **Perfil de Uso:** Usuário individual de alta sensibilidade (chaves de recuperação, senhas offline, códigos operacionais e anotações confidenciais) operando em dispositivo Android próprio.

### 2. Jornada Funcional Simplificada

```mermaid
flowchart LR
    A["Usuario Abre o CRYP"] --> B{"Arquivo vault.bin Existe?"}
    B -->|"Nao (1o Uso)"| C["Cria Senha Mestra (Min. 12 chars + Confirmacao)"]
    B -->|"Sim"| D["Digita Senha no Teclado Proprio (Sem IME do SO)"]
    C --> E["Deriva Chave Argon2id + Cria vault.bin Cifrado"]
    D --> F{"Decifragem Autenticada OK?"}
    F -->|"Nao"| G["Erro Generico + Backoff Progressivo (5s a 120s)"]
    F -->|"Sim"| H["Lista Apenas Titulos (Sem Preview)"]
    E --> H
    H --> I["Leitura Isolada / Edicao / Busca em RAM / Rekey"]
    I --> J["Tranca Imediata em Segundo Plano, Tela Apagada ou Timeout"]
```

### 3. Glossário de Domínio (Linguagem Ubíqua)

| Termo | Significado Exato no CRYP |
| :--- | :--- |
| **Cofre (`vault.bin`)** | Único arquivo binário cifrado (`VLT1`) no armazenamento privado interno (`filesDir`) contendo todas as notas do usuário. |
| **Autenticação por Decifragem** | Modelo criptográfico em que a senha mestra nunca é armazenada nem comparada contra hash; ela só é válida se derivar a chave que autentica a tag Poly1305 de `vault.bin`. |
| **Teclado Próprio Isolado** | Teclado PT-BR de 3 camadas desenhado diretamente no CRYP, com IME do Android interceptado, sem pop-up de tecla, sem som e sem vibração identificável. |
| **Handle Nativo Opaco** | Token aleatório de 63 bits entregue pela camada C99 ao Kotlin; a chave de 256 bits nunca entra na memória gerenciada da JVM. |
| **Escrita Atômica POSIX** | Gravação em `vault.tmp` → `fd.sync()` → `Os.rename()` → `fsync(filesDir)`, impedindo corrupção do cofre mesmo em queda abrupta de energia. |
| **Rekey (Rotação de Senha)** | Troca completa da senha mestra validando a senha atual em tempo constante, gerando novo `salt` (128 bits) e novo `nonce` (192 bits) com rollback seguro se o disco falhar. |
| **Modo Estrito** | Preferência que desativa até mesmo a cópia explícita de linha para a área de transferência. |

---

## 🟡 PARTE II: MANUAL OPERACIONAL, ONBOARDING & SUPORTE N1/N2

### 4. Onboarding de Engenharia (Zero-to-Running em Windows / PowerShell)

#### Pré-requisitos Exatos (Extraídos de `gradle/libs.versions.toml` e `gradle-wrapper.properties`)
* **JDK:** `17` (Eclipse Temurin ou JBR embutido no Android Studio)
* **Gradle:** `8.11.1` (SHA-256 travado em [../gradle/wrapper/gradle-wrapper.properties](../gradle/wrapper/gradle-wrapper.properties))
* **Android SDK:** `compileSdk 35` (`platforms;android-35`), `build-tools;35.0.0`
* **NDK & CMake:** `ndk;27.2.12479018` e `cmake;3.22.1`
* **Python:** `3.10+` (para o auditor estático de arquitetura e segurança)
* **Caminho Local:** Mantenha o projeto em caminho ASCII curto fora do OneDrive (ex.: `C:\CRYP`) para evitar falhas do CMake/Ninja no Windows.

#### Sequência Determinística de Setup, Testes e Build

```powershell
# 1. Validar todos os 6 gates estaticos (Manifesto, Domain Purity, JNI, VLT1, AppSec, CI/CD)
python .\scripts\verify_architecture_gates.py

# 2. Baixar e validar SHA-256 oficial da libsodium 1.0.20 (obrigatorio antes do 1o build NDK)
.\scripts\fetch_libsodium.ps1

# 3. Executar todos os testes unitarios JVM (Dominio, Teclado, Codec JSON e Sessao)
.\gradlew :core:domain:test :core:keyboard:testDebugUnitTest :core:session:testDebugUnitTest :core:crypto-jni:testDebugUnitTest --console=plain

# 4. Executar testes instrumentados REAIS no celular conectado via USB (tela desbloqueada)
.\gradlew :core:crypto-jni:connectedDebugAndroidTest :core:storage:connectedDebugAndroidTest :app:connectedDebugAndroidTest --console=plain

# 5. Validar gate Zero Permissoes no manifesto mesclado e compilar Release
.\gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease --console=plain
```

#### Assinatura e Instalação do APK Release (`br.com.cryp`)

```powershell
# 1. Gerar keystore PKCS12 RSA-4096 FORA do repositorio Git (uma unica vez)
.\scripts\create_release_keystore.ps1

# 2. Compilar APK Release assinado (v2 + v3, sem v1 legado)
.\gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease --console=plain

# 3. Verificar assinatura (apksigner), 0 permissoes (aapt2), tamanho (< 8 MiB), SHA-256 e instalar via ADB
.\scripts\install_release_apk.ps1
```

### 5. Guia de Suporte Operacional e Diagnóstico (N1/N2)

| Mensagem / Sintoma na Tela | Causa Provável (`VaultError`) | Procedimento Operacional |
| :--- | :--- | :--- |
| **"Senha incorreta."** | `WrongPasswordOrTampered`: senha digitada incorreta ou falha de autenticação Poly1305. | Conferir acentuação/maiúsculas usando o teclado próprio. Não existe mecanismo de recuperação de senha perdida. |
| **"Aguarde Ns para tentar novamente."** | `LockoutActive(N)`: backoff progressivo local (`RN-08`) disparado a partir da 3ª falha (`5s`, `15s`, `30s`, `60s`, `120s`). | Aguardar o contador monotônico zerar. Alterar o relógio do sistema ou reiniciar o aparelho não burla a contagem. |
| **"Cofre corrompido."** | `VaultCorrupted`: cabeçalho `VLT1`, bounds pré-KDF ou alinhamento múltiplo de `4096 B` inválidos. | O CRYP **não sobrescreve** `vault.bin` automaticamente. Se irreversível, o usuário pode confirmar o reset definitivo em 2 passos na própria tela. |
| **"Espaço insuficiente no dispositivo."** | `InsufficientStorage`: espaço livre menor que `2x tamanho_cofre + 64 KiB` antes da escrita atômica. | Liberar armazenamento no Android e tentar salvar novamente (o rascunho permanece intacto em tela). |
| **"Erro de armazenamento (CODE)."** | `StorageIoFailure`: falha de I/O, `fsync` ou alocação nativa (código opaco sem vazar caminhos). | Verificar armazenamento interno livre e integridade do sistema; tentar salvar novamente antes de fechar o app. |
| **Botão de copiar linha não aparece** | Preferência `clipboardCopyEnabled = false` (Modo Estrito ativo). | Abrir *Configurações* dentro do cofre e reativar *Cópia para área de transferência (15s)* se desejado. |

---

## 🔴 PARTE III: ARQUITETURA SÊNIOR, ENGENHARIA PROFUNDA & DADOS

### 6. Arquitetura C4 de Módulos e Fronteiras de Isolamento

```mermaid
flowchart TB
    subgraph AndroidApp["Processo Android Isolado (0 Permissoes, allowBackup=false, FLAG_SECURE)"]
        App[":app (MainActivity + Compose UI + WindowSecurityHardener + DisabledTextToolbar)"]
        Kb[":core:keyboard (Teclado 3 Camadas PT-BR + SecurePasswordBuffer CharArray)"]
        Ses[":core:session (VaultSessionController + Mutex + ScreenOffMonitor + Clipboard 15s)"]
        Dom[":core:domain (Kotlin Puro - Zero Android SDK - RN-01..RN-16 + VLT1 Spec)"]
        Sto[":core:storage (AtomicVaultStorage POSIX + ThrottleStore + PrefsStore CRC32)"]
        Jni[":core:crypto-jni (LibsodiumVaultCrypto + NativeVaultBridge + VaultJsonCodec)"]
        Native["C99 / NDK libcryp_vault_jni.so (g_handle_table + sodium_malloc + mprotect_noaccess + libsodium 1.0.20)"]
    end

    FS[("Internal Storage Privado (filesDir): vault.bin, throttle.bin, prefs.bin")]

    App --> Kb
    App --> Ses
    Ses --> Dom
    Ses --> Sto
    Ses --> Jni
    Kb --> Dom
    Sto --> Dom
    Jni --> Dom
    Jni -->|"JNI (Tokens CSPRNG 63-bit, Zero Ponteiro Bruto)"| Native
    Sto -->|"Os.rename + fd.sync + nativeFsyncDirectory"| FS
```

### 7. Catálogo de Regras de Negócio Descompiladas (`RN-01` a `RN-16`)

| ID | Regra de Negócio | Implementação Verificada no Código | Arquivo Fonte |
| :--- | :--- | :--- | :--- |
| **RN-01** | Autenticação estrita por decifragem (zero hash/PIN armazenado) | `deriveAndOpen` deriva chave e valida tag AEAD; erro único `WrongPasswordOrTampered` sem oráculo | [LibsodiumVaultCrypto.kt](../core/crypto-jni/src/main/kotlin/br/com/cryp/core/crypto/LibsodiumVaultCrypto.kt), [cryp_vault_jni.c](../core/crypto-jni/src/main/cpp/cryp_vault_jni.c) |
| **RN-02** | Senha mestra mínima de 12 caracteres (máx. 256 chars / 1024 B UTF-8) | `PasswordPolicy.MIN_MASTER_PASSWORD_LENGTH = 12`, `CRYP_MAX_PASSWORD_UTF8_BYTES = 1024U`, confirmação dupla em tempo constante | [PasswordPolicy.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/policy/PasswordPolicy.kt), [cryp_vault_core.h](../core/crypto-jni/src/main/cpp/cryp_vault_core.h) |
| **RN-03** | Arquivo único `vault.bin` (`VLT1` 56 B AAD + padding CSPRNG `4096 B` + tag 16 B) | `computePaddedPlaintextSize` e `encrypt_framed_payload`; teto de `16 MiB` para JSON | [VaultFormatSpec.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/policy/VaultFormatSpec.kt), [cryp_vault_jni.c](../core/crypto-jni/src/main/cpp/cryp_vault_jni.c) |
| **RN-04** | Gravação atômica POSIX e novo nonce CSPRNG 192 bits a cada salvamento | `vault.tmp` → `fd.sync()` → `Os.rename` → `nativeFsyncDirectory`; `randombytes_buf` de 24 B por cifra | [AtomicVaultStorage.kt](../core/storage/src/main/kotlin/br/com/cryp/core/storage/AtomicVaultStorage.kt), [cryp_vault_jni.c](../core/crypto-jni/src/main/cpp/cryp_vault_jni.c) |
| **RN-05** | Rotação de senha valida atual em tempo constante, renova salt + nonce e faz rollback se disco falhar | `sodium_memcmp`, novo salt 16 B, novo handle destruído se `writeVaultAtomically` falhar | [VaultSessionController.kt](../core/session/src/main/kotlin/br/com/cryp/core/session/VaultSessionController.kt), [cryp_vault_jni.c](../core/crypto-jni/src/main/cpp/cryp_vault_jni.c) |
| **RN-06** | Bloqueio imediato e zeroização em segundo plano e tela apagada | `MainActivity.onPause`/`onWindowFocusChanged` (Cortina), `onStop` + `ScreenOffMonitor` (`ACTION_SCREEN_OFF`) → `lockNow()` | [MainActivity.kt](../app/src/main/kotlin/br/com/cryp/app/MainActivity.kt), [ScreenOffMonitor.kt](../core/session/src/main/kotlin/br/com/cryp/core/session/ScreenOffMonitor.kt) |
| **RN-07** | Timeout de inatividade configurável (`30–180s`, padrão `60s`) com `saveBeforeLock` | `VaultPreferences`, `onUserInteractionInternal()` e `lockNow()` gravando rascunho sujo antes de `destroyHandle` | [VaultConfig.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/model/VaultConfig.kt), [VaultSessionController.kt](../core/session/src/main/kotlin/br/com/cryp/core/session/VaultSessionController.kt) |
| **RN-08** | Backoff progressivo local (`5/15/30/60/120s` a partir da 3ª falha) imune a relógio/reboot | `LockoutPolicy` + `AndroidMonotonicClock` (`elapsedRealtime` + `BOOT_COUNT`) + `throttle.bin` (CRC32) | [LockoutPolicy.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/policy/LockoutPolicy.kt), [MonotonicThrottleStore.kt](../core/storage/src/main/kotlin/br/com/cryp/core/storage/MonotonicThrottleStore.kt) |
| **RN-09** | Zero biometria na V1.0 | Nenhuma dependência `androidx.biometric` ou Keystore biométrico no projeto | [libs.versions.toml](../gradle/libs.versions.toml) |
| **RN-10** | Zero teclado do sistema operacional (IME bloqueado) | `InterceptPlatformTextInput`, `DisabledTextToolbar`, zero `TextField` (validado em CI/Semgrep) | [CrypAppRoot.kt](../app/src/main/kotlin/br/com/cryp/app/ui/CrypAppRoot.kt), [cryp-appsec.yml](../.semgrep/cryp-appsec.yml) |
| **RN-11** | Teclado próprio 3 camadas PT-BR (NFC), setas `←`/`→`, zero preview/som/ripple | `SecureKeyboardView` (`indication = null`, sem pop-up/som, acentos NFC, `DEL` contínuo) | [SecureKeyboardView.kt](../core/keyboard/src/main/kotlin/br/com/cryp/core/keyboard/SecureKeyboardView.kt), [KeyboardLayout.kt](../core/keyboard/src/main/kotlin/br/com/cryp/core/keyboard/KeyboardLayout.kt) |
| **RN-12** | Zero permissões, `allowBackup="false"`, `excludeFromRecents="true"` | `AndroidManifest.xml` + `VerifyReleaseSecurityManifestTask` + `RuntimeSecurityHardeningTest` | [AndroidManifest.xml](../app/src/main/AndroidManifest.xml), [app/build.gradle.kts](../app/build.gradle.kts) |
| **RN-13** | Anti-captura, anti-Autofill, anti-ContentCapture, anti-Acessibilidade API 34+ e anti-Tapjacking | `FLAG_SECURE`, `filterTouchesWhenObscured = true`, `ACCESSIBILITY_DATA_SENSITIVE_YES` | [WindowSecurityHardener.kt](../app/src/main/kotlin/br/com/cryp/app/security/WindowSecurityHardener.kt) |
| **RN-14** | Cópia explícita por linha com `EXTRA_IS_SENSITIVE` e limpeza em 15s (desativável) | `ClipboardAutoClearManager` no escopo `Application` + `DisabledTextToolbar` | [ClipboardAutoClearManager.kt](../core/session/src/main/kotlin/br/com/cryp/core/session/ClipboardAutoClearManager.kt), [NotesScreens.kt](../app/src/main/kotlin/br/com/cryp/app/ui/screens/NotesScreens.kt) |
| **RN-15** | Lista exibe somente títulos (sem preview) e leitura isolada separada da edição | `NoteListItem` (sem campo `content`) + `ReadOnlyNoteScreen` separada de `EditNoteScreen` | [Vault.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/model/Vault.kt), [NotesScreens.kt](../app/src/main/kotlin/br/com/cryp/app/ui/screens/NotesScreens.kt) |
| **RN-16** | CRUD essencial, busca em RAM retornando apenas títulos e exclusão permanente em 2 passos | `NoteSearchEngine`, `VaultNotesMutator`, `deleteNoteConfirmed` sobrescrevendo `vault.bin` imediatamente | [NoteSearchEngine.kt](../core/domain/src/main/kotlin/br/com/cryp/core/domain/usecase/NoteSearchEngine.kt), [VaultSessionController.kt](../core/session/src/main/kotlin/br/com/cryp/core/session/VaultSessionController.kt) |

### 8. Modelo de Dados Binários e Governança de Privacidade (LGPD Zero-Knowledge)

O CRYP **não utiliza banco de dados SQL, SharedPreferences, serviços em nuvem ou telemetria**. Toda a persistência resume-se a 3 arquivos binários no diretório privado `filesDir` (inacessível a outros apps e excluído de backup via `data_extraction_rules.xml` e `full_backup_content.xml`):

| Arquivo em `filesDir` | Tamanho | Estrutura Binária | Integridade | Contém PII / Segredo? |
| :--- | :--- | :--- | :--- | :--- |
| `vault.bin` | `56 + (k * 4096) + 16` B (mín. `4168 B`) | `[0..3] "VLT1"` · `[4] 0x01` · `[5] 0x01 (Argon2id)` · `[6] 0x01 (XChaCha20-Poly1305)` · `[7] p=1` · `[8..11] mem_KiB BE (65536)` · `[12..15] iters BE (4)` · `[16..31] salt 16B` · `[32..55] nonce 24B` · `[56..N-17] ciphertext` · `[N-16..N-1] tag 16B` | AAD completo (56 B) + Tag Poly1305 (128 bits) | **Sim (Cifrado)** — Notas do usuário apenas em texto cifrado autenticado. |
| `throttle.bin` | `32 B` fixos | `[0] ver=1` · `[1] failedAttempts` · `[2..3] reserved` · `[4..7] bootCount` · `[8..15] lastElapsedMs` · `[16..23] remainingPenaltyMs` · `[24..27] CRC32` · `[28..31] pad` | CRC32 sobre os primeiros 24 B (fallback `CLEAN`) | **Não** — Apenas contadores anônimos de proteção contra força bruta. |
| `prefs.bin` | `16 B` fixos | `[0] ver=1` · `[1] flags (saveBeforeLock / clipboard)` · `[2..3] timeoutSec` · `[4..7] reserved` · `[8..11] CRC32` · `[12..15] pad` | CRC32 sobre os primeiros 8 B (fallback defaults seguros) | **Não** — Preferências de interface/timeout não sensíveis. |

### 9. Contratos da Fronteira JNI e Fluxo Crítico de Concorrência

#### Contratos JNI 1:1 ([NativeVaultBridge.kt](../core/crypto-jni/src/main/kotlin/br/com/cryp/core/crypto/NativeVaultBridge.kt) ↔ [cryp_vault_jni.c](../core/crypto-jni/src/main/cpp/cryp_vault_jni.c))

| Método JNI | Entrada Crítica | Garantia C99 (`libsodium 1.0.20`) | Retorno |
| :--- | :--- | :--- | :--- |
| `nativeCreateVault` | `passwordUtf8`, `jsonUtf8`, `p=1`, `m`, `t` | Gera salt 16 B + nonce 24 B, deriva chave em `sodium_malloc`, protege página (`mprotect_noaccess`), zera senha/JSON in-place | `NativeCreatePayload(status, token63, prefix32, vaultBytes)` |
| `nativeDeriveAndOpen` | `passwordUtf8`, `vaultBytes` | Valida header `VLT1` + bounds pré-KDF anti-DoS, deriva Argon2id, autentica AAD + Poly1305, zera senha e `plain_block` | `NativeOpenPayload(status, token63, prefix32, jsonUtf8)` |
| `nativeEncryptWithHandle` | `token63`, `headerPrefix32`, `jsonUtf8` | Valida prefixo `VLT1`, busca slot sob `g_handle_table_mutex`, eleva página para `readonly` durante cifra, gera novo nonce 24 B, restaura `noaccess` | `ByteArray?` (`vaultBytes` cifrado) |
| `nativeRekeyVault` | `token63`, `curPwd`, `newPwd`, `oldPrefix32`, `jsonUtf8`, novos params | Valida prefixo atual, compara chave derivada com slot ativo via `sodium_memcmp`, deriva nova chave com novo salt 16 B, zera ambas senhas | `NativeCreatePayload(status, newToken63, newPrefix32, vaultBytes)` |
| `nativeDestroyHandle` | `token63` | Remove entrada sob mutex, zera `magic` + chave com `sodium_memzero` e chama `sodium_free`; 100% idempotente | `Unit` |
| `nativeFsyncDirectory` | `dirPath` | `open(O_RDONLY \| O_DIRECTORY)` → `fsync(fd)` → `close(fd)` | `STATUS_OK (0)` ou `STATUS_ERR_FSYNC_FAILED (-8)` |

#### Sequência Crítica: Edição, Bloqueio Determinístico e Zeroização

```mermaid
sequenceDiagram
    autonumber
    actor U as Usuario (Compose UI)
    participant A as MainActivity
    participant C as VaultSessionController
    participant N as C99 libcryp_vault_jni.so
    participant S as AtomicVaultStorage (POSIX)

    U->>A: Pressiona Botao Power / Vai para Segundo Plano
    A->>A: onPause / SCREEN_OFF -> Ativa PrivacyVeilOverlay (< 1 frame)
    A->>C: lockNow() sob NonCancellable + sessionMutex
    alt Rascunho Sujo e saveBeforeLock = true
        C->>N: nativeEncryptWithHandle(token63, prefix32, jsonUtf8)
        N->>N: Lock mutex -> mprotect_readonly -> Novo Nonce 24B -> XChaCha20-Poly1305 -> mprotect_noaccess
        N-->>C: vaultBytes cifrado (jsonUtf8 zerado in-place)
        C->>S: writeVaultAtomically(vaultBytes)
        S->>S: vault.tmp -> fd.sync() -> Os.rename -> nativeFsyncDirectory(filesDir)
        S-->>C: DomainResult.Ok
    end
    C->>N: nativeDestroyHandle(token63)
    N->>N: Remove da g_handle_table -> sodium_memzero -> sodium_free
    C->>C: wipeHeaderPrefix() + activeSession = null -> State = Locked
```

### 10. Catálogo de Variáveis de Build & Assinatura (Zero-Trust)

| Variável de Ambiente | Chave em `keystore.properties` | Obrigatória? | Exemplo Sintético | Finalidade |
| :--- | :--- | :--- | :--- | :--- |
| `CRYP_KEYSTORE_PATH` | `storeFile` | Apenas para APK Release assinado | `C:/Users/<USUARIO>/.cryp-signing/cryp-release.p12` | Caminho absoluto do keystore PKCS12 **fora do Git**. |
| `CRYP_KEYSTORE_PASSWORD` | `storePassword` | Apenas para APK Release assinado | `<SENHA_FORTE_KEYSTORE>` | Senha do container PKCS12. |
| `CRYP_KEY_ALIAS` | `keyAlias` | Apenas para APK Release assinado | `cryp-release` | Alias do par de chaves RSA-4096. |
| `CRYP_KEY_PASSWORD` | `keyPassword` | Apenas para APK Release assinado | `<SENHA_FORTE_CHAVE>` | Senha da chave privada de assinatura (v2 + v3, v1 desabilitado). |

### 11. Decisões Arquiteturais (ADRs) e Esteira DevSecOps

* **ADRs Congelados:** `ADR-001` a `ADR-006` completos em [ARCHITECTURE_BLUEPRINT.md](ARCHITECTURE_BLUEPRINT.md).
* **Pipeline CI/CD ([../.github/workflows/ci.yml](../.github/workflows/ci.yml)):** 4 jobs com `permissions: {}` na raiz e `concurrency.cancel-in-progress: true`: Gitleaks + `verify_architecture_gates.py` (6/6) + Semgrep SARIF + Trivy SCA + Syft SBOM CycloneDX + build NDK/Gradle + testes JVM + compilação `androidTest` + verificação `< 8 MiB` / `16 KiB ELF` / `aapt2` (0 permissões) + SLSA Build Provenance via OIDC.

### 12. Matriz FMEA (Modos de Falha, Impacto e Proteção Ativa)

| Componente | Modo de Falha | Impacto Potencial | Proteção Ativa Verificada |
| :--- | :--- | :--- | :--- |
| **Flash / Energia** | Queda de energia no meio do salvamento | Corrupção de `vault.bin` | `vault.tmp` + `fd.sync()` + `Os.rename()` + `nativeFsyncDirectory`; limpeza de órfão no boot. |
| **Disco Cheio** | Falha de escrita durante `save` ou `rekey` | Perda de nota ou sessão quebrada | Checagem de margem (`2x + 64 KiB`); rollback limpo no `rekey` preservando handle/arquivo antigo. |
| **Arquivo Adulterado** | Bit-flip em cabeçalho, ciphertext ou tag, ou ataque DoS no header | OOM ou corrupção silenciosa | Bounds pré-KDF (`32–256 MiB`, `t=2–10`, `p=1`), AAD 56 B + Poly1305 e `VaultCorrupted` sem sobrescrita. |
| **Concorrência / Cancelamento** | Bloqueio (`onStop`/`SCREEN_OFF`) durante edição ou salvamento | Use-After-Free ou gravação pela metade | `sessionMutex` + `NonCancellable` + tabela nativa `g_handle_table` protegida por `pthread_mutex_t`. |
| **Troca de Horário / Reboot** | Tentativa de burlar lockout alterando data/hora ou reiniciando | Força bruta acelerada | `SystemClock.elapsedRealtime()` + `Settings.Global.BOOT_COUNT` + `throttle.bin` com CRC32. |
| **Dependência AndroidX** | Biblioteca injeta permissão ou receiver exportado | Quebra do isolamento air-gapped | `tools:node="remove"` + `VerifyReleaseSecurityManifestTask` + gate `aapt2` + `RuntimeSecurityHardeningTest`. |
| **Keystore de Assinatura** | Perda do arquivo `cryp-release.p12` fora do Git | Impossibilidade de atualizar `br.com.cryp` mantendo dados | Backup offline cifrado obrigatório registrado em [RELEASE_AND_OPERATIONS_RUNBOOK.md](RELEASE_AND_OPERATIONS_RUNBOOK.md). |
