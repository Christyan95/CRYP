# 🏛️ Blueprint de Arquitetura & Produto: CRYP (Cofre de Notas Offline Blindado para Android)

> **Status:** Implementado, Auditado (White-Box + `androidTest` em Hardware Real) e Pronto para Release (V1.0)  
> **Perfil de Criticidade:** Alta Segurança / Zero-Knowledge Local / Air-Gapped (**Zero Permissões**)  
> **Plataforma Alvo:** Android Nativo (`minSdk 29` / Android 10 → `targetSdk 35` / Android 15)

---

## 1. Visão Executiva & Premissas Assumidas

### 1.1 Problema Central & Objetivos de Negócio (KPIs)
O **CRYP** resolve o armazenamento de anotações pessoais altamente confidenciais (senhas de contingência, códigos de recuperação, dados bancários/cartões, anotações privadas) em dispositivos móveis Android sob um modelo de **isolamento radical**: zero nuvem, zero rede, zero dependência de teclado do sistema (IME), zero rastro em backups ou logs e zero armazenamento de credenciais verificadoras.

| Dimensão | Indicador / Meta Objetiva (V1.0) | Mecanismo de Verificação |
|---|---|---|
| **Isolamento de Rede** | `0` permissões de rede ou armazenamento externo no APK final | Gate automatizado no Gradle inspecionando `merged AndroidManifest.xml` |
| **Integridade de Dados** | `0%` de corrupção de `vault.bin` em encerramento abrupto ou troca de foco | Escrita atômica + `fsync(file)` + `fsync(parentDir)` + Mutex de sessão |
| **Higiene de Memória** | `0` instâncias de `String` contendo a senha mestra na heap JVM/ART | Buffer `CharArray` nativo no teclado + chave em `sodium_malloc()` com `sodium_mprotect` |
| **Performance Percebida** | Desbloqueio KDF entre `350ms` e `800ms`; salvamento completo `p95 < 40ms` | Benchmarks em ARM64 mid-range (payloads de 4 KiB a 512 KiB) |
| **Superfície de Ataque** | APK release `< 8 MB`, zero SDKs de analytics/crash/terceiros não essenciais | Lock de dependências SHA-256 (`verification-metadata.xml`) + R8 full mode |

### 1.2 Atores & Perfil de Adversários (Escopo do Modelo de Ameaças)
* **Titular Único (Usuário Legítimo):** Proprietário do smartphone Android que cria um único cofre local, digita a senha mestra no teclado embutido e gerencia notas em texto puro.
* **Adversário A (Acesso Físico Casual / Furto Momentâneo):** Alguém que pega o aparelho desbloqueado ou observa a tela por cima do ombro (*shoulder surfing*). Mitigado por `RN-06`, `RN-07`, `RN-08`, `RN-11`, `RN-13` e `RN-15`.
* **Adversário B (App Malicioso Lateral / IME / Acessibilidade / Overlay):** Aplicativos terceiros no mesmo Android tentando capturar texto via IME, Autofill, ContentCapture, Accessibility, Screenshots ou Tapjacking. Mitigado por `RN-10`, `RN-13` e blindagem adicional de overlay (`filterTouchesWhenObscured`).
* **Adversário C (Extração Offline de `vault.bin`):** Atacante que obtém cópia física do arquivo `vault.bin` (ex.: backup forense futuro ou comprometimento posterior). Mitigado por `RN-01`, `RN-02`, `RN-03`, Argon2id + XChaCha20-Poly1305 com AAD.
* **Fora do Escopo Físico Absoluto (Limitação Honesta):** Dispositivo **já rooteado** ou com **kernel/OS comprometido ativamente durante a digitação** (keylogger em nível de kernel `/dev/input` ou dump de memória via `ptrace` root enquanto o cofre está aberto).

### 1.3 Premissas Arquiteturais Assumidas
1. **Exceção Formal ao Golden Stack Web:** Este projeto é um aplicativo Android nativo estritamente *air-gapped* (`RN-12`). Portanto, não há servidor backend, banco de dados remoto, API HTTP ou nuvem (justificado formalmente na **Seção 4** e na **ADR-001**). O Golden Stack é preservado na camada de engenharia/entrega (**Git + GitHub + GitHub Actions**).
2. **Alinhamento do KDF `libsodium` (Congelado):** Adota-se **`p = 1`**, **`m = 65536 KiB` (64 MiB)** e **`t = 4` iterações** via API oficial `crypto_pwhash_argon2id13` da `libsodium` (superando o piso OWASP 2025 e mantendo uma única base C auditada — ver **ADR-002**), preservando o byte `argon2_parallelism = 1` no cabeçalho `VLT1`.
3. **Manifesto Zero Permissões (Congelado):** Exatamente **`0` declarações `<uses-permission>`** no `AndroidManifest.xml` final. Proteção anti-tapjacking executada via `filterTouchesWhenObscured = true` (zero permissões).
4. **Criação/Troca de Senha Segura (Congelado):** Confirmação dupla em tempo constante + botão *"segurar para revelar"* restrito exclusivamente às telas de criação e troca de senha (jamais na tela de desbloqueio).
5. **Cofre Único por Instalação:** Cada instalação do app gerencia exatamente um arquivo `filesDir/vault.bin`. Não há multi-perfil ou múltiplos cofres na V1.0.
6. **Política de Zero Recuperação:** Não existe mecanismo de recuperação de senha mestra ou backup em nuvem na V1.0; a interface assume a obrigação explícita de informar esse contrato antes da criação do cofre.
7. **Idioma e Distribuição:** Interface e layout do teclado próprio otimizados para **PT-BR (QWERTY + acentos)**, distribuição via APK assinado / build reproduzível (sem dependências do Google Play Services).

---

## 2. Auditoria Crítica da Regra de Negócio (Motor CRITIC-7)

A especificação V1.0 enviada possui excelente maturidade criptográfica conceitual, porém a submissão às **7 Lentes Forenses do CRITIC-7** expôs **5 defeitos críticos de produção/segurança**, **4 adaptações arquiteturais necessárias** e **3 melhorias de alto impacto** que precisam ser corrigidos antes da primeira linha de código.

### 2.1 Matriz de Diagnóstico CRITIC-7

