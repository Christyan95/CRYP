# Vendoring Verificado da `libsodium` (Supply-Chain Zero-Trust — ADR-006)

O CRYP compila a biblioteca criptográfica **`libsodium`** diretamente a partir do código-fonte C oficial via Android NDK + CMake, **sem** baixar wrappers `.so` pré-compilados de terceiros no Maven Central.

* **Versão Travada:** `libsodium-1.0.20` (Release oficial `1.0.20-RELEASE`)
* **Tarball Oficial:** `https://github.com/jedisct1/libsodium/releases/download/1.0.20-RELEASE/libsodium-1.0.20.tar.gz`
* **SHA-256 Esperado:** `ebb65ef6ca439333c2bb41a0c1990587288da07f6c7fd07cb3a18cc18d30ce19`

## Como Preparar o Código-Fonte Nativo Localmente

### Windows (PowerShell)
```powershell
.\scripts\fetch_libsodium.ps1
```

### Linux / macOS / CI
```bash
./scripts/fetch_libsodium.sh
```

O script baixa o tarball oficial, valida o hash **SHA-256** (abortando imediatamente em caso de divergência) e extrai os fontes para `native/libsodium/src/libsodium-1.0.20/`, pronto para o `CMakeLists.txt` de `:core:crypto-jni`.
