param(
    [string]$Alias = "filebridge",
    [string]$DistinguishedName = "CN=FileBridge, O=FileBridge, C=FR"
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"
$keystore = Join-Path $android "filebridge-release.jks"
$properties = Join-Path $android "keystore.properties"

if (Test-Path $keystore) {
    throw "Un keystore existe deja : $keystore"
}

function Read-PlainText([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

$storePassword = Read-PlainText "Mot de passe du keystore"
$keyPassword = Read-Host "Mot de passe de la cle (Entree = identique au keystore)" 
if ([string]::IsNullOrWhiteSpace($keyPassword)) {
    $keyPassword = $storePassword
}

& keytool -genkeypair -v `
    -keystore $keystore `
    -alias $Alias `
    -keyalg RSA `
    -keysize 4096 `
    -validity 10000 `
    -dname $DistinguishedName `
    -storepass $storePassword `
    -keypass $keyPassword

@"
storeFile=filebridge-release.jks
storePassword=$storePassword
keyAlias=$Alias
keyPassword=$keyPassword
"@ | Set-Content -Path $properties -Encoding UTF8

Write-Host ""
Write-Host "Keystore cree : $keystore" -ForegroundColor Green
Write-Host "Configuration : $properties" -ForegroundColor Green
Write-Host "ATTENTION : ne committez jamais ces deux fichiers." -ForegroundColor Yellow