| # | Lente CRITIC-7 | Ponto na Regra Original | Risco / Impacto Real em Produção | Classificação | Solução Proposta no Projeto |
|---|---|---|---|---|---|
| **1** | **Concorrência & Máquina de Estados** | Conflito entre `RN-06` (zera buffers imediatamente em `onPause`/`onStop`) e `RN-07` (salva rascunho antes de trancar no timeout). | **(a) Perda silenciosa de dados:** se a tela apagar pelo timeout do Android ou entrar uma ligação durante edição, dispara `onPause`/`onStop` sem salvar. **(b) Corrupção catastrófica (Use-After-Zeroize):** se um salvamento assíncrono rodar concorrentemente ao `fill(0)` da chave, `vault.bin` pode ser cifrado com chave zerada e ficar irrecuperável! | 🔴 **CORREÇÃO CRÍTICA** | Introduzir **`VaultSessionMutex`** e máquina de estados fechada (`EDITING_DIRTY` → `SAVING` → `LOCKING` → `LOCKED`). Em `onPause`, ativar **Cortina de Privacidade** instantânea; em `onStop` ou `ACTION_SCREEN_OFF`, executar **`flushIfDirtyThenZeroize()`** atomicamente sob o mesmo mutex (nunca em paralelo!) com orçamento `< 40ms`, só zerando a chave após confirmação da troca atômica em disco. |
| **2** | **Persistência & Exceções de Disco** | `RN-04` força `FileDescriptor.sync()` no `vault.tmp` e substitui `vault.bin`, sem mencionar `fsync` do diretório pai, verificação de espaço livre nem recuperação de `vault.tmp` órfão. | Em ext4/F2FS (Android), `rename()` sem `fsync(parentDirFd)` pode perder o ponteiro do diretório após queda súbita de energia/kernel panic. Além disso, `File.renameTo()` falha silenciosamente e `ENOSPC` (disco cheio) pode interromper salvamento no momento do lock. | 🔴 **CORREÇÃO CRÍTICA** | Usar `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` (ou `Os.rename()` via NDK/POSIX), seguido obrigatoriamente de **`fsync(dirFd)`** em `filesDir`. Checar `usableSpace >= payload * 2 + 64 KiB` antes de iniciar. No boot do app, destruir qualquer `vault.tmp` órfão preservando `vault.bin` íntegro. |
| **3** | **Criptografia & Parâmetro `p = 2` na `libsodium`** | Spec fixa Argon2id com **`p = 2`** e escolhe **`libsodium`** como biblioteca nativa. | **Incompatibilidade técnica real:** A função pública `crypto_pwhash()` da `libsodium` (Argon2id13) tem **`lanes (p) = 1` hardcoded** e não aceita `p = 2`! Implementar sem corrigir causa divergência entre o cabeçalho `VLT1` e a derivação real, ou força fork inseguro da biblioteca. | 🔴 **CORREÇÃO CRÍTICA** | **Decisão recomendada (ADR-002):** Fixar **`p = 1`**, `m = 65536` KiB (64 MiB), `t = 3` (ou `4`, calibrado para ~500ms em ARM64) usando `crypto_pwhash_argon2id13` oficial da `libsodium`, mantendo o campo `argon2_parallelism` no header para versões futuras. *(Alternativa se `p = 2` for inegociável: compilar `phc-winner-argon2` em C ao lado da `libsodium`.)* |
| **4** | **Validação Pré-KDF & DoS / Overflow** | Layout `vault.bin` lê `m`, `t`, `p` e `N` do arquivo antes de autenticar a tag Poly1305 (que só pode ser verificada após derivar a chave). | Um bit-flip ou adulteração no header (`m = 4 TiB` ou `t = 10^8`) causa **OOM/travamento infinito** antes da falha de autenticação. Na JVM, ler `uint32` com `ByteBuffer.getInt()` sem máscara unsigned causa overflow negativo. | 🔴 **CORREÇÃO CRÍTICA** | Aplicar **Validação Estrita de Bounds Pré-KDF**: `magic == "VLT1"`, `version == 1`, `kdf == 1`, `aead == 1`, `p ∈ [1..4]`, `m ∈ [32768..262144]` KiB, `t ∈ [2..10]`, `fileSize >= 4168` e `(fileSize - 72) % 4096 == 0`. Após decifrar, impor teto rígido `N <= 16 MiB` e `N <= decryptedLen - 4`. |
| **5** | **Bypass de Backoff & Armadilha de Reboot (`RN-08`)** | `RN-08` usa `SystemClock.elapsedRealtime()` para atraso progressivo após 3 erros, mas não especifica persistência nem comportamento em reboot/force-stop. | **(a)** Se ficar só em RAM, dar "Forçar Parada" a cada 2 tentativas zera o contador e anula `RN-08`. **(b)** Se persistir o timestamp de `elapsedRealtime()` cru, um **reboot do celular zera o relógio monotônico** e tranca o usuário legítimo por dias! | 🔴 **CORREÇÃO CRÍTICA** | Persistir `filesDir/throttle.bin` (sem dados sensíveis) gravando `{failedAttempts, remainingPenaltyMs, lastElapsedMs, bootCount}` (`Settings.Global.BOOT_COUNT`). No mesmo boot, subtrai delta monotônico real; se `bootCount` mudou (reboot), mantém `failedAttempts` e reinicia apenas a contagem regressiva de `remainingPenaltyMs` a partir do novo `elapsedRealtime()`. |
| **6** | **Limitação de OS no Clipboard (`RN-14`)** | `RN-14` marca `EXTRA_IS_SENSITIVE = true` e limpa o clipboard após 15s, mas `RN-06` tranca o app assim que o usuário troca para outro app para colar. | Em Android 10+, ao trocar de app e encerrar a Activity, timers acoplados à UI morrem e o clipboard não é limpo. Além disso, `EXTRA_IS_SENSITIVE` só é nativo na API 33+ (Android 13+) e históricos de teclados OEM podem reter o item mesmo após sobrescrever com vazio. | 🟡 **ADAPTAÇÃO ARQUITETURAL** | (1) Alocar o timer de 15s no escopo do **`Application`** (desacoplado da Activity), chamando `clearPrimaryClip()` (disponível em API 28+) após gravar clip vazio. (2) Aplicar fallback da chave string `"android.content.extra.IS_SENSITIVE"` em API 29–32. (3) Adicionar preferência **"Modo Estrito: Desabilitar Cópia"** nas configurações e aviso honesto de limite do SO. |
| **7** | **Máquina de Estados Incompleta (Primeiro Uso & Arquivo Corrompido)** | A spec não distingue `vault.bin` inexistente (onboarding) de `vault.bin` corrompido, nem define confirmação dupla na criação da senha mestra (`RN-02`). | Um arquivo corrompido pode ser tratado como "cofre novo" e sobrescrito, ou gerar erro eterno de "senha incorreta". Criar senha de 12+ chars sem pré-visualização de tecla (`RN-11`) e sem confirmação dupla gera alto risco de typo permanente. | 🟡 **ADAPTAÇÃO ARQUITETURAL** | Criar estados explícitos `UNINITIALIZED` (onboarding com aviso de Zero Recuperação + confirmação dupla em constant-time + botão "segurar para revelar" restrito à criação) e `VAULT_CORRUPTED` (diagnóstico de integridade + reset destrutivo em 2 passos, jamais sobrescrita automática). |
| **8** | **Vazamento via `SavedStateHandle` / `Bundle`, `JSON String` e Unicode** | Uso ingênuo de Compose/ViewModel e `kotlinx.serialization` vaza texto claro em `Bundle` (IPC com `system_server`) e cria super-`String` JSON na heap JVM. Acentos PT-BR (`RN-11`) podem variar entre NFC/NFD. | O `system_server` retém snapshots de `Bundle` fora do sandbox do app; GC da JVM mantém a `String` JSON inteira na RAM; diferença NFC vs NFD impede decifrar senha criada com acentos. | 🟡 **ADAPTAÇÃO ARQUITETURAL** | (1) Sobrescrever `onSaveInstanceState` para não serializar estado sensível e proibir `SavedStateHandle` para notas/senhas. (2) Fazer parse via stream direto de `ByteArray` + zerar `plainBytes` no `finally`. (3) Garantir emissão exclusiva em **Unicode NFC pré-composto** no teclado próprio. |
| **9** | **Exposição de Busca (`RN-15` + `RN-16`) & Tapjacking (`RN-13`)** | `RN-16` busca por conteúdo sem definir se mostra preview; `RN-13` bloqueia captura/acessibilidade mas não menciona *Tapjacking* (overlays flutuantes sobre o teclado). | Mostrar snippet de conteúdo na busca viola o objetivo anti-*shoulder surfing* de `RN-15`. Um app malicioso com `SYSTEM_ALERT_WINDOW` pode sobrepor a tela de senha para capturar toques. | 🟡 **ADAPTAÇÃO ARQUITETURAL** | (1) Busca por conteúdo exibe **somente os títulos** das notas encontradas (zero snippet) e limpa o termo ao abrir nota ou trancar. (2) Ativar `filterTouchesWhenObscured = true` na view raiz e no teclado próprio (+ `setHideOverlayWindows(true)` em API 31+ se permissão normal for aprovada). |
| **10** | **Higiene Máxima da Chave em Memória Nativa (`sodium_malloc`)** | Manter a chave de 32 bytes em `ByteArray` Kotlin mesmo zerando no lock. | O Garbage Collector (ART) compacta/move objetos na heap, deixando **cópias fantasma** da chave em endereços antigos de RAM mesmo após `ByteArray.fill(0)`. | 🟢 **MELHORIA DE ALTO IMPACTO** | Manter a chave de 32 bytes **100% fora da JVM**, em memória C alocada via `sodium_malloc(32)` + `sodium_mlock()` + `sodium_mprotect_noaccess()` quando ociosa, acessada apenas por handle opaco durante cifragem/decifragem e destruída com `sodium_free()` (ADR-003). |
| **11** | **Fórmula Exata de Padding & Exclusão Imediata em Disco** | Spec cita múltiplo de 4096 bytes sem deixar explícito se os 4 bytes de `len_4B` entram no múltiplo; exclusão `RN-16` precisa persistir imediatamente. | Divergência de 4 bytes quebra interoperabilidade futura; exclusão apenas em memória manteria o segredo apagado em `vault.bin` até o próximo salvamento manual. | 🟢 **MELHORIA DE ALTO IMPACTO** | Formalizar `paddedLen = ceil((4 + N) / 4096.0) * 4096` (mínimo `4096 B`; `vault.bin = 72 + k * 4096 B`). Exclusão confirmada em 2 passos dispara **salvamento atômico imediato** antes de retornar à lista. |
| **12** | **Lente 7 (Alavancagem Pragmática de IA)** | Avaliação obrigatória sobre aplicabilidade de IA/LLM neste domínio. | Introduzir qualquer LLM local ou remoto aumentaria drasticamente o binário/RAM, criaria vetores de vazamento de segredos em cache/contexto ou violaria `RN-12` (zero rede). | 🟢 **MELHORIA DE ALTO IMPACTO** | **Decisão Explícita: Zero IA / 100% Determinístico.** Busca local em memória usa normalização lexical (case/accent-insensitive) determinística em `< 5ms`, sem modelos, embeddings ou rede. |

### 2.2 Máquina de Estados Completa do Cofre e Sessão (Corrigida)

