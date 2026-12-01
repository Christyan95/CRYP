<#
.SYNOPSIS
    Verifica assinatura v2/v3, 0 permissoes, tamanho (< 8 MiB), SHA-256 e instala o APK Release assinado (br.com.cryp) via ADB.
#>
[CmdletBinding()]
param(
    [switch]$SkipInstall
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$apkPath = Join-Path $repoRoot "app\build\outputs\apk\release\app-release.apk"

if (-not (Test-Path -LiteralPath $apkPath)) {
    throw "APK assinado nao encontrado em '$apkPath'. Gere o keystore com .\scripts\create_release_keystore.ps1 e rode .\gradlew :app:verifyReleaseSecurityManifest :app:assembleRelease"
}

function Resolve-AndroidSdkRoot {
    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path -LiteralPath $localProps) {
        $line = Get-Content -LiteralPath $localProps | Where-Object { $_ -match "^sdk\.dir=" } | Select-Object -First 1
        if ($line) {
            $raw = $line.Substring("sdk.dir=".Length).Replace("\:", ":").Replace("\\", "\")
            if (Test-Path -LiteralPath $raw) { return $raw }
        }
    }
    if ($env:ANDROID_HOME -and (Test-Path -LiteralPath $env:ANDROID_HOME)) { return $env:ANDROID_HOME }
    $defaultSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    if (Test-Path -LiteralPath $defaultSdk) { return $defaultSdk }
    throw "Android SDK nao encontrado em local.properties, ANDROID_HOME ou %LOCALAPPDATA%\Android\Sdk."
}

$sdkRoot = Resolve-AndroidSdkRoot
$buildToolsDir = Get-ChildItem (Join-Path $sdkRoot "build-tools") -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $buildToolsDir) {
    throw "Nenhuma pasta build-tools encontrada no Android SDK em $sdkRoot."
}

$apksigner = Join-Path $buildToolsDir.FullName "apksigner.bat"
$aapt2 = Join-Path $buildToolsDir.FullName "aapt2.exe"
$adb = Join-Path $sdkRoot "platform-tools\adb.exe"

# 1. Orcamento de tamanho (< 8 MiB)
$apkSize = (Get-Item -LiteralPath $apkPath).Length
$apkSizeMiB = [Math]::Round($apkSize / 1MB, 2)
Write-Host "[1/4] APK Release: $apkPath ($apkSize bytes / $apkSizeMiB MiB)" -ForegroundColor Cyan
if ($apkSize -gt 8388608) {
    throw "APK Release excedeu o teto de 8 MiB ($apkSize bytes)."
}

# 2. Hash SHA-256 imutavel
$sha256 = (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Host "[2/4] SHA-256 do APK Release: $sha256" -ForegroundColor Cyan

# 3. Verificacao criptografica da assinatura (v2 + v3, v1 desabilitado)
Write-Host "[3/4] Verificando assinatura criptografica (apksigner)..." -ForegroundColor Cyan
& $apksigner verify --verbose --print-certs $apkPath
if ($LASTEXITCODE -ne 0) {
    throw "Verificacao do apksigner falhou!"
}

# 4. Verificacao final de 0 permissoes no binario APK compilado (aapt2)
if (Test-Path -LiteralPath $aapt2) {
    Write-Host "[4/4] Verificando 0 permissoes no APK compilado (aapt2)..." -ForegroundColor Cyan
    $permLines = & $aapt2 dump permissions $apkPath | Where-Object { $_ -match "uses-permission" }
    if ($permLines) {
        throw "FALHA CRITICA (ADR-006): Permissoes detectadas no APK final: $($permLines -join ', ')"
    }
    Write-Host "[OK] Confirmado via aapt2: EXATAMENTE 0 permissoes no APK Release!" -ForegroundColor Green
}

if (-not $SkipInstall) {
    Write-Host ""
    Write-Host "[ADB] Instalando br.com.cryp (Release) no dispositivo conectado..." -ForegroundColor Cyan
    & $adb install -r $apkPath
    if ($LASTEXITCODE -ne 0) {
        throw "Falha ao instalar APK via ADB (verifique 'adb devices' e depuracao USB)."
    }
    Write-Host "[OK] CRYP Release (br.com.cryp) instalado com sucesso!" -ForegroundColor Green
}
