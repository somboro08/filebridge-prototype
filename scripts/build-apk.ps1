param(
    [ValidateSet("debug", "release")]
    [string]$Variant = "debug"
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"

if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
}
if (-not $env:ANDROID_HOME) {
    $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA "Android\Sdk"
}
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME

Write-Host "Compilation de l'APK ($Variant)..." -ForegroundColor Cyan

Push-Location $android
try {
    if ($Variant -eq "debug") {
        & .\gradlew.bat assembleDebug --no-daemon --console=plain
        $apkDir = "app\build\outputs\apk\debug"
    } else {
        & .\gradlew.bat assembleRelease --no-daemon --console=plain
        $apkDir = "app\build\outputs\apk\release"
    }

    $sourceDir = Join-Path $android $apkDir
    $output = Join-Path $root "dist\android"
    New-Item -ItemType Directory -Force -Path $output | Out-Null

    $apks = Get-ChildItem $sourceDir -Filter *.apk -ErrorAction SilentlyContinue
    if (-not $apks) {
        throw "Aucun APK trouve dans $sourceDir"
    }

    $apks | Copy-Item -Destination $output -Force
    Write-Host ""
    Write-Host "APK disponible dans : $output" -ForegroundColor Green
    $apks | ForEach-Object { Write-Host " - $($_.Name)" }
} finally {
    Pop-Location
}
