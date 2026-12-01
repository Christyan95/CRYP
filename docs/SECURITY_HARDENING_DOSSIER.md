# 🔐 Dossiê de Engenharia de Privacidade, Segurança & Compliance: CRYP (V1.0)

> **Skill Aplicada:** `seguranca_blindar` (Gate Transversal Obrigatório pré-scaffolding)  
> **Postura:** Privacy & Security by Design — Zero-Knowledge Local, Zero Rede, Zero Permissões, Zero Telemetria  
> **Normas & Referências:** OWASP MASVS v2.0 (L2/R), LGPD (Lei 13.709/2018 — Modelo Zero Collection), NIST SP 800-63B, OWASP Password Storage Cheat Sheet (2025), ISO/IEC 27001/27701

---

## 1. Enquadramento Regulatório & Classificação de Dados (RoPA as Code)

O **CRYP** adota a forma mais forte possível de *Data Minimization* prevista na LGPD (Art. 6º, III) e ISO 27701: **ausência completa de coleta, transmissão, custódia em nuvem ou processamento remoto** por parte do desenvolvedor/controlador. Todo o tratamento ocorre exclusivamente na memória local e no armazenamento privado criptografado do próprio titular.

| Entidade / Atributo | Classe (`C1–C4`) | Base Legal LGPD | Finalidade Estrita | Retenção (TTL) | Proteção Técnica Verificável |
|---|---|---|---|---|---|
| **Senha Mestra (Entrada Teclado)** | **`C4` (Crítico)** | Uso estritamente pessoal do titular (Art. 4º, I — sem controlador terceiro) | Derivação efêmera da chave Argon2id na abertura/criação/troca (`RN-01`, `RN-05`) | **`0 ms` persistido** (zerada no `finally` imediatamente após KDF) | `CharArray(256)` zero-`String` → `ByteArray` UTF-8 NFC → `sodium_memzero()` em C99. Nunca logada, nunca em IME/Autofill. |
| **Chave Simétrica Derivada (256-bit)** | **`C4` (Crítico)** | Idem (exclusivamente local) | Autenticação e cifragem AEAD de `vault.bin` durante sessão ativa | Duração exclusiva da sessão em foreground (destruída em `onStop`/`SCREEN_OFF`/timeout) | Alocada fora da heap JVM via `sodium_malloc(32)` + `sodium_mlock()` + `sodium_mprotect_noaccess()` em repouso + `sodium_free()`. |
| **Notas (Título, Conteúdo, Timestamps)** | **`C4` (Crítico)** | Idem (exclusivamente local) | Armazenamento privado de anotações do titular (`RN-03`, `RN-15`, `RN-16`) | Até sobrescrita/exclusão pelo titular (expurgo atômico imediato, zero lixeira) | XChaCha20-Poly1305 (nonce 192b renovado por save) + AAD 56B + Padding 4.096B + `allowBackup="false"` + zero preview na lista. |
| **Estado de Backoff (`throttle.bin`)** | **`C2` (Operacional Local)** | Segurança local anti-força-bruta (`RN-08`) | Contabilizar falhas consecutivas e penalidade monotônica com `BOOT_COUNT` | Resetado automaticamente no primeiro desbloqueio válido | Arquivo binário 32B com CRC32 sem nenhum dado pessoal ou texto de senha. |
| **Preferências (`prefs.bin`)** | **`C2` (Operacional Local)** | Ergonomia e política de bloqueio (`RN-07`, `RN-14`) | Guardar timeout (`30–180s`), `saveOnLock` e `clipboardEnabled` | Enquanto o app estiver instalado | Armazenamento privado `filesDir` excluído de backups/transferências; zero dado sensível. |
| **Telemetria / Analytics / Crash Logs / IDs** | **N/A (Inexistente)** | **Coleta Proibida** | Nenhuma | `0` bytes coletados | Manifesto com **0 permissões** (`INTERNET` ausente e bloqueada por gate Gradle/CI). |

---

## 2. Dupla Modelagem de Ameaças (`STRIDE` + `LINDDUN`)

