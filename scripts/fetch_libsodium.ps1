$ErrorActionPreference = "Stop"

$Version = "1.0.20"
$ExpectedSha256 = "ebb65ef6ca439333c2bb41a0c1990587288da07f6c7fd07cb3a18cc18d30ce19"
$Url = "https://github.com/jedisct1/libsodium/releases/download/1.0.20-RELEASE/libsodium-$Version.tar.gz"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$BaseDir = Join-Path $RepoRoot "native\libsodium"
$TarballDir = Join-Path $BaseDir "tarball"
$SrcDir = Join-Path $BaseDir "src"
$TarballPath = Join-Path $TarballDir "libsodium-$Version.tar.gz"
$ExtractedDir = Join-Path $SrcDir "libsodium-$Version"

if (Test-Path (Join-Path $ExtractedDir "src\libsodium\include\sodium.h")) {
    Write-Host "[OK] libsodium $Version ja esta extraida em $ExtractedDir"
    exit 0
}

New-Item -ItemType Directory -Force -Path $TarballDir | Out-Null
New-Item -ItemType Directory -Force -Path $SrcDir | Out-Null

Write-Host "[INFO] Baixando libsodium $Version..."
Invoke-WebRequest -Uri $Url -OutFile $TarballPath -UseBasicParsing

$ActualSha256 = (Get-FileHash -Algorithm SHA256 -Path $TarballPath).Hash.ToLowerInvariant()
if ($ActualSha256 -ne $ExpectedSha256) {
    Remove-Item -Force $TarballPath
    throw "[ERRO CRITICO SUPPLY-CHAIN] SHA-256 divergente! Esperado=$ExpectedSha256 Obtido=$ActualSha256"
}

Write-Host "[OK] SHA-256 verificado com sucesso: $ActualSha256"
Write-Host "[INFO] Extraindo fontes em $SrcDir..."
tar -xzf $TarballPath -C $SrcDir

if (-not (Test-Path (Join-Path $ExtractedDir "src\libsodium\include\sodium.h"))) {
    throw "[ERRO] Estrutura esperada de libsodium nao encontrada apos extracao."
}

Write-Host "[OK] libsodium $Version pronta para compilacao NDK/CMake."
