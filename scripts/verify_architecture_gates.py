#!/usr/bin/env python3
"""
Auditor estatico de arquitetura e seguranca para o projeto CRYP.
Valida:
  1. XML bem-formado e ZERO <uses-permission> em todos os AndroidManifest.xml.
  2. Dependency Rule: :core:domain nao importa android.* ou androidx.*.
  3. Paridade 1:1 entre external fun (NativeVaultBridge.kt) e JNIEXPORT C99 (cryp_vault_jni.c).
  4. Paridade 1:1 das constantes binarias VLT1 e bounds pre-KDF (VaultFormatSpec.kt vs cryp_vault_core.h).
  5. Higiene de codigo: zero android.util.Log nos fontes de producao e SHA-256 travado da libsodium.
"""

from __future__ import annotations

import pathlib
import re
import sys
import xml.etree.ElementTree as ET

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
EXPECTED_LIBSODIUM_SHA256 = "ebb65ef6ca439333c2bb41a0c1990587288da07f6c7fd07cb3a18cc18d30ce19"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def check_manifests(errors: list[str]) -> None:
    manifests = sorted(
        m for m in REPO_ROOT.rglob("AndroidManifest.xml")
        if not any(part in ("build", ".gradle", ".cxx") for part in m.relative_to(REPO_ROOT).parts)
    )
    if not manifests:
        errors.append("Nenhum AndroidManifest.xml encontrado.")
        return

    app_manifest = REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
    for manifest in manifests:
        try:
            tree = ET.parse(manifest)
            root = tree.getroot()
        except ET.ParseError as exc:
            errors.append(f"XML invalido em {manifest}: {exc}")
            continue

        tools_ns = "{http://schemas.android.com/tools}"
        for perm_tag in ("uses-permission", "uses-permission-sdk-23"):
            found = [
                el for el in root.findall(f".//{perm_tag}")
                if el.attrib.get(f"{tools_ns}node") != "remove"
            ]
            if found:
                errors.append(f"Permissao proibida <{perm_tag}> encontrada em {manifest}")

        if manifest == app_manifest:
            app_el = root.find("application")
            if app_el is None:
                errors.append("app AndroidManifest.xml sem elemento <application>")
            else:
                if app_el.attrib.get(f"{ANDROID_NS}allowBackup") != "false":
                    errors.append("app AndroidManifest.xml exige android:allowBackup='false'")
                if app_el.attrib.get(f"{ANDROID_NS}usesCleartextTraffic") != "false":
                    errors.append("app AndroidManifest.xml exige android:usesCleartextTraffic='false'")
                if not app_el.attrib.get(f"{ANDROID_NS}dataExtractionRules"):
                    errors.append("app AndroidManifest.xml exige android:dataExtractionRules")
                if not app_el.attrib.get(f"{ANDROID_NS}fullBackupContent"):
                    errors.append("app AndroidManifest.xml exige android:fullBackupContent")

                main_act = app_el.find("activity")
                if main_act is None or main_act.attrib.get(f"{ANDROID_NS}excludeFromRecents") != "true":
                    errors.append("MainActivity exige android:excludeFromRecents='true'")


def check_domain_purity(errors: list[str]) -> None:
    domain_src = REPO_ROOT / "core" / "domain" / "src" / "main"
    for kt_file in domain_src.rglob("*.kt"):
        text = kt_file.read_text(encoding="utf-8")
        for line_no, line in enumerate(text.splitlines(), start=1):
            stripped = line.strip()
            if stripped.startswith("import android.") or stripped.startswith("import androidx."):
                errors.append(f"Violacao Dependency Rule em {kt_file}:{line_no} -> {stripped}")