| Dimensão | Vetor Concreto de Ataque / Vazamento | Camada Alvo | Trava Técnica Implementada no CRYP |
|---|---|---|---|
| **S — Spoofing** | Aplicativo terceiro tenta sobrepor janela flutuante sobre o teclado próprio (*Tapjacking*) para capturar senha ou induzir cliques. | UI / Window (`:app`, `:core:keyboard`) | `filterTouchesWhenObscured = true` na view raiz e em 100% das teclas do teclado próprio (**0 permissões necessárias**). |
| **T — Tampering (Cripto)** | Atacante altera bytes do cabeçalho `vault.bin` para reduzir custo do Argon2id (`m`/`t`) ou corromper versão (`downgrade attack`). | Motor C99 (`:core:crypto-jni`) | Cabeçalho inteiro de 56 bytes é autenticado como **AAD** no XChaCha20-Poly1305 + validação estrita de bounds pré-KDF (`m ∈ [32768..262144]`, `t ∈ [2..10]`, `p ∈ [1..4]`). |
| **T — Tampering (Disco)** | Queda de bateria durante salvamento corrompendo `vault.bin` ou race condition cifrando com chave zerada durante `onStop`. | Sessão / Storage (`:core:session`, `:core:storage`) | `VaultSessionMutex` serializa `save()` e `lock()`. Escrita em `vault.tmp` → `fsync(tmpFd)` → `Os.rename()` → `fsync(filesDirFd)` + limpeza de órfão no boot. |
| **R — Repudiation / Brute Force** | Atacante com acesso físico ao telefone tenta adivinhar senha e usa "Forçar Parada" a cada 2 erros para zerar o bloqueio (`RN-08`). | Sessão / Storage (`:core:session`, `:core:storage`) | `throttle.bin` persistido com `SystemClock.elapsedRealtime()` + `Settings.Global.BOOT_COUNT` (resiste a force-stop, mudança manual de relógio e reboot). |
| **I — Information Disclosure (OS/IPC)** | IME do Android, Autofill, ContentCapture, Accessibility, Recents Thumbnail, Screenshots ou `onSaveInstanceState` (`Bundle` → `system_server`) vazam segredos. | Android Platform (`:app`) | Teclado próprio (`InterceptPlatformTextInput` + `DisabledTextToolbar`), `FLAG_SECURE`, `excludeFromRecents="true"`, flags `NO_EXCLUDE_DESCENDANTS`, `ACCESSIBILITY_DATA_SENSITIVE_YES` (API 34+), Privacy Veil em `onPause` e `onSaveInstanceState` sanitizado. |
| **I — Information Disclosure (RAM/GC)** | Heap dump ou cópia residual da chave/senha deixada pelo Garbage Collector compactador do ART. | Memória (`:core:keyboard`, `:core:crypto-jni`) | Senha em `CharArray` zero-`String`; chave de 256 bits isolada fora da JVM em `sodium_malloc(32)` + `sodium_mprotect_noaccess()` + `sodium_free()`; JSON decifrado por streaming sem super-`String`. |
| **I — Information Disclosure (Backup/Rede)** | Extração por ADB/Google Drive/Cabo ou biblioteca transitiva exfiltrando pela rede. | Manifesto / Build (`:app`, CI) | `allowBackup="false"`, `data_extraction_rules.xml`, `full_backup_content.xml`, **exatamente 0 permissões** no merged manifest validado pelo gate `verifyReleaseSecurityManifest`. |
| **D — Denial of Service** | Arquivo `vault.bin` adulterado declarando `m = 4 GiB` ou `len_4B = 2 GiB` travando o aparelho (OOM). | Motor C99 (`:core:crypto-jni`) | Checagem pré-KDF de tamanho estrutural (`72 + 4096k`), bounds de `m/t/p` e teto de plaintext `16 MiB` antes de alocar buffers. |
| **E — Elevation / Supply Chain** | Dependência Gradle ou binário `.so` comprometido injetando permissões ou código malicioso. | Build / CI (`gradle/`, `.github/`) | `libsodium` compilada do código-fonte vendored com SHA-256 travado; `gradle-wrapper.properties` com SHA-256; R8 full mode; sem SDKs terceiros; gates CI bloqueantes. |
| **L / I — Linking & Identifying (LINDDUN)** | Análise de tamanho do arquivo `vault.bin` revelando quantas notas existem ou o tamanho exato de uma edição/exclusão. | Formato `VLT1` (`:core:crypto-jni`) | Arquivo único monolítico com enquadramento `[len_4B || JSON || CSPRNG_Padding]` múltiplo exato de `4.096` bytes (`RN-03`). |
| **D / U / N — Detectability, Unawareness & Non-Compliance (LINDDUN)** | Presença de histórico/lixeira oculta mantendo segredos excluídos, ou cópia inadvertida vazando no clipboard. | Domínio / Sessão (`:core:domain`, `:core:session`) | Zero histórico/lixeira (sobrescrita imediata na exclusão em 2 passos), aviso explícito de Zero Recuperação no onboarding, clipboard com `EXTRA_IS_SENSITIVE` + auto-clear 15s + toggle "Modo Estrito (Desabilitar Cópia)". |