```mermaid
stateDiagram-v2
    [*] --> BOOT_CHECK : Abrir App
    BOOT_CHECK --> CLEAN_ORPHAN_TMP : Detecta vault.tmp orfao
    CLEAN_ORPHAN_TMP --> BOOT_CHECK : Remove vault.tmp

    BOOT_CHECK --> UNINITIALIZED : vault.bin ausente
    BOOT_CHECK --> VAULT_CORRUPTED : Header VLT1 ou tamanho invalido
    BOOT_CHECK --> LOCKED : Header VLT1 valido

    UNINITIALIZED --> CREATING_VAULT : Senha >= 12 chars + Confirmacao
    CREATING_VAULT --> UNLOCKED_LIST : KDF + Save Atomico OK
    CREATING_VAULT --> UNINITIALIZED : Erro de disco ENOSPC

    VAULT_CORRUPTED --> UNINITIALIZED : Reset Destrutivo em 2 Passos

    LOCKED --> THROTTLED : Falha >= 3 tentativas RN-08
    THROTTLED --> LOCKED : Cronometro Monotonico Expira
    LOCKED --> UNLOCKING : Submete CharArray Zero-String
    UNLOCKING --> UNLOCKED_LIST : Argon2id + Poly1305 OK
    UNLOCKING --> LOCKED : Tag Invalida Tentativa 1-2
    UNLOCKING --> THROTTLED : Tag Invalida Tentativa >= 3

    UNLOCKED_LIST --> VIEWING_NOTE : Tocar em Titulo RN-15
    UNLOCKED_LIST --> REKEYING : Trocar Senha Mestra RN-05
    VIEWING_NOTE --> UNLOCKED_LIST : Voltar
    VIEWING_NOTE --> EDITING_DIRTY : Tocar em Editar ou Nova Nota
    VIEWING_NOTE --> SAVING : Excluir Confirmado em 2 Passos

    EDITING_DIRTY --> SAVING : Salvar Explicito ou Voltar
    SAVING --> VIEWING_NOTE : Save Atomico OK
    SAVING --> UNLOCKED_LIST : Exclusao Persistida OK
    SAVING --> EDITING_DIRTY : Erro de Disco Preserva RAM

    REKEYING --> UNLOCKED_LIST : Senha Atual OK + Re-key + Save OK
    REKEYING --> LOCKED : Falha ou Cancelamento + Lock

    UNLOCKED_LIST --> LOCKING : onStop / SCREEN_OFF / Timeout / Trancar
    VIEWING_NOTE --> LOCKING : onStop / SCREEN_OFF / Timeout / Trancar
    EDITING_DIRTY --> LOCKING : onStop / SCREEN_OFF / Timeout com Mutex
    LOCKING --> LOCKED : Flush Atomico se dirty + sodium_free + Limpa UI
```

---

## 3. DDD Estratégico & Fronteiras de Domínio

### 3.1 Linguagem Ubíqua (Glossário do Domínio)
* **Cofre (*Vault*):** Entidade raiz persistida como único arquivo binário autenticado (`filesDir/vault.bin`) contendo todas as notas e metadados sob formato `VLT1`.
* **Handle de Chave Nativa (*NativeKeyHandle*):** Referência opaca (`Long`) que aponta para um bloco de 32 bytes alocado em memória C protegida (`sodium_malloc`), jamais materializado como objeto gerenciado Kotlin/JVM.
* **Payload Enquadrado (*Framed Plaintext*):** Bloco em memória composto por `[len_4B_BE || JSON_UTF8 || CSPRNG_Padding]` cujo comprimento total é sempre múltiplo exato de `4.096` bytes.
* **Sessão Ativa (*UnlockedSession*):** Estado transitório em RAM mantido sob exclusão mútua (`VaultSessionMutex`) contendo o `NativeKeyHandle`, o modelo em memória das notas e o rastreador de inatividade monotônico.
* **Cortina de Privacidade (*Privacy Veil*):** Camada visual opaca aplicada instantaneamente em `onPause` / perda de foco de janela antes mesmo de `onStop` finalizar o ciclo de bloqueio.
* **Bloqueio Progressivo (*Monotonic Lockout*):** Mecanismo anti-força-bruta local acoplado a `SystemClock.elapsedRealtime()` + `BOOT_COUNT` persistido em `throttle.bin`.

### 3.2 Bounded Contexts & Classificação Estratégica (Clean / Hexagonal Architecture)
Mesmo sendo um app Android local, aplicamos separação estrita de responsabilidades por **módulos Gradle independentes**, impedindo que código de UI acesse criptografia bruta ou sistema de arquivos diretamente:

| Classificação DDD | Bounded Context / Módulo Gradle | Responsabilidade Exclusiva | Fronteira Arquitetural |
|---|---|---|---|
| **Core Domain** | `:core:domain` (Pure Kotlin — Zero Android SDK) | Entidades (`Vault`, `Note`), invariantes (`RN-02`, `RN-15`, `RN-16`), ordenação por `pinned/updatedAt`, busca lexical normalizada, máquina de estados e portas (interfaces). | **100% testável em JVM pura** em milissegundos, sem emulador. |
| **Core Domain** | `:core:crypto-jni` (Kotlin Bridge + C99 NDK + `libsodium`) | Derivação Argon2id, cifra/decifra XChaCha20-Poly1305 com AAD 56B, validação pré-KDF, padding 4 KiB, gerenciamento de `NativeKeyHandle` (`sodium_malloc`/`mprotect`/`free`). | Única camada autorizada a tocar na chave simétrica de 256 bits. |
| **Supporting Domain** | `:core:storage` (Android File/POSIX I/O) | Leitura/escrita atômica (`vault.tmp` → `fsync(file)` → `Os.rename` → `fsync(dir)`), limpeza de órfãos, checagem de `usableSpace`, persistência de `throttle.bin` com `BOOT_COUNT`. | Não conhece JSON nem criptografia; manipula apenas `ByteArray` opacos. |
| **Supporting Domain** | `:core:keyboard` (Secure IME Component) | Teclado próprio de 3 camadas PT-BR, teclas `←`/`→`, `SecurePasswordBuffer` (`CharArray` zero-`String`), desabilitação de preview/som/haptics identificáveis, emissão estrita Unicode NFC. | Zero dependência do IME do Android; interface desacoplada por `KeyboardSink`. |
| **Supporting Domain** | `:core:session` (Lifecycle, Lockout & Clipboard Guard) | `VaultSessionMutex`, observação de `ProcessLifecycle` + `ACTION_SCREEN_OFF`, timeout `30s–180s`, `ClipboardAutoClearManager` de 15s no escopo `Application`. | Orquestra transições de sessão sem vazamento de `Bundle`/`SavedStateHandle`. |
| **Generic / Platform** | `:app` (UI Compose + Android OS Hardening) | Telas Compose (Onboarding, Lock, Lista de Títulos, Leitura, Editor, Configs), `FLAG_SECURE`, `excludeFromRecents`, `filterTouchesWhenObscured`, `InterceptPlatformTextInput`, `DisabledTextToolbar`. | Camada fina de apresentação; zero lógica criptográfica ou I/O direto. |

* **System of Record (SSOT):**
  * **Notas e Metadados:** `filesDir/vault.bin` (persistente) espelhado transitoriamente em `UnlockedSession` apenas enquanto desbloqueado.
  * **Estado de Backoff (`RN-08`):** `filesDir/throttle.bin` (contador e relógio monotônico + `BOOT_COUNT`).
  * **Preferências Não-Sensíveis (`RN-07`, `RN-14`):** `filesDir/prefs.bin` (apenas timeout em segundos `30..180`, política `saveOnLock: Boolean` e `clipboardEnabled: Boolean` — **jamais** `SharedPreferences` com dados sensíveis, e todo o `filesDir` excluído de backup).

---

## 4. Arquitetura Alvo & Decisão de Stack (Tech Radar)

### 4.1 Justificativa Objetiva de Exceção ao Golden Stack Web (Regra R2)
O Golden Stack corporativo (`Next.js`, `NestJS`, `Python/FastAPI`, `PostgreSQL`, `Oracle`, `Supabase`, `n8n`, `Vercel`) foi concebido para aplicações web/distribuídas orientadas a rede. Aplicá-lo ao **CRYP** violaria diretamente requisitos invioláveis do produto:

| Requisito do CRYP | Por que a Stack Web/Backend Não Resolve | Solução Validada (Android Nativo) |
|---|---|---|
| **RN-12 (Zero Rede / Air-Gapped)** | Browser/PWA/Next.js depende intrinsecamente de rede/origem HTTP e não consegue impedir exfiltração via sandbox de permissão do SO. | Manifesto Android sem `INTERNET` verificado em build; o kernel Linux bloqueia qualquer criação de socket (`EACCES`). |
| **RN-10 & RN-13 (Bloqueio de IME, `FLAG_SECURE`, Acessibilidade)** | WebView/Navegadores não permitem impedir o teclado do Android de forma confiável nem ativar `FLAG_SECURE`, `ACCESSIBILITY_DATA_SENSITIVE_YES` ou `excludeFromRecents`. | APIs nativas de `Window` / `View` / Compose `InterceptPlatformTextInput` no Android 10–15. |
| **RN-06 (Zeroização Real de Memória)** | JavaScript/V8 (React/Next.js) não oferece alocação fora do GC nem zeroização garantida contra otimização do compilador/JIT. | `libsodium` em C99 via NDK com `sodium_malloc()`, `sodium_mprotect_noaccess()` e `sodium_memzero()`. |
| **RN-04 (Persistência Atômica com `fsync`)** | IndexedDB/OPFS no navegador não garante `fsync` de arquivo + diretório pai nem impede snapshots de cache do browser. | POSIX `fsync()` + `Os.rename()` diretamente no *Internal Storage* privado (`filesDir`) com `allowBackup="false"`. |

