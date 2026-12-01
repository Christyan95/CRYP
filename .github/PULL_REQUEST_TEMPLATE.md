## Resumo da Mudança
<!-- Descreva o contexto e o objetivo técnico do PR -->

## Checklist Obrigatório de Segurança CRYP (Hard Blockers)
- [ ] **Zero Permissões (`RN-12`):** `verifyReleaseSecurityManifest` passou com exatamente `0` `<uses-permission>` no manifesto mesclado.
- [ ] **Isolamento de Camadas:** `:core:domain` mantém zero dependências do Android SDK.
- [ ] **Zero-String na Senha (`RN-01` / `ADR-004`):** Nenhuma credencial ou senha mestra foi convertida para `String`, `AnnotatedString` ou `TextField`.
- [ ] **Zero Vazamento em Memória/IPC/Log:** Nenhum segredo foi gravado em `Bundle`, `SavedStateHandle`, `SharedPreferences`, `Log.*` ou exceções.
- [ ] **Atomicidade e Mutex (`RN-04` / `RN-06`):** Toda escrita de `vault.bin` ocorre sob `VaultSessionMutex` via `vault.tmp` + `fsync(file)` + `Os.rename` + `fsync(dir)`.
- [ ] **Testes:** Testes unitários e vetores criptográficos executados sem regressão.
