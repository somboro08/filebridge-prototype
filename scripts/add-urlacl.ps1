param(
    [int]$Port = 47821,
    [string]$User = "$env:USERDOMAIN\$env:USERNAME"
)

$ErrorActionPreference = "Stop"

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Lancez ce script depuis un terminal PowerShell en administrateur."
}

Write-Host "Reservation de l'URL http://+:$Port/ pour $User..." -ForegroundColor Cyan
netsh http add urlacl url="http://+:$Port/" user="$User"
Write-Host "Termine. Vous pouvez relancer FileBridge." -ForegroundColor Green