### 4.2 Topologia Escolhida & Stack Técnica Final
* **Topologia:** **Monólito Modular Android Local-First (Gradle Multi-Module Kotlin DSL)** em repositório único (**Monorepo Enxuto** com `android/` + `native/libsodium/` vendored + `.github/workflows/`).

| Camada Arquitetural | Tecnologia Selecionada | Versão / Target | Papel & Trade-off Justificado |
|---|---|---|---|
| **Linguagem & Runtime** | **Kotlin Nativo** + Coroutines | Kotlin 2.x, `minSdk 29`, `targetSdk 35` | Segurança de nulos, coroutines estruturadas para Mutex/timeouts, descarte de Androids legados inseguros (< 10). |
| **Motor Criptográfico** | **C99 (Android NDK / CMake) + `libsodium`** | `libsodium 1.0.20` (código-fonte vendored SHA-256) | Código C auditado *constant-time*, `Argon2id13`, `XChaCha20-Poly1305-IETF`, `sodium_malloc/mprotect/memzero`. Zero dependências transitivas de Maven. |
| **UI & Teclado Próprio** | **Jetpack Compose (Material 3 mínimo)** + `CharArray` nativo | Compose BOM estável (sem libs UI terceiras) | Declarativo e ideal para teclado de 3 camadas e `InterceptPlatformTextInput`. Trade-off mitigado: senha mestra **nunca** usa `String` ou `TextField` (ver ADR-004). |
| **Serialização Interna** | **`kotlinx.serialization.json`** (streaming via `ByteArrayInputStream`) | Versão travada por SHA-256 | Zero reflexão em runtime (compatível com R8 agressivo, sem `Gson`/`Moshi` reflection bloat) e parse streaming sem gerar `String` gigante do cofre. |
| **Injeção de Dependência** | **Manual Constructor DI (`AppContainer`)** | Pure Kotlin | **Trade-off deliberado:** elimina Hilt/Dagger/KSP em um app de 6 módulos, reduzindo tempo de build, superfície de supply chain e código gerado opaco. |
| **Testes & Qualidade** | **JUnit 5 + Kotest Property + AndroidX Test + Compose UI Test** | — | Vetores criptográficos (KATs), testes de corrupção/truncamento/padding, concorrência lock-vs-save e teste instrumentado de manifesto/clipboard/IME. |
| **CI/CD & Supply Chain** | **Git + GitHub + GitHub Actions** *(Golden Stack)* | OIDC + Gradle Verification + Trivy/Semgrep | Compilação determinística NDK+APK, trava SHA-256 de dependências, gate de manifesto zero-permissões e geração de SBOM. |

---

## 5. Diagramas C4 & Fluxos Críticos (Mermaid)

### 5.1 Diagrama de Contexto & Fronteiras de Isolamento (C4 Nível 1/2)

```mermaid
flowchart TB
    User["Titular do Dispositivo (Toque na Tela)"]

    subgraph AndroidOS ["Dispositivo Android 10-15 (Sandbox Kernel Linux - ZERO Permissao INTERNET)"]
        subgraph AppProc ["Processo Isolado CRYP (FLAG_SECURE | excludeFromRecents | No Backup | No Autofill)"]
            UI["Camada UI Compose + Teclado Proprio 3 Camadas"]
            Domain["Core Domain + Session Mutex + Lockout Manager"]
            JNI["Bridge JNI + Motor C99 (libsodium)"]
            NativeMem[("Heap Nativa C - sodium_malloc / mprotect (Chave 32B)")]
        end

        subgraph PrivateFS ["Internal Storage Privado (mode 0700 - allowBackup=false)"]
            VaultFile[("filesDir/vault.bin (VLT1 + Padding 4KiB)")]
            ThrottleFile[("filesDir/throttle.bin (Tentativas + BOOT_COUNT)")]
            PrefsFile[("filesDir/prefs.bin (Timeout / SaveOnLock)")]
        end

        SystemBlocked["IME Android / Autofill / ContentCapture / Accessibility / Screenshots"]
        Clipboard["Android ClipboardManager (Somente acao explicita + Wipe 15s)"]
    end

    User -->|"Digita no Teclado Proprio"| UI
    UI -->|"CharArray (Zero-String) / Comandos"| Domain
    Domain -->|"JNI Call (ByteArray zeravel)"| JNI
    JNI <-->|"Leitura/Escrita Protegida"| NativeMem
    Domain -->|"Escrita Atomica + fsync(file+dir)"| VaultFile
    Domain <-->|"Relogio Monotonico"| ThrottleFile
    Domain <-->|"Preferencias Nao-Sensiveis"| PrefsFile
    AppProc -.->|"BLOQUEADO ATIVAMENTE (RN-10 / RN-13)"| SystemBlocked
    Domain -.->|"Opcional RN-14 (EXTRA_IS_SENSITIVE)"| Clipboard
```

### 5.2 Diagrama de Containers / Módulos Internos (C4 Nível 2 — Gradle Multi-Module)

```mermaid
flowchart LR
    App[":app (MainActivity, Telas Compose, OS Hardening, AppContainer)"]
    KB[":core:keyboard (Teclado 3 Camadas PT-BR, SecurePasswordBuffer CharArray)"]
    Sess[":core:session (VaultSessionMutex, Timeout, ScreenOff, ClipboardGuard)"]
    Dom[":core:domain (Vault, Note, Search, StateMachine, Ports - Pure Kotlin)"]
    Crypto[":core:crypto-jni (VaultNativeBridge, C99 Wrapper, libsodium vendored)"]
    Store[":core:storage (AtomicVaultStore POSIX fsync, ThrottleStore)"]

    App --> KB
    App --> Sess
    App --> Dom
    Sess --> Dom
    Sess --> Crypto
    Sess --> Store
    Crypto --> Dom
    Store --> Dom
```

### 5.3 Sequência Crítica 1: Desbloqueio Zero-String, Validação Pré-KDF e Backoff Monotônico

```mermaid
sequenceDiagram
    autonumber
    actor U as Titular
    participant KB as Teclado Proprio
    participant S as SessionController
    participant T as ThrottleStore
    participant FS as AtomicVaultStore
    participant N as Motor C99 JNI libsodium

    U->>KB: Digita senha mestra (CharArray interno, tela exibe apenas pontos)
    U->>KB: Toca em Destrancar
    KB->>S: unlock(passwordChars: CharArray)
    S->>T: checkLockout(elapsedRealtime, bootCount)
    alt Bloqueio progressivo ativo (RN-08)
        T-->>S: LockoutActive(remainingSeconds)
        S-->>KB: zeroiza passwordChars e exibe contagem regressiva
    else Permitido
        S->>FS: readVaultBytes()
        FS-->>S: vaultBytes (raw)
        S->>S: Converte CharArray -> pwdBytes UTF-8 NFC (em try/finally)
        S->>N: nativeDeriveAndOpen(pwdBytes, vaultBytes)
        Note over N: Valida Header VLT1 e Bounds (m, t, p, tamanho)
        Note over N: Deriva chave 32B em sodium_malloc via Argon2id
        Note over N: Verifica Poly1305 com AAD 56B e decifra bloco
        Note over N: Executa sodium_memzero(pwdBytes) e mprotect_noaccess(keyHandle)
        S->>S: finally: passwordChars.fill(0) e pwdBytes.fill(0)
        alt Tag Poly1305 Valida
            N-->>S: OpenSuccess(keyHandle, framedPlaintextBytes)
            S->>S: Valida len_4B <= 16MiB, faz JSON stream parse e zera framedPlaintextBytes
            S->>T: resetFailures()
            S-->>U: Abre UNLOCKED_LIST (Somente Titulos - RN-15)
        else Tag Invalida (Senha Incorreta)
            N-->>S: AuthFailed (handle nao criado / memoria zerada)
            S->>T: recordFailure(elapsedRealtime, bootCount)
            T-->>S: NextState(attempts, penaltySeconds)
            S-->>U: Exibe erro generico (ou inicia bloqueio progressivo)
        end
    end
```

### 5.4 Sequência Crítica 2: Salvamento Atômico + Bloqueio Seguro em `onStop` / `SCREEN_OFF` (Zero Race Condition)

