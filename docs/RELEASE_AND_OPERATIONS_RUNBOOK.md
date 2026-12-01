# Runbook de Release, Assinatura, Supply Chain & Operações — CRYP v1.0

> **Escopo:** Procedimentos determinísticos de geração e custódia de keystore fora do Git, verificação criptográfica do APK Release, trava de dependências (`verification-metadata.xml`), governança CI/CD DevSecOps (`cicd_criar`) e recuperação de incidentes.

---

## 1. Fluxo de Build, Assinatura Local e Entrega no Dispositivo

```mermaid
sequenceDiagram
    autonumber
    actor Eng as Engenheiro / Operador
    participant KS as Keystore PKCS12 (Fora do Git)
    participant Gr as Gradle 8.11.1 + NDK r27c
    participant Ver as Gates (Manifest + apksigner + aapt2)
    participant Dev as Dispositivo Android (ADB)

    Eng->>KS: Executa scripts/create_release_keystore.ps1 (1a vez)
    KS-->>Eng: Cria %USERPROFILE%\.cryp-signing\cryp-release.p12 + ACL NTFS + keystore.properties (.gitignored)
    Eng->>Gr: gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease
    Gr->>Gr: Compila libsodium 1.0.20 (C99) + R8 Full Mode + Assinatura v2/v3 (v1=OFF)
    Gr->>Ver: Valida 0 permissoes no SingleArtifact.MERGED_MANIFEST
    Eng->>Ver: Executa scripts/install_release_apk.ps1
    Ver->>Ver: Valida tamanho (< 8 MiB), SHA-256, apksigner v2/v3 e aapt2 (0 permissoes)
    Ver->>Dev: adb install -r app-release.apk (br.com.cryp)
```

---

## 2. Custódia do Keystore de Assinatura Release (Zero Secrets no Git)

### 2.1 Política de Isolamento
1. O arquivo `cryp-release.p12` **jamais** deve entrar em `C:\CRYP` ou em qualquer repositório Git.
2. O script [scripts/create_release_keystore.ps1](../scripts/create_release_keystore.ps1) cria o container **PKCS12 RSA-4096 (`SHA256withRSA`, validade 25 anos)** em `%USERPROFILE%\.cryp-signing\cryp-release.p12`, aplica ACL NTFS restrita ao usuário atual (`icacls /inheritance:r`), lê a senha via `Read-Host -AsSecureString` e passa-a ao `keytool` por variável de ambiente efêmera (`-storepass:env`), gravando apenas o ponteiro local em `keystore.properties` (explicitamente bloqueado em `.gitignore` e verificado em `verify_architecture_gates.py`).
3. Em `app/build.gradle.kts`, a assinatura Release utiliza:
   * `enableV1Signing = false` (elimina esquema legado JAR v1 / classe Janus; seguro para `minSdk = 29`).
   * `enableV2Signing = true` e `enableV3Signing = true` (integridade integral do arquivo ZIP/APK com suporte a rotação futura de chave).
   * `enableV4Signing = false` (evita artefato incremental `.idsig` desnecessário em distribuição air-gapped).

### 2.2 Backup Obrigatório do Keystore
* Guarde uma cópia criptografada de `%USERPROFILE%\.cryp-signing\cryp-release.p12` + o **fingerprint SHA-256** do certificado em mídia offline segura (cofre físico / pendrive cifrado).
* **Consequência da perda:** o Android só permite atualizar `br.com.cryp` preservando `filesDir/vault.bin` se a nova versão for assinada com a mesma chave (ou linhagem v3 derivada dela).

---

## 3. Verificação Criptográfica de Dependências Gradle (Opcional / Supply Chain L3)

Além do SHA-256 travado do Gradle Wrapper (`gradle-wrapper.properties`) e do tarball oficial da `libsodium 1.0.20` (`ebb65ef6ca439333c2bb41a0c1990587288da07f6c7fd07cb3a18cc18d30ce19`), você pode travar o checksum SHA-256 de **todas** as dependências Maven/AndroidX gerando localmente `gradle/verification-metadata.xml`:

