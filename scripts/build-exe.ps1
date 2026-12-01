param(
    [ValidateSet("x64", "x86", "arm64")]
    [string]$Arch = "x64",
    [ValidateSet("Debug", "Release")]
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
$project = Join-Path $root "windows\FileBridge.Windows\FileBridge.Windows.csproj"
$output = Join-Path $root "dist\windows-$Arch"

$platform = switch ($Arch) {
    "x64"   { "x64" }
    "x86"   { "x86" }
    "arm64" { "ARM64" }
}

Write-Host "Compilation de FileBridge pour win-$Arch ($Configuration)..." -ForegroundColor Cyan

dotnet publish $project `
    -c $Configuration `
    -r "win-$Arch" `
    -p:Platform=$platform `
    --self-contained true `
    -p:PublishSingleFile=false `
    -p:PublishTrimmed=false `
    -o $output

Write-Host ""
Write-Host "EXE disponible dans : $output" -ForegroundColor Green
Write-Host "Lancez : $output\FileBridge.exe"