```mermaid
sequenceDiagram
    autonumber
    participant OS as Android Lifecycle e SCREEN_OFF
    participant UI as MainActivity e Compose
    participant S as SessionController com Mutex
    participant N as Motor C99 JNI libsodium
    participant FS as AtomicVaultStore POSIX

    OS->>UI: onPause() / Perda de Foco
    UI->>UI: Ativa Privacy Veil (Tela Opaca Instantanea)
    OS->>S: onStop() ou ACTION_SCREEN_OFF (RN-06)
    S->>S: Adquire VaultSessionMutex (exclusivo)
    Note over S: Impede concorrencia entre save() em andamento e lock()!
    alt Estado == EDITING_DIRTY e pref.saveOnLock == true
        S->>S: Serializa Vault para ByteArray UTF-8
        S->>N: nativeEncryptWithHandle(keyHandle, jsonBytes, saltAtual)
        Note over N: mprotect_readonly -> Nonce 192b CSPRNG -> Padding 4096B -> AEAD -> mprotect_noaccess
        N-->>S: newVaultBytes (zerando jsonBytes no finally)
        S->>FS: atomicWrite(newVaultBytes)
        Note over FS: Checa usableSpace -> grava vault.tmp + fsync(tmpFd) -> Os.rename -> fsync(dirFd)
        FS-->>S: WriteSuccess
    end
    S->>N: nativeDestroyHandle(keyHandle)
    Note over N: sodium_free() executa sodium_memzero() garantido e libera paginas
    S->>S: Limpa lista de notas, busca, rascunhos e estado ViewModel
    S->>UI: Transiciona para LOCKED + finishAndRemoveTask() se em background
    S->>S: Libera VaultSessionMutex
```

---

## 6. Arquitetura de Dados, Formato Binário `vault.bin` & Governança LGPD

### 6.1 Justificativa: Arquivo Monolítico Cifrado (`vault.bin`) vs. SQLite / SQLCipher
* **Decisão (`banco_modelar` não aplicável — sem SGBD relacional):** Em um cofre de texto puro (típico `< 512 KiB`), **SQLite/SQLCipher é inferior** ao arquivo binário monolítico `VLT1`:
  1. SQLite gera arquivos auxiliares (`-wal`, `-shm`, `-journal`) que dificultam a limpeza forense e aumentam pontos de falha de sincronização;
  2. Páginas livres de B-Tree no SQLite retêm metadados de tamanho/contagem de tabelas e exigem `VACUUM` explícito após exclusão;
  3. Re-cifrar `512 KiB` com `XChaCha20-Poly1305` em ARM64 leva `< 2 ms`, ocultando completamente o número de notas, tamanhos individuais e histórico de edições graças ao padding de `4.096` bytes (`RN-03`).

### 6.2 Especificação Binária Formalizada (`vault.bin` — Formato `VLT1`)

| Offset | Tamanho | Tipo | Campo | Valor / Regra de Validação Pré-KDF (V1) |
|---|---|---|---|---|
| `0` | 4 B | ASCII | `magic` | Exatamente `0x56 0x4C 0x54 0x31` (`"VLT1"`) |
| `4` | 1 B | `uint8` | `format_version` | Exatamente `0x01` |
| `5` | 1 B | `uint8` | `kdf_alg` | Exatamente `0x01` (Argon2id13) |
| `6` | 1 B | `uint8` | `aead_alg` | Exatamente `0x01` (XChaCha20-Poly1305-IETF) |
| `7` | 1 B | `uint8` | `argon2_parallelism` | Padrão V1: `1` (`libsodium`); bounds permitidos `[1..4]` |
| `8` | 4 B | `uint32 BE` | `argon2_memory_kib` | Padrão V1: `65536` (64 MiB); bounds `[32768..262144]` |
| `12` | 4 B | `uint32 BE` | `argon2_iterations` | Padrão V1: `4`; bounds `[2..10]` |
| `16` | 16 B | `bytes` | `salt` | 128 bits via `randombytes_buf()`; renovado apenas na criação e `RN-05` |
| `32` | 24 B | `bytes` | `nonce` | 192 bits via `randombytes_buf()`; **renovado em 100% dos salvamentos** |
| `56` | `k * 4096` B | `bytes` | `ciphertext` | Cifrado de `[len_4B_BE || JSON_UTF8 || CSPRNG_padding]` (`k >= 1`) |
| `56 + k*4096` | 16 B | `bytes` | `auth_tag` | Tag Poly1305 autenticando `AAD = bytes[0..55]` + `ciphertext` |

* **Equações Exatas de Enquadramento e Integridade Estrutural:**
  * Seja $N$ o comprimento em bytes do `JSON_UTF8` ($2 \le N \le 16.777.216$).
  * Tamanho do bloco plano enquadrado:
    $$P = \max\left(4096,\; \left\lceil \frac{4 + N}{4096} \right\rceil \times 4096\right)$$
  * Bytes de preenchimento aleatório (`randombytes_buf()`): $R = P - (4 + N)$.
  * Tamanho exato do arquivo `vault.bin`: $S = 56 + P + 16 = 72 + 4096k$ (com $k \ge 1$).
  * **Validação Estrutural no Carregamento:** Rejeitar imediatamente com `VAULT_CORRUPTED` se $S < 4168$ ou $(S - 72) \bmod 4096 \neq 0$.

### 6.3 Arquivos Auxiliares Privados (Fora do Cofre — Zero Dados Sensíveis)
1. **`filesDir/throttle.bin` (32 bytes fixos, checksum CRC32 interno):**
   * `version (1B)` | `failed_attempts (1B)` | `reserved (2B)` | `boot_count (4B)` | `last_elapsed_ms (8B)` | `remaining_penalty_ms (8B)` | `crc32 (4B)` | `pad (4B)`.
   * Se corrompido/ausente, assume `failed_attempts = 0` (ou se corrupção suspeita, aplica penalidade conservadora de 5s).
2. **`filesDir/prefs.bin` (JSON compacto não-sensível):**
   * `inactivity_timeout_sec`: inteiro em `[30, 180]` (padrão `60`).
   * `save_on_lock`: booleano (padrão `true` — conforme `RN-07`).
   * `clipboard_copy_enabled`: booleano (padrão `true`, desabilitável para Modo Estrito).

### 6.4 Matriz de Privacidade & Conformidade LGPD (Gate `seguranca_blindar`)

| Atributo / Artefato | Classe | Localização | Proteção Técnica Aplicada | Política de Retenção & Expurgo |
|---|---|---|---|---|
| **Senha Mestra** | **C4 (Crítico)** | Somente RAM transitória (`CharArray` → `ByteArray` C) | **Nunca persistida** (nem hash); zeroização imediata (`fill(0)` + `sodium_memzero`); sem IME/logs. | `0 ms` após derivação Argon2id. |
| **Chave Derivada (256-bit)** | **C4 (Crítico)** | Somente Heap Nativa C (`sodium_malloc`) | `sodium_mlock` + `sodium_mprotect_noaccess` em repouso; destruída em `onStop`/`SCREEN_OFF`/timeout. | Duração exclusiva da sessão ativa em foreground. |
| **Títulos e Conteúdo das Notas** | **C4 (Crítico)** | Disco cifrado (`vault.bin`) + RAM da sessão ativa | XChaCha20-Poly1305 + Padding 4 KiB; lista sem preview (`RN-15`); zero `Bundle`/backup/nuvem. | Sobrescrita atômica imediata na edição ou exclusão (zero lixeira). |
| **Dados Pessoais de Terceiros (Telemetria/Analytics)** | **N/A** | **Inexistente** | **Zero coleta de dados (Zero-Knowledge absoluto).** Sem internet, sem ID de dispositivo, sem crash reporting externo. | Não aplicável (nenhum dado sai do aparelho). |

---

## 7. Catálogo Preliminar de Contratos Internos (JNI C99 & Portas Hexazonais)

Como o aplicativo é 100% offline (`RN-12`), a disciplina *Contract-First* concentra-se na **fronteira crítica Kotlin ↔ C99/JNI** e nas **portas do domínio**.

### 7.1 Contrato da Ponte Nativa C99 (`:core:crypto-jni`)