def check_jni_parity(errors: list[str]) -> None:
    kt_bridge = REPO_ROOT / "core" / "crypto-jni" / "src" / "main" / "kotlin" / "br" / "com" / "cryp" / "core" / "crypto" / "NativeVaultBridge.kt"
    c_file = REPO_ROOT / "core" / "crypto-jni" / "src" / "main" / "cpp" / "cryp_vault_jni.c"

    kt_text = kt_bridge.read_text(encoding="utf-8")
    c_text = c_file.read_text(encoding="utf-8")

    kt_externals = set(re.findall(r"external\s+fun\s+(\w+)\s*\(", kt_text))
    c_exports = set(re.findall(r"Java_br_com_cryp_core_crypto_NativeVaultBridge_(\w+)\s*\(", c_text))

    if not kt_externals:
        errors.append("Nenhum metodo external encontrado em NativeVaultBridge.kt")
    if kt_externals != c_exports:
        missing_in_c = sorted(kt_externals - c_exports)
        extra_in_c = sorted(c_exports - kt_externals)
        errors.append(
            f"Divergencia JNI Kotlin vs C99! Faltando em C={missing_in_c}, Extras em C={extra_in_c}"
        )


def check_binary_spec_parity(errors: list[str]) -> None:
    kt_spec = (REPO_ROOT / "core" / "domain" / "src" / "main" / "kotlin" / "br" / "com" / "cryp" / "core" / "domain" / "policy" / "VaultFormatSpec.kt").read_text(encoding="utf-8")
    c_header = (REPO_ROOT / "core" / "crypto-jni" / "src" / "main" / "cpp" / "cryp_vault_core.h").read_text(encoding="utf-8")

    expected_pairs = [
        ("HEADER_BYTES", r"HEADER_BYTES:\s*Int\s*=\s*56", r"CRYP_HEADER_BYTES\s+56U"),
        ("SALT_BYTES", r"SALT_BYTES:\s*Int\s*=\s*16", r"CRYP_SALT_BYTES\s+16U"),
        ("NONCE_BYTES", r"NONCE_BYTES:\s*Int\s*=\s*24", r"CRYP_NONCE_BYTES\s+24U"),
        ("AUTH_TAG_BYTES", r"AUTH_TAG_BYTES:\s*Int\s*=\s*16", r"CRYP_AUTH_TAG_BYTES\s+16U"),
        ("PADDING_BLOCK_BYTES", r"PADDING_BLOCK_BYTES:\s*Int\s*=\s*4096", r"CRYP_PADDING_BLOCK_BYTES\s+4096U"),
        ("MIN_ARGON2_MEMORY_KIB", r"MIN_ARGON2_MEMORY_KIB:\s*Int\s*=\s*32_768", r"CRYP_MIN_ARGON2_MEM_KIB\s+32768U"),
        ("MAX_ARGON2_MEMORY_KIB", r"MAX_ARGON2_MEMORY_KIB:\s*Int\s*=\s*262_144", r"CRYP_MAX_ARGON2_MEM_KIB\s+262144U"),
        ("MIN_ARGON2_ITERATIONS", r"MIN_ARGON2_ITERATIONS:\s*Int\s*=\s*2", r"CRYP_MIN_ARGON2_T\s+2U"),
        ("MAX_ARGON2_ITERATIONS", r"MAX_ARGON2_ITERATIONS:\s*Int\s*=\s*10", r"CRYP_MAX_ARGON2_T\s+10U"),
    ]
    for label, kt_pattern, c_pattern in expected_pairs:
        if not re.search(kt_pattern, kt_spec):
            errors.append(f"Constante {label} divergente ou ausente em VaultFormatSpec.kt")
        if not re.search(c_pattern, c_header):
            errors.append(f"Constante {label} divergente ou ausente em cryp_vault_core.h")