---

## 3. Controles Criptográficos, Sessão & Endurecimento por Camada

1. **KDF Congelado (ADR-002):** `libsodium` `crypto_pwhash_argon2id13` com **`m = 65536 KiB` (64 MiB), `t = 4`, `p = 1`**, `salt` CSPRNG 128 bits (`randombytes_buf`). Excede amplamente as diretrizes OWASP 2025 para Argon2id mantendo única biblioteca C auditada.
2. **AEAD Congelado:** `crypto_aead_xchacha20poly1305_ietf` (chave 256 bits, nonce CSPRNG 192 bits renovado a cada save, tag 128 bits, AAD = 56 bytes completos do cabeçalho `VLT1`).
3. **Zeroização Verificável:** `sodium_memzero()` em C99 para senhas, buffers de plaintext e chaves; `CharArray.fill('\u0000')` + `ByteArray.fill(0)` no `finally` em Kotlin; remoção de chamadas `android.util.Log.*` pelo R8 no build de release (`proguard-rules.pro`).
4. **Hardening de Manifesto (Zero Permissões):** A task `VerifyReleaseSecurityManifestTask` em `app/build.gradle.kts` (`SingleArtifact.MERGED_MANIFEST`) rejeita automaticamente qualquer build de release que possua `uses-permission` > 0, `allowBackup != "false"`, `excludeFromRecents != "true"`, `debuggable == "true"` ou componentes exportados além da `MainActivity`.

---

## 4. Direitos do Titular (Autodeterminação / Expurgo) & Ciclo de Vida

* **Eliminação Imediata Real (Crypto-Shredding / Sobrescrita Atômica):** Ao excluir uma nota (`RN-16`) com confirmação em 2 passos, o payload inteiro é reserializado sem a nota, re-cifrado com novo nonce de 192 bits e gravado atomicamente sobre `vault.bin` com `fsync(file) + fsync(dir)`. Nenhuma lixeira, soft-delete ou log mantém vestígios.
* **Eliminação Total do Cofre:** Desinstalar o app ou acionar o Reset Destrutivo em 2 passos (no estado `VAULT_CORRUPTED`) remove integralmente `filesDir/vault.bin`, `throttle.bin` e `prefs.bin`.
* **Conflito Art. 18 vs. Art. 16:** Inexistente neste produto por design, pois não há fatos contábeis/fiscais custodiados por empresa controladora.

---

## 5. Política Forense & Zero-Logging (Prevenção de Vazamento em Telemetria)

* **Zero Logging de Dados do Usuário:** Nenhuma classe de `:core:*` ou `:app` registra senhas, títulos, conteúdos, termos de busca, tamanhos de payload ou exceções contendo texto do cofre em `Logcat`.
* **Erros Opacos e Uniformes:** Falha de decifragem (senha incorreta ou adulteração de tag Poly1305) retorna exatamente o mesmo erro `VaultError.WrongPasswordOrTampered` — eliminando oráculos de criptografia.
* **Strip de Logs no Release:** `proguard-rules.pro` aplica `-assumenosideeffects` eliminando `android.util.Log.v/d/i/w` no bytecode de release.

---

## 6. Inventário de Artefatos Técnicos Blindados no Repositório

Os controles deste dossiê estão materializados diretamente nos arquivos do projeto:
* Motor C99 + `sodium_malloc`/`mprotect`/`memzero` + validação pré-KDF + `fsync(dir)`: `core/crypto-jni/src/main/cpp/cryp_vault_jni.c`
* Buffer de Senha Zero-`String` (`CharArray`): `core/keyboard/src/main/kotlin/br/com/cryp/core/keyboard/SecurePasswordBuffer.kt`
* Escrita Atômica + `fsync` + `BOOT_COUNT` Throttle: `core/storage/src/main/kotlin/br/com/cryp/core/storage/`
* `VaultSessionMutex` + Privacy Veil + `ClipboardAutoClearManager`: `core/session/src/main/kotlin/br/com/cryp/core/session/`
* Hardening Android (`FLAG_SECURE`, `filterTouchesWhenObscured`, API 34+ Accessibility, Zero Permissões): `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/br/com/cryp/app/security/WindowSecurityHardener.kt`
* Gate de Build Zero Permissões & Supply Chain: `app/build.gradle.kts` (`VerifyReleaseSecurityManifestTask`), `scripts/verify_architecture_gates.py`, `.semgrep/cryp-appsec.yml`, `scripts/fetch_libsodium.ps1`, `scripts/fetch_libsodium.sh`, `.github/workflows/ci.yml`