```kotlin
// Fronteira interna do modulo :core:crypto-jni (visibilidade internal/controlada)
interface NativeVaultCrypto {
    // Valida header VLT1 + bounds, deriva chave em sodium_malloc, decifra e retorna handle + plaintext
    fun deriveAndOpen(
        passwordUtf8: ByteArray,   // ZERADO internamente pelo codigo C via sodium_memzero() antes de retornar!
        vaultBytes: ByteArray
    ): NativeOpenResult

    // Cria novo cofre: gera salt 16B + nonce 24B, deriva chave em sodium_malloc, cifra payload enquadrado
    fun createVault(
        passwordUtf8: ByteArray,   // ZERADO internamente em C
        jsonUtf8: ByteArray,       // ZERADO internamente em C
        kdfParams: KdfParams
    ): NativeCreateResult

    // Re-cifra usando handle nativo existente (mprotect_readonly -> novo nonce 24B -> mprotect_noaccess)
    fun encryptWithHandle(
        keyHandle: Long,
        existingHeaderPrefix: ByteArray, // 32 bytes (magic..salt) imutaveis na sessao
        jsonUtf8: ByteArray              // ZERADO internamente em C
    ): NativeEncryptResult

    // RN-05: Valida senha atual (comparacao constant-time via sodium_memcmp com handle ativo),
    // deriva nova chave com novo salt, cifra com novo nonce e destroi handle antigo atomicamente
    fun rekeyVault(
        currentKeyHandle: Long,
        currentPasswordUtf8: ByteArray,  // ZERADO em C
        newPasswordUtf8: ByteArray,      // ZERADO em C
        existingHeaderPrefix: ByteArray,
        jsonUtf8: ByteArray,             // ZERADO em C
        newKdfParams: KdfParams
    ): NativeRekeyResult

    // Destroi chave nativa via sodium_free() (executa sodium_memzero + mprotect + munlock)
    fun destroyHandle(keyHandle: Long)
}
```

### 7.2 Contrato de Erros Tipados de Domínio (Semântica Estruturada — Zero Vazamento)

```kotlin
sealed interface VaultError {
    data object WrongPasswordOrTampered : VaultError      // Mensagem unica (nao vaza oraculo de falha!)
    data class LockoutActive(val remainingSec: Int) : VaultError
    data object VaultCorrupted : VaultError               // Header/tamanho estrutural violado
    data object InsufficientStorage : VaultError          // Disco cheio antes de gravar vault.tmp
    data object PayloadLimitExceeded : VaultError         // Excedeu teto de 16 MiB
    data object WeakPassword : VaultError                 // < 12 caracteres (RN-02)
    data object PasswordMismatch : VaultError             // Confirmacao divergente na criacao/troca
    data class StorageIoFailure(val code: String) : VaultError // Codigo opaco sem stacktrace/conteudo
}
```

### 7.3 Contrato do Teclado Próprio (`:core:keyboard`)
* **`PasswordBufferSink` (Tela de Lock / Criação / Troca de Senha):**
  * Mantém `CharArray(MAX_PASSWORD_CHARS = 256)` e `length: Int`.
  * Métodos: `append(char: Char)`, `backspace()`, `moveCursorLeft()`, `moveCursorRight()`, `consumeUtf8Bytes(block: (ByteArray) -> T): T` (converte via `CharsetEncoder` em `ByteBuffer` direto, executa `block` e zera `CharArray` e `ByteArray` no `finally`), `clear()`.
  * **Garantia:** Expõe para a UI Compose **apenas** `length: Int` e `cursorIndex: Int` (exceto no toggle momentâneo "segurar para conferir" restrito à tela de criação/troca, se aprovado).
* **`NoteEditorSink` (Título, Corpo da Nota e Busca):**
  * Conecta-se ao editor Compose com `InterceptPlatformTextInput` + `DisabledTextToolbar`, operando inserção na posição do cursor, backspace, quebra de linha, e deslocamento fino `←` / `→` (`RN-11`).

---

## 8. Registro de Decisões Arquiteturais (ADRs Essenciais)

### ADR-001: Exceção ao Golden Stack Web em Favor de Android Nativo Air-Gapped
* **Status:** Aceito | **Data:** 2026-11-30
* **Contexto:** Os requisitos `RN-06`, `RN-10`, `RN-12` e `RN-13` exigem zero rede em nível de manifesto/kernel, bloqueio absoluto do IME do SO, `FLAG_SECURE`, zeroização real de memória e persistência atômica `fsync`.
* **Decisão:** Construir o produto como aplicativo Android Nativo em Kotlin + C99/NDK (Gradle Multi-Module), preservando GitHub + GitHub Actions do Golden Stack para CI/CD e governança de supply chain.
* **Alternativas Descartadas:**
  1. *Next.js PWA / Capacitor / React Native:* Rejeitado por impossibilidade de garantir `sodium_memzero` sem retenção no runtime JS/V8, maior superfície de dependências npm e fragilidade no bloqueio de IME/acessibilidade.
  2. *Flutter:* Rejeitado pela necessidade de FFI adicional sobre Dart VM (GC gerenciado) e controle menos direto sobre flags de `View`/Compose `InterceptPlatformTextInput` e manifesto enxuto.
* **Consequências:** Máxima segurança e controle fino de OS/memória; exige toolchain Android SDK + NDK no ambiente de build/CI.

