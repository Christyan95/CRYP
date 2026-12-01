# Política de Segurança — CRYP

## Versões Suportadas

| Versão | Suporte de Segurança |
| :--- | :--- |
| `1.x` | Ativo |

## Verificação de Autenticidade dos APKs Oficiais

Todos os APKs publicados oficialmente na aba **GitHub Releases** do CRYP são assinados exclusivamente com **APK Signature Scheme v3 (RSA-4096, SHA256withRSA)**, com assinatura legada v1 desabilitada, usando o certificado público abaixo:

* **Subject DN:** `CN=CRYP Vault Release, OU=Security Engineering, O=CRYP, C=BR`
* **Certificado SHA-256:** `CF:46:02:A9:F5:0B:8E:29:2E:64:62:B9:15:C4:12:59:D1:52:14:BC:EF:9F:2D:A3:84:DC:36:7F:D6:70:92:2E`

Antes de instalar um APK baixado, você pode verificar localmente a assinatura e confirmar **0 permissões**:

```bash
apksigner verify --verbose --print-certs CRYP-v1.0.0.apk
aapt2 dump permissions CRYP-v1.0.0.apk
```

## Modelo de Ameaças e Escopo

* **Dentro do escopo:** extração física offline de `vault.bin`, acesso físico casual / *shoulder surfing*, captura via IME/Autofill/ContentCapture/Acessibilidade/Screenshots/Tapjacking, corrupção por queda de energia, falhas de memória JNI (`CWE-415`/`CWE-416`) e injeção transitiva de permissões.
* **Fora do escopo físico absoluto:** dispositivos com acesso `root` ativo, kernel comprometido ou instrumentação privilegiada (`ptrace`/Frida como `root`) durante a digitação com o cofre aberto.
* Consulte o relatório completo em [docs/SECURITY_AUDIT_REPORT.md](docs/SECURITY_AUDIT_REPORT.md) e o dossiê em [docs/SECURITY_HARDENING_DOSSIER.md](docs/SECURITY_HARDENING_DOSSIER.md).

## Como Reportar Vulnerabilidades

Não abra issues públicas para falhas de segurança exploráveis. Utilize a aba **Security → Advisories → Report a vulnerability** deste repositório no GitHub informando:

1. Descrição técnica do vetor e impacto esperado.
2. Passos determinísticos para reprodução (versão do CRYP, versão do Android e arquitetura ABI).
3. Sugestão de mitigação, se disponível.