---

## 7. Resumo RIPD & Checklist de Homologação `seguranca_blindar` (25/25)

**Conclusão RIPD (Relatório de Impacto à Proteção de Dados):** Risco residual classificado como **BAIXO** sob modelo de ameaças não-rooteado, graças à ausência total de transmissão em rede, isolamento criptográfico em memória nativa (`libsodium`), zero permissões no sistema operacional e expurgo atômico sem retenção residual.

| Pilar | ID | Critério | Status | Evidência / Justificativa |
|---|---|---|---|---|
| **1. Governança & RoPA** | G1 | Zero compliance cosmético (controles verificáveis em código) | ✅ | Controles físicos em C99, Manifest Gate e OS Hardening |
| | G2 | Inventário RoPA com classificação, finalidade e TTL | ✅ | Seção 1 deste dossiê |
| | G3 | Minimização estrita na origem | ✅ | Zero coleta, zero rede, zero telemetria |
| | G4 | Classificação `C1–C4` atribuída a todos os artefatos | ✅ | Seção 1 (`C4` para senha/chave/notas, `C2` para throttle/prefs) |
| | G5 | Ledger de consentimento quando aplicável | ➖ `N/A` | Zero tratamento por controlador terceiro (app 100% local) |
| **2. Criptografia & Mascaramento** | C1 | Dados `C4` com AEAD autenticado + IV/nonce único + AAD | ✅ | XChaCha20-Poly1305 (nonce 192b único + AAD 56B) |
| | C2 | Busca segura sem expor plaintext em disco | ✅ | Busca 100% em RAM na sessão aberta; zero índice em disco |
| | C3 | Ocultação por padrão (zero vazamento visual em listagens) | ✅ | `RN-15`: lista exibe apenas títulos; leitura separada de edição |
| | C4 | Gestão segura de chaves e suporte a rotação | ✅ | `sodium_malloc/mprotect` + rotação completa `RN-05` (`rekeyVault`) |
| | C5 | Proteção em trânsito | ➖ `N/A` | Zero tráfego de rede (`RN-12` — 0 permissões) |
| **3. Direitos DSAR & Ciclo de Vida** | D1 | Segregação de credenciais e payload | ✅ | Senha nunca armazenada (`RN-01`); chave somente em RAM nativa |
| | D2 | Resolução Art. 18 vs. Art. 16 | ➖ `N/A` | Sem guarda regulatória de terceiros (cofre pessoal offline) |
| | D3 | Expurgo/limpeza automática de memória e clipboard | ✅ | Lock imediato + timeout 30–180s + wipe clipboard 15s |
| | D4 | Transparência e autonomia do titular | ✅ | Aviso Zero Recuperação + reset destrutivo 2 passos se corrompido |
| | D5 | Propagação atômica de exclusão (sem lixeira/resíduos) | ✅ | Exclusão em 2 passos dispara re-cifragem atômica imediata |
| **4. AppSec, Borda & IA** | S1 | Blindagem contra caches/snapshots do SO | ✅ | `FLAG_SECURE`, `excludeFromRecents`, `allowBackup=false`, zero `Bundle` |
| | S2 | Isolamento de acesso / sandbox | ✅ | `filesDir` privado `0700`, 0 componentes exportados extras |
| | S3 | Proteção contra injeção/captura de entrada (IME/Tapjacking) | ✅ | Teclado próprio + `InterceptPlatformTextInput` + `filterTouchesWhenObscured` |
| | S4 | Governança de IA / Zero Data Retention | ✅ | Zero IA / Zero LLM (100% determinístico e offline) |
| | S5 | Revisão humana Art. 20 | ➖ `N/A` | Sem decisões automatizadas sobre terceiros |
| **5. Auditoria Forense & Resposta** | A1 | Trilha/controles contra acesso indevido a `C4` | ✅ | Re-autenticação obrigatória para `RN-05` + backoff `RN-08` |
| | A2 | Limitação contra força bruta / exfiltração | ✅ | Backoff progressivo persistente com `BOOT_COUNT` + Argon2id 64 MiB |
| | A3 | Zero exposição de segredos em logs/erros/stacktraces | ✅ | `VaultError` opaco + strip de `android.util.Log` no R8 |
| | A4 | Dupla modelagem STRIDE + LINDDUN documentada | ✅ | Seção 2 deste dossiê |
| | A5 | Contenção forense e resposta a corrupção/incidentes | ✅ | Estado `VAULT_CORRUPTED` + limpeza de `vault.tmp` órfão no boot |