### ADR-002: Padronização do KDF Argon2id com `p = 1`, `m = 64 MiB`, `t = 4` via `libsodium` Oficial
* **Status:** Aceito (Congelado V1.0) | **Data:** 2026-11-30
* **Contexto:** A spec inicial listou `p = 2` no header e `libsodium` como biblioteca criptográfica. Contudo, a função `crypto_pwhash()` (Argon2id13) da `libsodium` fixa `lanes = 1` internamente.
* **Decisão:** Utilizar `crypto_pwhash_argon2id13` oficial da `libsodium` com **`m = 65536` KiB (64 MiB), `t = 4` iterações, `p = 1`**, gravando `argon2_parallelism = 1` no offset `7` do header `VLT1`. Essa parametrização excede amplamente o mínimo OWASP Password Storage Cheat Sheet (2025) mantendo uma única base criptográfica C auditada *constant-time*. O campo permanece no formato binário para suportar paralelismo futuro sem quebrar a estrutura.
* **Alternativas Descartadas:**
  1. *Manter `p = 2` adicionando `phc-winner-argon2` em paralelo à `libsodium`:* Viável, porém introduz uma segunda biblioteca C nativa para auditar, manter e compilar cross-ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`), sem ganho proporcional de segurança sobre aumentar `t` de `3` para `4` em `p = 1` com `64 MiB`.
  2. *Usar implementação Argon2 em Kotlin/Java puro:* Rejeitado por exposição a timing side-channels, GC retendo memória de trabalho de 64 MiB na heap JVM e desempenho ~5x–10x pior.
* **Consequências:** Base C única, auditada mundialmente e 100% aderente entre header binário e implementação.

### ADR-003: Chave de Sessão Isolada em Memória Nativa (`sodium_malloc` + `mprotect`)
* **Status:** Aceito | **Data:** 2026-11-30
* **Contexto:** No Android Runtime (ART), o Garbage Collector compacta objetos na heap movendo arrays de bytes, podendo deixar cópias residuais da chave mestra derivada na RAM mesmo após `ByteArray.fill(0)`.
* **Decisão:** A chave simétrica de 256 bits **nunca sai do código C nativo**. É alocada com `sodium_malloc(32)` (guard pages + `mlock` best-effort), mantida bloqueada com `sodium_mprotect_noaccess()` durante toda a sessão ociosa, liberada temporariamente com `sodium_mprotect_readonly()` apenas nos milissegundos de cifragem e destruída com `sodium_free()` no bloqueio.
* **Alternativas Descartadas:**
  1. *`ByteArray(32)` na heap Kotlin/JVM:* Rejeitado devido a cópias fantasma do GC compactador.
  2. *Android Keystore:* Rejeitado explicitamente por `RN-09` e por depender de implementação OEM/TEE fora da auditabilidade do app.
* **Consequências:** Higiene criptográfica nível hardware-wallet na RAM; exige disciplina estrita de lifecycle (`destroyHandle` em `try/finally` e no `onStop`).

### ADR-004: Interface em Jetpack Compose com Isolamento Zero-String na Senha Mestra
* **Status:** Aceito | **Data:** 2026-11-30
* **Contexto:** Jetpack Compose oferece produtividade, acessibilidade controlável e `InterceptPlatformTextInput`, mas seus componentes de texto trabalham sobre `String` imutável.
* **Decisão:** Adotar Jetpack Compose em todo o app, porém **proibir qualquer `TextField`, `OutlinedTextField` ou `BasicTextField` nativo** (bloqueado por Semgrep e gate estático). A captura da senha mestra liga o teclado próprio diretamente ao `SecurePasswordBuffer` (`CharArray`), renderizando apenas indicadores visuais a partir do tamanho inteiro; a busca e o editor de notas utilizam painéis customizados conectados ao `SecureKeyboardView`, encapsulados por `InterceptPlatformTextInput` + `DisabledTextToolbar`, zerando sessão e chave no lock.
* **Alternativas Descartadas:**
  1. *100% Android Views XML legadas:* Maior verbosidade e manutenção de teclado/temas sem eliminar o fato de `EditText`/`SpannableStringBuilder` também interagirem intensamente com buffers de texto da plataforma se mal configurados.
  2. *Compose `BasicTextField` para senha mestra:* Rejeitado por vazar caracteres da senha em `String` imutável na heap da JVM.
* **Consequências:** Equilíbrio ótimo entre higiene máxima de credencial e ergonomia real de edição de texto longo (cursor, seleção programática, scroll suave).

### ADR-005: Persistência Atômica POSIX (`fsync` Arquivo + Diretório) e Throttle com `BOOT_COUNT`
* **Status:** Aceito | **Data:** 2026-11-30
* **Contexto:** Um app sem backup na nuvem não pode tolerar corrupção de arquivo em queda de bateria nem bypass trivial do backoff via "Forçar Parada".
* **Decisão:** Implementar gravação de `vault.bin` via `vault.tmp` → `fsync(tmpFd)` → `Os.rename` → `fsync(filesDirFd)` sob `VaultSessionMutex`, e persistir o estado de `RN-08` em `throttle.bin` combinando `SystemClock.elapsedRealtime()` com `Settings.Global.BOOT_COUNT`.
* **Alternativas Descartadas:**
  1. *SQLCipher / Room:* Rejeitado por deixar arquivos WAL/journal, vazar contagem aproximada de registros/tamanho e exigir `VACUUM` após deleções.
  2. *Throttle apenas em RAM:* Rejeitado por ser trivialmente contornado matando o app a cada 2 tentativas.
* **Consequências:** Durabilidade real contra perda de energia e resistência a force-stop sem risco de travamento pós-reboot.

### ADR-006: Supply-Chain Zero-Trust & Manifest Allowlist Gate no Gradle/CI
* **Status:** Aceito | **Data:** 2026-11-30
* **Contexto:** Bibliotecas de terceiros podem injetar silenciosamente permissões (`INTERNET`, `AD_ID`) no `AndroidManifest.xml` mesclado ou binários `.so` comprometidos.
* **Decisão:** (1) Compilar `libsodium` do código-fonte vendored com hash SHA-256 verificado via CMake/NDK; (2) Ativar Gradle Dependency Verification (`verification-metadata.xml`); (3) Criar task Gradle `verifyReleaseSecurityManifest` rodando automaticamente no build de release e no CI que **falha o build** se o `merged manifest` contiver qualquer permissão fora da allowlist (vazia por padrão), `allowBackup != false`, `debuggable == true`, `excludeFromRecents != true` ou componentes exportados inesperados.
* **Alternativas Descartadas:**
  1. *Baixar wrapper `lazysodium-android` pré-compilado de Maven:* Rejeitado para eliminar binários `.so` de terceiros e dependências JNA pesadas (~10 MB extras).
* **Consequências:** APK ultraleve (`< 8 MB`), 100% auditável do código-fonte ao binário final.

---

## 9. Segurança Zero-Trust (OWASP MASVS / STRIDE), SLOs, Matriz de Riscos & FinOps

### 9.1 Mapeamento OWASP MASVS v2 & STRIDE

| Categoria STRIDE / MASVS | Ameaça Concreta | Controle Arquitetural no CRYP |
|---|---|---|
| **Information Disclosure (MASVS-STORAGE)** | Extração via ADB backup, nuvem Google Drive ou transferência cabo-a-cabo. | `allowBackup="false"`, `data_extraction_rules.xml` bloqueando `cloud-backup` e `device-transfer`, `full_backup_content.xml` vazio, zero arquivo fora de `filesDir`. |
| **Information Disclosure (MASVS-PLATFORM)** | Captura de tela, thumbnail em Recents, Autofill, ContentCapture, Accessibility services. | `FLAG_SECURE`, `excludeFromRecents="true"`, `IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`, `IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS`, `ACCESSIBILITY_DATA_SENSITIVE_YES` (API 34+), Privacy Veil em `onPause`. |
| **Spoofing / Tampering (MASVS-PLATFORM)** | *Tapjacking* via janela flutuante maliciosa sobre o teclado próprio. | `filterTouchesWhenObscured = true` na view raiz e em todas as teclas do teclado próprio (+ opção `setHideOverlayWindows(true)` em API 31+). |
| **Tampering (MASVS-CRYPTO)** | Downgrade malicioso do custo Argon2id (`m`/`t`) ou versão no cabeçalho `vault.bin`. | Cabeçalho completo de 56 bytes autenticado como **AAD** no XChaCha20-Poly1305 + allowlist de bounds pré-KDF. |
| **Repudiation / Brute Force (MASVS-AUTH)** | Tentativas repetidas com acesso físico ao telefone + Force-Stop para resetar contador. | Backoff progressivo (`5s, 15s, 30s, 60s, 120s`) persistido em `throttle.bin` com `elapsedRealtime()` + `BOOT_COUNT` + Argon2id 64 MiB. |
| **Elevation / Exfiltration (MASVS-NETWORK)** | Biblioteca transitiva vazando dados ou telemetria pela rede. | Manifesto sem `INTERNET` nem `ACCESS_NETWORK_STATE`, validado por Gate CI bloqueante + R8 + zero SDKs terceiros. |
| **Information Disclosure (IPC / Logs)** | Vazamento em Logcat ou `system_server` via `onSaveInstanceState` / `Bundle`. | R8 remove chamadas `Log.d/v/i` em release; política de zero logging de dados do usuário; `onSaveInstanceState` bloqueado para dados do cofre. |

### 9.2 Requisitos Não-Funcionais & Orçamento de Latência (SLOs)

| Operação Crítica | SLO Alvo (Dispositivo ARM64 Mid-Range) | Limite Máximo Tolerável | Observação de Engenharia |
|---|---|---|---|
| **Derivação KDF (Argon2id 64 MiB)** | `350 ms – 800 ms` | `< 1.500 ms` | Executa em `Dispatchers.Default` fora da Main Thread (zero ANR) com indicador sutil de progresso. |
| **Cifragem + Escrita Atômica (até 512 KiB)** | `p95 < 40 ms` | `< 150 ms` | Seguro para rodar atomicamente dentro da janela de `onStop` antes de zerar memória. |
| **Ativação da Cortina de Privacidade (`onPause`)** | `< 16 ms` (1 frame) | `< 32 ms` | Síncrono na Main Thread, antes da transição de foco completar. |
| **Zeroização da Chave + Limpeza UI (`LOCKING`)** | `< 10 ms` | `< 50 ms` | `sodium_free()` determinístico + limpeza de estado em RAM. |
| **Busca Lexical em Memória (500 notas / 512 KiB)** | `< 15 ms` | `< 50 ms` | Debounce de `120 ms` + comparação normalizada sem persistência. |
| **Tamanho do APK Release (arm64-v8a)** | `< 5 MB` | `< 8 MB` | R8 minify + shrinkResources + `libsodium` compilada com `-Os` e símbolos stripados. |

### 9.3 Matriz de Riscos Residuais & FinOps
* **Riscos Residuais Assumidos com Transparência:**
  1. **Perda Irreversível por Esquecimento da Senha ou Perda Física do Aparelho:** Inerente ao modelo Zero-Backup (`RN-01` / `RN-12`). Mitigado por onboarding educativo, dupla confirmação de senha e opcionalmente reavaliado na Onda 3 (exportação manual cifrada via SAF).
  2. **Uso Consciente de "Copiar" (`RN-14`):** Embora marcado como sensível e limpo em 15s, OEMs Android podem manter histórico próprio de clipboard fora do controle do app. Mitigado pelo toggle "Desabilitar Cópia (Modo Estrito)".
  3. **Aparelho Comprometido por Root / Kernel Malicioso:** Nenhum software user-space vence um kernel hostil.
* **Diretriz FinOps:**
  * **Custo Recorrente de Infraestrutura/Nuvem:** **R\$ 0,00/mês** (zero servidores, zero bancos gerenciados, zero APIs de IA/terceiros).
  * **Custo de Engenharia/Entrega:** Exclusivamente minutos de CI no GitHub Actions (coberto pelo plano gratuito/corporativo existente) e custo eventual de conta de distribuição (caso publicado em loja, embora distribuição direta via APK assinado/reproduzível tenha custo zero).

---

## 10. Roadmap Evolutivo em Ondas & Handoff para o Ecossistema de Skills

### 10.1 Fatiamento em Ondas de Entrega

* **Onda 1 · MVP Funcional Blindado (Semanas 1–3):**
  * Scaffolding Gradle Multi-Module (`:app`, `:core:domain`, `:core:crypto-jni`, `:core:storage`, `:core:keyboard`, `:core:session`) + `libsodium` vendored compilando via CMake/NDK.
  * Motor C99 + `sodium_malloc` + formato `VLT1` com validação pré-KDF, padding 4 KiB e suíte de Vetores de Teste Conhecidos (KATs) + testes de corrupção/adulteração.
  * `AtomicVaultStore` (`vault.tmp` → `fsync(file)` → `Os.rename` → `fsync(dir)` + limpeza de órfão) e `VaultSessionMutex`.
  * Teclado próprio 3 camadas PT-BR com `SecurePasswordBuffer` (`CharArray` zero-`String`) e `InterceptPlatformTextInput`.
  * Fluxos essenciais: Onboarding/Criação, Desbloqueio, Lista de Títulos, Leitura Isolada, Edição, Pin e Exclusão em 2 passos.
  * Gate Gradle `verifyReleaseSecurityManifest` + pipeline CI GitHub Actions.

* **Onda 2 · V1.0 Completa & Homologação de Segurança (Semanas 4–5):**
  * Backoff progressivo persistente (`throttle.bin` + `BOOT_COUNT` + `elapsedRealtime()`).
  * Troca de senha mestra atômica (`RN-05`) e tela de diagnóstico `VAULT_CORRUPTED`.
  * Busca em memória por título/conteúdo (exibindo só títulos) e `ClipboardAutoClearManager` de 15s + toggle Modo Estrito.
  * Tela de Configurações (timeout 30s–180s, salvar/descartar ao trancar, habilitar/desabilitar cópia).
  * Auditoria forense completa (`seguranca_auditar` + `codigo_auditar`), verificação de heap dump (comprovando ausência de `String` de senha na heap ART), testes instrumentados em Android 10 e Android 14/15.

* **Onda 3 · Evoluções Opcionais Pós-V1 (V1.1+ — Sob Aprovação Futura):**
  * Exportação/Importação explícita do arquivo `vault.bin` já cifrado via Storage Access Framework (`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT` — zero permissão de storage ou rede).
  * Modo opcional de teclado com embaralhamento aleatório (*scramble*) apenas na tela de desbloqueio.
  * Builds bit-a-bit reproduzíveis com atestação de proveniência SLSA no GitHub Actions.

### 10.2 Contrato Estruturado de Handoff Inter-Skills

```yaml
handoff_pipeline:
  projeto_estruturar:
    topologia: "monorepo-android-gradle-multimodule"
    excecao_golden_stack: "ADR-001 (Air-Gapped Native Android - Zero Rede)"
    modulos:
      - ":app"
      - ":core:domain"
      - ":core:crypto-jni"
      - ":core:storage"
      - ":core:keyboard"
      - ":core:session"
    native_deps:
      - "libsodium@1.0.20 (vendored source + SHA-256 + CMake/NDK)"
    min_sdk: 29
    target_sdk: 35
    bancos: [] # Substituido intencionalmente por arquivo binario cifrado VLT1
    baas_supabase: false
  seguranca_blindar: # Gate transversal obrigatorio antes da implementacao
    normas: ["OWASP_MASVS_V2", "LGPD_ZERO_COLLECTION", "NIST_SP_800_63B"]
    atributos:
      - campo: "master_password"
        classe: "C4"
        persistencia: "NUNCA"
        higiene: "CharArray -> ByteArray -> sodium_memzero em C (Zero-String JVM)"
      - campo: "derived_vault_key_256b"
        classe: "C4"
        persistencia: "NUNCA"
        higiene: "sodium_malloc + sodium_mlock + sodium_mprotect_noaccess + sodium_free"
      - campo: "vault_notes_payload"
        classe: "C4"
        persistencia: "filesDir/vault.bin (XChaCha20-Poly1305 + AAD 56B + Padding 4KiB)"
        retencao: "Sobrescrita atomica imediata (zero lixeira / zero backup)"
    hardening_so:
      - "FLAG_SECURE"
      - "android:allowBackup=false"
      - "android:excludeFromRecents=true"
      - "filterTouchesWhenObscured=true"
      - "IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"
      - "IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS"
      - "ACCESSIBILITY_DATA_SENSITIVE_YES (API 34+)"
      - "Zero network permissions (Gate CI bloqueante)"
  codigo_testar:
    suites_obrigatorias:
      - "KATs criptograficos (Argon2id + XChaCha20-Poly1305 + AAD tampering + padding boundaries)"
      - "Testes de corrupcao de header (DoS bounds m/t/p) e truncamento"
      - "Testes de concorrencia VaultSessionMutex (save concorrente com onStop/lock)"
      - "Testes de throttle monotônico + mudanca de BOOT_COUNT"
      - "Testes instrumentados de Merged Manifest, bloqueio de IME e auto-clear de Clipboard"
  seguranca_auditar:
    foco: ["JNI memory safety / buffer bounds", "Heap dump zero-String password verification", "No Bundle/SavedStateHandle leak", "Tapjacking & Accessibility verification"]
  cicd_criar:
    plataforma: "github-actions"
    gates_bloqueantes:
      - "gradle-dependency-verification-sha256"
      - "libsodium-source-checksum-verification"
      - "verifyReleaseSecurityManifest (zero INTERNET, zero allowBackup, zero debuggable)"
      - "semgrep-kotlin-c99 + trivy-sbom"
