<#
.SYNOPSIS
    Gera um keystore PKCS12 RSA-4096 fora do repositorio Git para assinatura Release (v2/v3) do CRYP.
.DESCRIPTION
    - Salva o keystore em %USERPROFILE%\.cryp-signing\cryp-release.p12 com ACL NTFS restrita ao usuario atual.
    - Solicita a senha de forma segura (sem echo e fora do historico do PowerShell).
    - Escreve C:\CRYP\keystore.properties (ignorado no .gitignore) sem expor credenciais no Git.
#>
[CmdletBinding()]
param(
    [string]$KeystoreDir = (Join-Path $env:USERPROFILE ".cryp-signing"),
    [string]$Alias = "cryp-release"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Resolve-Keytool {
    $candidates = @()
    if ($env:JAVA_HOME) {
        $candidates += (Join-Path $env:JAVA_HOME "bin\keytool.exe")
    }
    $candidates += "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
    $candidates += (Join-Path $env:LOCALAPPDATA "Programs\Android Studio\jbr\bin\keytool.exe")

    foreach ($c in $candidates) {
        if (Test-Path -LiteralPath $c) { return $c }
    }
    $cmd = Get-Command keytool -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw "keytool.exe nao encontrado. Instale o JDK 17 ou defina JAVA_HOME apontando para o JBR do Android Studio."
}

function Convert-SecureStringToPlain([Security.SecureString]$Sec) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Sec)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$keystorePath = Join-Path $KeystoreDir "cryp-release.p12"
$propsPath = Join-Path $repoRoot "keystore.properties"

if (Test-Path -LiteralPath $keystorePath) {
    throw "Keystore ja existe em '$keystorePath'. Para evitar perda de atualizacoes do app, nao sobrescreva sem backup seguro."
}

$keytool = Resolve-Keytool
Write-Host "[CRYP] Usando keytool: $keytool" -ForegroundColor Cyan
Write-Host "[CRYP] O keystore sera criado FORA do Git em: $keystorePath" -ForegroundColor Cyan

$sec1 = Read-Host -Prompt "Digite uma senha forte para o Keystore Release (min. 16 chars)" -AsSecureString
$sec2 = Read-Host -Prompt "Confirme a senha do Keystore Release" -AsSecureString

$pwd1 = Convert-SecureStringToPlain $sec1
$pwd2 = Convert-SecureStringToPlain $sec2

try {
    if ($pwd1.Length -lt 12) {
        throw "A senha do keystore deve ter pelo menos 12 caracteres."
    }
    if ($pwd1 -cne $pwd2) {
        throw "As senhas digitadas nao coincidem."
    }

    New-Item -ItemType Directory -Force -Path $KeystoreDir | Out-Null

    # Restringe ACL NTFS do diretorio exclusivamente ao usuario Windows atual (local, AD ou Entra ID)
    $currentUser = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    & icacls $KeystoreDir /inheritance:r /grant:r "${currentUser}:(OI)(CI)F" | Out-Null

    # Passa senha via variavel de ambiente efemera do processo (nao aparece na linha de comando)
    $env:CRYP_KEYTOOL_PWD = $pwd1

    $dname = "CN=CRYP Vault Release, OU=Security Engineering, O=CRYP, C=BR"
    & $keytool -genkeypair `
        -v `
        -storetype PKCS12 `
        -keystore $keystorePath `
        -alias $Alias `
        -keyalg RSA `
        -keysize 4096 `
        -sigalg SHA256withRSA `
        -validity 9125 `
        -storepass:env CRYP_KEYTOOL_PWD `
        -keypass:env CRYP_KEYTOOL_PWD `
        -dname $dname

    if ($LASTEXITCODE -ne 0) {
        throw "Falha ao executar keytool (exit=$LASTEXITCODE)."
    }

    & icacls $keystorePath /inheritance:r /grant:r "${currentUser}:F" | Out-Null

    $normalizedPath = $keystorePath.Replace("\", "/")
    $propsContent = @(
        "# Gerado localmente por scripts/create_release_keystore.ps1 - NUNCA commitar no Git"
        "storeFile=$normalizedPath"
        "storePassword=$pwd1"
        "keyAlias=$Alias"
        "keyPassword=$pwd1"
    ) -join "`n"

    [IO.File]::WriteAllText($propsPath, $propsContent + "`n", [Text.UTF8Encoding]::new($false))
    & icacls $propsPath /inheritance:r /grant:r "${currentUser}:F" | Out-Null

    Write-Host ""
    Write-Host "[OK] Keystore PKCS12 RSA-4096 gerado com sucesso fora do Git!" -ForegroundColor Green
    Write-Host "[OK] Arquivo local (ignorado no .gitignore): $propsPath" -ForegroundColor Green
    Write-Host ""
    Write-Host "Fingerprint SHA-256 do certificado de assinatura (guarde para auditoria):" -ForegroundColor Yellow
    & $keytool -list -v -keystore $keystorePath -alias $Alias -storepass:env CRYP_KEYTOOL_PWD | Select-String -Pattern "SHA256:"
    Write-Host ""
    Write-Host "IMPORTANTE: Faca backup offline criptografado de '$keystorePath'. Sem ele nao sera possivel atualizar 'br.com.cryp' preservando o cofre." -ForegroundColor Yellow
} finally {
    Remove-Item -Path Env:CRYP_KEYTOOL_PWD -ErrorAction SilentlyContinue
    $pwd1 = $null
    $pwd2 = $null
    if ($sec1) { $sec1.Dispose() }
    if ($sec2) { $sec2.Dispose() }
    [GC]::Collect()
}
