#!/usr/bin/env bash
set -euo pipefail

VERSION="1.0.20"
EXPECTED_SHA256="ebb65ef6ca439333c2bb41a0c1990587288da07f6c7fd07cb3a18cc18d30ce19"
URL="https://github.com/jedisct1/libsodium/releases/download/1.0.20-RELEASE/libsodium-${VERSION}.tar.gz"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$SCRIPT_DIR")"
BASE_DIR="${REPO_ROOT}/native/libsodium"
TARBALL_DIR="${BASE_DIR}/tarball"
SRC_DIR="${BASE_DIR}/src"
TARBALL_PATH="${TARBALL_DIR}/libsodium-${VERSION}.tar.gz"
EXTRACTED_DIR="${SRC_DIR}/libsodium-${VERSION}"

if [[ -f "${EXTRACTED_DIR}/src/libsodium/include/sodium.h" ]]; then
  echo "[OK] libsodium ${VERSION} ja extraida em ${EXTRACTED_DIR}"
  exit 0
fi

mkdir -p "${TARBALL_DIR}" "${SRC_DIR}"

echo "[INFO] Baixando libsodium ${VERSION}..."
curl -fsSL --proto '=https' --tlsv1.2 "${URL}" -o "${TARBALL_PATH}"

ACTUAL_SHA256="$(sha256sum "${TARBALL_PATH}" | awk '{print $1}')"
if [[ "${ACTUAL_SHA256}" != "${EXPECTED_SHA256}" ]]; then
  rm -f "${TARBALL_PATH}"
  echo "[ERRO CRITICO SUPPLY-CHAIN] SHA-256 divergente! Esperado=${EXPECTED_SHA256} Obtido=${ACTUAL_SHA256}" >&2
  exit 1
fi

echo "[OK] SHA-256 verificado: ${ACTUAL_SHA256}"
tar -xzf "${TARBALL_PATH}" -C "${SRC_DIR}"

if [[ ! -f "${EXTRACTED_DIR}/src/libsodium/include/sodium.h" ]]; then
  echo "[ERRO] Estrutura esperada da libsodium ausente apos extracao." >&2
  exit 1
fi

echo "[OK] libsodium ${VERSION} pronta para compilacao NDK/CMake."