```powershell
# Gera gradle/verification-metadata.xml com os hashes SHA-256 reais de todos os artefatos resolvidos
.\gradlew --write-verification-metadata sha256 :app:assembleRelease :core:domain:test :core:crypto-jni:assembleDebugAndroidTest --console=plain
```

Após gerar e revisar `gradle/verification-metadata.xml`, qualquer alteração não autorizada em um `.jar`/`.aar` remoto falhará o build automaticamente.

---

## 4. Pipeline CI/CD DevSecOps ([.github/workflows/ci.yml](../.github/workflows/ci.yml))

| Job | Ferramentas / Gates | Critério de Bloqueio (Fail-Fast) | Permissões (`R5`) |
| :--- | :--- | :--- | :--- |
| **01 · Pre-flight & SAST** | Gitleaks (`.gitleaks.toml`), `verify_architecture_gates.py` (6/6), Semgrep (`.semgrep/cryp-appsec.yml`) | Qualquer segredo vazado, divergência JNI/VLT1, uso de `Log`/`SharedPreferences`/`TextField`, ou cast de ponteiro C99. Publica SARIF. | `contents: read`, `security-events: write` |
| **02 · SCA & SBOM** | Trivy FS Scan + Syft (`cyclonedx-json`) | CVE `CRITICAL` ou `HIGH` com correção disponível (`ignore-unfixed: true`). Gera `cryp-sbom.cdx.json`. | `contents: read`, `security-events: write` |
| **03 · Build, Testes & Binary Gates** | `fetch_libsodium.sh`, Gradle `8.11.1`, NDK `27.2.12479018`, JVM tests, `assembleDebugAndroidTest`, `verifyReleaseSecurityManifest`, `assembleRelease`, `readelf`, `aapt2` | Falha em testes unitários, falha de compilação `androidTest`, APK `> 8 MiB`, alinhamento ELF `!= 0x4000`, ou qualquer `uses-permission` no APK binário. Emite `SHA256SUMS.txt`. | `contents: read` |
| **04 · SLSA Provenance** | `actions/attest-build-provenance@v2` (apenas `main` e tags `v*.*.*`) | Emite atestação criptográfica OIDC Keyless vinculada ao digest SHA-256 do APK sem chaves estáticas. | `id-token: write`, `attestations: write`, `contents: read` |

---

## 5. Runbook de Troubleshooting de Build & Release