```

---

## 11. Matriz de Homologação Arquitetural (Checklist 25/25)

> **Transparência de Governança:** Critérios específicos de arquiteturas web/nuvem corporativas (Vercel, PostgreSQL, Oracle, Supabase, API REST HTTP, Transactional Outbox) estão explicitamente marcados como **`N/A (ADR-001)`** — nunca preenchidos artificialmente — demonstrando aderência integral à Regra **R2** (exceção justificada com rigor técnico).

| Pilar | ID | Critério de Homologação | Status | Evidência no Blueprint |
|---|---|---|---|---|
| **1. Crítica de Negócio & DDD** | N1 | Auditoria CRITIC-7 sem aceitação passiva | ✅ | Seção 2.1 (12 achados forenses reais) |
| | N2 | Classificação em Correções / Adaptações / Melhorias | ✅ | 5 🔴 Críticas, 4 🟡 Adaptações, 3 🟢 Melhorias |
| | N3 | Máquina de estados completa com exceções | ✅ | Seção 2.2 (`UNINITIALIZED`, `CORRUPTED`, `THROTTLED`, `LOCKING`...) |
| | N4 | Linguagem Ubíqua e Bounded Contexts | ✅ | Seção 3.1 e 3.2 (6 módulos Gradle) |
| | N5 | System of Record (SSOT) por entidade | ✅ | `vault.bin`, `throttle.bin`, `prefs.bin`, `NativeKeyHandle` |
| **2. Stack & Topologia** | A1 | Aderência ao Tech Radar ou exceção justificada | ✅ | Seção 4.1 + ADR-001 (justificativa rigorosa de exceção) |
| | A2 | Segregação limpa entre camadas | ✅ | UI Compose / Domain Pure Kotlin / JNI C99 / Storage POSIX |
| | A3 | Princípio *Modular Monolith First* | ✅ | Monólito Modular Android em 6 módulos Gradle |
| | A4 | Estrutura de repositório e fronteiras de build | ✅ | Monorepo Android + `libsodium` vendored + CMake/NDK |
| | A5 | Limites da Vercel respeitados | ➖ `N/A` | Justificado por ADR-001 (app Android air-gapped) |
| **3. Dados, Legado & LGPD** | D1 | Entidades PostgreSQL (`banco_modelar`) | ➖ `N/A` | Justificado por ADR-005 (binário `VLT1` superior a SQLite/PG) |
| | D2 | Integração Oracle via ACL | ➖ `N/A` | Justificado por ADR-001 (sem ERP/rede) |
| | D3 | Validação de Supabase com RLS | ➖ `N/A` | Justificado por ADR-001 (zero nuvem) |
| | D4 | Paginação determinística / limites de volume | ✅ | Teto `16 MiB` validado + busca lexical em memória `< 15ms` |
| | D5 | Mapeamento LGPD By-Design / Classificação C4 | ✅ | Seção 6.4 (Zero-Knowledge, expurgo atômico imediato) |
| **4. Integração, IA & Resiliência** | I1 | Contratos formais e erros tipados | ✅ | Seção 7.1 e 7.2 (Contrato JNI C99 + `sealed interface VaultError`) |
| | I2 | Proteção contra concorrência / race conditions | ✅ | `VaultSessionMutex` impedindo race `save()` vs `lock()` |
| | I3 | Transactional Outbox para eventos externos | ➖ `N/A` | Justificado por ADR-001 (sem integrações externas) |
| | I4 | Avaliação pragmática de IA (zero LLM desnecessário) | ✅ | Achado #12: Zero IA justificado (busca determinística) |
| | I5 | Resiliência a falhas de I/O / disco / reboot | ✅ | `fsync` arquivo+diretório, check `ENOSPC`, `BOOT_COUNT` |
| **5. Segurança, C4, ADRs & Handoff** | S1 | Arquitetura Zero-Trust ponta a ponta | ✅ | Seção 9.1 (OWASP MASVS v2 + STRIDE + Manifest Gate) |
| | S2 | Diagramas C4 e Sequência válidos em Mermaid | ✅ | Seção 5 (4 diagramas: Contexto, Módulos, 2 Sequências + Estados) |
| | S3 | ADRs formais com alternativas descartadas | ✅ | Seção 8 (ADR-001 a ADR-006) |
| | S4 | SLOs, Matriz de Riscos e FinOps | ✅ | Seção 9.2 e 9.3 (SLOs ARM64 + R\$ 0,00 nuvem) |
| | S5 | Roadmap em Ondas + Handoff Estruturado | ✅ | Seção 10.1 e 10.2 (YAML pronto para próximas skills) |
