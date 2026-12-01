# CRYP

Cofre de notas Android nativo em **arquitetura Clean/Hexagonal modular + motor criptográfico C99 (libsodium)** que protege anotações confidenciais de forma estritamente offline, sem permissões de sistema, sem teclado do SO e sem rastro em backups ou logs.

![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-UI-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![C99 libsodium](https://img.shields.io/badge/C99-libsodium%201.0.20-00599C?style=for-the-badge&logo=c&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-8.11.1-02303A?style=for-the-badge&logo=gradle&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-111111?style=for-the-badge&logo=opensourceinitiative&logoColor=white)

---

## Visão Rápida

| Etapa | Escopo |
| :--- | :--- |
| **Entrada** | Senha mestra (mín. 12 caracteres) e notas digitadas no teclado próprio PT-BR em `CharArray` zero-`String`, com IME do Android bloqueado. |
| **Processamento** | Derivação Argon2id (`64 MiB`, `t=4`, `p=1`) e AEAD XChaCha20-Poly1305 em C99 (`libsodium 1.0.20`), com chave isolada em `sodium_malloc` sob `mprotect_noaccess`. |
| **Saída** | Arquivo único cifrado `filesDir/vault.bin` (`VLT1` 56 B AAD + padding CSPRNG `4096 B`) gravado atomicamente via POSIX + `fsync`, sem rede e com `0` permissões. |

---

## Arquitetura

```mermaid
flowchart LR
    subgraph S1["1 - Captura e Sessao"]
        A["Compose UI (FLAG_SECURE + Zero IME)"] --> B["Teclado Proprio (CharArray NFC)"]
        A --> C["VaultSessionController (Mutex + Timeout)"]
    end

    subgraph S2["2 - Motor Nativo C99"]
        C --> D["Ponte JNI (Tokens CSPRNG 63-bit)"]
        D --> E["g_handle_table (sodium_malloc + noaccess)"]
        D --> F["Argon2id + XChaCha20-Poly1305 (VLT1)"]
    end

    subgraph S3["3 - Persistencia POSIX"]
        C --> G["AtomicVaultStorage (tmp + rename + fsync)"]
        G --> H["filesDir (vault.bin + throttle.bin + prefs.bin)"]
    end
```

- **Isolamento de chave fora da JVM:** a chave de 256 bits vive exclusivamente em memória nativa C99 (`sodium_malloc` + `mprotect_noaccess`) indexada por tokens CSPRNG em `g_handle_table` sob `pthread_mutex_t`, eliminando ponteiros brutos via JNI (`CWE-415`/`CWE-416`).
- **Escrita atômica durável:** toda gravação segue `vault.tmp` → `fd.sync()` → `Os.rename()` → `nativeFsyncDirectory()`, serializada em `VaultSessionMutex` sob `NonCancellable` para impedir corrupção em `onStop`, `SCREEN_OFF` ou queda de bateria.
- **Anti-força-bruta resistente a reboot:** backoff progressivo local (`5s` a `120s` a partir da 3ª falha) baseado em `SystemClock.elapsedRealtime()` + `BOOT_COUNT`, persistido em `throttle.bin` com CRC32.
- **Zero permissões comprovadas em build e runtime:** manifesto mesclado e APK compilado passam por `VerifyReleaseSecurityManifestTask`, `aapt2`, `RuntimeSecurityHardeningTest` e gates DevSecOps (Gitleaks, Semgrep e Trivy).

---

## Stack & Integrações

| Componente | Tecnologia | Papel |
| :--- | :--- | :--- |
| **App & UI** | Kotlin `2.1.0` + Jetpack Compose (`BOM 2024.12.01`) | Interface *Obsidian & Brushed Chrome*, teclado próprio 3 camadas, `FLAG_SECURE` e `InterceptPlatformTextInput`. |
| **Motor Cripto** | C99 + Android NDK `27.2.12479018` + `libsodium 1.0.20` | Argon2id13, XChaCha20-Poly1305-IETF, `sodium_malloc`, `mprotect_noaccess` e `nativeFsyncDirectory`. |
| **Persistência** | POSIX (`Os.rename`, `fd.sync`) + CRC32 | Escrita atômica de `vault.bin` e arquivos compactos `throttle.bin` e `prefs.bin` em `filesDir` (zero SQL/SharedPrefs). |
| **Build & Assinatura** | Gradle `8.11.1` + AGP `8.7.3` + R8 Full Mode | Compilação multi-módulo (6 módulos), gate Zero Permissões e APK Release universal (`v3`, RSA-4096, `4,67 MiB`). |
| **Testes** | JUnit 5 + `AndroidJUnitRunner` + `ActivityScenario` | Suíte unitária JVM + testes instrumentados reais de C99/libsodium, storage POSIX e blindagem em runtime. |
| **CI/CD & AppSec** | GitHub Actions + Gitleaks + Semgrep + Trivy + Syft | Gates fail-fast, SARIF, SBOM CycloneDX, alinhamento ELF 16 KiB (`0x4000`) e atestação SLSA via OIDC. |

---

## Como Rodar

> [!IMPORTANT]
> **Para usuários finais (sem programar):** baixe o APK universal `CRYP-v1.0.0.apk` direto na aba **Releases** deste repositório e instale no Android 10+ (`0` permissões exigidas).
> **Para compilar Release assinado localmente:** gere seu keystore PKCS12 **fora do repositório Git** (`keystore.properties` e `*.p12` são bloqueados no `.gitignore`).

> [!NOTE]
> A compilação local exige **JDK 17**, **Android SDK 35**, **Build-Tools 35.0.0**, **NDK `27.2.12479018`**, **CMake `3.22.1`** e **Python 3.10+**. No Windows, clone o projeto em caminho ASCII curto fora do OneDrive (ex.: `C:\CRYP`) para evitar bloqueios do CMake/Ninja.

```env
# Opcional para assinatura Release via variaveis de ambiente (ou use keystore.properties local)
CRYP_KEYSTORE_PATH=C:/Users/seu-usuario/.cryp-signing/cryp-release.p12
CRYP_KEYSTORE_PASSWORD=SUBSTITUA_POR_SENHA_FORTE_KEYSTORE
CRYP_KEY_ALIAS=cryp-release
CRYP_KEY_PASSWORD=SUBSTITUA_POR_SENHA_FORTE_CHAVE
```

1. **Preparar código nativo verificado:** clone o repositório e execute `.\scripts\fetch_libsodium.ps1` (Windows) ou `bash scripts/fetch_libsodium.sh` (Linux/macOS) para baixar e validar o SHA-256 oficial da `libsodium 1.0.20`.
2. **Executar gates estáticos e testes:** rode `python scripts/verify_architecture_gates.py` seguido de `.\gradlew :core:domain:test :core:keyboard:testDebugUnitTest :core:session:testDebugUnitTest :core:crypto-jni:testDebugUnitTest` (e `connectedDebugAndroidTest` com dispositivo conectado).
3. **Gerar keystore local e compilar Release:** execute `.\scripts\create_release_keystore.ps1` (uma única vez fora do Git) e compile com `.\gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease`.
4. **Verificar assinatura e instalar via ADB:** execute `.\scripts\install_release_apk.ps1` para validar tamanho (`< 8 MiB`), assinatura `v3`, `0` permissões via `aapt2` e instalar `br.com.cryp` no aparelho.

---

## Aprofundamento Técnico

<details>
<summary>📦 Formato binário VLT1 e verificação de autenticidade do APK</summary>

```text
vault.bin = [Header VLT1 (56 B, AAD)] || [Ciphertext (k * 4096 B)] || [Poly1305 Tag (16 B)]
  ├── 00..03 : Magic "VLT1"
  ├── 04..07 : version=1 | kdf=Argon2id(1) | aead=XChaCha20-Poly1305(1) | p=1
  ├── 08..15 : memory_KiB BE (65536 = 64 MiB) | iterations BE (4)
  ├── 16..31 : salt CSPRNG (16 B, renovado no rekey)
  └── 32..55 : nonce CSPRNG (24 B, renovado em toda gravacao)

Plaintext interno: [json_len_4B_BE || JSON_UTF8 || CSPRNG_padding] (multiplo exato de 4096 B)
```

Verifique qualquer APK baixado das **GitHub Releases** comparando o certificado público oficial (**SHA-256:** `CF:46:02:A9:F5:0B:8E:29:2E:64:62:B9:15:C4:12:59:D1:52:14:BC:EF:9F:2D:A3:84:DC:36:7F:D6:70:92:2E`):

```bash
apksigner verify --verbose --print-certs CRYP-v1.0.0.apk
aapt2 dump permissions CRYP-v1.0.0.apk
```

</details>

<details>
<summary>🛡️ Segurança, resiliência e limitações conhecidas</summary>

**Mecanismos efetivamente implementados:**
- **Higiene de memória e tela:** senha mestra sem `String` (`CharArray(256)` + `sodium_memzero`), `FLAG_SECURE`, `excludeFromRecents="true"`, `allowBackup="false"`, `filterTouchesWhenObscured`, `ACCESSIBILITY_DATA_SENSITIVE_YES` (API 34+) e cortina de privacidade em `onPause`/perda de foco.
- **Proteção operacional:** lista exibe apenas títulos (sem preview), cópia explícita por linha com `EXTRA_IS_SENSITIVE` e limpeza em 15s (desativável no Modo Estrito), exclusão permanente em 2 passos sobrescrevendo `vault.bin` imediatamente e `BackHandler` em todas as telas internas.
- **Documentação completa de engenharia:** [Documentação do Sistema (3 Camadas)](docs/SYSTEM_DOCUMENTATION.md), [Blueprint Arquitetural & ADRs](docs/ARCHITECTURE_BLUEPRINT.md), [Auditoria White-Box](docs/SECURITY_AUDIT_REPORT.md), [Runbook de Release & CI/CD](docs/RELEASE_AND_OPERATIONS_RUNBOOK.md) e [Política de Segurança](SECURITY.md).

**Limitações conhecidas e evoluções recomendadas:**
- **Dispositivo com `root`/kernel comprometido:** nenhum aplicativo user-space bloqueia dump privilegiado de RAM (`ptrace`) enquanto o cofre está aberto; textos de notas exibidos em Compose utilizam `String` durante a sessão ativa e são descartados no lock.
- **Zero recuperação por design:** esquecer a senha mestra ou perder o aparelho impede a recuperação dos dados; evolução planejada para V1.1 prevê exportação/importação manual do `vault.bin` já cifrado via Storage Access Framework (sem permissões adicionais).

</details>