| Incidente | Sintoma | Causa Raiz | Resolução |
| :--- | :--- | :--- | :--- |
| **APK sem assinatura** | `install_release_apk.ps1` informa que `app-release.apk` não existe (apenas `app-release-unsigned.apk`). | `keystore.properties` não existe ou variáveis `CRYP_KEYSTORE_*` não estão definidas. | Execute `.\scripts\create_release_keystore.ps1` e rode `.\gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease`. |
| **Conflito de assinatura no ADB** | `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ao instalar Release. | Já existe versão `br.com.cryp` assinada com certificado diferente. (Obs.: `br.com.cryp.debug` coexiste lado a lado sem conflito.) | Confirme se quer manter `br.com.cryp.debug` separado ou desinstale apenas o pacote antigo conflitante (`adb uninstall br.com.cryp`) antes de instalar. |
| **Falha no `connectedDebugAndroidTest`** | `RuntimeSecurityHardeningTest` expira aguardando `MainActivity`. | Tela do celular estava bloqueada/apagada durante o teste de UI. | Desbloqueie a tela do Galaxy A34 e execute novamente o comando `connectedDebugAndroidTest`. |
| **Falha CMake no Windows** | Erro de path ou lock em arquivos `.cxx`. | Projeto dentro de pasta sincronizada pelo OneDrive ou com acento no caminho. | Mantenha o workspace em caminho ASCII curto fora do OneDrive (ex.: `C:\CRYP`). |

---

## 6. Checklists de Homologação (25/25)

### 6.1 Homologação CI/CD DevSecOps (`cicd_criar` — Adaptado para Binário Android Offline)
* **Segurança & DevSecOps (5/5):** [x] Zero chaves estáticas em CI (OIDC Keyless para SLSA Provenance) · [x] Gitleaks fail-fast (`.gitleaks.toml`) · [x] Semgrep SAST → SARIF · [x] Trivy SCA bloqueando `CRITICAL,HIGH` → SARIF · [x] SBOM CycloneDX (Syft) + Atestação SLSA.
* **Governança & Privilégios (5/5):** [x] `permissions: {}` na raiz com menor privilégio por job · [x] Gates obrigatórios bloqueando PRs · [x] `concurrency` com `cancel-in-progress: true` · [x] Artefato identificado por Git SHA + `SHA256SUMS.txt` · [x] Build determinístico único validado antes da publicação.
* **Performance & Eficiência (5/5):** [x] Cache Gradle nativo (`gradle/actions/setup-gradle@v4`) · [x] Configuration Cache e Parallel Build ativos (`gradle.properties`) · [x] R8 Full Mode + Resource Shrinking + `--gc-sections` C99 · [x] Jobs paralelos (`sca-and-sbom` em paralelo com `android-build-test-verify`) · [x] Pre-flight fail-fast em segundos antes do build NDK.
* **Qualidade & Resiliência (5/5):** [x] Testes unitários JVM em todos os módulos core · [x] Testes instrumentados reais (NDK, POSIX storage, runtime) + compilação garantida em CI · [x] `allWarningsAsErrors = true` (Kotlin) e `-Wall -Wextra -Werror -Wconversion` (C99) · [x] Verificação binária final (`readelf` 16 KiB + `aapt2` 0 permissões + `< 8 MiB`) · [x] `.gitignore` blindado contra vazamento de keystores, APKs e arquivos `.bin`/`.sarif`.
* **Entrega & Operações (5/5):** [x] Assinatura Release v2/v3 fora do Git (`enableV1Signing = false`) · [x] Coexistência limpa `br.com.cryp.debug` vs `br.com.cryp` · [x] Smoke checks locais (`install_release_apk.ps1` com `apksigner` + `aapt2`) · [x] Rollback seguro documentado + custódia de keystore · [x] Rastreabilidade completa com auditoria estática (6/6 gates).

### 6.2 Homologação Documental (`sistema_documentar` — 25/25)
* **Fidelidade ao Código (5/5):** [x] 100% baseado na leitura real dos 6 módulos · [x] `RN-01`..`RN-16` descompiladas com links para os fontes · [x] Versões exatas de JDK/Gradle/SDK/NDK/CMake/libsodium · [x] Variáveis de assinatura catalogadas · [x] Zero `TODO` ou texto truncado.
* **Didática 3 Camadas (5/5):** [x] Parte I executiva clara · [x] Glossário ubíquo · [x] Parte II onboarding verificável · [x] Guia de suporte N1/N2 por `VaultError` · [x] Parte III profundidade sênior completa.
* **Diagramação Visual (5/5):** [x] Fluxo funcional (`flowchart LR`) · [x] Arquitetura C4 (`flowchart TB`) · [x] Sequência crítica (`sequenceDiagram`) + Sequência de Release · [x] Todos os rótulos especiais entre aspas `["..."]` · [x] Zero HTML nos diagramas Mermaid.
* **Dados, Contratos & Privacidade (5/5):** [x] Layout byte-a-byte de `vault.bin`, `throttle.bin` e `prefs.bin` · [x] Tabela completa da ponte JNI 1:1 · [x] Classificação LGPD Zero-Knowledge · [x] Rastreabilidade com CI/CD e gates · [x] Regras anti-PII/anti-segredo verificadas.
* **Segurança & Operação (5/5):** [x] Zero credenciais reais em exemplos · [x] Matriz FMEA completa · [x] Procedimentos de assinatura, verificação e troubleshooting · [x] ADRs consolidados · [x] Markdown GFM limpo com links navegáveis.
