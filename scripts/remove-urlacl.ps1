param(
    [int]$Port = 47821
)

$ErrorActionPreference = "Stop"

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Lancez ce script depuis un terminal PowerShell en administrateur."
}

Write-Host "Suppression de la reservation http://+:$Port/..." -ForegroundColor Cyan
netsh http delete urlacl url="http://+:$Port/"
Write-Host "Termine." -ForegroundColor Green