def check_security_hygiene(errors: list[str]) -> None:
    # 1. Zero android.util.Log, SharedPreferences e TextField nativo no codigo de producao
    for folder in ("app", "core"):
        base = REPO_ROOT / folder
        for kt_file in base.rglob("*.kt"):
            posix_path = kt_file.as_posix()
            if "/test/" in posix_path or "/androidTest/" in posix_path:
                continue
            code_lines = [
                line for line in kt_file.read_text(encoding="utf-8").splitlines()
                if not line.lstrip().startswith(("//", "*", "/*"))
            ]
            code_text = "\n".join(code_lines)
            if "import android.util.Log" in code_text or "Log.d(" in code_text or "Log.i(" in code_text:
                errors.append(f"Uso proibido de android.util.Log em {kt_file}")
            if (
                "import android.content.SharedPreferences" in code_text
                or "getSharedPreferences(" in code_text
                or "getDefaultSharedPreferences(" in code_text
            ):
                errors.append(f"Uso proibido de SharedPreferences em {kt_file}")
            if folder == "app" and re.search(r"\b(OutlinedTextField|BasicTextField|TextField)\s*\(", code_text):
                errors.append(f"Uso proibido de TextField nativo (risco IME RN-10) em {kt_file}")

    # 2. Zero cast direto de jlong para ponteiro bruto cryp_key_slot_t* em C99 (CWE-415 / CWE-416)
    c_file = REPO_ROOT / "core" / "crypto-jni" / "src" / "main" / "cpp" / "cryp_vault_jni.c"
    c_text = c_file.read_text(encoding="utf-8")
    if re.search(r"\(\s*cryp_key_slot_t\s*\*\s*\)\s*\(\s*uintptr_t\s*\)", c_text):
        errors.append(f"Cast inseguro de jlong para ponteiro bruto encontrado em {c_file}")
    if "g_handle_table" not in c_text or "pthread_mutex_lock" not in c_text:
        errors.append(f"Tabela protegida de handles (g_handle_table + mutex) ausente em {c_file}")

    # 3. SHA-256 travado da libsodium consistente nos scripts e README
    for rel in ("scripts/fetch_libsodium.ps1", "scripts/fetch_libsodium.sh", "native/libsodium/README.md"):
        content = (REPO_ROOT / rel).read_text(encoding="utf-8")
        if EXPECTED_LIBSODIUM_SHA256 not in content:
            errors.append(f"SHA-256 oficial da libsodium ausente ou divergente em {rel}")

    # 4. Backup XMLs bem-formados
    for xml_rel in (
        "app/src/main/res/xml/data_extraction_rules.xml",
        "app/src/main/res/xml/full_backup_content.xml",
    ):
        try:
            ET.parse(REPO_ROOT / xml_rel)
        except ET.ParseError as exc:
            errors.append(f"XML de backup invalido em {xml_rel}: {exc}")


def check_cicd_and_supply_chain(errors: list[str]) -> None:
    required_files = [
        ".gitleaks.toml",
        ".semgrep/cryp-appsec.yml",
        ".github/workflows/ci.yml",
        "keystore.properties.example",
    ]
    for rel in required_files:
        if not (REPO_ROOT / rel).is_file():
            errors.append(f"Arquivo obrigatorio de governanca DevSecOps ausente: {rel}")

    ci_path = REPO_ROOT / ".github" / "workflows" / "ci.yml"
    if ci_path.is_file():
        ci_text = ci_path.read_text(encoding="utf-8")
        if "permissions: write-all" in ci_text:
            errors.append("CI viola menor privilegio (permissions: write-all proibido).")
        if "permissions: {}" not in ci_text:
            errors.append("CI exige 'permissions: {}' no nivel raiz (Regra R5).")
        if "cancel-in-progress: true" not in ci_text:
            errors.append("CI exige 'cancel-in-progress: true' em concurrency (Regra R7).")

    gitignore_path = REPO_ROOT / ".gitignore"
    if gitignore_path.is_file():
        gi_lines = {line.strip() for line in gitignore_path.read_text(encoding="utf-8").splitlines()}
        for required_ignore in ("keystore.properties", "*.jks", "*.keystore", "*.p12"):
            if required_ignore not in gi_lines:
                errors.append(f".gitignore deve ignorar '{required_ignore}' para proteger chaves de assinatura.")


def main() -> int:
    errors: list[str] = []
    check_manifests(errors)
    check_domain_purity(errors)
    check_jni_parity(errors)
    check_binary_spec_parity(errors)
    check_security_hygiene(errors)
    check_cicd_and_supply_chain(errors)

    if errors:
        print("[FALHA] Auditoria estatica CRYP encontrou violacoes:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("[OK] Todos os gates estaticos de arquitetura, seguranca e CI/CD do CRYP passaram (6/6).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
